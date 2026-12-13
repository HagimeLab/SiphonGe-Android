package com.hagimelab.siphon

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.VpnService
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.core.app.NotificationCompat
import bridge.Bridge
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONObject
import java.io.File
import java.net.Inet4Address
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

data class VpnState(
    val running: Boolean = false,
    val connecting: Boolean = false,
    val message: String = "未连接",
    val lastError: String = "",
    val upBytes: Long = 0L,
    val downBytes: Long = 0L,
    val activeConns: Long = 0L,
)

object VpnStateHolder {
    private val _state = MutableStateFlow(VpnState())
    val state: StateFlow<VpnState> = _state.asStateFlow()

    fun update(transform: (VpnState) -> VpnState) {
        _state.update(transform)
    }
}

/**
 * VpnService 壳：只负责“建 TUN、把 fd 交出去、换网时换 fd”。
 * 转发、DNS、分流全在内核里，壳不碰数据面。
 *
 * fd 生命周期约定（与内核 tun_fd_start.go / tun_swap.go 对齐）：
 *   - establish() 后立即 detachFd()；若 Bridge.start/replaceFD 成功，fd 所有权归内核；
 *   - 若 Bridge.start/replaceFD 失败，必须通过 ParcelFileDescriptor.adoptFd(fd).close() 兜底关闭，防止泄漏；
 *   - 换网若 interfaceName 未变，走 resetNetwork()；变了才重新 establish + replaceFD()。
 */
class SiphonVpnService : VpnService() {

    companion object {
        private const val TAG = "SiphonVpn"
        private const val CHANNEL = "siphon_vpn"
        private const val NOTI_ID = 1001
        const val ACTION_START = "com.hagimelab.siphon.START"
        const val ACTION_STOP = "com.hagimelab.siphon.STOP"
        const val ACTION_RESET = "com.hagimelab.siphon.RESET"

        @Volatile
        var running: Boolean = false
            private set

        @Volatile
        var lastError: String = ""
            private set

        fun configFile(filesDir: File): File = File(filesDir, "config.yaml")
    }

    private val worker = Executors.newSingleThreadScheduledExecutor()
    private var statsTask: ScheduledFuture<*>? = null
    private var lastIfName: String? = null
    private var lastNetwork: Network? = null
    private var netCallback: ConnectivityManager.NetworkCallback? = null

    private val protector = object : Bridge.Protector {
        override fun protect(fd: Int): Boolean = this@SiphonVpnService.protect(fd)
    }

