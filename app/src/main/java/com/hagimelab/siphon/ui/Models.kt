package com.hagimelab.siphon

import android.Manifest
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.util.Log
import android.view.Surface
import android.view.TextureView
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import bridge.Bridge
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

data class ProxyMemberUi(
    val name: String,
    val type: String,
    val delayMs: Long,
    val ok: Boolean,
)

data class ProxyGroupUi(
    val name: String,
    val type: String,
    val now: String,
    val members: List<ProxyMemberUi>,
)

/** 一轮逐节点测速的收尾统计。 */

internal data class SpeedReport(val total: Int, val ok: Int, val best: Long)

/**
 * 节点测速的探测目标（按顺序回退）：URL 与超时，与 v2rayNG 的 DELAY_TEST_URL 对齐。
 *
 * 统一用 HTTPS 443：此前用明文 80 端口，校园网/部分节点会劫持、RST 或丢弃 80，
 * 正常节点也会被误判超时；TLS 443 与 v2rayNG 一致，可用性和数值都更可信。
 * 首选 gstatic 204（v2rayNG 默认），失败再回退 Google 204。
 */

internal val SPEED_TARGET_URLS = listOf(
    "https://www.gstatic.com/generate_204" to 5000,
    "https://www.google.com/generate_204" to 3500,
)

/** 直连/拒绝这类成员不参与测速，不能被算进「待测」，否则会一直停在「测速中」。 */

internal fun isBypassType(type: String): Boolean {
    val k = type.lowercase(Locale.US)
    return k == "direct" || k == "reject"
}

data class ConfigCounts(
    val proxies: Int,
    val groups: Int,
    val rules: Int,
    val fakeIp: String = "198.19.0.0/16",
)

internal data class LogLine(val level: String, val text: String, val time: String, val key: String = "")

internal const val TAB_OVERVIEW = 0

internal const val TAB_LOGS = 1

internal const val TAB_SETTINGS = 2

internal fun resolveName(start: String, nowMap: Map<String, String>): String {
    var name = start
    repeat(4) {
        val next = nowMap[name]
        if (next.isNullOrEmpty() || next == name) return name
        name = next
    }
    return name
}

internal fun stripEmoji(raw: String): String {
    val out = StringBuilder(raw.length)
    var i = 0
    while (i < raw.length) {
        val cp = raw.codePointAt(i)
        val n = Character.charCount(cp)
        val drop = cp in 0x1F000..0x1FAFF || cp in 0x2600..0x27BF || cp in 0x2B00..0x2BFF ||
            cp in 0xFE00..0xFE0F || cp == 0x200D || cp == 0x20E3 || cp == 0xFEFF
        if (!drop) out.appendCodePoint(cp)
        i += n
    }
    return out.toString().replace(Regex("\\s+"), " ").trim()
}

internal fun shortNodeName(raw: String): String {
    val clean = stripEmoji(raw)
    return clean.substringBefore(" | ").trim().ifEmpty { clean }
}

internal fun typeLabel(raw: String): String = when (raw.lowercase(Locale.US)) {
    "select" -> "手动选择"
    "url-test" -> "自动测速"
    "fallback" -> "故障转移"
    "load-balance" -> "负载均衡"
    "relay" -> "链式转发"
    "direct" -> "直连"
    "reject" -> "拒绝"
    "vless" -> "VLESS"
    "vmess" -> "VMess"
    "trojan" -> "Trojan"
    "ss" -> "Shadowsocks"
    "ss2022" -> "Shadowsocks 2022"
    "hysteria2", "hy2" -> "Hysteria2"
    "tuic" -> "TUIC"
    "wireguard" -> "WireGuard"
    "anytls" -> "AnyTLS"
    else -> raw.replaceFirstChar { if (it.isLowerCase()) it.uppercaseChar().toString() else it.toString() }
}

internal fun delayColor(delayMs: Long, onInk: Boolean = false): Color = when {
    delayMs <= 0 -> if (onInk) OnInkMuted else Text3
    delayMs < 200 -> if (onInk) GreenInk else Green
    delayMs < 500 -> if (onInk) AmberInk else Amber
    else -> if (onInk) RedInk else Red
}

