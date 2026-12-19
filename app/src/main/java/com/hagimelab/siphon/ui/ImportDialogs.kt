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

@Composable
internal fun ImportMenuItem(
    icon: IconKind,
    title: String,
    sub: String,
    onClick: () -> Unit,
) {
    val src = remember { MutableInteractionSource() }
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(interactionSource = src, indication = null, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(Surface2),
            contentAlignment = Alignment.Center,
        ) { AppIcon(icon, TextMain, 17.dp) }
        Spacer(Modifier.width(11.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = TextMain, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(1.dp))
            Text(sub, style = metaStyle(Text3), maxLines = 1)
        }
    }
}

internal const val IMPORT_KIND_TEXT = "text"

/** 选择器放宽到 * / *：部分 Android 11 设备上 .yaml 没有映射到已知 MIME，按 yaml 列表过滤会导致
 *  Downloads 里的 local_sample.yaml 显示「无任何文件」；内容仍由 probeText 校验。 */

internal val YAML_MIMES = arrayOf("*/*")

internal fun isHttpUrl(raw: String): Boolean {
    val t = raw.trim()
    return t.startsWith("http://", ignoreCase = true) || t.startsWith("https://", ignoreCase = true)
}

/** 判断一段文本是不是 Clash YAML / 分享链接 / Base64 订阅文本（用于导入入口与剪贴板识别）。 */

internal fun looksLikeSubText(raw: String): Boolean {
    val t = raw.trim()
    if (t.isEmpty()) return false
    if (t.contains("proxies:") || t.contains("proxy-groups:")) return true
    val lower = t.lowercase(Locale.US)
    if (listOf("vless://", "vmess://", "trojan://", "ss://", "hysteria2://", "hy2://").any { lower.startsWith(it) }) return true
    // Base64 订阅文本：允许换行/空白，解码后应能看出分享链接或 Clash 关键字
    val compact = t.filter { it.isLetterOrDigit() || it == '+' || it == '/' || it == '=' || it == '-' || it == '_' }
    if (compact.length >= 16 && compact.length * 10 >= t.length * 8) {
        val decoded = runCatching {
            val norm = compact.replace('-', '+').replace('_', '/')
            val pad = (4 - norm.length % 4) % 4
            String(android.util.Base64.decode(norm + "=".repeat(pad), 0), Charsets.UTF_8)
        }.getOrNull()
        if (decoded != null) {
            val d = decoded.lowercase(Locale.US)
            if (d.contains("://") || d.contains("proxies:") || d.contains("proxy-groups:")) return true
        }
    }
    return false
}

/** 配置热重载后通知 VpnService：核对分应用代理是否变化（变化则重建 TUN）、重置健康探活。 */

internal fun notifyServiceReload(context: Context) {
    runCatching {
        context.startService(
            Intent(context, SiphonVpnService::class.java).setAction(SiphonVpnService.ACTION_RELOAD)
        )
    }.onFailure { Log.w("SiphonReload", "notify service reload failed: ${it.message}") }
}

