package com.hagimelab.siphon

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONObject
import java.net.Inet4Address
import java.net.NetworkInterface
import java.security.SecureRandom

/**
 * MCP 服务端配置（可选功能，默认关闭）。
 *  - 仅本机模式：监听 127.0.0.1（明文 HTTP，供 adb forward / 本机 Agent 使用）
 *  - 局域网模式：监听 0.0.0.0 并强制启用 TLS（HTTPS，自签证书），仍必须携带 Bearer 令牌
 *  - 令牌保存在应用私有 SharedPreferences，可在设置页查看副本与重置
 */
object McpConfig {
    private const val PREFS = "siphon_mcp_prefs"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_PORT = "port"
    private const val KEY_ALLOW_LAN = "allow_lan"
    private const val KEY_TOKEN = "token"

    const val DEFAULT_PORT = 18765

    private fun prefs(ctx: Context): SharedPreferences =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun enabled(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_ENABLED, false)

    fun setEnabled(ctx: Context, enabled: Boolean) {
        prefs(ctx).edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    fun port(ctx: Context): Int {
        val p = prefs(ctx).getInt(KEY_PORT, DEFAULT_PORT)
        return if (p in 1024..65535) p else DEFAULT_PORT
    }

    fun allowLan(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_ALLOW_LAN, false)

    fun setAllowLan(ctx: Context, allow: Boolean) {
        prefs(ctx).edit().putBoolean(KEY_ALLOW_LAN, allow).apply()
    }

    private fun validToken(value: String): Boolean =
        value.length >= 32 && value.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }

    /** 读取访问令牌；首次调用或值损坏时自动生成 24 字节随机十六进制串。 */
    @Synchronized
    fun token(ctx: Context): String {
        val p = prefs(ctx)
        val cur = p.getString(KEY_TOKEN, "").orEmpty()
        if (validToken(cur)) return cur
        val fresh = newToken()
        p.edit().putString(KEY_TOKEN, fresh).apply()
        return fresh
    }

    @Synchronized
    fun regenerateToken(ctx: Context): String {
        val fresh = newToken()
        prefs(ctx).edit().putString(KEY_TOKEN, fresh).apply()
        return fresh
    }

    private fun newToken(): String {
        val bytes = ByteArray(24)
        SecureRandom().nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    fun localUrl(ctx: Context): String = "http://127.0.0.1:${port(ctx)}/mcp"

    /** 局域网模式统一走 TLS；本机没有可用局域网 IP 时仍给出回环 HTTPS 地址，避免误用明文。 */
    fun localHttpsUrl(ctx: Context): String = "https://127.0.0.1:${port(ctx)}/mcp"

    fun lanAddresses(): List<String> = runCatching {
        NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            .asSequence()
            // 排除 VPN/TUN 网卡（libcore tun0、Android tun0 及测试用 dummy 接口），
            // 否则开着代理时会把本机 VPN 地址当成局域网地址展示。
            .filter { it.isUp && !it.isLoopback && !it.name.startsWith("tun", ignoreCase = true) && !it.name.equals("dummy0", ignoreCase = true) }
            .flatMap { it.inetAddresses.toList().asSequence() }
            .filterIsInstance<Inet4Address>()
            .filter { it.isSiteLocalAddress }
            .map { it.hostAddress.orEmpty() }
            .filter { it.isNotBlank() }
            .distinct()
            .toList()
    }.getOrDefault(emptyList())

    fun lanUrl(ctx: Context): String? =
        lanAddresses().firstOrNull()?.let { "https://$it:${port(ctx)}/mcp" }

    /** 设置页展示用：开放局域网且有局域网 IP 时优先展示局域网 HTTPS 地址。 */
    fun displayUrl(ctx: Context): String =
        if (allowLan(ctx)) lanUrl(ctx) ?: localHttpsUrl(ctx) else localUrl(ctx)

    /** 局域网模式自签证书的 SHA-256 指纹（AA:BB:… 格式），供客户端固定校验。 */
    fun tlsFingerprint(ctx: Context): String =
        runCatching { McpTls.loadOrCreate(ctx.filesDir).fingerprintSha256 }.getOrDefault("")

    /** 局域网模式自签证书 PEM，可导入客户端信任库。 */
    fun tlsCertificatePem(ctx: Context): String =
        runCatching { McpTls.loadOrCreate(ctx.filesDir).certificatePem }.getOrDefault("")

    /** 可直接粘贴到支持 Streamable HTTP 的 MCP 客户端配置里的片段。 */
    fun agentConfigJson(ctx: Context): String {
        val url = displayUrl(ctx)
        return JSONObject().apply {
            put("mcpServers", JSONObject().apply {
                put("siphonge", JSONObject().apply {
                    put("type", "http")
                    put("url", url)
                    put("headers", JSONObject().apply {
                        put("Authorization", "Bearer ${token(ctx)}")
                    })
                })
            })
        }.toString(2)
    }
}