internal fun compactCidr(cidr: String): String {
    val parts = cidr.trim().split("/", limit = 2)
    val octets = parts[0].split(".")
    if (octets.size == 4 && parts.size == 2) {
        return if (octets[2] == "0" && octets[3] == "0") {
            "${octets[0]}.${octets[1]}/${parts[1]}"
        } else {
            "${octets[0]}.${octets[1]}.${octets[2]}/${parts[1]}"
        }
    }
    return cidr
}

internal fun byteText(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024) return String.format(Locale.US, "%.1f KB", kb)
    val mb = kb / 1024.0
    if (mb < 1024) return String.format(Locale.US, "%.1f MB", mb)
    return String.format(Locale.US, "%.2f GB", mb / 1024.0)
}

/**
 * 机场常在 proxies / 策略组里塞「账单类」伪节点：
 * 「剩余流量：50 GB」「套餐到期：2027-05-05」「距离下次重置剩余：21 天」…
 * 它们没有真实出口，既不能当节点展示，也不能被选中。
 */

internal fun isInfoNode(name: String, type: String = ""): Boolean {
    val t = type.lowercase(Locale.US)
    if (t == "info" || t == "announce" || t == "billing") return true
    val n = stripEmoji(name)
    if (n.isEmpty()) return false
    val keys = listOf(
        "剩余流量", "剩余额度", "流量重置", "重置剩余", "下次重置", "距离下次重置",
        "套餐到期", "到期时间", "过期时间", "订阅到期", "官网", "客服",
        "expire", "remaining", "traffic reset",
    )
    return keys.any { n.contains(it, ignoreCase = true) }
}

internal fun parseGroups(raw: String): List<ProxyGroupUi> = runCatching {
    val arr = JSONArray(raw)
    buildList {
        for (i in 0 until arr.length()) {
            val g = arr.getJSONObject(i)
            val memArr = g.optJSONArray("members") ?: JSONArray()
            val members = buildList {
                for (j in 0 until memArr.length()) {
                    val m = memArr.getJSONObject(j)
                    val name = m.optString("name")
                    val type = m.optString("type")
                    if (!isInfoNode(name, type)) {
                        add(ProxyMemberUi(name, type, m.optLong("delay", 0L), m.optBoolean("ok", false)))
                    }
                }
            }
            add(ProxyGroupUi(g.optString("name"), g.optString("type"), g.optString("now"), members))
        }
    }
}.getOrDefault(emptyList())

internal fun parseDelays(raw: String): Map<String, Long> = runCatching {
    val obj = JSONObject(raw)
    buildMap {
        val keys = obj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            put(k, obj.optLong(k))
        }
    }
}.getOrDefault(emptyMap())

internal fun parseLogs(raw: String): List<LogLine> = runCatching {
    val arr = JSONArray(raw)
    val base = ArrayList<LogLine>(arr.length())
    val formatter = java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss")
    val zone = java.time.ZoneId.systemDefault()
    for (i in 0 until arr.length()) {
        val o = arr.getJSONObject(i)
        val rawTime = o.optString("time")
        val time = runCatching {
            java.time.OffsetDateTime.parse(rawTime).atZoneSameInstant(zone).format(formatter)
        }.getOrElse {
            if (rawTime.length >= 19) rawTime.substring(11, 19) else rawTime
        }
        base.add(
            LogLine(
                level = o.optString("type", "info"),
                text = o.optString("payload"),
                time = time,
            )
        )
    }
    val seen = HashMap<String, Int>()
    val out = ArrayList<LogLine>(base.size)
    for (i in base.indices.reversed()) {
        val l = base[i]
        val baseKey = "${l.time}|${l.level}|${l.text}"
        val n = seen.getOrDefault(baseKey, 0)
        seen[baseKey] = n + 1
        out.add(l.copy(key = "$baseKey#$n"))
    }
    out
}.getOrDefault(emptyList())
