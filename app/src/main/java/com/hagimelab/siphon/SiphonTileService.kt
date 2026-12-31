package com.hagimelab.siphon

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.VpnService
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * 下拉控制中心磁贴：一键开启 / 关闭代理。
 *
 * 状态与主界面开关同源（[VpnStateHolder]），不另起一套：
 *  - 点一下（未连接）→ 已授权 VPN 时直接拉起 [SiphonVpnService]（不展开 App）；
 *    未授权 / 首次使用 → 收起面板并打开 [MainActivity] 自动走授权 + 连接流程。
 *  - 点一下（已连接 / 连接中）→ 发送 STOP，与主开关「再点即取消」语义一致。
 *  - 面板展开期间订阅 [VpnStateHolder.state]，磁贴随连接、连接中、失败实时刷新。
 */
class SiphonTileService : TileService() {

    companion object {
        private const val TAG = "SiphonTile"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var watcher: Job? = null

    override fun onTileAdded() {
        super.onTileAdded()
        render(VpnStateHolder.state.value)
    }

    override fun onStartListening() {
        super.onStartListening()
        Log.i(TAG, "onStartListening")
        render(VpnStateHolder.state.value)
        watcher?.cancel()
        watcher = scope.launch {
            VpnStateHolder.state.collect { render(it) }
        }
    }

    override fun onStopListening() {
        watcher?.cancel()
        watcher = null
        super.onStopListening()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    override fun onClick() {
        super.onClick()
        val s = VpnStateHolder.state.value
        val live = s.running || SiphonVpnService.running
        // 「该断开」以用户意图为准（desiredRunning / connecting 也算），避免状态滞后出现点断开反而连上
        val wantStop = live || s.desiredRunning || s.connecting
        if (wantStop) {
            Log.i(TAG, "tile click -> stop (running=$live desired=${s.desiredRunning} connecting=${s.connecting})")
            VpnStateHolder.update {
                it.copy(
                    desiredRunning = false,
                    connecting = false,
                    message = if (live) "正在断开…" else "已断开",
                )
            }
            sendAction(SiphonVpnService.ACTION_STOP)
        } else {
            val hasSub = runCatching { SubscriptionStore.active(this) != null }.getOrDefault(false)
            if (!hasSub) {
                Log.i(TAG, "tile click -> blocked: no active subscription")
                VpnStateHolder.update {
                    it.copy(
                        desiredRunning = false,
                        connecting = false,
                        message = "未连接",
                        lastError = SiphonVpnService.MSG_NO_SUBSCRIPTION,
                    )
                }
                // 磁贴无法弹窗：打开 App 由界面提示“需导入订阅才能开启代理”
                openAppForConsent()
                render(VpnStateHolder.state.value)
                return
            }
            val needConsent = runCatching { VpnService.prepare(this) != null }.getOrDefault(true)
            Log.i(TAG, "tile click -> start (needConsent=$needConsent)")
            if (needConsent) {
                // 授权弹窗只能由 Activity 发起：收起面板，带 AUTO_CONNECT 打开主界面。
                // 这里不能提前置 connecting = true，否则 MainActivity.handleTileAutoConnect 会误判已在连接而跳过授权弹窗。
                VpnStateHolder.update {
                    it.copy(desiredRunning = true, connecting = false, message = "等待 VPN 授权…", lastError = "")
                }
                openAppForConsent()
            } else {
                VpnStateHolder.update {
                    it.copy(desiredRunning = true, connecting = true, message = "准备连接…", lastError = "")
                }
                if (!sendAction(SiphonVpnService.ACTION_START)) {
                    // 系统拦截后台拉起前台服务时兜底：收回意图并打开 App 由前台发起
                    VpnStateHolder.update {
                        it.copy(desiredRunning = false, connecting = false, message = "未连接")
                    }
                    openAppForConsent()
                }
            }
        }
        render(VpnStateHolder.state.value)
    }

    private fun sendAction(action: String): Boolean {
        val i = Intent(this, SiphonVpnService::class.java).setAction(action)
        return runCatching { ContextCompat.startForegroundService(this, i) }
            .onFailure { Log.w(TAG, "startForegroundService($action) failed: ${it.message}") }
            .isSuccess
    }

    private fun openAppForConsent() {
        val intent = Intent(this, MainActivity::class.java).apply {
            action = Intent.ACTION_MAIN
            addCategory(Intent.CATEGORY_LAUNCHER)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra(MainActivity.EXTRA_AUTO_CONNECT, true)
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val pi = PendingIntent.getActivity(
                    this,
                    0,
                    intent,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
                startActivityAndCollapse(pi)
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(intent)
            }
        }.onFailure { Log.w(TAG, "startActivityAndCollapse failed: ${it.message}") }
    }

    @SuppressLint("Deprecated")
    private fun render(s: VpnState) {
        val tile = qsTile ?: return
        val running = s.running || SiphonVpnService.running
        val pending = !running && (s.connecting || s.desiredRunning)
        val subtitle = when {
            running -> "已连接"
            pending -> "连接中…"
            s.lastError.isNotBlank() -> "未连接 · 上次失败"
            else -> "未连接"
        }
        tile.icon = Icon.createWithResource(this, R.drawable.ic_mascot_line)
        tile.label = "SiphonGe"
        tile.state = if (running || pending) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = subtitle
        }
        tile.contentDescription = "SiphonGe 代理：$subtitle"
        runCatching { tile.updateTile() }
    }
}