package com.hagimelab.siphon

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Build
import android.os.Bundle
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
            VpnStateHolder.update { it.copy(connecting = false, message = "未授权 VPN") }
        }
    }

    private val notifPerm = registerForActivityResult(ActivityResultContracts.RequestPermission()) { _ ->
        launchVpnOrConsent()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        setContent {
            val state by VpnStateHolder.state.collectAsStateWithLifecycle()
            SiphonTheme {
                SiphonApp(
                    state = state,
                    configFile = SiphonVpnService.configFile(filesDir),
                    onConnect = ::requestConnect,
                    onDisconnect = { send(SiphonVpnService.ACTION_STOP) },
                    onResetConnections = { send(SiphonVpnService.ACTION_RESET) },
                )
            }
        }
    }

    private fun requestConnect() {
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
            VpnStateHolder.update { it.copy(connecting = true, message = "等待 VPN 授权…") }
            consent.launch(prep)
        } else {
            send(SiphonVpnService.ACTION_START)
        }
    }

    private fun send(action: String) {
        val i = Intent(this, SiphonVpnService::class.java).setAction(action)
        startForegroundService(i)
    }
}
