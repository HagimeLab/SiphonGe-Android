package com.hagimelab.siphon

import android.content.Context
import android.util.Log
import bridge.Bridge
import java.io.File

/**
 * 内核运行时明文配置（files/config.yaml）的生命周期管理。
 *
 * 凭据以加密保险库（[Vault]）为准：只有隧道存活期间才把当前订阅解密成明文交给内核读取，
 * 断开/销毁时立即清理，并顺手清掉校验阶段残留的临时文件。
 */
object RuntimeConfig {
    private const val TAG = "SiphonRuntimeCfg"

    fun configFile(ctx: Context): File = SiphonVpnService.configFile(ctx.filesDir)

    /** 把当前激活订阅从保险库解密出来，原子写入内核读取路径。返回是否成功物化。 */
    fun materializeActive(ctx: Context, target: File): Boolean {
        val sub = SubscriptionStore.active(ctx) ?: return false
        val src = SubscriptionStore.fileOf(ctx, sub.id)
        if (!src.exists()) return false
        return runCatching {
            val plain = Vault.readDecrypted(src)
            if (plain.isEmpty()) return false
            // 临时文件用唯一名，避免并发物化/上一次残留互相覆盖
            val tmp = File.createTempFile(target.name + ".", ".tmp", target.parentFile)
            try {
                tmp.writeBytes(plain)
                if (!tmp.renameTo(target)) {
                    target.writeBytes(plain)
                    tmp.delete()
                }
            } finally {
                if (tmp.exists()) tmp.delete()
            }
            Log.i(TAG, "materialized active subscription ${sub.id} (${plain.size} bytes)")
            true
        }.getOrElse { e ->
            Log.e(TAG, "materialize active failed: ${e.javaClass.simpleName}")
            false
        }
    }

    /** 断开/销毁后清理运行时明文与探测残留。 */
    fun cleanup(ctx: Context, filesDir: File) {
        val cfg = SiphonVpnService.configFile(filesDir)
        runCatching {
            if (cfg.exists() && cfg.delete()) Log.i(TAG, "runtime config cleaned")
        }
        // 物化失败/中断可能留下 config.yaml.<随机>.tmp，一并清掉
        runCatching {
            filesDir.listFiles { file ->
                file.isFile && file.name.startsWith(cfg.name + ".") && file.name.endsWith(".tmp")
            }?.forEach { it.delete() }
        }
        runCatching {
            ctx.cacheDir.listFiles { file ->
                file.isFile && (file.name.startsWith("sub_probe_") ||
                    file.name.startsWith("mcp_inspect_") || file.name.endsWith(".tmp"))
            }?.forEach { it.delete() }
        }
        // MCP 离线检查订阅时在 filesDir 临时落盘的明文副本（sub_probe_mcp_*）与旧版本 mcp_inspect_* 残留
        runCatching {
            filesDir.listFiles { file ->
                file.isFile && (file.name.startsWith("sub_probe_mcp_") ||
                    file.name.startsWith("mcp_inspect_") || file.name.startsWith("selection.") && file.name.endsWith(".tmp"))
            }?.forEach { it.delete() }
        }
    }

    /** 配置摘要：有运行时明文直接读内核；已断开时回退到激活订阅的元数据（不解密整份配置）。 */
    fun summary(ctx: Context): String {
        val f = configFile(ctx)
        if (f.exists() && f.length() > 0L) {
            val raw = runCatching { Bridge.configSummary(f.absolutePath) }.getOrNull()
            val obj = raw?.let { runCatching { org.json.JSONObject(it) }.getOrNull() }
            if (raw != null && obj != null && !obj.has("error")) return raw
        }
        val active = SubscriptionStore.active(ctx) ?: return ""
        return org.json.JSONObject().apply {
            put("proxies", active.proxies)
            put("groups", active.groups)
            put("rules", active.rules)
            put("name", active.name)
            put("offline", true)
        }.toString()
    }
}