@Composable
internal fun ImportSheet(
    configFile: File,
    running: Boolean,
    initialKind: String,
    seedUrl: String,
    onDismiss: () -> Unit,
    onDone: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    var kind by remember {
        mutableStateOf(
            when (initialKind) {
                SubscriptionStore.KIND_LOCAL -> SubscriptionStore.KIND_LOCAL
                IMPORT_KIND_TEXT -> IMPORT_KIND_TEXT
                else -> SubscriptionStore.KIND_REMOTE
            }
        )
    }
    var textImport by remember { mutableStateOf(if (initialKind == IMPORT_KIND_TEXT) seedUrl else "") }
    var pendingSwitch by remember { mutableStateOf<Subscription?>(null) }
    var name by remember { mutableStateOf(if (seedUrl.isNotBlank()) SubscriptionStore.nameOfUrl(seedUrl, 1) else "") }
    var desc by remember { mutableStateOf("") }
    var url by remember { mutableStateOf(seedUrl) }
    var ua by remember { mutableStateOf("") }
    var interval by remember { mutableStateOf("720") }

    var pickedUri by remember { mutableStateOf<Uri?>(null) }
    var pickedName by remember { mutableStateOf("") }

    var status by remember { mutableStateOf("") }
    var statusError by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var done by remember { mutableStateOf(false) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val display = runCatching {
            context.contentResolver.query(uri, null, null, null, null)?.use { c ->
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && c.moveToFirst()) c.getString(idx) else null
            }
        }.getOrNull() ?: uri.lastPathSegment.orEmpty()
        val lower = display.lowercase(Locale.US)
        // 只认 .yaml / .yml：文件管理器给的名字不一定带后缀，带了就必须对
        if (lower.contains('.') && !lower.endsWith(".yaml") && !lower.endsWith(".yml")) {
            pickedUri = null
            pickedName = ""
            status = "只支持 .yaml / .yml 订阅文件"
            statusError = true
            return@rememberLauncherForActivityResult
        }
        pickedUri = uri
        pickedName = display
        // 本地文件自动用文件名当名称（P2-3：不再强制用户手填名称/描述）
        if (name.isBlank()) {
            name = display.substringBeforeLast('.').ifBlank { "本地配置" }
        }
        status = ""
        statusError = false
    }

    fun validate(): Boolean {
        fun fail(msg: String): Boolean {
            Log.i("SiphonQr", "validate fail: $msg")
            status = msg
            statusError = true
            return false
        }
        val mins = interval.trim().toIntOrNull()
        if (mins == null) return fail("更新间隔要填数字（分钟）")
        when (kind) {
            SubscriptionStore.KIND_REMOTE -> {
                val raw = url.trim()
                if (raw.isBlank()) return fail("请填写订阅链接，或切到「粘贴文本」粘贴 YAML / 分享链接 / Base64")
                if (!isHttpUrl(raw) && !looksLikeSubText(raw)) {
                    return fail("链接需要以 http:// 或 https:// 开头；分享链接 / Base64 请用「粘贴文本」导入")
                }
            }
            IMPORT_KIND_TEXT -> {
                if (textImport.isBlank()) return fail("请粘贴 Clash YAML、分享链接（vless:// 等）或 Base64 订阅文本")
            }
            else -> if (pickedUri == null) return fail("请选择 .yaml 文件")
        }
        return true
    }

    fun finish(message: String? = null) {
        scope.launch {
            status = ""
            statusError = false
            done = true
            pendingSwitch = null
            delay(780)
            onDone(message ?: if (running) "已导入并切换生效" else "已导入到订阅库，连接后生效")
        }
    }

    fun switchPending(sub: Subscription) {
        busy = true
        status = "正在切换订阅并热重载…"
        statusError = false
        scope.launch {
            val err = withContext(Dispatchers.IO) {
                runCatching {
                    if (!SubscriptionStore.activate(context, sub, configFile, materialize = true)) {
                        throw IllegalStateException("订阅文件缺失或无法解密")
                    }
                    if (running) {
                        Bridge.reloadConfig()
                        notifyServiceReload(context)
                    }
                }.exceptionOrNull()
            }
            busy = false
            if (err != null) {
                Log.w("SiphonImport", "switch pending failed: ${err.javaClass.simpleName}")
                status = friendlyError(err)
                statusError = true
            } else {
                finish("已切换到「${sub.name}」并热重载")
            }
        }
    }

    fun doImport() {
        // TC-SEC-02：订阅 URL 可能内嵌 token，日志只记录脱敏后的 scheme://host 与长度
        Log.i(
            "SiphonQr",
            "doImport kind=$kind hasName=${name.isNotBlank()} hasDesc=${desc.isNotBlank()} " +
                "url=${maskUrl(url)} hasUa=${ua.isNotBlank()} interval=$interval",
        )
        if (!validate()) return
        busy = true
        statusError = false
        status = when (kind) {
            SubscriptionStore.KIND_REMOTE -> if (isHttpUrl(url)) "正在拉取订阅…" else "正在解析粘贴内容…"
            IMPORT_KIND_TEXT -> "正在解析粘贴内容…"
            else -> "正在解析文件…"
        }
        scope.launch {
            var imported: Subscription? = null
            var needsConfirm = false
            var activatedNow = false
            val err = withContext(Dispatchers.IO) {
                runCatching {
                    val hadActive = SubscriptionStore.activeId(context).isNotBlank()
                    val rawUrl = url.trim()
                    val remoteHttp = kind == SubscriptionStore.KIND_REMOTE && isHttpUrl(rawUrl)
                    val pastedText = when {
                        kind == IMPORT_KIND_TEXT -> textImport.trim()
                        kind == SubscriptionStore.KIND_REMOTE && !remoteHttp -> rawUrl
                        else -> ""
                    }
                    val sourceKind = if (remoteHttp) SubscriptionStore.KIND_REMOTE else SubscriptionStore.KIND_LOCAL
                    // 名称/描述留空时给出合理默认值（P2-3）
                    val finalName = name.trim().ifBlank {
                        when {
                            remoteHttp -> SubscriptionStore.nameOfUrl(rawUrl, 1)
                            kind == SubscriptionStore.KIND_REMOTE || kind == IMPORT_KIND_TEXT -> "粘贴订阅"
                            else -> pickedName.substringBeforeLast('.').ifBlank { "本地配置" }
                        }
                    }
                    val finalDesc = desc.trim().ifBlank {
                        if (remoteHttp) "订阅配置" else "本地/粘贴配置"
                    }
                    val probe = if (remoteHttp) {
                        SubscriptionStore.probeRemote(context, rawUrl, ua.trim())
                    } else {
                        val text = if (pastedText.isNotEmpty()) {
                            pastedText
                        } else {
                            context.contentResolver.openInputStream(pickedUri!!)
                                ?.bufferedReader()?.use { it.readText() }
                                ?: throw IllegalStateException("读不到这个文件")
                        }
                        SubscriptionStore.probeText(context, text)
                    }
                    val sub = SubscriptionStore.commit(
                        context,
                        probe,
                        SubMeta(
                            name = finalName,
                            desc = finalDesc,
                            kind = sourceKind,
                            url = if (remoteHttp) rawUrl else "",
                            ua = if (remoteHttp) ua.trim() else "",
                            intervalMin = interval.trim().toIntOrNull() ?: 0,
                        ),
                    )
                    imported = sub
                    // BUG-01：已有激活订阅且隧道运行中时，新导入只写保险库并询问是否切换，
                    // 绝不自动 activate / 热重载，避免打断当前代理流量。
                    if (running && hadActive) {
                        needsConfirm = true
                    } else {
                        if (!SubscriptionStore.activate(context, sub, configFile, materialize = running)) {
                            throw IllegalStateException("订阅文件缺失或无法解密")
                        }
                        if (running) {
                            Bridge.reloadConfig()
                            notifyServiceReload(context)
                            activatedNow = true
                        }
                    }
                    sub
                }.exceptionOrNull()
            }
            busy = false
            if (err != null) {
                Log.w("SiphonImport", "import failed: ${err.javaClass.simpleName}")
                status = friendlyError(err)
                statusError = true
            } else if (needsConfirm) {
                val sub = imported
                pendingSwitch = sub
                status = "已导入到订阅库，是否切换到这份订阅？"
                statusError = false
                Log.i("SiphonImport", "import while running: saved only, waiting for switch confirmation")
            } else {
                val nm = imported?.name ?: ""
                finish(
                    when {
                        activatedNow -> "已导入并切换到「$nm」"
                        else -> "已导入到订阅库，连接后生效"
                    }
                )
            }
        }
    }

    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    // BUG-07：粘贴文本入口自动识别剪贴板里的订阅链接 / YAML / 分享链接 / Base64
    LaunchedEffect(Unit) {
        if (initialKind == IMPORT_KIND_TEXT && textImport.isBlank()) {
            val clip = runCatching {
                val cm = context.getSystemService(ClipboardManager::class.java)
                if (cm != null && cm.hasPrimaryClip()) {
                    val c = cm.primaryClip
                    if (c != null && c.itemCount > 0) c.getItemAt(0).coerceToText(context).toString() else ""
                } else ""
            }.getOrDefault("").trim()
            if (clip.isNotEmpty()) {
                when {
                    isHttpUrl(clip) -> {
                        url = clip
                        kind = SubscriptionStore.KIND_REMOTE
                        if (name.isBlank()) name = SubscriptionStore.nameOfUrl(clip, 1)
                        status = "已从剪贴板识别到订阅链接"
                        statusError = false
                    }
                    looksLikeSubText(clip) -> {
                        textImport = clip
                        status = "已从剪贴板识别到订阅内容（YAML / 分享链接 / Base64）"
                        statusError = false
                    }
                    else -> {
                        status = "剪贴板没有可识别的订阅内容，可手动粘贴"
                        statusError = false
                    }
                }
            }
        }
    }
    val close = {
        if (!busy && !done && pendingSwitch == null) {
            scope.launch {
                shown = false
                delay(180)
                onDismiss()
            }
        }
        Unit
    }
    BackHandler(enabled = shown && !busy && !done && pendingSwitch == null) { close() }
    val scroll = rememberScrollState()
    // BUG-09：导入浮层支持下拉关闭（拖拽手柄 + 整块下拉；以前三次下拉都没反应）
    val dragY = remember { mutableFloatStateOf(0f) }
    var sheetH by remember { mutableFloatStateOf(1f) }

    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = if (done) 0.10f else 0.5f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    enabled = !busy && !done,
                ) { close() },
        )
        AnimatedVisibility(
            visible = shown,
            enter = scaleIn(
                animationSpec = tween(250, easing = PopIn),
                initialScale = 0.88f,
            ) + fadeIn(tween(200, easing = PopIn)),
            exit = scaleOut(animationSpec = tween(200, easing = EaseOut), targetScale = 0.95f) + fadeOut(tween(160)),
            modifier = Modifier.align(Alignment.Center),
        ) {
            Column(
                Modifier
                    .widthIn(max = 440.dp)
                    .fillMaxWidth(0.94f)
                    .heightIn(max = 660.dp)
                    .graphicsLayer { translationY = dragY.floatValue }
                    .onSizeChanged { sheetH = it.height.toFloat().coerceAtLeast(1f) }
                    .stickerPopup(28.dp)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { /* 吞掉空白区点击，别穿透到遮罩把弹窗关掉 */ }
                    .imePadding(),
            ) {
                // 拖拽手柄：按住往下拉超过 18% 高度即关闭（导入浮层 BUG-09）
                Column(
                    Modifier
                        .fillMaxWidth()
                        .sheetDrag(dragY, { sheetH }, scope) {
                            if (!busy && !done && pendingSwitch == null) {
                                shown = false
                                onDismiss()
                            }
                        },
                ) {
                    Box(
                        Modifier
                            .padding(top = 8.dp)
                            .width(38.dp)
                            .height(4.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(Text3.copy(alpha = 0.35f))
                            .align(Alignment.CenterHorizontally),
                    )
                Row(
                    Modifier.fillMaxWidth().padding(start = 18.dp, end = 12.dp, top = 6.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("导入订阅", style = dialogStyle())
                        Spacer(Modifier.height(3.dp))
                        Text("订阅链接 / 粘贴文本 / 本地文件 / 扫码", style = metaStyle(Text3))
                    }
                    val xSrc = remember { MutableInteractionSource() }
                    Box(
                        Modifier
                            .size(34.dp)
                            .pressScale(xSrc, 0.92f)
                            .clip(CircleShape)
                            .background(Surface2)
                            .clickable(
                                interactionSource = xSrc,
                                indication = null,
                                enabled = !busy && !done,
                            ) { close() },
                        contentAlignment = Alignment.Center,
                    ) { AppIcon(IconKind.Close, Text2, 14.dp) }
                }
                }

                Column(
                    Modifier
                        .weight(1f, fill = false)
                        .fillMaxWidth()
                        .verticalScroll(scroll)
                        .padding(horizontal = 18.dp),
                ) {
                    KindTabs(
                        kind = kind,
                        enabled = !busy && !done,
                    ) {
                        kind = it
                        status = ""
                        statusError = false
                    }

                    Spacer(Modifier.height(10.dp))
                    FormField(
                        label = "名称",
                        value = name,
                        placeholder = "选填，留空自动命名",
                        required = false,
                        enabled = !busy && !done,
                        onValueChange = { name = it; if (statusError) { status = ""; statusError = false } },
                    )

                    Spacer(Modifier.height(12.dp))
                    FormField(
                        label = "描述",
                        value = desc,
                        placeholder = "选填，比如：机场 A · 备用",
                        required = false,
                        enabled = !busy && !done,
                        onValueChange = { desc = it; if (statusError) { status = ""; statusError = false } },
                    )

                    Spacer(Modifier.height(12.dp))
                    if (kind == SubscriptionStore.KIND_REMOTE) {
                        FormField(
                            label = "订阅链接 / 分享链接",
                            value = url,
                            placeholder = "https://… 或直接粘贴 vless://、Base64 文本",
                            required = true,
                            enabled = !busy && !done,
                            keyboardType = KeyboardType.Uri,
                            onValueChange = { url = it; if (statusError) { status = ""; statusError = false } },
                        )
                        Spacer(Modifier.height(12.dp))
                        FormField(
                            label = "User Agent",
                            value = ua,
                            placeholder = "选填，默认 SiphonGe/${BuildConfig.VERSION_NAME} (Android)",
                            required = false,
                            enabled = !busy && !done,
                            onValueChange = { ua = it },
                        )
                    } else if (kind == IMPORT_KIND_TEXT) {
                        FormField(
                            label = "订阅内容",
                            value = textImport,
                            placeholder = "粘贴 Clash YAML、分享链接（vless:// 等）或 Base64 订阅文本",
                            required = true,
                            enabled = !busy && !done,
                            multiline = true,
                            minHeight = 132,
                            onValueChange = { textImport = it; if (statusError) { status = ""; statusError = false } },
                        )
                    } else {
                        Column(Modifier.fillMaxWidth()) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("配置文件", style = metaStyle(Text3))
                                Spacer(Modifier.width(3.dp))
                                Text("*", color = Red, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                            }
                            Spacer(Modifier.height(6.dp))
                            val pickSrc = remember { MutableInteractionSource() }
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .height(52.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(Surface2)
                                    .border(1.dp, if (pickedUri != null) AccentLine else Hairline, RoundedCornerShape(14.dp))
                                    .pressScale(pickSrc, 0.99f)
                                    .clickable(
                                        interactionSource = pickSrc,
                                        indication = null,
                                        enabled = !busy && !done,
                                    ) { picker.launch(YAML_MIMES) }
                                    .padding(horizontal = 13.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                AppIcon(IconKind.FileDoc, Text2, 17.dp)
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    pickedName.ifBlank { "选择 .yaml 文件" },
                                    style = dataStyle(12, if (pickedName.isBlank()) Text3 else TextMain),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    if (pickedUri == null) "选择" else "换一个",
                                    style = metaMedium(Text2),
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(12.dp))
                    FormField(
                        label = "更新间隔",
                        value = interval,
                        placeholder = "分钟，0 表示不自动刷新",
                        required = true,
                        enabled = !busy && !done,
                        keyboardType = KeyboardType.Number,
                        suffix = "分钟",
                        onValueChange = { v -> interval = v.filter { it.isDigit() }.take(6) },
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("60" to "1 小时", "720" to "12 小时", "1440" to "1 天", "0" to "关闭").forEach { (v, label) ->
                            IntervalChip(
                                text = label,
                                active = interval == v,
                                enabled = !busy && !done,
                            ) { interval = v }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Spacer(Modifier.height(10.dp))
                }

                // 状态行贴在 CTA 上方，不跟着表单滚，免得提示被裁掉看不见
                AnimatedVisibility(
                    visible = status.isNotEmpty(),
                    enter = fadeIn(tween(160, easing = EaseOut)),
                    exit = fadeOut(tween(120)),
                ) {
                    Text(
                        status,
                        style = metaStyle(if (statusError) Red else Text2),
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = 18.dp, end = 18.dp, bottom = 6.dp),
                    )
                }
                // BUG-01：运行中导入新订阅只入库，不打断当前连接；由用户决定是否立即切换
                if (pendingSwitch != null) {
                    Column(
                        Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, top = 4.dp, bottom = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            val keepSrc = remember { MutableInteractionSource() }
                            Box(
                                Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .pressScale(keepSrc, if (!busy) 0.98f else 1f)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(Surface2)
                                    .border(1.dp, Hairline, RoundedCornerShape(14.dp))
                                    .clickable(interactionSource = keepSrc, indication = null, enabled = !busy) {
                                        finish("已导入到订阅库，当前连接未受影响")
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text("保持当前", color = TextMain, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            }
                            val swSrc = remember { MutableInteractionSource() }
                            Box(
                                Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .pressScale(swSrc, if (!busy) 0.98f else 1f)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(if (busy) Surface3 else Accent)
                                    .clickable(interactionSource = swSrc, indication = null, enabled = !busy) {
                                        pendingSwitch?.let { switchPending(it) }
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                if (busy) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Spinner(15.dp, Text2)
                                        Spacer(Modifier.width(8.dp))
                                        Text("切换中", color = Text2, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                    }
                                } else {
                                    Text("立即切换", color = OnInk, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                } else Box(Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, top = 4.dp, bottom = 16.dp)) {
                    val ctaEnabled = !busy && !done
                    val ctaSrc = remember { MutableInteractionSource() }
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .pressScale(ctaSrc, if (ctaEnabled) 0.98f else 1f)
                            .clip(RoundedCornerShape(16.dp))
                            .background(if (done) Color.Transparent else if (busy) Surface3 else Ink)
                            .clickable(interactionSource = ctaSrc, indication = null, enabled = ctaEnabled) {
                                Log.i("SiphonQr", "cta clicked busy=$busy done=$done")
                                doImport()
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (done) {
                            DoneBurstBadge()
                        } else if (busy) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Spinner(16.dp, Text2)
                                Spacer(Modifier.width(8.dp))
                                Text("导入中", color = Text2, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                            }
                        } else {
                            Text("导入订阅", color = OnInk, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}

/** 导入弹窗的表单输入框：整框可点聚焦，必填带星号，右侧可带单位后缀。 */

@Composable
internal fun FormField(
    label: String,
    value: String,
    placeholder: String,
    required: Boolean,
    enabled: Boolean,
    keyboardType: KeyboardType = KeyboardType.Text,
    suffix: String? = null,
    multiline: Boolean = false,
    minHeight: Int = 50,
    onValueChange: (String) -> Unit,
) {
    val focus = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = metaStyle(Text3))
            if (required) {
                Spacer(Modifier.width(3.dp))
                Text("*", color = Red, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            }
        }
        Spacer(Modifier.height(6.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .then(if (multiline) Modifier.heightIn(min = minHeight.dp) else Modifier.height(50.dp))
                .clip(RoundedCornerShape(14.dp))
                .background(Surface2)
                .border(1.dp, if (focused) AccentLine else Hairline, RoundedCornerShape(14.dp))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    enabled = enabled,
                ) { focus.requestFocus() }
                .padding(horizontal = 13.dp),
            contentAlignment = if (multiline) Alignment.TopStart else Alignment.CenterStart,
        ) {
            Row(verticalAlignment = if (multiline) Alignment.Top else Alignment.CenterVertically) {
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) {
                        Text(
                            placeholder,
                            style = dataStyle(12, Text3.copy(alpha = 0.62f), FontWeight.Normal),
                            maxLines = if (multiline) 3 else 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    BasicTextField(
                        value = value,
                        onValueChange = { if (enabled) onValueChange(it) },
                        enabled = enabled,
                        singleLine = !multiline,
                        minLines = if (multiline) 5 else 1,
                        maxLines = if (multiline) 12 else 1,
                        textStyle = TextStyle(color = TextMain, fontSize = 13.sp),
                        cursorBrush = SolidColor(Ink),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = if (multiline) KeyboardType.Text else keyboardType,
                            imeAction = if (multiline) ImeAction.Default else ImeAction.Next,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(focus)
                            .onFocusChanged { focused = it.isFocused },
                    )
                }
                if (suffix != null) {
                    Spacer(Modifier.width(8.dp))
                    Text(suffix, style = metaStyle(Text3))
                }
            }
        }
    }
}

@Composable
internal fun IntervalChip(text: String, active: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    val bg by animateColorAsState(if (active) Ink else Surface2, tween(160, easing = EaseOut), label = "chipBg")
    val fg by animateColorAsState(if (active) OnInk else Text2, tween(160, easing = EaseOut), label = "chipFg")
    Box(
        Modifier
            .height(30.dp)
            .pressScale(src, 0.94f)
            .clip(RoundedCornerShape(15.dp))
            .background(bg)
            .clickable(interactionSource = src, indication = null, enabled = enabled, onClick = onClick)
            .padding(horizontal = 11.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = fg, fontSize = 11.5.sp, fontWeight = FontWeight.Medium) }
}

/** 导入弹窗里的两段切换：订阅链接 / 本地文件 */

@Composable
internal fun KindTabs(kind: String, enabled: Boolean, onSelect: (String) -> Unit) {
    val labels = listOf(
        SubscriptionStore.KIND_REMOTE to "订阅链接",
        IMPORT_KIND_TEXT to "粘贴文本",
        SubscriptionStore.KIND_LOCAL to "本地文件",
    )
    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .height(44.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(Surface2)
            .padding(3.dp),
    ) {
        val idx = when (kind) {
            SubscriptionStore.KIND_LOCAL -> 2
            IMPORT_KIND_TEXT -> 1
            else -> 0
        }
        val segW = maxWidth / labels.size
        val x by animateDpAsState(
            targetValue = segW * idx,
            animationSpec = spring(dampingRatio = 0.8f, stiffness = 420f),
            label = "kindSeg",
        )
        Box(
            Modifier
                .offset(x = x)
                .width(segW)
                .fillMaxHeight()
                .clip(RoundedCornerShape(11.dp))
                .background(Ink),
        )
        Row(Modifier.fillMaxSize()) {
            labels.forEachIndexed { i, item ->
                val active = i == idx
                val color by animateColorAsState(
                    targetValue = if (active) OnInk else Text2,
                    animationSpec = tween(160, easing = EaseOut),
                    label = "kindSegColor",
                )
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            enabled = enabled,
                        ) { onSelect(item.first) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(item.second, color = color, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}

/** 订阅二维码识别：机场的二维码常写成 clash://install-config?url=… 的协议形式，这里把真正的订阅地址剥出来。 */

internal fun extractSubUrl(raw: String): String? {
    val t = raw.trim()
    if (t.startsWith("http://", ignoreCase = true) || t.startsWith("https://", ignoreCase = true)) return t
    val q = t.substringAfter('?', "")
    if (q.isEmpty() || q == t) return null
    for (kv in q.split('&')) {
        val k = kv.substringBefore('=')
        if (!k.equals("url", ignoreCase = true)) continue
        val v = kv.substringAfter('=', "")
        if (!v.startsWith("http", ignoreCase = true)) continue
        return runCatching { java.net.URLDecoder.decode(v, "UTF-8") }.getOrDefault(v)
    }
    return null
}

/** 分析帧是 RGBA_8888，直接拷进 Bitmap；相机横向出图，顺便转 90° 给竖屏用。 */
