package com.hagimelab.siphon

import java.util.Locale

/**
 * P1-2：把底层异常/英文报错统一映射成用户能看懂的中文语义提示。
 *
 * 原则：
 *   - 不给用户看 Java/Go 异常类名、内网 IP:端口、/data/... 路径；
 *   - 能按语义归类的（超时/证书/401/404/DNS/http 拒绝/https 降级）给出可行动的文案；
 *   - 业务侧本来就是中文的报错保留原意，但去掉尾部的路径/地址/耗时等内部细节。
 */
fun friendlyError(t: Throwable?): String {
    val raw = t?.message?.trim().orEmpty()
    if (raw.isEmpty()) return "操作失败，请稍后重试"
    return mapErrorText(raw)
}

fun mapErrorText(rawIn: String): String {
    val raw = rawIn.trim()
    if (raw.isEmpty()) return "操作失败，请稍后重试"
    val m = raw.lowercase(Locale.US)

    // HTTP 状态码：先看语义最明确的
    Regex("http\\s*(\\d{3})", RegexOption.IGNORE_CASE).find(raw)?.let { r ->
        when (val code = r.groupValues[1].toInt()) {
            400 -> return "订阅地址参数有误（400），请检查链接是否完整"
            401 -> return "订阅地址鉴权失败（401），请检查链接或 Token 是否正确"
            403 -> return "订阅服务器拒绝访问（403），请检查链接是否有效"
            404 -> return "订阅地址不存在（404），请检查链接是否失效"
            408 -> return "订阅服务器响应超时（408），请稍后再试"
            429 -> return "请求过于频繁（429），请稍后再试"
            in 500..599 -> return "订阅服务器暂时异常（$code），请稍后再试"
        }
    }

    // TLS / 证书
    if (m.contains("cleartext") || m.contains("not permitted by network security policy")) {
        return "这个地址使用 http 明文传输，系统只允许 https，请换成 https 链接"
    }
    if (m.contains("certpathvalidator") || m.contains("trust anchor") || m.contains("certificate") ||
        m.contains("sslhandshake") || m.contains("x509") || m.contains("cert_") || m.contains("hostname")
    ) {
        return "订阅服务器证书不受信任（自签名或已过期），请更换 https 地址"
    }

    // 网络层
    if (m.contains("timed out") || m.contains("timeout") || m.contains("time out") || m.contains("deadline exceeded")) {
        return "连接超时，请检查网络或订阅地址是否可达"
    }
    if (m.contains("unable to resolve host") || m.contains("unknownhost") || m.contains("no such host") ||
        m.contains("name or service not known") || m.contains("nxdomain")
    ) {
        return "无法解析订阅服务器地址，请检查链接或当前网络"
    }
    if (m.contains("failed to connect") || m.contains("connection refused") || m.contains("connectexception") ||
        m.contains("no route to host") || m.contains("network is unreachable") || m.contains("broken pipe") ||
        m.contains("connection reset")
    ) {
        return "无法连接到订阅服务器，请检查网络或订阅地址"
    }
    if (m.contains("unsupported scheme") || m.contains("malformedurl") || m.contains("no protocol")) {
        return "链接格式不正确，请填写以 http(s):// 开头的完整地址"
    }

    // 业务侧中文报错：保留语义，剥掉可能夹带的路径 / IP:端口 / 内部耗时
    if (raw.any { it.code in 0x4E00..0x9FFF }) {
        var s = raw
        val slash = s.indexOf("/data/")
        if (slash > 0) s = s.substring(0, slash).trimEnd(' ', ':', '：', ',', '，', ';', '；')
        s = s.replace(Regex("from\\s+/[^\\s]+"), "")
        s = s.replace(Regex("\\(port\\s*\\d+\\)", RegexOption.IGNORE_CASE), "")
        s = s.replace(Regex("\\b\\d{1,3}(?:\\.\\d{1,3}){3}(?::\\d+)?\\b"), "服务器")
        s = s.replace(Regex("after\\s+\\d+ms", RegexOption.IGNORE_CASE), "")
        s = s.trim().trimEnd(':', '：')
        if (s.length > 60) s = s.take(60) + "…"
        return s.ifBlank { "操作失败，请稍后重试" }
    }

    // 兜底：绝不把英文异常栈/地址透出给用户
    return "操作失败，请稍后重试"
}