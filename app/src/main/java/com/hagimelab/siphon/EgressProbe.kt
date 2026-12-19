package com.hagimelab.siphon

import bridge.Bridge
import org.json.JSONObject
import java.util.Locale

/**
 * 出口 IP 画像。
 *
 * 纯净度不是官方指标，业界做法（IPOK / IPure / IPFLY 等）都是把「机房还是住宅、
 * 有没有被标成代理或 VPN、有没有被滥用举报」这类信号加权成一个 0–100 分：
 * 住宅 + 无反诈标记接近满分，机房或代理出口会被压到中低分。
 */
data class EgressInfo(
    val ip: String,
    val place: String,
    val isp: String,
    val hosting: Boolean,
    val proxy: Boolean,
    val purity: Int,
) {
    val kind: String
        get() = when {
            proxy && hosting -> "代理 · 机房"
            proxy -> "代理出口"
            hosting -> "机房 IP"
            else -> "住宅 IP"
        }
}

/**
 * 云厂商 / IDC 关键词。
 *
 * ip-api 自带的 hosting 字段偶有漏判（尤其是小型 IDC），拿 ASN 和 org 再补一刀。
 * 只放真正只做机房的机构，"中国移动""电信"这类运营商不能进这个表，
 * 否则家宽会被误判成机房。
 */
private val DC_KEYWORDS = listOf(
    "amazon", "aws", "google llc", "google cloud", "microsoft", "azure",
    "cloudflare", "digitalocean", "vultr", "linode", "akamai", "ovh",
    "hetzner", "oracle", "alibaba", "aliyun", "tencent", "ucloud",
    "contabo", "m247", "zenlayer", "leaseweb", "choopa", "cogent",
    "gcore", "scaleway", "upcloud", "kamatera", "hostinger", "psychz",
    "colocrossing", "quadranet", "bandwagon", "ionos",
)

/** 按词边界匹配，避免 "aws" 命中 "laws" 这类子串误判 */
private val DC_REGEX = Regex(
    "\\b(" + DC_KEYWORDS.joinToString("|") { Regex.escape(it) } + ")\\b",
    RegexOption.IGNORE_CASE,
)

/**
 * 查一次当前出口 IP。必须在 IO 线程调用；失败返回 null，UI 那边按「未知」处理。
 *
 * 关键：查询必须由内核发起。VpnService 用 addDisallowedApplication 把本 App
 * 排除在隧道之外（防环路），Kotlin 这边直接发请求永远走物理网卡，只会拿到
 * 本机公网 IP。真正的拨号在 Go 侧沿 [group] 的出口完成。
 */
fun probeEgress(group: String): EgressInfo? = runCatching {
    // 内核侧会分两轮：首轮六成预算快速试探，失败后立刻重试并给满。
    val raw = Bridge.egressJSON(group, 7000)
    // 出口 IP / 城市 / ISP 属于敏感网络指纹，仅 Debug 构建输出到 logcat
    if (BuildConfig.DEBUG) android.util.Log.i("SiphonEgress", "group=$group raw=$raw")
    val o = JSONObject(raw)
    if (o.has("error")) return@runCatching null

    val ip = o.optString("ip")
    if (ip.isBlank()) return@runCatching null

    val orgLine = listOf(
        o.optString("org"),
        o.optString("isp"),
        o.optString("as"),
    ).joinToString(" ").lowercase(Locale.US)

    val hosting = o.optBoolean("hosting", false) || DC_REGEX.containsMatchIn(orgLine)
    val proxy = o.optBoolean("proxy", false)

    var score = 100
    if (hosting) score -= 45
    if (proxy) score -= 30
    if (hosting && proxy) score -= 5

    EgressInfo(
        ip = ip,
        place = listOfNotNull(
            o.optString("country").takeIf { it.isNotBlank() },
            o.optString("city").takeIf { it.isNotBlank() },
        ).joinToString(" · "),
        isp = o.optString("isp").ifBlank { o.optString("org") },
        hosting = hosting,
        proxy = proxy,
        purity = score.coerceIn(5, 100),
    )
}.getOrNull()