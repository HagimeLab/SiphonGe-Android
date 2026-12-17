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
    }

    private fun requestConnect() {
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