    override fun onCreate() {
        super.onCreate()
        createChannel()
        Bridge.init(protector, upstreamDns())
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> worker.execute { startVpn() }
            ACTION_STOP -> worker.execute { shutdown(stopService = true) }
            ACTION_RESET -> worker.execute { resetNetwork() }
        }
        return START_STICKY
    }

    // ---------------- 启停 ----------------

    private fun startVpn() {
        if (running) return
        VpnStateHolder.update { it.copy(connecting = true, message = "正在启动内核…", lastError = "") }

        Bridge.init(protector, upstreamDns())
        val cfg = ensureConfig(filesDir)
        val pfd = establish()
        if (pfd == null) {
            fail("establish() 返回 null（VPN 授权被撤销或系统拒绝）")
            return
        }
        val fd = pfd.detachFd()

        val err = runCatching { Bridge.start(cfg.absolutePath, fd) }.exceptionOrNull()
        if (err != null) {
            // 内核未接管 fd：必须立即回收原生 fd，防止泄漏与黑洞路由
            closeDetachedFd(fd)
            fail(err.message ?: "bridge.start 失败")
            return
        }

        running = true
        lastError = ""
        VpnStateHolder.update {
            it.copy(
                running = true,
                connecting = false,
                message = "运行中",
                lastError = "",
            )
        }
        startForeground(NOTI_ID, notification())
        watchNetwork()
        startStatsPolling()
    }

    private fun shutdown(stopService: Boolean) {
        stopStatsPolling()
        unwatchNetwork()
        runCatching { Bridge.stop() }
        running = false
        lastIfName = null
        lastNetwork = null
        VpnStateHolder.update {
            it.copy(
                running = false,
                connecting = false,
                message = "已断开",
                upBytes = 0L,
                downBytes = 0L,
                activeConns = 0L,
            )
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        if (stopService) {
            stopSelf()
        }
    }

    private fun fail(msg: String) {
        lastError = msg
        Log.e(TAG, msg)
        running = false
        VpnStateHolder.update {
            it.copy(
                running = false,
                connecting = false,
                message = "启动失败",
                lastError = msg,
            )
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun closeDetachedFd(fd: Int) {
        if (fd >= 0) {
            runCatching { ParcelFileDescriptor.adoptFd(fd).close() }
        }
    }

    override fun onRevoke() {
        worker.execute { shutdown(stopService = true) }
        super.onRevoke()
    }

    override fun onDestroy() {
        stopStatsPolling()
        unwatchNetwork()
        runCatching { Bridge.stop() }
        running = false
        worker.shutdownNow()
        super.onDestroy()
    }

    // ---------------- TUN & 换网 ----------------

    private fun establish(): ParcelFileDescriptor? {
        val builder = Builder()
            .setSession("SiphonGe")
            .setMtu(1500)
            .addAddress("198.18.0.1", 16)
            .addRoute("0.0.0.0", 0)
            .addDnsServer("198.18.0.2")
            .setBlocking(false)
        // 放行自身，否则内核的上游连接会被自己抓回来
        runCatching { builder.addDisallowedApplication(packageName) }
        return builder.establish()
    }

    private fun currentNetworkInfo(): Pair<Network?, String?> {
        val cm = getSystemService(ConnectivityManager::class.java)
        val net = cm.activeNetwork ?: return null to null
        return net to cm.getLinkProperties(net)?.interfaceName
    }

    private fun watchNetwork() {
        val (net, ifName) = currentNetworkInfo()
        lastNetwork = net
        lastIfName = ifName

        val cm = getSystemService(ConnectivityManager::class.java)
        val req = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()

        var ignoreInitial = true
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                if (!running) return
                val name = cm.getLinkProperties(network)?.interfaceName
                if (ignoreInitial) {
                    ignoreInitial = false
                    if (network == lastNetwork && name == lastIfName) {
                        return
                    }
                }
                lastNetwork = network
                worker.execute {
                    if (!running) return@execute
                    // 网卡切换时更新内核上游 DNS
                    Bridge.init(protector, upstreamDns())
                    if (name == null || name == lastIfName) {
                        resetNetwork()
                    } else {
                        lastIfName = name
                        replaceFd()
                    }
                }
            }

            override fun onLost(network: Network) {
                if (!running) return
                if (network == lastNetwork) {
                    VpnStateHolder.update { it.copy(message = "网络断开，等待重连…") }
                }
            }
        }
        netCallback = cb
        cm.registerNetworkCallback(req, cb)
    }

    private fun unwatchNetwork() {
        netCallback?.let {
            runCatching { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(it) }
        }
        netCallback = null
    }

    private fun resetNetwork() {
        if (!running) return
        val err = runCatching { Bridge.resetNetwork() }.exceptionOrNull()
        if (err != null) {
            val msg = err.message ?: "resetNetwork 失败"
            lastError = msg
            VpnStateHolder.update { it.copy(lastError = msg) }
        } else {
            VpnStateHolder.update { it.copy(message = "运行中", lastError = "") }
        }
    }

    private fun replaceFd() {
        if (!running) return
        val newFd = establish()?.detachFd() ?: return
        val err = runCatching { Bridge.replaceFD(newFd) }.exceptionOrNull()
        if (err != null) {
            closeDetachedFd(newFd)
            val msg = err.message ?: "replaceFD 失败"
            lastError = msg
            VpnStateHolder.update { it.copy(lastError = msg) }
        } else {
            VpnStateHolder.update { it.copy(message = "运行中（已切换网络）", lastError = "") }
        }
    }

    // ---------------- 流量轮询 ----------------

    private fun startStatsPolling() {
        stopStatsPolling()
        statsTask = worker.scheduleAtFixedRate({
            if (!running) return@scheduleAtFixedRate
            runCatching {
                val obj = JSONObject(Bridge.trafficJSON())
                val up = obj.optLong("up", 0L)
                val down = obj.optLong("down", 0L)
                val active = obj.optLong("active", 0L)
                VpnStateHolder.update {
                    it.copy(upBytes = up, downBytes = down, activeConns = active)
                }
            }
        }, 1, 1, TimeUnit.SECONDS)
    }

    private fun stopStatsPolling() {
        statsTask?.cancel(false)
        statsTask = null
    }

    // ---------------- 配置 / 通知 ----------------

    /** 系统 DNS 才是真上游；内核自己劫持 :53 后再转发到这里。 */
    private fun upstreamDns(): String {
        val cm = getSystemService(ConnectivityManager::class.java)
        val dns = cm.activeNetwork?.let { cm.getLinkProperties(it)?.dnsServers }
            ?.filterIsInstance<Inet4Address>()
            ?.firstOrNull()
        return dns?.hostAddress ?: "223.5.5.5"
    }

    private fun ensureConfig(dir: File): File {
        val f = configFile(dir)
        if (!f.exists()) {
            f.writeText(
                """
                mode: rule
                mixed-port: 7890
                allow-lan: false
                external-controller: 127.0.0.1:9090
                dns:
                  enable: true
                  enhanced-mode: fake-ip
                  fake-ip-range: 198.19.0.0/16
                  nameserver:
                    - udp://223.5.5.5
                tun:
                  enable: true
                  stack: gvisor
                  mtu: 1500
                rules:
                  - MATCH,DIRECT
                """.trimIndent()
            )
        }
        return f
    }

    private fun createChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "SiphonGe VPN", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    private fun notification(): Notification {
        val pi = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setContentTitle("SiphonGe")
            .setContentText("内核运行中")
            .setSmallIcon(android.R.drawable.stat_sys_vpn_ic)
            .setContentIntent(pi)
            .setOngoing(true)
            .build()
    }
}
