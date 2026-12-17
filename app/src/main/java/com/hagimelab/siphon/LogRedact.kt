package com.hagimelab.siphon

import java.net.URI
import java.util.Locale

/**
 * 诊断日志脱敏（TC-SEC-02）：订阅链接常内嵌 token / 鉴权参数，
 * 日志里只允许保留 scheme://host 与长度，禁止输出 userinfo、路径、查询串和 fragment。
 */
fun maskUrl(raw: String): String {
    val s = raw.trim()
    if (s.isEmpty()) return "(empty)"
    return runCatching {
        val uri = URI(s)
        val scheme = uri.scheme?.lowercase(Locale.US) ?: return@runCatching "(unparsed,len=${s.length})"
        val host = uri.host
        if (host.isNullOrBlank()) {
            "$scheme://*** (len=${s.length})"
        } else {
            "$scheme://$host (len=${s.length})"
        }
    }.getOrElse { "(unparsed,len=${s.length})" }
}