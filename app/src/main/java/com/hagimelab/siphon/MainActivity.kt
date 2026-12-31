package com.hagimelab.siphon

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle

class MainActivity : ComponentActivity() {

    companion object {
        /** 快捷设置磁贴首次连接需要授权时带过来的标记：进前台后自动走授权 + 连接流程。 */
        const val EXTRA_AUTO_CONNECT = "auto_connect"
    }

    private val consent = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == Activity.RESULT_OK) {
            send(SiphonVpnService.ACTION_START)
        } else {
            VpnStateHolder.update {
                it.copy(
                    desiredRunning = false,
                    connecting = false,
                    message = "未授权 VPN",
                    lastError = SiphonVpnService.MSG_UNAUTHORIZED,
                )
            }
        }
    }

    private val notifPerm = registerForActivityResult(ActivityResultContracts.RequestPermission()) { _ ->
        launchVpnOrConsent()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // P2-4：防止最近任务缩略图 / 截屏 / 录屏把订阅与节点信息带出应用
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = true
            isAppearanceLightNavigationBars = true
        }
        setContent {
            val state by VpnStateHolder.state.collectAsStateWithLifecycle()
            SiphonTheme {
                SiphonApp(
                    state = state,
                    configFile = SiphonVpnService.configFile(filesDir),
                    onConnect = ::requestConnect,
                    onDisconnect = ::requestDisconnect,
                    onResetConnections = { send(SiphonVpnService.ACTION_RESET) },
                )
            }
        }
        handleTileAutoConnect(intent)
        // 若用户已开启 MCP 服务，进程重建时拉起常驻前台服务
        runCatching { McpService.ensureRunning(applicationContext) }
            .onFailure { android.util.Log.w("SiphonMcp", "ensureRunning failed: ${it.message}") }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleTileAutoConnect(intent)
    }

    /** 消费磁贴带来的 AUTO_CONNECT 标记（只触发一次，避免旋转 / 重建重复连接）。 */
    private fun handleTileAutoConnect(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_AUTO_CONNECT, false) != true) return
        intent.removeExtra(EXTRA_AUTO_CONNECT)
        // 已在连接 / 已连接时不再叠加第二次请求
        val cur = VpnStateHolder.state.value
        android.util.Log.i("SiphonTile", "AUTO_CONNECT consumed (running=${cur.running} connecting=${cur.connecting})")
        if (cur.running || cur.connecting || SiphonVpnService.running) return
        requestConnect()
    }

    private fun requestConnect() {
        if (SubscriptionStore.active(this) == null) {
            // 没有可用订阅时绝不拉起 VPN 服务/弹系统授权：直接提示原因并保持未连接
            VpnStateHolder.update {
                it.copy(
                    desiredRunning = false,
                    connecting = false,
                    message = "未连接",
                    lastError = SiphonVpnService.MSG_NO_SUBSCRIPTION,
                )
            }
            return
        }
        // 意图先行：点下去立刻把 desiredRunning 置真，UI 开关不依赖任何异步回调
        VpnStateHolder.update {
            it.copy(desiredRunning = true, connecting = true, message = "准备连接…", lastError = "")
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        launchVpnOrConsent()
    }

    private fun launchVpnOrConsent() {
        val prep = VpnService.prepare(this)
        if (prep != null) {
            VpnStateHolder.update { it.copy(desiredRunning = true, connecting = true, message = "等待 VPN 授权…") }
            consent.launch(prep)
        } else {
            send(SiphonVpnService.ACTION_START)
        }
    }

    private fun requestDisconnect() {
        val cur = VpnStateHolder.state.value
        VpnStateHolder.update {
            it.copy(
                desiredRunning = false,
                connecting = false,
                message = if (it.running) "正在断开…" else "已断开",
            )
        }
        if (!cur.running && !cur.connecting && !cur.desiredRunning) return
        send(SiphonVpnService.ACTION_STOP)
    }

    private fun send(action: String) {
        val i = Intent(this, SiphonVpnService::class.java).setAction(action)
        startForegroundService(i)
    }
}