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
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import bridge.Bridge
import bridge.Protector
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.Inet4Address
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

data class VpnState(
    val running: Boolean = false,
    val connecting: Boolean = false,
    /** 用户最后一次操作的意图（true=要连接，false=要断开）。UI 开关与 toggle 都以它为准，避免状态滞后导致「点断开反而连上」。 */
    val desiredRunning: Boolean = false,
    val message: String = "未连接",
    val lastError: String = "",
    val upBytes: Long = 0L,
    val downBytes: Long = 0L,
    val activeConns: Long = 0L,
    /** 最近一个统计周期的下行速率（字节/秒），由壳统一算好，UI 不要再自己二次采样 */
    val downRate: Long = 0L,
    /** 最近一个统计周期的上行速率（字节/秒） */
    val upRate: Long = 0L,
    /** 统计周期序号，每推送一轮 +1；UI 以它作为采样节拍，避免与服务端时钟打架 */
    val tick: Long = 0L,
)

/** 高频实时速率（约 5Hz）。与主 VpnState 分离，避免每次速率刷新把整棵 Compose 树重组一遍。 */
data class VpnRates(
    val downRate: Long = 0L,
    val upRate: Long = 0L,
)

object VpnStateHolder {
    private val _state = MutableStateFlow(VpnState())
    val state: StateFlow<VpnState> = _state.asStateFlow()

    // 只有实时速率读数（HeroCard）订阅它；主 state 改为 1 秒一拍（tick/累计值），
    // 之前每 100ms 推一次 state 会让整个 SiphonApp 每秒重组 10 次，开关点下去直接掉帧。
    private val _rates = MutableStateFlow(VpnRates())
    val rates: StateFlow<VpnRates> = _rates.asStateFlow()

    fun update(transform: (VpnState) -> VpnState) {
        _state.update(transform)
    }

    fun updateRates(down: Long, up: Long) {
        val next = VpnRates(down, up)
        if (_rates.value != next) _rates.value = next
    }

    fun resetRates() {
        if (_rates.value != VpnRates()) _rates.value = VpnRates()
    }
}

/**
 * VpnService 壳：只负责“建 TUN、把 fd 交出去、换网时换 fd”。
 * 转发、DNS、分流全在内核里，壳不碰数据面。
 *
 * fd 生命周期约定（与内核 tun_fd_start.go / tun_swap.go 对齐）：
 *   - establish() 后立即 detachFd()，交给 Bridge.start / replaceFD；
 *   - 内核保证"接管失败时由它关闭 fd"：成功归内核，失败由 Go 侧关闭，
 *     壳不要再用 adoptFd 关第二次（否则可能误关被复用的 fd 号）；
 *   - 换网若 interfaceName 未变，走 resetNetwork()；变了才重新 establish + replaceFD()。
 *
 * 启停模型（v0.5.1 起）：
 *   - onStartCommand 只记录「用户意图」desired（主线程，同步直达），不直接操作内核；
 *   - 唯一的 worker 线程做 reconcile：把 running 收敛到 desired；
 *     启动/停止期间如果意图又被翻转，当前操作返回后会立刻按最新意图再收敛一次；
 *   - 所有生命周期回调（onRevoke/onDestroy/网络切换）都回到同一模型，
 *     onDestroy 先等 worker 退出再兜底停内核，杜绝「旧实例 onDestroy 把新实例内核停掉」的竞态。
 */
class SiphonVpnService : VpnService() {

    companion object {
        private const val TAG = "SiphonVpn"
        private const val CHANNEL = "siphon_vpn"
        private const val NOTI_ID = 1001
        const val ACTION_START = "com.hagimelab.siphon.START"
        const val ACTION_STOP = "com.hagimelab.siphon.STOP"
        const val ACTION_RESET = "com.hagimelab.siphon.RESET"
        const val PREFS = "siphon_prefs"
        const val KEY_MODE = "route_mode"
        const val MSG_UNHEALTHY = "节点不可用 · 代理无响应，请检查节点或网络"

        @Volatile
        var running: Boolean = false
            private set

        @Volatile
        var lastError: String = ""
            private set

        fun configFile(filesDir: File): File = File(filesDir, "config.yaml")

        private const val DEFAULT_CONFIG = """mode: rule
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
  - MATCH,DIRECT"""
    }

