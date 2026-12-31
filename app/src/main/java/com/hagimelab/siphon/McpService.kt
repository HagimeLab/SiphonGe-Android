package com.hagimelab.siphon

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

/**
 * MCP 常驻服务（可选，默认关闭）：独立前台服务保证 VPN 关闭时外部 Agent 仍能连上 App 并打开代理。
 * 只负责生命周期与通知；HTTP 监听由 [McpServerManager] 在进程内托管。
 */
class McpService : Service() {

    companion object {
        private const val TAG = "SiphonMcpService"
        internal const val CHANNEL = "siphon_mcp"
        private const val NOTI_ID = 1002
        internal const val CONSENT_NOTI_ID = 1003
        const val ACTION_START = "com.hagimelab.siphon.MCP_START"
        const val ACTION_RESTART = "com.hagimelab.siphon.MCP_RESTART"
        const val ACTION_STOP = "com.hagimelab.siphon.MCP_STOP"

        fun start(ctx: Context) {
            runCatching {
                val i = Intent(ctx.applicationContext, McpService::class.java).setAction(ACTION_START)
                ContextCompat.startForegroundService(ctx.applicationContext, i)
            }.onFailure { Log.w(TAG, "start failed: ${it.message}") }
        }

        fun restart(ctx: Context) {
            runCatching {
                val i = Intent(ctx.applicationContext, McpService::class.java).setAction(ACTION_RESTART)
                ContextCompat.startForegroundService(ctx.applicationContext, i)
            }.onFailure { Log.w(TAG, "restart failed: ${it.message}") }
        }

        fun stop(ctx: Context) {
            runCatching {
                ctx.applicationContext.stopService(Intent(ctx.applicationContext, McpService::class.java))
            }.onFailure { Log.w(TAG, "stop failed: ${it.message}") }
            McpServerManager.stop()
        }

        fun ensureRunning(ctx: Context) {
            if (McpConfig.enabled(ctx)) start(ctx)
        }
    }

    override fun onCreate() {
        super.onCreate()
        createChannel()
        Log.i(TAG, "service onCreate")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        startForegroundCompat(notification("MCP 服务运行中"))

        if (action == ACTION_STOP || (!McpConfig.enabled(this) && action != ACTION_START && action != ACTION_RESTART)) {
            McpServerManager.stop()
            stopForegroundCompat()
            stopSelf()
            return START_NOT_STICKY
        }
        if (!McpConfig.enabled(this)) {
            // 服务被系统重启但用户已关闭 MCP：直接退出
            McpServerManager.stop()
            stopForegroundCompat()
            stopSelf()
            return START_NOT_STICKY
        }
        val ok = McpServerManager.start(applicationContext)
        if (!ok) {
            Log.e(TAG, "server start failed: ${McpServerManager.lastError}")
            McpConfig.setEnabled(this, false)
            McpServerManager.stop()
            runCatching {
                android.widget.Toast.makeText(
                    applicationContext,
                    "MCP 服务启动失败：${McpServerManager.lastError}",
                    android.widget.Toast.LENGTH_LONG,
                ).show()
            }
            stopForegroundCompat()
            stopSelf()
            return START_NOT_STICKY
        }
        val text = buildString {
            append("MCP 服务运行中 · 端口 ").append(McpConfig.port(this@McpService))
            append(if (McpConfig.allowLan(this@McpService)) " · 局域网 HTTPS" else " · 仅本机")
        }
        val nm = getSystemService(NotificationManager::class.java)
        runCatching { nm.notify(NOTI_ID, notification(text)) }
        return START_STICKY
    }

    override fun onDestroy() {
        McpServerManager.stop()
        stopForegroundCompat()
        Log.i(TAG, "service onDestroy")
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "SiphonGe MCP", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    private fun notification(text: String): Notification {
        val pi = PendingIntent.getActivity(
            this,
            1,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setContentTitle("SiphonGe · MCP")
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_mascot_line)
            .setContentIntent(pi)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    private fun startForegroundCompat(noti: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            runCatching {
                startForeground(NOTI_ID, noti, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            }.onFailure {
                Log.w(TAG, "startForeground typed failed: ${it.message}")
                runCatching { startForeground(NOTI_ID, noti) }
            }
        } else {
            runCatching { startForeground(NOTI_ID, noti) }
        }
    }

    private fun stopForegroundCompat() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
    }
}