    private val worker = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "siphon-vpn-core").apply { isDaemon = true }
    }
    private val healthExec = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "siphon-vpn-health").apply { isDaemon = true }
    }
    // 100ms 流量轮询独占一条线程（v0.6）：此前它和 worker 共用单线程，
    // 换网时 replaceFd / resetNetwork 会被最多 100ms 一次的 trafficJSON 轮询排队延迟，
    // 虽然通常无感，但换网瞬间多等一截正是最不该慢的路径。
    private val statExec = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "siphon-vpn-stats").apply { isDaemon = true }
    }
    @Volatile
    private var statsTask: ScheduledFuture<*>? = null
    @Volatile
    private var healthTask: ScheduledFuture<*>? = null
    private var lastIfName: String? = null
    private var lastNetwork: Network? = null
    private var netCallback: ConnectivityManager.NetworkCallback? = null
    private var notiTick = 0
    private var statTick = 0L

    /** 用户意图：最后一次 START/STOP 命令。主线程写，worker 读。 */
    @Volatile
    private var desired: Boolean = false

    /** onDestroy 开始后置位；所有异步回调见到它就收手。 */
    @Volatile
    private var destroyed: Boolean = false

    /** 最近一次 onStartCommand 的 startId，stopSelfResult 用它判断是否还有更新的命令在路上。 */
    @Volatile
    private var lastStartId: Int = 0

    private val reconcileQueued = AtomicBoolean(false)

    /** 健康探活连续失败次数（仅 healthExec 线程读写）。 */
    private var healthFailures = 0

    @Volatile
    private var unhealthy = false

    /** 每次真正启停内核递增，用于丢弃上一代健康探活的迟到结果。 */
    @Volatile
    private var runGen: Long = 0L

    /** 上一次推到通知栏的文案，用来跳过重复提交 */
    private var lastNotiText = ""

    /** 一个统计快周期的原始计数，用于算窗口平均速率 */
    private data class StatPoint(val at: Long, val up: Long, val down: Long)

    /** 最近 6 个快周期（约 500ms）：够快能反映突变，够长能压住 100ms 粒度噪声 */
    private val statWindow = ArrayDeque<StatPoint>()

    /** 100ms 快周期计数；每 10 次推进一个 statTick（1 秒） */
    private var fastTick = 0L

    private val protector = object : Protector {
        override fun protect(fd: Int): Boolean = this@SiphonVpnService.protect(fd)
    }

    override fun onCreate() {
        super.onCreate()
        createChannel()
        // 首次 Bridge.init 会加载几十 MB 的 Go 内核 .so：绝不能在主线程做，否则用户点开开关的瞬间卡死。
        // 排进 worker 队列，天然先于任何 ACTION_START 的 reconcile 执行；startVpn 里还会再 init 一次兜底。
        runCatching { worker.execute { runCatching { Bridge.init(protector, upstreamDns()) } } }
        Log.i(TAG, "service onCreate")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // FGS 契约：startForegroundService 拉起后要尽快进前台。
        // 不能等内核启动成功——加载订阅 provider / geoip 可能超过 5 秒，
        // 超时会被系统判为 ForegroundServiceDidNotStartInTime。
        lastStartId = startId
        val action = intent?.action
        val fgText = when (action) {
            ACTION_START -> if (running) "内核运行中" else "正在启动…"
            ACTION_STOP -> if (running) "正在断开…" else "已断开"
            else -> "内核运行中"
        }
        runCatching { startForeground(NOTI_ID, notification(fgText)) }
        Log.i(TAG, "cmd action=$action startId=$startId running=$running desired=$desired")

        when (action) {
            ACTION_START -> {
                desired = true
                val nowRunning = running
                VpnStateHolder.update { s ->
                    s.copy(
                        desiredRunning = true,
                        connecting = !nowRunning,
                        message = if (nowRunning) s.message else "正在启动内核…",
                        lastError = if (nowRunning) s.lastError else "",
                    )
                }
                scheduleReconcile()
            }
            ACTION_STOP -> {
                desired = false
                val nowRunning = running
                VpnStateHolder.update { s ->
                    s.copy(
                        desiredRunning = false,
                        connecting = false,
                        message = if (nowRunning) "正在断开…" else "已断开",
                    )
                }
                scheduleReconcile()
            }
            ACTION_RESET -> runCatching { worker.execute { resetNetwork() } }
            else -> {
                // 系统重启后 intent 可能为空；没有可恢复的运行态，直接收摊
                desired = false
                scheduleReconcile()
            }
        }
        return START_NOT_STICKY
    }

    // ---------------- 意图收敛 ----------------

    private fun scheduleReconcile() {
        if (destroyed) return
        if (reconcileQueued.compareAndSet(false, true)) {
            runCatching { worker.execute { reconcile() } }
                .onFailure { reconcileQueued.set(false) }
        }
    }

    /** 只有 worker 线程调用：把 running 收敛到 desired，直到二者一致或达到保护上限。 */
    private fun reconcile() {
        reconcileQueued.set(false)
        if (destroyed) return
        var guard = 0
        while (guard++ < 8 && !destroyed) {
            val want = desired
            when {
                want && !running -> startVpn()
                !want && running -> shutdownInternal()
                else -> break
            }
            if (desired == running) break
        }
        if (!desired && !running) finalizeStopped()
    }

    private fun startVpn() {
        if (destroyed || !desired) return
        Log.i(TAG, "startVpn: begin")
        VpnStateHolder.update { it.copy(connecting = true, message = "正在启动内核…", lastError = "") }

        Bridge.init(protector, upstreamDns())
        val cfg = ensureConfig(filesDir)
        if (destroyed || !desired) {
            Log.i(TAG, "startVpn: cancelled before establish")
            return
        }
        val pfd = establish()
        if (pfd == null) {
            fail("establish() 返回 null（VPN 授权被撤销或系统拒绝）")
            return
        }
        val fd = pfd.detachFd()
        if (destroyed || !desired) {
            // 用户已取消启动：fd 还没交给内核，所有权仍在本进程，必须自己关
            runCatching { ParcelFileDescriptor.adoptFd(fd).close() }
            Log.i(TAG, "startVpn: cancelled before kernel start, fd closed")
            return
        }

        val err = runCatching { Bridge.start(cfg.absolutePath, fd) }.exceptionOrNull()
        if (err != null) {
            // fd 已由内核侧回收（core.Start 失败统一 DiscardPendingFD / tun.Start Close），
            // 这里不能再 adoptFd(fd).close()，否则会二次关闭可能已被复用的 fd 号。
            fail("内核启动失败：${friendlyError(err)}")
            return
        }
        if (destroyed || !desired) {
            // 启动期间收到断开/服务销毁：内核已接管 fd，立刻回收，绝不留下「已连接」假象
            Log.i(TAG, "startVpn: cancelled after kernel start, stopping kernel")
            runCatching { Bridge.stop() }
            return
        }

        applySavedMode()

        runGen++
        running = true
        lastError = ""
        unhealthy = false
        healthFailures = 0
        statWindow.clear()
        fastTick = 0L
        notiTick = 0
        lastNotiText = ""
        statTick = 0L
        VpnStateHolder.resetRates()
        VpnStateHolder.update {
            it.copy(
                running = true,
                connecting = false,
                desiredRunning = true,
                message = "运行中",
                lastError = "",
                downRate = 0L,
                upRate = 0L,
                tick = 0L,
            )
        }
        runCatching { startForeground(NOTI_ID, notification("内核运行中")) }
        // 统计先起来：它决定 UI 上所有数字和曲线，先于网络监听启动，
        // 避免 watchNetwork() 异常时出现「界面已连接、统计全 0」的假活状态
        startStatsPolling()
        runCatching { watchNetwork() }
        startHealthMonitor()
        Log.i(TAG, "startVpn: connected, cfg=${cfg.name}")
    }

    private fun applySavedMode() {
        val mode = getSharedPreferences(PREFS, MODE_PRIVATE).getString(KEY_MODE, null) ?: return
        if (mode != "rule" && mode != "global" && mode != "direct") return
        runCatching { Bridge.setMode(mode) }.onFailure { Log.w(TAG, "应用已保存路由模式失败: ${it.message}") }
    }

    private fun updateNotification(text: String) {
        if (!running) return
        runCatching { getSystemService(NotificationManager::class.java).notify(NOTI_ID, notification(text)) }
    }

    /** 停内核并清状态；stopSelf 由 reconcile 收敛后统一做，避免把刚排队的 START 命令一起停掉。 */
    private fun shutdownInternal() {
        Log.i(TAG, "shutdown: begin")
        runGen++
        stopHealthMonitor()
        stopStatsPolling()
        unwatchNetwork()
        runCatching { Bridge.stop() }
        running = false
        lastError = ""
        unhealthy = false
        healthFailures = 0
        lastIfName = null
        lastNetwork = null
        statWindow.clear()
        fastTick = 0L
        notiTick = 0
        lastNotiText = ""
        statTick = 0L
        VpnStateHolder.resetRates()
        VpnStateHolder.update {
            it.copy(
                running = false,
                connecting = false,
                desiredRunning = false,
                message = "已断开",
                lastError = "",
                upBytes = 0L,
                downBytes = 0L,
                activeConns = 0L,
                downRate = 0L,
                upRate = 0L,
                tick = 0L,
            )
        }
        // 运行时明文配置只在隧道存活期间存在：断开即删，凭据以加密保险库为准
        runCatching { RuntimeConfig.cleanup(applicationContext, filesDir) }
        Log.i(TAG, "shutdown: done")
    }

    private fun finalizeStopped() {
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        VpnStateHolder.resetRates()
        VpnStateHolder.update { s ->
            if (s.running || s.connecting || s.desiredRunning) {
                s.copy(
                    running = false,
                    connecting = false,
                    desiredRunning = false,
                    message = if (s.lastError.isNotBlank()) "启动失败" else "已断开",
                    upBytes = 0L,
                    downBytes = 0L,
                    activeConns = 0L,
                    downRate = 0L,
                    upRate = 0L,
                    tick = 0L,
                )
            } else s
        }
        if (destroyed) return
        val id = lastStartId
        // stopSelfResult(id)：若期间又有更新的 START/STOP 命令进来（startId 更大），不会误停
        runCatching {
            if (id != 0) stopSelfResult(id) else stopSelf()
        }
    }

    private fun fail(msg: String) {
        lastError = msg
        desired = false
        running = false
        unhealthy = false
        runGen++
        stopHealthMonitor()
        stopStatsPolling()
        unwatchNetwork()
        Log.e(TAG, "fail: $msg")
        VpnStateHolder.resetRates()
        VpnStateHolder.update {
            it.copy(
                running = false,
                connecting = false,
                desiredRunning = false,
                message = "启动失败",
                lastError = msg,
            )
        }
    }

    override fun onRevoke() {
        Log.i(TAG, "onRevoke")
        desired = false
        scheduleReconcile()
        super.onRevoke()
    }

    override fun onDestroy() {
        Log.i(TAG, "service onDestroy (running=$running desired=$desired)")
        destroyed = true
        desired = false
        runGen++
        stopHealthMonitor()
        stopStatsPolling()
        unwatchNetwork()
        // 先让 worker 把手头的原生调用做完并退出，再兜底停内核：
        // 避免旧实例的清理动作落在新实例已经启动的内核上。
        worker.shutdownNow()
        runCatching { worker.awaitTermination(4, TimeUnit.SECONDS) }
        healthExec.shutdownNow()
        statExec.shutdownNow()
        runCatching { Bridge.stop() }
        running = false
        VpnStateHolder.resetRates()
        if (VpnStateHolder.state.value.let { it.running || it.connecting || it.desiredRunning }) {
            VpnStateHolder.update {
                it.copy(
                    running = false,
                    connecting = false,
                    desiredRunning = false,
                    message = "已断开",
                    upBytes = 0L,
                    downBytes = 0L,
                    activeConns = 0L,
                    downRate = 0L,
                    upRate = 0L,
                    tick = 0L,
                )
            }
        }
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        super.onDestroy()
    }

    // ---------------- TUN & 换网 ----------------

    private fun establish(): ParcelFileDescriptor? {
        val builder = Builder()
            .setSession("SiphonGe")
            .setMtu(1500)
            .addAddress("198.18.0.1", 16)
            // IPv6 也整段接进来：内核已支持 v6 转发，不加 v6 路由会让双栈流量绕过隧道
            .addAddress("fd00:1::1", 64)
            .addRoute("0.0.0.0", 0)
            .addRoute("::", 0)
            // DNS 必须落在 TUN 网段之外：内核只劫持 :53，但"目的地址等于 TUN 自己"
            // 的包会被当自环丢弃。198.18.0.2 在 198.18.0.1/16 里，用它会直接把 DNS 丢掉。
            .addDnsServer("1.1.1.1")
            .setBlocking(false)
        // 分应用代理（配置 tun.include-package / exclude-package）；未配置时与自己放行等价
        applyPerApp(builder)
        val pfd = builder.establish() ?: return null
        // Android 5+：告诉系统这条 VPN 的底层网络是哪张网卡。
        // 不设的话系统按"默认网络"猜，双卡 / Wi-Fi+蜂窝切换瞬间容易出现短暂路由黑洞；
        // 显式设置后系统知道流量实际走哪张网，tethering 与计费判定也更准。
        applyUnderlying(currentNetworkInfo().first)
        return pfd
    }

    /**
 * Android 分应用代理：读配置 tun.include-package / exclude-package。
 *  - include 非空：只代理这些应用（并把自己放进去，保持面板/状态可用）；
 *    名单里的包名在 Android 11+ 需要 Manifest 可见性，否则 addAllowedApplication 会抛
 *    NameNotFoundException，这里逐个 runCatching，单个失效不影响其它包。
 *  - 否则：代理所有应用，按 exclude 放行指定包，并始终放行自身（否则内核上游会被抓回隧道）。
 *  - 两种模式不能混用 addAllowedApplication / addDisallowedApplication。
 */
private fun applyPerApp(builder: Builder) {
    val cfgPath = configFile(filesDir).absolutePath
    val raw = runCatching { Bridge.tunPackages(cfgPath) }.getOrNull()
    if (!raw.isNullOrBlank()) {
        runCatching {
            val o = org.json.JSONObject(raw)
            val inc = o.optJSONArray("include")
            if (inc != null && inc.length() > 0) {
                var added = 0
                for (i in 0 until inc.length()) {
                    val pkg = inc.optString(i, "").trim()
                    if (pkg.isEmpty()) continue
                    if (runCatching { builder.addAllowedApplication(pkg) }.isSuccess) added++
                }
                if (added > 0) {
                    runCatching { builder.addAllowedApplication(packageName) }
                    return
                }
            }
            val exc = o.optJSONArray("exclude")
            if (exc != null) {
                for (i in 0 until exc.length()) {
                    val pkg = exc.optString(i, "").trim()
                    if (pkg.isNotEmpty() && pkg != packageName) {
                        runCatching { builder.addDisallowedApplication(pkg) }
                    }
                }
            }
        }
    }
    runCatching { builder.addDisallowedApplication(packageName) }
}

/** 把 VPN 的底层网络告诉系统；null 表示交回系统默认网络。 */
    private fun applyUnderlying(net: Network?) {
        runCatching { setUnderlyingNetworks(if (net == null) null else arrayOf(net)) }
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
                if (!running || !desired || destroyed) return
                val name = cm.getLinkProperties(network)?.interfaceName
                if (ignoreInitial) {
                    ignoreInitial = false
                    if (network == lastNetwork && name == lastIfName) {
                        return
                    }
                }
                val oldIfName = lastIfName
                lastNetwork = network
                lastIfName = name
                // 底层网卡变了立刻同步给系统（回调线程直接调即可，不必排到 worker）
                applyUnderlying(network)
                runCatching {
                    worker.execute {
                        if (!running || !desired || destroyed) return@execute
                        // 网卡切换时更新内核上游 DNS
                        Bridge.init(protector, upstreamDns())
                        if (name == null || name == oldIfName) {
                            resetNetwork()
                        } else {
                            replaceFd(name)
                        }
                    }
                }
            }

            override fun onLost(network: Network) {
                if (!running || !desired || destroyed) return
                if (network == lastNetwork) {
                    Log.i(TAG, "network lost")
                    // 底层网卡丢了：交回系统默认网络，等 onAvailable 再绑定新网卡
                    applyUnderlying(null)
                    VpnStateHolder.update { it.copy(message = "网络断开，等待重连…") }
                    updateNotification("网络断开，等待重连…")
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
        if (!running || destroyed) return
        val err = runCatching { Bridge.resetNetwork() }.exceptionOrNull()
        if (err != null) {
            val msg = friendlyError(err)
            lastError = msg
            VpnStateHolder.update { it.copy(lastError = msg) }
        } else {
            VpnStateHolder.update { it.copy(message = "运行中", lastError = "") }
        }
    }

    private fun replaceFd(ifName: String?) {
        if (!running || !desired || destroyed) return
        val newFd = establish()?.detachFd() ?: return
        val err = runCatching { Bridge.replaceFD(newFd) }.exceptionOrNull()
        if (err != null) {
            // 同上：replaceFD 失败时内核已负责回收 fd，壳不再二次关闭
            val msg = friendlyError(err)
            lastError = msg
            VpnStateHolder.update { it.copy(lastError = msg) }
        } else {
            // 只有替换成功才认新网卡名，否则下一次回调会误走 reset 分支
            lastIfName = ifName
            VpnStateHolder.update { it.copy(message = "运行中（已切换网络）", lastError = "") }
        }
    }

    // ---------------- 健康探活（P1-1：不再静默假连接） ----------------

    private fun startHealthMonitor() {
        stopHealthMonitor()
        val gen = runGen
        healthTask = healthExec.scheduleWithFixedDelay({
            if (!running || !desired || destroyed || gen != runGen) return@scheduleWithFixedDelay
            val ok = probeHealth()
            if (!running || !desired || destroyed || gen != runGen) return@scheduleWithFixedDelay
            if (ok) {
                if (healthFailures > 0 || unhealthy) Log.i(TAG, "health recovered")
                healthFailures = 0
                if (unhealthy) {
                    unhealthy = false
                    VpnStateHolder.update { s ->
                        if (s.message == "节点不可用") s.copy(lastError = "", message = "运行中") else s
                    }
                }
            } else {
                healthFailures++
                Log.w(TAG, "health probe failed ($healthFailures)")
                if (healthFailures >= 2 && !unhealthy) {
                    unhealthy = true
                    VpnStateHolder.update { it.copy(lastError = MSG_UNHEALTHY, message = "节点不可用") }
                    updateNotification(MSG_UNHEALTHY)
                    lastNotiText = MSG_UNHEALTHY
                }
            }
        }, 5, 30, TimeUnit.SECONDS)
    }

    private fun stopHealthMonitor() {
        healthTask?.cancel(false)
        healthTask = null
    }

    /** 走当前策略组的第一组做一次真实出口探测；返回 true 表示代理链路可用。 */
    private fun probeHealth(): Boolean {
        val group = runCatching {
            val arr = JSONArray(Bridge.proxiesJSON())
            if (arr.length() > 0) arr.getJSONObject(0).optString("name") else ""
        }.getOrDefault("")
        val raw = runCatching { Bridge.egressJSON(group, 6000) }.getOrNull() ?: return false
        return runCatching { !JSONObject(raw).has("error") }.getOrDefault(false)
    }

    // ---------------- 流量轮询 ----------------

    private fun startStatsPolling() {
        stopStatsPolling()
        // 100ms 一个快周期：UI 上的实时速率要在 0.1 秒内刷出来。
        // 但曲线采样和累计数字仍然是 1 秒一次——每 10 个快周期才推进一个 statTick，
        // 否则 28 个采样点只能覆盖 2.8 秒，曲线会挤成一团。
        statsTask = statExec.scheduleAtFixedRate({
            if (!running || destroyed) return@scheduleAtFixedRate
            runCatching {
                val obj = JSONObject(Bridge.trafficJSON())
                val up = obj.optLong("up", 0L)
                val down = obj.optLong("down", 0L)
                val active = obj.optLong("active", 0L)

                // 100ms 的单周期增量噪声太大，用最近 6 个快周期（约 500ms）
                // 的累计差值算平均速率：响应仍然够快，数字不会乱跳。
                val now = SystemClock.elapsedRealtime()
                statWindow.addLast(StatPoint(now, up, down))
                while (statWindow.size > 6) statWindow.removeFirst()
                val first = statWindow.first()
                val span = (now - first.at).coerceAtLeast(100L)
                // 计数器重置（换 fd / 内核重启）时不当成负值
                val dd = if (down >= first.down) (down - first.down) * 1000L / span else 0L
                val du = if (up >= first.up) (up - first.up) * 1000L / span else 0L

                fastTick++
                val secondBoundary = fastTick % 10L == 0L
                if (secondBoundary) statTick++

                // 高频速率单独走 rates 流（每 2 个快周期 = 200ms 推一次，供 HeroCard 读数）。
                if (fastTick % 2L == 0L) VpnStateHolder.updateRates(dd, du)

                // 主状态只在秒边界推进：tick / 累计字节 / 连接数 / 曲线采样点，全 UI 每秒最多重组 1 次。
                if (secondBoundary) {
                    VpnStateHolder.update {
                        it.copy(
                            upBytes = up,
                            downBytes = down,
                            activeConns = active,
                            downRate = dd,
                            upRate = du,
                            tick = statTick,
                        )
                    }
                }
                notiTick++
                // 通知栏速率跟随快周期走：每 2 个 100ms 周期推一次，约 0.2 秒。
                // 但只在文本真的变了才 notify——流量平稳时反复提交同一条通知纯属浪费。
                if (notiTick % 2 == 0) {
                    val text = if (unhealthy) MSG_UNHEALTHY else "↓ ${rateText(dd)} · ↑ ${rateText(du)} · $active 连接"
                    if (text != lastNotiText) {
                        lastNotiText = text
                        updateNotification(text)
                    }
                }
            }
        }, 100, 100, TimeUnit.MILLISECONDS)
    }

    private fun rateText(bytesPerSec: Long): String = when {
        bytesPerSec < 1024 -> "$bytesPerSec B/s"
        bytesPerSec < 1024 * 1024 -> String.format(java.util.Locale.US, "%.1f KB/s", bytesPerSec / 1024.0)
        else -> String.format(java.util.Locale.US, "%.2f MB/s", bytesPerSec / 1024.0 / 1024.0)
    }

    private fun stopStatsPolling() {
        statsTask?.cancel(false)
        statsTask = null
    }

    // ---------------- 配置 / 通知 ----------------

    /** 系统 DNS 才是真上游；内核自己劫持 :53 后再转发到这里。
     *  VPN 起来后 activeNetwork 会变成 VPN 自己（LinkProperties 里可能没有可用 DNS），
     *  所以优先用回调记下的底层网络 lastNetwork，切热点/切流量时才能拿到真正的上行 DNS。 */
    private fun upstreamDns(): String {
        val cm = getSystemService(ConnectivityManager::class.java)
        val v4 = LinkedHashSet<String>()
        val v6 = LinkedHashSet<String>()
        val networks = listOfNotNull(lastNetwork, cm.activeNetwork).distinct()
        for (net in networks) {
            // 绝不能用 VPN 自己的 tun 网络 DNS（1.1.1.1）：那是内核对外宣告的地址，
            // 拿它当上游会让节点域名解析经 protect 直连境外 DNS，在蜂窝网/热点下
            // 极慢甚至被丢包，整组节点随之超时。
            val caps = cm.getNetworkCapabilities(net)
            if (caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true) continue
            val lp = cm.getLinkProperties(net) ?: continue
            if (lp.interfaceName?.startsWith("tun") == true) continue
            for (dns in lp.dnsServers) {
                val raw = dns.hostAddress?.trim().orEmpty()
                if (raw.isEmpty() || raw == "0.0.0.0" || raw == "::") continue
                // IPv6 链路本地地址需要 %接口 作用域；没有作用域则不可用，直接跳过
                if (raw.startsWith("fe80:", ignoreCase = true) && !raw.contains('%')) continue
                if (dns is Inet4Address || (!raw.contains(':') && !raw.contains('%'))) {
                    v4.add(raw.substringBefore('%'))
                } else {
                    v6.add(raw)
                }
            }
        }
        val out = LinkedHashSet<String>()
        // 系统 IPv4 DNS 优先（默认 Resolver 只用第一个上游），再补公共 IPv4 兜底，
        // 最后才是 IPv6 DNS；多解析器并发查询时也会合并两边结果。
        out.addAll(v4.take(2))
        if (!out.contains("223.5.5.5")) out.add("223.5.5.5")
        if (!out.contains("119.29.29.29")) out.add("119.29.29.29")
        out.addAll(v6.take(2))
        return out.take(4).joinToString(",")
    }

    /** 内核运行用的明文配置：优先从加密保险库解密出当前订阅；没有订阅时写默认直连模板。 */
    private fun ensureConfig(dir: File): File {
        val f = configFile(dir)
        if (f.exists() && f.length() > 0L) return f
        if (RuntimeConfig.materializeActive(this, f)) {
            Log.i(TAG, "ensureConfig: materialized active subscription from vault")
            return f
        }
        f.writeText(DEFAULT_CONFIG)
        Log.i(TAG, "ensureConfig: wrote default direct template")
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

    private fun notification(text: String = "内核运行中"): Notification {
        val pi = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setContentTitle("SiphonGe")
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_stat_siphon)
            .setContentIntent(pi)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }
}