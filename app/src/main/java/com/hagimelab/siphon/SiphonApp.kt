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
private data class SpeedReport(val total: Int, val ok: Int, val best: Long)

/**
 * 节点测速的探测目标（按顺序回退）：URL 与超时，与 v2rayNG 的 DELAY_TEST_URL 对齐。
 *
 * 统一用 HTTPS 443：此前用明文 80 端口，校园网/部分节点会劫持、RST 或丢弃 80，
 * 正常节点也会被误判超时；TLS 443 与 v2rayNG 一致，可用性和数值都更可信。
 * 首选 gstatic 204（v2rayNG 默认），失败再回退 Google 204。
 */
private val SPEED_TARGET_URLS = listOf(
    "https://www.gstatic.com/generate_204" to 5000,
    "https://www.google.com/generate_204" to 3500,
)

/** 直连/拒绝这类成员不参与测速，不能被算进「待测」，否则会一直停在「测速中」。 */
private fun isBypassType(type: String): Boolean {
    val k = type.lowercase(Locale.US)
    return k == "direct" || k == "reject"
}

data class ConfigCounts(
    val proxies: Int,
    val groups: Int,
    val rules: Int,
    val fakeIp: String = "198.19.0.0/16",
)

private data class LogLine(val level: String, val text: String, val time: String, val key: String = "")

private const val TAB_OVERVIEW = 0
private const val TAB_LOGS = 1
private const val TAB_SETTINGS = 2

private val EaseOut = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)

/** 弹窗标准入场曲线 cubic-bezier(0.16, 1, 0.3, 1)：起步快、尾巴收得干净。 */
private val PopIn = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)

/** 回弹过冲曲线 cubic-bezier(0.34, 1.56, 0.64, 1)：Done Burst / 落位。 */
private val BackOut = CubicBezierEasing(0.34f, 1.56f, 0.64f, 1f)

/**
 * 贴纸卡（猫耳贴纸风）：2dp 粗墨描边 + 下方 3dp 实心硬阴影。
 * 阴影画在组件边界之外，父容器不裁剪就能露出底边厚度。
 */
private fun Modifier.surfaceCard(
    radius: Dp = 22.dp,
    color: Color = Surface,
    bordered: Boolean = true,
    highlight: Boolean = true,
): Modifier {
    val shape = RoundedCornerShape(radius)
    if (!bordered) return this.clip(shape).background(color)
    return this
        .drawBehind {
            val o = 3.dp.toPx()
            drawRoundRect(
                color = Ink,
                topLeft = Offset(0f, o),
                size = size,
                cornerRadius = CornerRadius(radius.toPx(), radius.toPx()),
            )
        }
        .clip(shape)
        .background(color)
        .border(2.dp, Ink, shape)
}

/** 贴纸弹窗：3dp 墨描边 + 6dp 硬阴影。 */
private fun Modifier.stickerPopup(radius: Dp = 28.dp, color: Color = Surface): Modifier {
    val shape = RoundedCornerShape(radius)
    return this
        .drawBehind {
            val o = 6.dp.toPx()
            drawRoundRect(
                color = Ink,
                topLeft = Offset(0f, o),
                size = size,
                cornerRadius = CornerRadius(radius.toPx(), radius.toPx()),
            )
        }
        .clip(shape)
        .background(color)
        .border(3.dp, Ink, shape)
}

/** 底部浮层：顶部大圆角 + 2dp 墨描边。 */
private fun Modifier.sheetSurface(radius: Dp = 30.dp, color: Color = Surface): Modifier {
    val shape = RoundedCornerShape(topStart = radius, topEnd = radius)
    return this.clip(shape).background(color).border(2.dp, Ink, shape)
}

/** 按下挤压（squash）：纵向比横向多收一点，松手用带回弹的弹簧弹回。 */
@Composable
private fun Modifier.pressScale(
    source: MutableInteractionSource,
    pressedScale: Float = 0.96f,
): Modifier {
    val pressed by source.collectIsPressedAsState()
    val s by animateFloatAsState(
        targetValue = if (pressed) pressedScale else 1f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = 520f),
        label = "pressScale",
    )
    return this.graphicsLayer {
        scaleX = s
        scaleY = 1f - (1f - s) * 1.35f
    }
}

/**
 * 底部浮层头部拖拽关闭（advanced-popup-design · Bottom Sheet / mobile-advanced-interaction · 通用状态机）：
 * 拖动期 1:1 跟手（无过渡）；松手按「位移 ≥ 20% 浮层高 或 速度 ≥ 600px/s」提交，否则弹簧回弹。
 * 只挂在头部/拖拽把手上，不跟内部 LazyColumn 抢手势。
 */
private fun Modifier.sheetDrag(
    offsetY: MutableFloatState,
    heightPx: () -> Float,
    scope: kotlinx.coroutines.CoroutineScope,
    onDismiss: () -> Unit,
): Modifier = pointerInput(Unit) {
    val tracker = VelocityTracker()
    fun settle() {
        scope.launch {
            Animatable(offsetY.floatValue).animateTo(
                targetValue = 0f,
                animationSpec = spring(dampingRatio = 0.78f, stiffness = 420f),
            ) { offsetY.floatValue = value }
        }
    }
    detectVerticalDragGestures(
        onDragStart = { tracker.resetTracking() },
        onVerticalDrag = { change, dragAmount ->
            change.consume()
            tracker.addPosition(change.uptimeMillis, change.position)
            val h = heightPx().coerceAtLeast(1f)
            val next = (offsetY.floatValue + dragAmount).coerceAtLeast(0f)
            // 拖过 30% 高度后进入橡皮筋阻尼区（阻力 0.4）：越拖越沉，明确告诉用户「拉不掉」
            val soft = h * 0.3f
            offsetY.floatValue = if (next <= soft) next else soft + (next - soft) * 0.4f
        },
        onDragEnd = {
            val v = tracker.calculateVelocity().y
            val h = heightPx().coerceAtLeast(1f)
            if (offsetY.floatValue >= h * 0.2f || v >= 600f) {
                scope.launch {
                    Animatable(offsetY.floatValue).animateTo(h, tween(180, easing = EaseOut)) {
                        offsetY.floatValue = value
                    }
                    offsetY.floatValue = 0f
                    onDismiss()
                }
                Unit
            } else {
                settle()
            }
        },
        onDragCancel = { settle() },
    )
}

/** 吉祥物头像：与应用图标同源，圆角方框 + 墨描边 + 2.5dp 硬阴影。 */
@Composable
private fun MascotAvatar(size: Dp = 42.dp, radius: Dp = 14.dp, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(radius)
    Box(
        modifier
            .size(size)
            .drawBehind {
                val o = 2.5.dp.toPx()
                drawRoundRect(
                    color = Ink,
                    topLeft = Offset(0f, o),
                    size = this.size,
                    cornerRadius = CornerRadius(radius.toPx(), radius.toPx()),
                )
            }
            .clip(shape)
            .border(2.dp, Ink, shape),
    ) {
        Image(
            painter = painterResource(R.drawable.mascot_cat),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

/** 小爪印：页面/空态里的贴纸点缀（四趾 + 掌垫），颜色默认淡紫灰。 */
@Composable
private fun PawPrint(size: Dp = 22.dp, color: Color = Color(0xFFB7BFD4), modifier: Modifier = Modifier) {
    Canvas(modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        drawOval(color, Offset(w * 0.24f, h * 0.44f), Size(w * 0.52f, h * 0.44f))
        drawOval(color, Offset(w * 0.04f, h * 0.30f), Size(w * 0.24f, h * 0.26f))
        drawOval(color, Offset(w * 0.72f, h * 0.30f), Size(w * 0.24f, h * 0.26f))
        drawOval(color, Offset(w * 0.22f, h * 0.04f), Size(w * 0.24f, h * 0.28f))
        drawOval(color, Offset(w * 0.54f, h * 0.04f), Size(w * 0.24f, h * 0.28f))
    }
}

@Composable
fun SiphonApp(
    state: VpnState,
    configFile: File,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    onResetConnections: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences(SiphonVpnService.PREFS, Context.MODE_PRIVATE) }

    var tab by remember { mutableIntStateOf(TAB_OVERVIEW) }
    var groups by remember { mutableStateOf<List<ProxyGroupUi>>(emptyList()) }
    var delays by remember { mutableStateOf<Map<String, Long>>(emptyMap()) }
    var testing by remember { mutableStateOf<String?>(null) }
    var speedReport by remember { mutableStateOf<SpeedReport?>(null) }
    // 本轮已经测完但失败的节点：立即从「测速中」切成「超时」，不必等整组跑完
    var speedFailed by remember { mutableStateOf<Set<String>>(emptySet()) }
    var counts by remember { mutableStateOf(ConfigCounts(0, 0, 0)) }
    var summary by remember { mutableStateOf("—") }

    var importKind by remember { mutableStateOf<String?>(null) }
    var importSeed by remember { mutableStateOf("") }
    var qrOpen by remember { mutableStateOf(false) }
    var subsSheetOpen by remember { mutableStateOf(false) }
    var nodeSheetOpen by remember { mutableStateOf(false) }
    var subs by remember { mutableStateOf<List<Subscription>>(emptyList()) }
    // 激活订阅 id 作为可观察状态：切换/导入/删除后立刻刷新「当前订阅」卡片，
    // 不能靠 remember(subs)——切换后订阅列表内容不变，列表结构相等不会触发重算
    var activeIdState by remember { mutableStateOf(SubscriptionStore.activeId(context)) }
    var toast by remember { mutableStateOf<String?>(null) }
    // 出口 IP 画像（地址 / 机房属性 / 纯净度），连上之后查一次
    var egress by remember { mutableStateOf<EgressInfo?>(null) }
    var egressLoading by remember { mutableStateOf(false) }
    var egressTick by remember { mutableIntStateOf(0) }
    // 测速可取消（P2-1）：持有协程 Job 与代次 token，取消后迟到的原生返回不再写 UI
    var speedJob by remember { mutableStateOf<Job?>(null) }
    var speedToken by remember { mutableIntStateOf(0) }
    // 删除订阅二次确认（P2-1）
    var pendingDelete by remember { mutableStateOf<Subscription?>(null) }
    // 设置页「断开连接」走滑动确认（P2-2，SwipeConfirm 不再是死代码）
    var disconnectConfirm by remember { mutableStateOf(false) }

    var modeIndex by remember { mutableIntStateOf(0) }
    val modes = listOf("rule", "global", "direct")
    val modeLabels = listOf("规则", "全局", "直连")

    val nowMap = remember(groups) { groups.associate { it.name to it.now } }
    val activeNode = remember(groups) { resolveName(groups.firstOrNull()?.now.orEmpty(), nowMap) }
    val activeMember = groups.firstOrNull()?.members?.firstOrNull { it.name == activeNode }
    val activeSub = subs.firstOrNull { it.id == activeIdState }

    LaunchedEffect(Unit) {
        val saved = prefs.getString(SiphonVpnService.KEY_MODE, "rule") ?: "rule"
        modeIndex = modes.indexOf(saved).coerceAtLeast(0)
    }

    // 走势采样挂在页面容器之外：切 tab 只是把概览移出组合树，采样不能停
    LaunchedEffect(state.tick) {
        if (!state.running || state.tick <= 0L) return@LaunchedEffect
        val prev = TrafficTrend.lastTick
        TrafficTrend.lastTick = state.tick
        TrafficTrend.push(
            state.downRate.toFloat(),
            state.upRate.toFloat(),
            (state.tick - prev).toInt(),
        )
    }
    LaunchedEffect(state.running) {
        if (state.running) {
            if (SessionClock.startedAt == 0L) SessionClock.startedAt = System.currentTimeMillis()
        } else {
            SessionClock.startedAt = 0L
            TrafficTrend.reset()
        }
    }

    suspend fun refreshSummary() {
        // 有运行时明文配置时直读内核；已断开时回退到激活订阅的元数据（不解密整份配置）
        val raw = withContext(Dispatchers.IO) { runCatching { RuntimeConfig.summary(context) }.getOrDefault("") }
        val json = runCatching { if (raw.isBlank()) null else JSONObject(raw) }.getOrNull()
        counts = if (json == null || json.has("error")) ConfigCounts(0, 0, 0) else ConfigCounts(
            json.optInt("proxies"), json.optInt("groups"), json.optInt("rules"),
            json.optString("fakeIp", "198.19.0.0/16"),
        )
        summary = when {
            json == null -> "默认直连配置"
            json.has("error") -> "配置异常"
            else -> "${counts.proxies} 节点 · ${counts.groups} 分组 · ${counts.rules} 规则"
        }
    }

    suspend fun refreshGroups() {
        groups = withContext(Dispatchers.IO) {
            if (!state.running) emptyList() else
                runCatching { parseGroups(Bridge.proxiesJSON()) }.getOrDefault(emptyList())
        }
    }

    fun selectProxy(groupName: String, member: ProxyMemberUi) {
        scope.launch {
            val err = withContext(Dispatchers.IO) {
                runCatching { Bridge.selectProxy(groupName, member.name) }.exceptionOrNull()
            }
            val kind = member.type.lowercase(Locale.US)
            toast = when {
                err != null -> "切换失败：${friendlyError(err)}"
                kind != "direct" && kind != "reject" && !member.ok && member.delayMs <= 0L ->
                    "已切换到 ${stripEmoji(member.name)}，该节点未通过健康检查"
                else -> "已切换到 ${stripEmoji(member.name)}"
            }
            refreshGroups()
            // 换节点等于换出口，IP 画像得重新查
            if (err == null) egressTick++
        }
    }

    val stateRef = rememberUpdatedState(state)
    LaunchedEffect(Unit) {
        // 升级迁移：旧版明文订阅/索引就地加密；断开状态下清掉遗留的运行时明文 config.yaml
        withContext(Dispatchers.IO) {
            runCatching { SubscriptionStore.migrate(context) }
            runCatching { SubscriptionStore.ensureMigrated(context, configFile) }
            if (!stateRef.value.running) runCatching { RuntimeConfig.cleanup(context, context.filesDir) }
        }
        subs = withContext(Dispatchers.IO) { runCatching { SubscriptionStore.load(context) }.getOrDefault(emptyList()) }
        activeIdState = SubscriptionStore.activeId(context)
        refreshSummary()
    }
    // 订阅自动刷新：按每份订阅自己设的间隔重拉，到点就换。
    // 失败的压一小时再试，免得每轮都去撞同一个坏链接。
    val refreshCooldown = remember { mutableMapOf<String, Long>() }
    LaunchedEffect(Unit) {
        while (true) {
            val due = withContext(Dispatchers.IO) {
                runCatching { SubscriptionStore.dueForRefresh(context) }.getOrDefault(emptyList())
            }
            val now = System.currentTimeMillis()
            val todo = due.filter { (refreshCooldown[it.id] ?: 0L) < now }
            if (todo.isNotEmpty()) {
                val okIds = mutableSetOf<String>()
                for (item in todo) {
                    val err = withContext(Dispatchers.IO) {
                        runCatching { SubscriptionStore.refresh(context, item) }.exceptionOrNull()
                    }
                    if (err == null) {
                        okIds += item.id
                        refreshCooldown.remove(item.id)
                    } else {
                        refreshCooldown[item.id] = now + 3_600_000L
                    }
                }
                if (okIds.isNotEmpty()) {
                    subs = withContext(Dispatchers.IO) {
                        runCatching { SubscriptionStore.load(context) }.getOrDefault(emptyList())
                    }
                    val activeId = SubscriptionStore.activeId(context)
                    val cur = subs.firstOrNull { it.id == activeId }
                    if (cur != null && okIds.contains(activeId)) {
                        // 只有激活订阅更新成功才生效；非激活订阅的刷新已在前面落盘，
                        // 不会再触碰运行中的内核（桥接层 ImportConfig 仅对运行配置路径热重载）
                        withContext(Dispatchers.IO) {
                            runCatching { SubscriptionStore.activate(context, cur, configFile, materialize = stateRef.value.running) }
                        }
                        if (stateRef.value.running) {
                            withContext(Dispatchers.IO) { runCatching { Bridge.reloadConfig() } }
                            notifyServiceReload(context)
                        }
                        refreshSummary()
                        groups = withContext(Dispatchers.IO) {
                            runCatching { parseGroups(Bridge.proxiesJSON()) }.getOrDefault(emptyList())
                        }
                        toast = "订阅已更新：${cur.name}"
                        if (stateRef.value.running) egressTick++
                    }
                }
            }
            delay(30_000)
        }
    }
    LaunchedEffect(state.running) {
        refreshGroups()
        if (state.running) {
            refreshSummary()
            val modeIdx = withContext(Dispatchers.IO) {
                runCatching { modes.indexOf(Bridge.mode()) }.getOrDefault(0)
            }
            modeIndex = modeIdx.coerceAtLeast(0)
            while (true) {
                delay(3000)
                refreshGroups()
            }
        } else {
            val saved = prefs.getString(SiphonVpnService.KEY_MODE, "rule") ?: "rule"
            modeIndex = modes.indexOf(saved).coerceAtLeast(0)
        }
    }
    LaunchedEffect(toast) {
        if (toast != null) { delay(2500); toast = null }
    }
    // 出口 IP：连上后等隧道稳定再查，避免查到切换前的旧出口；断开就清空。
    // 分组名进 key：配置刚加载完那会儿 groups 还是空的，等它到齐再查一次，
    // 否则会带着空组名去问内核，被兜底成本机直连的地址。
    // activeNode 也进 key：健康检查每轮（约 3 分钟）把「自动选择」切到更快的节点后，
    // 出口 IP 必须跟着换，否则界面还挂着上一个节点的地址。
    val primaryGroup = groups.firstOrNull()?.name.orEmpty()
    // networkWaiting 进 key：断网等待期间清空旧出口画像，网络恢复后立即重查（BUG-13）
    LaunchedEffect(state.running, state.networkWaiting, egressTick, primaryGroup, activeNode) {
        if (!state.running || state.networkWaiting || primaryGroup.isEmpty()) {
            egress = null
            egressLoading = false
            return@LaunchedEffect
        }
        while (true) {
            if (egress == null) {
                egressLoading = true
                delay(1200)
            }
            // 刚连上那几秒，健康检查还没把活节点提上来，自动选择的当前出站还停在列表第一个
            // （多半是死节点），一次查询很容易撞死节点报「出口未响应」，手动点重试立马就好。
            // 这里失败后自己接着重试（内核侧 EgressJSON 内部也会换着租约重试），不把失败态甩给用户。
            var info: EgressInfo? = null
            for (attempt in 0 until 2) {
                if (attempt > 0) delay(600)
                info = withContext(Dispatchers.IO) { probeEgress(primaryGroup) }
                if (info != null) break
            }
            egress = info
            egressLoading = false
            // P3-1：出口画像 / 归属地定期刷新，长时间停留不再展示过期数据
            delay(60_000)
        }
    }
    LaunchedEffect(speedReport) {
        if (speedReport != null) { delay(6500); speedReport = null }
    }

    fun cancelSpeedTest() {
        if (testing == null) return
        speedToken++
        // 先让 Go 侧取消在飞拨号的 ctx：阻塞的 native 调用本身没法被 Job.cancel 打断
        runCatching { Bridge.cancelSpeedTest() }
        SiphonVpnService.speedTestActive = false
        speedJob?.cancel()
        speedJob = null
        testing = null
        speedFailed = emptySet()
        toast = "已取消测速"
        scope.launch { refreshGroups() }
    }

    fun runSpeedTest(group: ProxyGroupUi) {
        if (!state.running) { toast = "先连接再测速"; return }
        if (testing != null) return
        val targets = group.members.filter {
            val k = it.type.lowercase(Locale.US)
            k != "direct" && k != "reject"
        }
        if (targets.isEmpty()) { toast = "没有可测速的节点"; return }
        testing = group.name
        speedReport = null
        speedFailed = emptySet()
        val token = speedToken + 1
        speedToken = token
        speedJob = scope.launch {
            // 测速期间暂停内核周期健康检查与壳层健康/流量轮询：后台探测会抢手机上行，
            // 正常节点也会被挤成超时（Go 侧计数式暂停，结束时必须恢复）
            SiphonVpnService.speedTestActive = true
            runCatching { Bridge.beginSpeedTest() }
            try {
                // 每个节点单独超时（Go 侧整个探测共用一个 deadline）。
                // 并发 16 路对齐 v2rayNG 默认值：Go 侧已加 1s TCP 预检，死节点不再占满超时，
                // 16 路在保证测速总时长的同时不会像旧版那样被死节点拖到几十秒。
                val sem = java.util.concurrent.Semaphore(16)
                val results = coroutineScope {
                    targets.map { m ->
                        async(Dispatchers.IO) {
                            sem.acquire()
                            try {
                                // 取消后排队中的任务直接放弃，不再发起新的原生测速（P2-1）
                                if (speedToken != token) return@async -2L
                                val ms = try {
                                    runCatching {
                                        var r = Bridge.testNodeDelay(
                                            group.name, m.name, SPEED_TARGET_URLS[0].first, SPEED_TARGET_URLS[0].second
                                        )
                                        if (r == -5L && speedToken == token) {
                                            // -5：节点已连上，只是默认测速目标失败（读超时/重置/状态异常），
                                            // 换备用目标再测一次；其它负数表示节点本身拨号失败，不必白等第二份超时
                                            r = Bridge.testNodeDelay(
                                                group.name, m.name, SPEED_TARGET_URLS[1].first, SPEED_TARGET_URLS[1].second
                                            )
                                        }
                                        r
                                    }.getOrDefault(-9L)
                                } catch (e: Throwable) { -9L }
                                // 每测完一个就推给 UI：成功写延迟，失败立刻标「超时」
                                withContext(Dispatchers.Main) {
                                    if (speedToken == token) {
                                        if (ms > 0) delays = delays + (m.name to ms) else speedFailed = speedFailed + m.name
                                    }
                                }
                                ms
                            } finally {
                                sem.release()
                            }
                        }
                    }.awaitAll()
                }
                if (speedToken != token) return@launch
                val okList = results.filter { it > 0 }
                testing = null
                speedJob = null
                speedReport = SpeedReport(
                    total = targets.size,
                    ok = okList.size,
                    best = okList.minOrNull() ?: 0L,
                )
                refreshGroups()
            } finally {
                runCatching { Bridge.endSpeedTest() }
                SiphonVpnService.speedTestActive = false
                if (speedToken == token) {
                    testing = null
                    speedJob = null
                }
            }
        }
    }

    fun toggleVpn() {
        // 以「用户意图」为准而不是滞后的 running：连按/连点快速切换时，
        // 每次点击都按当前意图取反，不会再出现「点断开反而连上」。
        when {
            state.desiredRunning || state.connecting -> onDisconnect()
            else -> onConnect()
        }
    }

    fun refreshSub(sub: Subscription) {
        if (sub.kind != SubscriptionStore.KIND_REMOTE || sub.url.isBlank()) {
            toast = "本地配置无需刷新"; return
        }
        scope.launch {
            toast = "正在刷新 ${sub.name}…"
            val err = withContext(Dispatchers.IO) {
                runCatching { SubscriptionStore.refresh(context, sub) }.exceptionOrNull()
            }
            subs = withContext(Dispatchers.IO) {
                runCatching { SubscriptionStore.load(context) }.getOrDefault(emptyList())
            }
            if (err != null) {
                toast = "刷新失败：${friendlyError(err)}"
                return@launch
            }
            val cur = subs.firstOrNull { it.id == sub.id }
            val activeId = SubscriptionStore.activeId(context)
            var reloadErr: Throwable? = null
            if (cur != null && cur.id == activeId) {
                withContext(Dispatchers.IO) {
                    SubscriptionStore.activate(context, cur, configFile, materialize = stateRef.value.running)
                }
                if (stateRef.value.running) {
                    reloadErr = withContext(Dispatchers.IO) {
                        runCatching { Bridge.reloadConfig() }.exceptionOrNull()
                    }
                    if (reloadErr == null) notifyServiceReload(context)
                    groups = withContext(Dispatchers.IO) {
                        runCatching { parseGroups(Bridge.proxiesJSON()) }.getOrDefault(emptyList())
                    }
                    egressTick++
                }
                refreshSummary()
                refreshGroups()
            }
            toast = when {
                reloadErr != null -> "已刷新 ${sub.name}，但热重载失败：${friendlyError(reloadErr)}"
                cur != null && cur.id == activeId -> "已刷新并生效：${sub.name}（${cur.proxies} 节点）"
                else -> "已刷新 ${sub.name}（${cur?.proxies ?: sub.proxies} 节点）"
            }
        }
    }

    val overlayOpen = importKind != null || subsSheetOpen || nodeSheetOpen || qrOpen
    val recede by animateFloatAsState(
        targetValue = if (overlayOpen) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.86f, stiffness = 340f),
        label = "recede",
    )

    // 背景：奶油纸 → 纸白 → 淡蓝灰，和图标背景同一套纵向渐变
    Box(
        Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    0f to Color(0xFFFBF7EE),
                    0.55f to Bg,
                    1f to Color(0xFFEDEFF4),
                ),
            ),
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val s = 1f - 0.035f * recede
                    scaleX = s
                    scaleY = s
                    alpha = 1f - 0.26f * recede
                },
        ) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                AnimatedContent(
                    targetState = tab,
                    modifier = Modifier.fillMaxSize(),
                    transitionSpec = {
                        val dir = if (targetState > initialState) 1 else -1
                        (
                            fadeIn(tween(180, easing = EaseOut)) +
                                slideInHorizontally(tween(260, easing = EaseOut)) { it / 18 * dir }
                            ).togetherWith(
                            fadeOut(tween(140)) +
                                slideOutHorizontally(tween(220, easing = EaseOut)) { -it / 18 * dir }
                        )
                    },
                    label = "pages",
                ) { current ->
                    when (current) {
                        TAB_OVERVIEW -> OverviewScreen(
                            state = state,
                            groups = groups,
                            delays = delays,
                            counts = counts,
                            activeNode = activeNode,
                            activeMember = activeMember,
                            egress = egress,
                            egressLoading = egressLoading,
                            onRetryEgress = { egressTick++ },
                            modeIndex = modeIndex,
                            modeLabels = modeLabels,
                            onMode = { idx ->
                                modeIndex = idx
                                prefs.edit().putString(SiphonVpnService.KEY_MODE, modes[idx]).apply()
                                scope.launch {
                                    if (!state.running) {
                                        toast = "路由模式：${modeLabels[idx]}，连接后生效"
                                        return@launch
                                    }
                                    val err = withContext(Dispatchers.IO) {
                                        runCatching { Bridge.setMode(modes[idx]) }.exceptionOrNull()
                                    }
                                    toast = if (err == null) "路由模式：${modeLabels[idx]}" else "切换失败：${friendlyError(err)}"
                                }
                            },
                            onToggle = { toggleVpn() },
                            activeSub = activeSub,
                            onOpenSubs = { subsSheetOpen = true },
                            onImportRemote = {
                                importSeed = ""
                                importKind = SubscriptionStore.KIND_REMOTE
                            },
                            onImportLocal = {
                                importSeed = ""
                                importKind = SubscriptionStore.KIND_LOCAL
                            },
                            onImportText = {
                                importSeed = ""
                                importKind = IMPORT_KIND_TEXT
                            },
                            onImportQr = { qrOpen = true },
                            onOpenNodes = { nodeSheetOpen = true },
                            onSelectMember = { member ->
                                selectProxy(groups.firstOrNull()?.name.orEmpty(), member)
                            },
                        )

                        TAB_LOGS -> LogsScreen(state = state, onToast = { toast = it })

                        TAB_SETTINGS -> SettingsScreen(
                            state = state,
                            counts = counts,
                            summary = summary,
                            onResetNetwork = {
                                scope.launch {
                                    val err = withContext(Dispatchers.IO) { runCatching { Bridge.resetNetwork() }.exceptionOrNull() }
                                    toast = if (err == null) "已重绑网络" else "重绑失败：${friendlyError(err)}"
                                }
                            },
                            onReloadConfig = {
                                scope.launch {
                                    val err = withContext(Dispatchers.IO) { runCatching { Bridge.reloadConfig() }.exceptionOrNull() }
                                    toast = if (err == null) "配置已热重载" else "重载失败：${friendlyError(err)}"
                                    if (err == null) {
                                        notifyServiceReload(context)
                                        refreshSummary(); refreshGroups()
                                    }
                                }
                            },
                            onRequestDisconnect = {
                                // 走滑动确认（P2-2），避免误触把隧道断掉
                                if (state.running && state.desiredRunning) disconnectConfirm = true
                            },
                            onToast = { toast = it },
                        )
                    }
                }

                ToastHost(toast, Modifier.align(Alignment.TopCenter))
                SpeedReportHost(
                    report = speedReport,
                    onDismiss = { speedReport = null },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                )
            }
            DockTabBar(tab = tab, onSelect = { tab = it })
        }

        importKind?.let { kind ->
            ImportSheet(
                configFile = configFile,
                running = state.running,
                initialKind = kind,
                seedUrl = importSeed,
                onDismiss = {
                    importKind = null
                    importSeed = ""
                },
                onDone = { msg ->
                    importKind = null
                    importSeed = ""
                    toast = msg
                    scope.launch {
                        subs = withContext(Dispatchers.IO) {
                            runCatching { SubscriptionStore.load(context) }.getOrDefault(emptyList())
                        }
                        activeIdState = SubscriptionStore.activeId(context)
                        refreshSummary()
                        refreshGroups()
                    }
                },
            )
        }

        if (subsSheetOpen) {
            SubscriptionSheet(
                subs = subs,
                activeId = activeIdState,
                onDismiss = { subsSheetOpen = false },
                onImport = {
                    subsSheetOpen = false
                    importSeed = ""
                    importKind = SubscriptionStore.KIND_REMOTE
                },
                onSwitchSub = { sub ->
                    scope.launch {
                        val ok = withContext(Dispatchers.IO) {
                            runCatching {
                                SubscriptionStore.activate(context, sub, configFile, materialize = state.running)
                            }.getOrDefault(false)
                        }
                        if (!ok) {
                            toast = "切换失败：订阅文件缺失或无法解密"
                        } else {
                            val reloadErr = if (state.running) {
                                withContext(Dispatchers.IO) { runCatching { Bridge.reloadConfig() }.exceptionOrNull() }
                                    .also { if (it == null) notifyServiceReload(context) }
                            } else null
                            toast = when {
                                !state.running -> "已切换到 ${sub.name}，连接后生效"
                                reloadErr == null -> "已切换到 ${sub.name}"
                                else -> "已切换，重载失败：${friendlyError(reloadErr)}"
                            }
                            subs = withContext(Dispatchers.IO) {
                                runCatching { SubscriptionStore.load(context) }.getOrDefault(emptyList())
                            }
                            activeIdState = SubscriptionStore.activeId(context)
                            refreshSummary()
                            refreshGroups()
                            // 切完订阅留在面板里，方便接着挑节点
                        }
                    }
                },
                onRefreshSub = { sub -> refreshSub(sub) },
                onDeleteRequest = { sub -> pendingDelete = sub },
            )
        }

        if (nodeSheetOpen) {
            NodePickerSheet(
                state = state,
                groups = groups,
                delays = delays,
                failedNodes = speedFailed,
                testing = testing,
                onDismiss = { nodeSheetOpen = false },
                onTest = { g -> runSpeedTest(g) },
                onCancelTest = { cancelSpeedTest() },
                onSelect = { group, member ->
                    selectProxy(group.name, member)
                    nodeSheetOpen = false
                },
            )
        }

        if (qrOpen) {
            QrScanSheet(
                onDismiss = { qrOpen = false },
                onScanned = { url ->
                    qrOpen = false
                    importSeed = url
                    importKind = SubscriptionStore.KIND_REMOTE
                },
            )
        }

        // 断开连接滑动确认（P2-2）：设置页入口先弹确认，滑到 85% 才真正下发 STOP
        if (disconnectConfirm) {
            SwipeDisconnectSheet(
                onDismiss = { disconnectConfirm = false },
                onCommit = {
                    disconnectConfirm = false
                    onDisconnect()
                    toast = "正在断开"
                },
            )
        }

        // 删除订阅二次确认（P2-1）
        pendingDelete?.let { target ->
            ConfirmDialog(
                title = "删除订阅",
                message = "确定删除「${target.name}」？删除后需要重新导入才能恢复。",
                confirmLabel = "删除",
                danger = true,
                onDismiss = { pendingDelete = null },
                onConfirm = {
                    pendingDelete = null
                    scope.launch {
                        withContext(Dispatchers.IO) { SubscriptionStore.remove(context, target.id) }
                        subs = withContext(Dispatchers.IO) {
                            runCatching { SubscriptionStore.load(context) }.getOrDefault(emptyList())
                        }
                        activeIdState = SubscriptionStore.activeId(context)
                        refreshSummary()
                        toast = "已删除 ${target.name}"
                    }
                },
            )
        }
    }
}

// ---------------------------------------------------------------------------
// 图标（统一 24 网格、1.8 描边、圆端帽）
// ---------------------------------------------------------------------------

private enum class IconKind {
    Route, Server, Logs, Sliders, Plus, ChevronRight, Close, Copy, Check, Search, ArrowRight, ChevronDoubleRight, Pulse,
    QrCode, FileDoc, Link
}

@Composable
private fun AppIcon(
    kind: IconKind,
    color: Color,
    size: Dp = 20.dp,
    strokeWidth: Dp = 1.8.dp,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier.size(size)) {
        val k = this.size.minDimension / 24f
        fun o(x: Float, y: Float) = Offset(x * k, y * k)
        val sw = strokeWidth.toPx()
        val stroke = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)
        fun line(x1: Float, y1: Float, x2: Float, y2: Float) {
            drawLine(color, o(x1, y1), o(x2, y2), strokeWidth = sw, cap = StrokeCap.Round)
        }
        when (kind) {
            IconKind.Route -> {
                drawCircle(color, 2.6f * k, o(5f, 17.5f), style = stroke)
                drawCircle(color, 2.6f * k, o(19f, 6.5f), style = stroke)
                val p = Path().apply {
                    moveTo(7f * k, 16f * k)
                    cubicTo(12f * k, 15f * k, 11f * k, 7f * k, 16.2f * k, 7f * k)
                }
                drawPath(p, color, style = stroke)
            }
            IconKind.Server -> {
                drawRoundRect(color, o(4f, 4.5f), Size(16f * k, 6.5f * k), CornerRadius(2f * k), style = stroke)
                drawRoundRect(color, o(4f, 13f), Size(16f * k, 6.5f * k), CornerRadius(2f * k), style = stroke)
                drawCircle(color, 1.2f * k, o(7.6f, 7.75f))
                drawCircle(color, 1.2f * k, o(7.6f, 16.25f))
                line(11.2f, 7.75f, 16.6f, 7.75f)
                line(11.2f, 16.25f, 16.6f, 16.25f)
            }
            IconKind.Logs -> {
                line(5.5f, 5.5f, 20f, 5.5f)
                line(5.5f, 9.8f, 16f, 9.8f)
                line(5.5f, 14.2f, 20f, 14.2f)
                line(5.5f, 18.5f, 13.5f, 18.5f)
            }
            IconKind.Sliders -> {
                listOf(6.5f to 8.5f, 12f to 15.5f, 17.5f to 7.5f).forEach { (y, kx) ->
                    line(4f, y, kx - 3f, y)
                    line(kx + 3f, y, 20f, y)
                    drawCircle(color, 2.3f * k, o(kx, y))
                }
            }
            IconKind.Plus -> {
                line(12f, 5f, 12f, 19f)
                line(5f, 12f, 19f, 12f)
            }
            IconKind.ChevronRight -> {
                val p = Path().apply {
                    moveTo(9f * k, 6f * k)
                    lineTo(15f * k, 12f * k)
                    lineTo(9f * k, 18f * k)
                }
                drawPath(p, color, style = stroke)
            }
            IconKind.Close -> {
                line(6f, 6f, 18f, 18f)
                line(18f, 6f, 6f, 18f)
            }
            IconKind.Copy -> {
                drawRoundRect(color, o(8.5f, 8.5f), Size(11f * k, 11f * k), CornerRadius(2f * k), style = stroke)
                val p = Path().apply {
                    moveTo(5.5f * k, 15.5f * k)
                    lineTo(5.5f * k, 6.5f * k)
                    quadraticBezierTo(5.5f * k, 4.5f * k, 7.5f * k, 4.5f * k)
                    lineTo(15.5f * k, 4.5f * k)
                }
                drawPath(p, color, style = stroke)
            }
            IconKind.Check -> {
                val p = Path().apply {
                    moveTo(5f * k, 12.5f * k)
                    lineTo(10f * k, 17.5f * k)
                    lineTo(19f * k, 7f * k)
                }
                drawPath(p, color, style = stroke)
            }
            IconKind.Search -> {
                drawCircle(color, 5.8f * k, o(10.5f, 10.5f), style = stroke)
                line(15f, 15f, 20f, 20f)
            }
            IconKind.ArrowRight -> {
                line(5f, 12f, 19f, 12f)
                val p = Path().apply {
                    moveTo(13f * k, 6f * k)
                    lineTo(19f * k, 12f * k)
                    lineTo(13f * k, 18f * k)
                }
                drawPath(p, color, style = stroke)
            }
            IconKind.ChevronDoubleRight -> {
                val p1 = Path().apply {
                    moveTo(6f * k, 6.5f * k)
                    lineTo(11f * k, 12f * k)
                    lineTo(6f * k, 17.5f * k)
                }
                val p2 = Path().apply {
                    moveTo(13f * k, 6.5f * k)
                    lineTo(18f * k, 12f * k)
                    lineTo(13f * k, 17.5f * k)
                }
                drawPath(p1, color, style = stroke)
                drawPath(p2, color, style = stroke)
            }
            IconKind.Pulse -> {
                val p = Path().apply {
                    moveTo(3f * k, 12.5f * k)
                    lineTo(8f * k, 12.5f * k)
                    lineTo(10.5f * k, 6.5f * k)
                    lineTo(13.5f * k, 17.5f * k)
                    lineTo(16f * k, 12.5f * k)
                    lineTo(21f * k, 12.5f * k)
                }
                drawPath(p, color, style = stroke)
            }
            IconKind.QrCode -> {
                // 左上 / 右上 / 左下三个定位角 + 右下一点内容
                fun corner(x: Float, y: Float) {
                    drawRoundRect(color, o(x, y), Size(7f * k, 7f * k), CornerRadius(1.6f * k), style = stroke)
                    drawRoundRect(color, o(x + 2.4f, y + 2.4f), Size(2.2f * k, 2.2f * k), CornerRadius(0.6f * k))
                }
                corner(3f, 3f)
                corner(14f, 3f)
                corner(3f, 14f)
                drawRoundRect(color, o(14.6f, 14.6f), Size(2.6f * k, 2.6f * k), CornerRadius(0.8f * k))
                line(17.5f, 19.6f, 21f, 19.6f)
                line(19.6f, 17.5f, 19.6f, 21f)
            }
            IconKind.FileDoc -> {
                val p = Path().apply {
                    moveTo(6f * k, 3.5f * k)
                    lineTo(14f * k, 3.5f * k)
                    lineTo(18.5f * k, 8f * k)
                    lineTo(18.5f * k, 20.5f * k)
                    lineTo(6f * k, 20.5f * k)
                    close()
                }
                drawPath(p, color, style = stroke)
                val fold = Path().apply {
                    moveTo(14f * k, 3.5f * k)
                    lineTo(14f * k, 8f * k)
                    lineTo(18.5f * k, 8f * k)
                }
                drawPath(fold, color, style = stroke)
                line(8.8f, 13f, 15.4f, 13f)
                line(8.8f, 16.6f, 13f, 16.6f)
            }
            IconKind.Link -> {
                val a = Path().apply {
                    moveTo(10.5f * k, 13.5f * k)
                    lineTo(13.5f * k, 10.5f * k)
                }
                drawPath(a, color, style = stroke)
                drawRoundRect(
                    color, o(3.2f, 12.2f), Size(8.2f * k, 8.2f * k),
                    CornerRadius(4.1f * k), style = stroke,
                )
                drawRoundRect(
                    color, o(12.6f, 3.6f), Size(8.2f * k, 8.2f * k),
                    CornerRadius(4.1f * k), style = stroke,
                )
            }
        }
    }
}

@Composable
private fun AnimatedCheck(progress: Float, color: Color, size: Dp) {
    Canvas(Modifier.size(size)) {
        val k = this.size.minDimension / 24f
        val p1 = Offset(4.5f * k, 12.5f * k)
        val p2 = Offset(10f * k, 18f * k)
        val p3 = Offset(19.5f * k, 7f * k)
        val l1 = (p2 - p1).getDistance()
        val l2 = (p3 - p2).getDistance()
        val cur = (l1 + l2) * progress.coerceIn(0f, 1f)
        val path = Path()
        path.moveTo(p1.x, p1.y)
        if (cur <= l1) {
            val t = if (l1 > 0f) cur / l1 else 1f
            path.lineTo(p1.x + (p2.x - p1.x) * t, p1.y + (p2.y - p1.y) * t)
        } else {
            path.lineTo(p2.x, p2.y)
            val t = ((cur - l1) / l2).coerceIn(0f, 1f)
            path.lineTo(p2.x + (p3.x - p2.x) * t, p2.y + (p3.y - p2.y) * t)
        }
        drawPath(
            path,
            color,
            style = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

/**
 * Done Burst（完成反馈按钮）：墨色圆徽 + 粉色描边 + 描勾，随后 7 粒粉色粒子径向弹开并淡出。
 * 总时长约 480ms；放在固定 52dp 槽位里，避免按钮高度跳动。
 */
@Composable
private fun DoneBurstBadge() {
    val check = remember { Animatable(0f) }
    val burst = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        check.animateTo(1f, tween(220, easing = EaseOut))
        burst.animateTo(1f, tween(300, easing = BackOut))
    }
    Box(Modifier.size(52.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.matchParentSize()) {
            val p = burst.value
            if (p > 0f) {
                val n = 7
                val c = Offset(size.width / 2f, size.height / 2f)
                val dist = 26.dp.toPx() * p
                for (i in 0 until n) {
                    val a = i.toFloat() / n * 2f * Math.PI.toFloat() - (Math.PI.toFloat() / 2f)
                    drawCircle(
                        color = Pink.copy(alpha = (1f - p).coerceIn(0f, 1f)),
                        radius = (3.4.dp.toPx() * (1f - 0.35f * p)),
                        center = Offset(c.x + cos(a) * dist, c.y + sin(a) * dist),
                    )
                }
            }
        }
        Box(
            Modifier
                .size(46.dp)
                .clip(CircleShape)
                .background(Ink)
                .border(2.dp, Pink, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            AnimatedCheck(progress = check.value, color = OnInk, size = 22.dp)
        }
    }
}

// ---------------------------------------------------------------------------
// 通用动效件
// ---------------------------------------------------------------------------

/** 进场：整体上浮 + 淡入，用 delayMs 做阶梯，避免整页同时弹。 */
@Composable
private fun RevealBlock(
    delayMs: Int = 0,
    distance: Float = 10f,
    content: @Composable () -> Unit,
) {
    val a = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        if (delayMs > 0) delay(delayMs.toLong())
        a.animateTo(1f, tween(360, easing = EaseOut))
    }
    Box(
        Modifier.graphicsLayer {
            alpha = a.value
            translationY = (1f - a.value) * distance
        },
    ) { content() }
}

/**
 * 数字滚动：逐位竖直滚动。只在数字与小数点位上做动画，
 * 单位等静态字符直接排，避免每个字符都包一层容器。
 */
@Composable
private fun RollingNumber(
    text: String,
    style: TextStyle,
    color: Color = TextMain,
    modifier: Modifier = Modifier,
    /** 高频刷新用：动画压到 80ms 以内，保证在下一个数据点到来前跑完，不会一直被打断 */
    fast: Boolean = false,
) {
    val roll = if (fast) 80 else 180
    val fade = if (fast) 60 else 130
    // 高频速率（5Hz）不做容器宽度补间：上一段宽度动画还没跑完下一个读数就来了，
    // 既会截断文字（「0 .」），又每帧触发布局；秒级数字保留宽度平滑过渡。
    val sizeMod = if (fast) Modifier else Modifier.animateContentSize(animationSpec = tween(220, easing = EaseOut))
    Row(
        modifier.then(sizeMod),
        verticalAlignment = Alignment.Bottom,
    ) {
        text.forEachIndexed { i, ch ->
            if (ch.isDigit() || ch == '.') {
                androidx.compose.runtime.key(i) {
                    AnimatedContent(
                        targetState = ch,
                        transitionSpec = {
                            (
                                slideInVertically(tween(roll, easing = EaseOut)) { h -> (h * 0.45f).toInt() } +
                                    fadeIn(tween(fade, easing = EaseOut))
                                ).togetherWith(
                                slideOutVertically(tween(roll, easing = EaseOut)) { h -> -(h * 0.45f).toInt() } +
                                    fadeOut(tween(fade / 2))
                            )
                        },
                        label = "roll$i",
                        // 每秒刷新一次时，旧字符上滑与新字符下滑会短暂同屏，
                        // 不裁掉溢出就会糊成重影
                        modifier = Modifier.graphicsLayer { clip = true },
                    ) { c ->
                        Text(c.toString(), style = style.copy(color = color), maxLines = 1, softWrap = false)
                    }
                }
            } else {
                Text(ch.toString(), style = style.copy(color = color), maxLines = 1, softWrap = false)
            }
        }
    }
}

/**
 * 连接起始时刻。和曲线采样一样必须活在组合树之外——
 * 否则切一次 tab，本次连接时长就从 00:00 重新数了。
 */
private object SessionClock {
    var startedAt by mutableStateOf(0L)
}

/** 连接时长：自己按秒走，只重组这一小块。 */
@Composable
private fun UptimeLabel(running: Boolean, modifier: Modifier = Modifier) {
    if (!running) return
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(500)
            now = System.currentTimeMillis()
        }
    }
    val started = SessionClock.startedAt
    val elapsed = if (started == 0L) 0L else ((now - started).coerceAtLeast(0L) / 1000L)
    val mm = (elapsed / 60).toString().padStart(2, '0')
    val ss = (elapsed % 60).toString().padStart(2, '0')
    Text("本次连接 $mm:$ss", style = dataStyle(12, Text3, FontWeight.Normal), modifier = modifier, maxLines = 1)
}

/** 延迟小标签：语义色柔底 + 四格质量条 + 等宽数字。 */
@Composable
private fun LatencyBadge(delayMs: Long, modifier: Modifier = Modifier) {
    val c = delayColor(delayMs)
    // 四格信号：延迟越低点亮越多，一眼看出「这节点好不好」
    val bars = when {
        delayMs <= 0L -> 0
        delayMs < 120 -> 4
        delayMs < 250 -> 3
        delayMs < 500 -> 2
        else -> 1
    }
    Row(
        modifier
            .clip(RoundedCornerShape(8.dp))
            .background(c.copy(alpha = 0.14f))
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.height(10.dp),
            horizontalArrangement = Arrangement.spacedBy(1.5.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            repeat(4) { i ->
                val on = i < bars
                Box(
                    Modifier
                        .width(2.dp)
                        .height((4 + i * 2).dp)
                        .clip(RoundedCornerShape(1.dp))
                        .background(if (on) c else c.copy(alpha = 0.22f)),
                )
            }
        }
        Spacer(Modifier.width(6.dp))
        Text(
            if (delayMs > 0L) "$delayMs ms" else "未测速",
            style = dataStyle(12, c, FontWeight.Medium),
            maxLines = 1,
        )
    }
}

/** 呼吸点：状态刚变化时呼吸 3 拍作为「活起来」的反馈，随后静息。
 *  不能用无限动画：连接态下会让 Compose 永久 60fps 失效重绘，低端机每帧都超 16ms 且持续耗电。 */
@Composable
private fun BreathingDot(color: Color, active: Boolean, size: Dp = 7.dp) {
    val a = remember { Animatable(1f) }
    LaunchedEffect(active) {
        if (!active) {
            a.snapTo(1f)
            return@LaunchedEffect
        }
        repeat(3) {
            a.animateTo(0.28f, tween(480, easing = EaseOut))
            a.animateTo(1f, tween(480, easing = EaseOut))
        }
    }
    Box(
        Modifier
            .size(size)
            .graphicsLayer { alpha = a.value }
            .clip(CircleShape)
            .background(color),
    )
}

// ---------------------------------------------------------------------------
// 概览
// ---------------------------------------------------------------------------

@Composable
private fun OverviewScreen(
    state: VpnState,
    groups: List<ProxyGroupUi>,
    delays: Map<String, Long>,
    counts: ConfigCounts,
    activeNode: String,
    activeMember: ProxyMemberUi?,
    egress: EgressInfo?,
    egressLoading: Boolean,
    onRetryEgress: () -> Unit,
    modeIndex: Int,
    modeLabels: List<String>,
    onMode: (Int) -> Unit,
    onToggle: () -> Unit,
    activeSub: Subscription?,
    onOpenSubs: () -> Unit,
    onImportRemote: () -> Unit,
    onImportLocal: () -> Unit,
    onImportText: () -> Unit,
    onImportQr: () -> Unit,
    onOpenNodes: () -> Unit,
    onSelectMember: (ProxyMemberUi) -> Unit,
) {
    val group = groups.firstOrNull()
    // JNI 调用放 IO 线程做：之前 remember(state.running) 在主线程直调，
    // 每次连接/断开状态翻转都会在组合期同步跨一次 JNI，叠加开关动画直接掉帧。
    val dns by produceState(initialValue = "1.1.1.1", state.running) {
        value = withContext(Dispatchers.IO) {
            runCatching { Bridge.upstreamDNS().ifBlank { "1.1.1.1" } }.getOrDefault("1.1.1.1")
        }
    }
    // 订阅里常混进「剩余流量 / 套餐到期」这类账单条目，它们不是节点：
    // 既不该出现在列表里，也不该成为主卡标题。
    val latency = if (isInfoNode(activeNode)) 0L else (delays[activeNode] ?: activeMember?.delayMs ?: 0L)
    val nodeLabel = when {
        !state.running -> "直接连接"
        activeNode.isBlank() -> "直连"
        isInfoNode(activeNode) -> "自动选择中"
        else -> shortNodeName(activeNode)
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 96.dp),
    ) {
        item {
            Box(Modifier.padding(horizontal = 20.dp)) {
                OverviewTopBar(
                    subtitle = "${counts.proxies} 节点 · ${modeLabels.getOrNull(modeIndex) ?: "规则"}模式",
                    onImportRemote = onImportRemote,
                    onImportLocal = onImportLocal,
                    onImportText = onImportText,
                    onImportQr = onImportQr,
                )
            }
        }
        item {
            RevealBlock(delayMs = 0) {
                Box(Modifier.padding(horizontal = 20.dp)) {
                    HeroCard(
                        state = state,
                        groupName = stripEmoji(group?.name ?: if (state.running) "未配置策略组" else "尚未连接"),
                        nodeName = nodeLabel,
                        latencyMs = latency,
                        egress = egress,
                        egressLoading = egressLoading,
                        onRetryEgress = onRetryEgress,
                        onToggle = onToggle,
                        directMode = state.running && (
                            activeNode.equals("DIRECT", ignoreCase = true) ||
                                activeNode == "直连" ||
                                activeMember?.type?.lowercase(Locale.US) == "direct"
                            ),
                    )
                }
            }
        }
        item { Spacer(Modifier.height(16.dp)) }
        item {
            RevealBlock(delayMs = 70) {
                Box(Modifier.padding(horizontal = 20.dp)) {
                    ModeSegmented(index = modeIndex, labels = modeLabels, onSelect = onMode)
                }
            }
        }
        item { Spacer(Modifier.height(16.dp)) }
        item {
            RevealBlock(delayMs = 110) {
                Box(Modifier.padding(horizontal = 20.dp)) {
                    ActiveSubCard(sub = activeSub, onOpen = onOpenSubs)
                }
            }
        }
        item { Spacer(Modifier.height(12.dp)) }
        item {
            RevealBlock(delayMs = 130) {
                Box(Modifier.padding(horizontal = 20.dp)) {
                    ConfigPanel(counts = counts, dns = dns, onOpen = onOpenNodes)
                }
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
private fun OverviewTopBar(
    subtitle: String,
    onImportRemote: () -> Unit,
    onImportLocal: () -> Unit,
    onImportText: () -> Unit,
    onImportQr: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    Row(
        Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(top = 14.dp, bottom = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MascotAvatar(size = 44.dp, radius = 15.dp)
        Spacer(Modifier.width(11.dp))
        Column(Modifier.weight(1f)) {
            Text("SiphonGe", style = titleStyle())
            Spacer(Modifier.height(2.dp))
            Text(subtitle, style = metaStyle(Text3), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(12.dp))
        Box {
            val src = remember { MutableInteractionSource() }
            val pressed by src.collectIsPressedAsState()
            val bg by animateColorAsState(if (pressed || menuOpen) PinkSoft else Surface, tween(160), label = "addBg")
            Box(
                Modifier
                    .size(44.dp)
                    .drawBehind {
                        val o = 2.5.dp.toPx()
                        drawRoundRect(
                            color = Ink,
                            topLeft = Offset(0f, o),
                            size = size,
                            cornerRadius = CornerRadius(size.width / 2f, size.width / 2f),
                        )
                    }
                    .pressScale(src, 0.93f)
                    .clip(CircleShape)
                    .background(bg)
                    .border(2.dp, Ink, CircleShape)
                    .clickable(interactionSource = src, indication = null) { menuOpen = !menuOpen },
                contentAlignment = Alignment.Center,
            ) { AppIcon(if (menuOpen) IconKind.Close else IconKind.Plus, TextMain, 19.dp) }

            DropdownMenu(
                expanded = menuOpen,
                onDismissRequest = { menuOpen = false },
                offset = DpOffset((-4).dp, 6.dp),
                shape = RoundedCornerShape(20.dp),
                containerColor = Color.Transparent,
                tonalElevation = 0.dp,
                shadowElevation = 0.dp,
                modifier = Modifier.width(228.dp),
            ) {
                // 菜单外框交给贴纸卡自己画（墨描边 + 3dp 硬阴影），DropdownMenu 容器保持透明
                Column(
                    Modifier
                        .padding(start = 2.dp, top = 2.dp, end = 4.dp, bottom = 8.dp)
                        .fillMaxWidth()
                        .stickerPopup(20.dp)
                        .padding(vertical = 6.dp),
                ) {
                    ImportMenuItem(IconKind.Link, "订阅链接", "从远端地址拉取") {
                        menuOpen = false
                        onImportRemote()
                    }
                    ImportMenuItem(IconKind.FileDoc, ".yaml 文件", "从本地文件导入") {
                        menuOpen = false
                        onImportLocal()
                    }
                    ImportMenuItem(IconKind.Copy, "粘贴文本", "YAML / 分享链接 / Base64") {
                        menuOpen = false
                        onImportText()
                    }
                    ImportMenuItem(IconKind.QrCode, "扫码导入", "扫订阅二维码") {
                        menuOpen = false
                        onImportQr()
                    }
                }
            }
        }
    }
}

@Composable
private fun ImportMenuItem(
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

@Composable
private fun HeroCard(
    state: VpnState,
    groupName: String,
    nodeName: String,
    latencyMs: Long,
    egress: EgressInfo?,
    egressLoading: Boolean,
    onRetryEgress: () -> Unit,
    onToggle: () -> Unit,
    directMode: Boolean = false,
) {
    val connected = state.running
    val connecting = state.connecting
    val stopping = connected && !state.desiredRunning && !connecting
    // 开关跟随「用户意图」：点下断开立刻回弹，不再等内核慢吞吞吐完最后一口气
    val switchOn = state.desiredRunning || connecting
    val unauthorized = !connected && !connecting && state.lastError.startsWith("未授权")
    // 物理网络断开等待恢复：独立于“已连接/连接异常”，顶栏与详情统一为等待重连语义（BUG-13）
    val waitingNetwork = connected && state.networkWaiting && !stopping
    val statusText = when {
        connecting -> "连接中"
        unauthorized -> "未授权 VPN"
        stopping -> "正在断开"
        waitingNetwork -> "等待重连"
        connected && state.lastError.isNotBlank() -> "连接异常"
        connected -> "已连接"
        else -> "未连接"
    }
    val statusColor = when {
        waitingNetwork -> Amber
        connected && state.lastError.isNotBlank() -> Amber
        connected -> Green
        connecting -> Amber
        else -> Text3
    }
    val detail: Pair<String, Color>? = when {
        waitingNetwork -> SiphonVpnService.MSG_NETWORK_WAITING to Amber
        state.lastError.isNotBlank() -> state.lastError to Red
        connecting && state.message.isNotBlank() -> state.message to Amber
        connected && state.message.isNotBlank() && state.message != "运行中" -> state.message to Amber
        else -> null
    }

    // 采样在 SiphonApp 层维护（TrafficTrend），这里只消费，
    // 否则切到日志页再回来，整条曲线会从零重画
    // 实时速率不在这里订阅：交给下面的 RateRow 叶子节点，避免整张 HeroCard 每秒重组 5 次
    val downSamples = TrafficTrend.down
    val upSamples = TrafficTrend.up

    val cardBg by animateColorAsState(
        targetValue = if (connecting || waitingNetwork) AmberSoft.copy(alpha = 0.55f) else Surface,
        animationSpec = tween(420, easing = EaseOut),
        label = "heroBg",
    )
    val shape = RoundedCornerShape(24.dp)

    // ---- 状态机动效：连接成功吉祥物摇摆弹跳 + 卡片落位 pop；断开时轻轻回收 ----
    val mascotRot = remember { Animatable(0f) }
    val mascotScale = remember { Animatable(1f) }
    val cardPop = remember { Animatable(1f) }
    var wasConnected by remember { mutableStateOf(connected) }
    LaunchedEffect(connected) {
        if (connected && !wasConnected) {
            mascotScale.snapTo(1f)
            mascotRot.snapTo(0f)
            launch {
                mascotScale.animateTo(1.18f, tween(140, easing = PopIn))
                mascotScale.animateTo(1f, spring(dampingRatio = 0.46f, stiffness = 300f))
            }
            launch {
                mascotRot.animateTo(-11f, tween(90, easing = EaseOut))
                mascotRot.animateTo(8f, tween(130, easing = EaseOut))
                mascotRot.animateTo(-4f, tween(110, easing = EaseOut))
                mascotRot.animateTo(0f, spring(dampingRatio = 0.42f, stiffness = 260f))
            }
            cardPop.snapTo(1f)
            cardPop.animateTo(1.016f, tween(150, easing = PopIn))
            cardPop.animateTo(1f, spring(dampingRatio = 0.46f, stiffness = 300f))
        } else if (!connected && wasConnected) {
            launch { mascotRot.animateTo(0f, spring(dampingRatio = 0.6f, stiffness = 300f)) }
            cardPop.snapTo(0.986f)
            cardPop.animateTo(1f, spring(dampingRatio = 0.55f, stiffness = 320f))
        }
        wasConnected = connected
    }

    Column(Modifier.fillMaxWidth()) {
        Column(
            Modifier
                .fillMaxWidth()
                .graphicsLayer {
                    scaleX = cardPop.value
                    scaleY = cardPop.value
                }
                .drawBehind {
                    val o = 4.dp.toPx()
                    drawRoundRect(
                        color = Ink,
                        topLeft = Offset(0f, o),
                        size = size,
                        cornerRadius = CornerRadius(24.dp.toPx(), 24.dp.toPx()),
                    )
                }
                .clip(shape)
                .background(cardBg)
                .border(2.dp, Ink, shape)
                .padding(18.dp),
        ) {
            // ① 吉祥物 + 状态 + 时长 + 开关
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.graphicsLayer {
                        rotationZ = mascotRot.value
                        scaleX = mascotScale.value
                        scaleY = mascotScale.value
                    },
                ) { MascotAvatar(size = 44.dp, radius = 15.dp) }
                Spacer(Modifier.width(11.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        BreathingDot(statusColor, connected || connecting, size = 8.dp)
                        Spacer(Modifier.width(7.dp))
                        AnimatedContent(
                            targetState = statusText,
                            transitionSpec = {
                                (
                                    fadeIn(tween(180, easing = EaseOut)) +
                                        slideInVertically(tween(230, easing = PopIn)) { it / 2 }
                                    ).togetherWith(fadeOut(tween(110)))
                            },
                            label = "statusText",
                        ) { label ->
                            Text(
                                label,
                                color = when {
                                    waitingNetwork -> Amber
                                    connected -> Accent
                                    connecting -> Amber
                                    else -> Text2
                                },
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        if (connected && state.desiredRunning && !waitingNetwork) {
                            Spacer(Modifier.width(9.dp))
                            UptimeLabel(running = true)
                        }
                    }
                    if (!connected && !connecting) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            when {
                                unauthorized -> "点开关重试并允许 VPN 授权"
                                state.lastError.isNotBlank() -> "隧道未建立"
                                else -> "流量直连中 · 点开关接管"
                            },
                            style = metaStyle(if (unauthorized) Amber else Text3),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                IosSwitch(checked = switchOn, pending = connecting, onToggle = onToggle)
            }

            // 连接中：一条琥珀扫光在卡片内来回跑，明确告诉用户内核正在起
            AnimatedVisibility(
                visible = connecting,
                enter = fadeIn(tween(160, easing = EaseOut)) + expandVertically(tween(220, easing = EaseOut)),
                exit = fadeOut(tween(120)) + shrinkVertically(tween(180, easing = EaseOut)),
            ) {
                val sweep = androidx.compose.animation.core.rememberInfiniteTransition(label = "connSweep")
                val sx by sweep.animateFloat(
                    initialValue = -0.42f,
                    targetValue = 1.04f,
                    animationSpec = infiniteRepeatable(tween(1050, easing = LinearEasing)),
                    label = "connSweepX",
                )
                Box(
                    Modifier
                        .padding(top = 12.dp)
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(Surface3),
                ) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                translationX = sx * size.width
                                scaleX = 0.38f
                            }
                            .clip(RoundedCornerShape(3.dp))
                            .background(Amber),
                    )
                }
            }

            Spacer(Modifier.height(16.dp))

            // ② 当前出口：整张卡唯一的第一眼信息
            Text(
                if (connected) "出口节点 · $groupName" else "当前流量走向",
                style = metaStyle(Text3),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                AnimatedContent(
                    targetState = nodeName,
                    transitionSpec = {
                        (
                            fadeIn(tween(220, easing = EaseOut)) +
                                slideInVertically(tween(260, easing = EaseOut)) { it / 4 }
                            ).togetherWith(fadeOut(tween(140)))
                    },
                    label = "nodeName",
                    modifier = Modifier.weight(1f, fill = false),
                ) { name ->
                    Text(
                        name,
                        style = heroStyle(),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (latencyMs > 0) {
                    Spacer(Modifier.width(10.dp))
                    LatencyBadge(latencyMs)
                }
            }

            AnimatedVisibility(
                visible = detail != null,
                enter = fadeIn(tween(180, easing = EaseOut)) + slideInVertically(tween(200, easing = EaseOut)) { -it / 2 },
                exit = fadeOut(tween(140)),
            ) {
                detail?.let { d ->
                    Column {
                        Spacer(Modifier.height(10.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(5.dp).clip(CircleShape).background(d.second))
                            Spacer(Modifier.width(7.dp))
                            Text(
                                d.first,
                                color = d.second,
                                style = metaStyle(d.second),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(16.dp))

            // 出口 IP 画像：地址、机房/住宅属性、纯净度。只有隧道起来才有意义
            AnimatedVisibility(
                visible = connected && state.desiredRunning && !state.networkWaiting,
                enter = fadeIn(tween(220, easing = EaseOut)) +
                    expandVertically(tween(280, easing = EaseOut)),
                exit = fadeOut(tween(140)) + shrinkVertically(tween(200, easing = EaseOut)),
            ) {
                Column {
                    EgressBlock(egress, egressLoading, onRetryEgress, directMode)
                    Spacer(Modifier.height(16.dp))
                }
            }

            // ③④ 实时速率 + 走势：只有接了隧道才有意义，未连接时整块收起
            AnimatedVisibility(
                visible = (connected && state.desiredRunning) || connecting,
                enter = fadeIn(tween(220, easing = EaseOut)) +
                    expandVertically(tween(280, easing = EaseOut)),
                exit = fadeOut(tween(140)) + shrinkVertically(tween(200, easing = EaseOut)),
            ) {
                Column {
                    Spacer(Modifier.height(16.dp))
                    // 两侧各占一半：右半边靠右对齐，上传涨到三位数时也不会顶出卡片被裁掉
                    RateRow(connected)
                    Spacer(Modifier.height(6.dp))
                    Box(Modifier.fillMaxWidth().height(54.dp)) {
                        TrafficChart(
                            down = downSamples,
                            up = upSamples,
                            active = connected,
                            modifier = Modifier.fillMaxSize(),
                            bottomInset = 0.dp,
                        )
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
            Box(Modifier.fillMaxWidth().height(1.dp).background(Hairline))
            Spacer(Modifier.height(12.dp))

            // ⑤ 累计值（次要，降一级）
            Row(Modifier.fillMaxWidth()) {
                HeroMetric("累计下载", state.downBytes, Modifier.weight(1f))
                HeroMetric("累计上传", state.upBytes, Modifier.weight(1f))
                HeroMetric("连接数", state.activeConns, Modifier.weight(1f), isBytes = false)
            }
        }
    }
}

/** 实时速率叶子节点：自己订阅 5Hz 的 rates 流，重组范围只有这一行，不牵动整张 HeroCard。 */
@Composable
private fun RateRow(connected: Boolean) {
    val rates by VpnStateHolder.rates.collectAsStateWithLifecycle()
    Row(verticalAlignment = Alignment.Bottom) {
        Row(Modifier.weight(1f), verticalAlignment = Alignment.Bottom) {
            Text("↓", style = dataStyle(19, if (connected) Accent else Text3, FontWeight.Normal))
            Spacer(Modifier.width(6.dp))
            RollingNumber(
                text = if (connected) byteText(rates.downRate) + "/s" else "--",
                style = dataStyle(19, TextMain, FontWeight.Medium),
                color = if (connected) TextMain else Text3,
                fast = true,
            )
        }
        Row(
            Modifier.weight(1f),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.Bottom,
        ) {
            if (connected) {
                Text("↑ ", style = dataStyle(12, Text3, FontWeight.Normal))
                RollingNumber(
                    text = byteText(rates.upRate) + "/s",
                    style = dataStyle(12, Text2, FontWeight.Normal),
                    color = Text2,
                    fast = true,
                )
            }
        }
    }
}

@Composable
private fun EgressBlock(info: EgressInfo?, loading: Boolean, onRetry: () -> Unit, directMode: Boolean = false) {
    val purity = info?.purity ?: 0
    val purityColor = when {
        info == null -> Text3
        purity >= 85 -> Green
        purity >= 60 -> Amber
        else -> Red
    }
    val kindColor = if (info == null) Text3 else Text2
    val retrySource = remember { MutableInteractionSource() }
    val blockShape = RoundedCornerShape(16.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(blockShape)
            .background(Surface2)
            .border(1.5.dp, Ink.copy(alpha = 0.8f), blockShape)
            .then(
                if (info == null && !loading) {
                    Modifier.clickable(
                        interactionSource = retrySource,
                        indication = null,
                        onClick = onRetry,
                    )
                } else Modifier,
            )
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("出口 IP", style = metaStyle(Text3))
            Spacer(Modifier.weight(1f))
            if (info != null) {
                InlineTag(info.kind, kindColor)
                Spacer(Modifier.width(8.dp))
                Text(
                    "纯净度",
                    style = metaStyle(Text3),
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    "$purity%",
                    style = dataStyle(13, purityColor, FontWeight.SemiBold),
                    maxLines = 1,
                )
            } else if (!loading) {
                Text(if (directMode) "直连模式" else "点此重试", style = metaStyle(Text3))
            }
        }
        Spacer(Modifier.height(7.dp))
        Text(
            info?.ip ?: if (loading) "正在查询出口地址…" else if (directMode) "直连（未检测）" else "查询失败 · 出口未响应",
            style = dataStyle(19, if (info == null) Text3 else TextMain, FontWeight.Medium),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (info != null && info.place.isNotBlank()) {
            Spacer(Modifier.height(3.dp))
            Text(
                if (info.isp.isBlank()) info.place else "${info.place} · ${info.isp}",
                style = metaStyle(Text3),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(10.dp))
        // 纯净度条：改回单色墨条（语义色只留给数字），避免和延迟色抢语义
        Box(
            Modifier
                .fillMaxWidth()
                .height(5.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(Surface4),
        ) {
            Box(
                Modifier
                    .fillMaxWidth(if (info == null) 0f else (purity / 100f).coerceIn(0.02f, 1f))
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(3.dp))
                    .background(if (info == null) Surface4 else Ink),
            )
        }
    }
}

@Composable
private fun InlineTag(text: String, tint: Color) {
    val shape = RoundedCornerShape(8.dp)
    Box(
        Modifier
            .clip(shape)
            .background(Surface3)
            .border(1.dp, Ink.copy(alpha = 0.45f), shape)
            .padding(horizontal = 7.dp, vertical = 3.dp),
    ) {
        Text(text, color = tint, fontSize = 11.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun HeroMetric(
    label: String,
    value: Long,
    modifier: Modifier = Modifier,
    isBytes: Boolean = true,
) {
    val prev = remember { mutableStateOf(value) }
    val flash = remember { Animatable(0f) }
    LaunchedEffect(value) {
        if (value > prev.value) {
            flash.snapTo(1f)
            flash.animateTo(0f, tween(760, easing = EaseOut))
        }
        prev.value = value
    }
    val c = lerp(TextMain, Accent, flash.value * 0.9f)
    Column(modifier.padding(end = 8.dp)) {
        Text(label, style = metaStyle(Text3))
        Spacer(Modifier.height(4.dp))
        RollingNumber(
            // 累计值去掉单位间空格，三列等宽时才不会互相顶到一起
            text = if (isBytes) byteText(value).replace(" ", "") else value.toString(),
            style = dataStyle(17, c, FontWeight.Medium),
            color = c,
        )
    }
}

/**
 * 曲线采样窗口。
 *
 * 之前它挂在 HeroCard 内部的 remember 上，切到日志/设置页时 HeroCard 会被
 * AnimatedContent 移出组合树，remember 跟着一起销毁，切回来曲线就从零重画了。
 * 挪到 App 层这个进程级单例后，只要内核还在跑，采样就一直连续。
 */
private object TrafficTrend {
    const val N = 28

    var down by mutableStateOf(List(N) { 0f })
    var up by mutableStateOf(List(N) { 0f })
    var lastTick = 0L

    fun reset() {
        down = List(N) { 0f }
        up = List(N) { 0f }
        lastTick = 0L
    }

    /** 一次统计周期结束：窗口左移一格，右端补一个 EMA 平滑后的采样点。 */
    fun push(rawDown: Float, rawUp: Float, gap: Int) {
        var d = down
        var u = up
        // 统计停摆时 tick 会跳号：补几帧缓降，绝不用 0 填坑，避免曲线被拦腰截断
        if (lastTick > 0L && gap in 2..8) {
            repeat(gap - 1) {
                d = d.drop(1) + (d.lastOrNull() ?: 0f) * 0.6f
                u = u.drop(1) + (u.lastOrNull() ?: 0f) * 0.6f
            }
        }
        val prevDown = d.lastOrNull() ?: 0f
        d = d.drop(1) + (if (rawDown <= 0f) prevDown * 0.5f else prevDown * 0.28f + rawDown * 0.72f)
        val prevUp = u.lastOrNull() ?: 0f
        u = u.drop(1) + (if (rawUp <= 0f) prevUp * 0.5f else prevUp * 0.28f + rawUp * 0.72f)
        down = d
        up = u
    }
}

/**
 * 一段走势的量程：只取窗口峰值再留 15% 余量，并设一个下限。
 *
 * 这里特意不用均值兜底——均值随窗口滑动每帧都在微变，
 * 量程跟着微变会让整条曲线持续纵向"呼吸"，看起来就是抖。
 * 峰值则是阶跃变化的，配合下面的"升快降慢"就能稳住。
 */
private fun chartPeakOf(values: List<Float>, floor: Float): Float {
    val mx = values.maxOrNull() ?: 0f
    return max(mx * 1.15f, floor)
}

@Composable
private fun TrafficChart(
    down: List<Float>,
    up: List<Float>,
    active: Boolean,
    modifier: Modifier = Modifier,
    bottomInset: Dp = 0.dp,
) {
    // 采样窗口每 tick 整体左移一格、右侧补一个新点。
    // 关键：不做逐点插值。相邻两帧的同一下标其实是不同采样点，
    // 插值会让 28 个点同时往左爬、形状互相拉扯，看起来就是在抖。
    // 改成真正的横向滚动——整条曲线先摆到"上一格"的位置，再滑回来；
    // 数据本身也正好左移了一格，两者抵消，曲线形状全程冻结，只做平移。
    //
    // 偏移量完全由时钟推进，不再用 Animatable + remember(down)：
    // 那种写法每个 tick 都会重建一个 Animatable(1f)，动画跑到一半就被腰斩；
    // 而 scheduleAtFixedRate 在 Android 上本来就不精确（GC、JNI 都会让周期抖动）。
    //
    // 起点用 remember(down) 同步取 —— 这点很关键：
    // 换成 LaunchedEffect(down) 的话，它要等这一帧画完才跑，
    // 于是每格末尾会先按旧起点算出一个已经归零的偏移、再猛地弹回 1，
    // 就是左侧填满、右侧进新点时看到的那两下顿挫。
    val tickAt = remember(down) { System.nanoTime() }
    var prevTickAt by remember { mutableLongStateOf(0L) }
    var tickGap by remember { mutableFloatStateOf(1f) }
    val slideNow = remember { mutableFloatStateOf(0f) }
    SideEffect {
        if (tickAt != prevTickAt) {
            if (prevTickAt != 0L) {
                val measured = (tickAt - prevTickAt) / 1_000_000_000f
                // 只接受合理区间，避免统计停摆补帧后的异常间隔把滚动速度带偏
                if (measured in 0.35f..2.5f) tickGap = measured
            }
            prevTickAt = tickAt
            // 新数据的这一帧必须立刻站到"上一格"，不能等下一帧 withFrameNanos 再算：
            // 否则这一帧会拿上一轮归零的偏移去画已经左移过的数据，曲线先左跳一格再弹回来。
            slideNow.floatValue = 1f
        }
    }
    val tickAtNow = rememberUpdatedState(tickAt)
    LaunchedEffect(Unit) {
        while (true) {
            withFrameNanos { frameNs ->
                val dt = (frameNs - tickAtNow.value) / 1_000_000_000f
                val next = (1f - dt / tickGap).coerceIn(0f, 1f)
                if (next != slideNow.floatValue) slideNow.floatValue = next
            }
        }
    }
    val peakDownTarget = remember(down) { chartPeakOf(down, 1024f) }
    val peakUpTarget = remember(up) { chartPeakOf(up, 48f) }
    val peakDownAnim = remember { Animatable(1024f) }
    val peakUpAnim = remember { Animatable(48f) }
    // 量程升要快，否则突然来一波大流量会把峰削平；
    // 降要慢，否则尖峰滑出窗口时整条曲线会跟着纵向缩一下。
    // 上升也别太快：曲线生长期峰值每秒抬一次，200ms 会变成一格一格地弹。
    LaunchedEffect(peakDownTarget) {
        val growing = peakDownTarget > peakDownAnim.value
        peakDownAnim.animateTo(peakDownTarget, tween(if (growing) 420 else 2200, easing = EaseOut))
    }
    LaunchedEffect(peakUpTarget) {
        val growing = peakUpTarget > peakUpAnim.value
        peakUpAnim.animateTo(peakUpTarget, tween(if (growing) 420 else 2200, easing = EaseOut))
    }
    val peakDown = peakDownAnim.value
    val peakUp = peakUpAnim.value
    Canvas(modifier) {
        val n = down.size
        if (n < 2) return@Canvas
        val w = size.width
        val h = size.height
        val padTop = 8.dp.toPx()
        val baseY = h - 2.dp.toPx() - bottomInset.toPx()
        val span = baseY - padTop

        // slide 从 1 走到 0：起步时整条曲线停在上一格，收尾时归位到当前格
        val slideV = slideNow.floatValue
        fun xAt(i: Int) = w * (i + slideV) / (n - 1).toFloat()

        // 一条 Catmull-Rom 转贝塞尔的平滑器，上下行共用同一套插值，
        // 保证两条线的曲率语言完全一致，只是量程与线型不同。
        fun pathOf(values: FloatArray, peak: Float): Path {
            fun yAt(i: Int) = baseY - (values[i] / peak).coerceIn(0f, 1f) * span
            val p = Path()
            p.moveTo(xAt(0), yAt(0))
            for (i in 0 until n - 1) {
                val p0x = xAt(max(i - 1, 0)); val p0y = yAt(max(i - 1, 0))
                val p1x = xAt(i); val p1y = yAt(i)
                val p2x = xAt(i + 1); val p2y = yAt(i + 1)
                val p3x = xAt(minOf(i + 2, n - 1)); val p3y = yAt(minOf(i + 2, n - 1))
                p.cubicTo(
                    p1x + (p2x - p0x) / 6f, p1y + (p2y - p0y) / 6f,
                    p2x - (p3x - p1x) / 6f, p2y - (p3y - p1y) / 6f,
                    p2x, p2y,
                )
            }
            return p
        }

        val downVals = down.toFloatArray()
        val upVals = up.toFloatArray()
        val hasData = active && (downVals.any { it > 0.5f } || upVals.any { it > 0.5f })

        // 基线 + 量程刻度：三条极淡虚线，给曲线一个参考系
        if (hasData) {
            drawLine(HairlineStrong, Offset(0f, baseY), Offset(w, baseY), strokeWidth = 1.dp.toPx())
            repeat(3) { k ->
                val y = baseY - span * (k + 1) / 4f
                drawLine(
                    color = Color.Black.copy(alpha = 0.07f),
                    start = Offset(0f, y),
                    end = Offset(w, y),
                    strokeWidth = 1.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 7.dp.toPx())),
                )
            }
        }

        if (!hasData) {
            // 没有流量时不画一条看不见的平线，改成区间的虚线占位，明确告诉用户「这里会有走势」
            val midY = (baseY + padTop) / 2f
            drawLine(
                color = Text3.copy(alpha = 0.22f),
                start = Offset(0f, midY),
                end = Offset(w, midY),
                strokeWidth = 1.2.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 6.dp.toPx()), 0f),
            )
            return@Canvas
        }

        val downPath = pathOf(downVals, peakDown)
        val upPath = pathOf(upVals, peakUp)

        // 下行：实线 + 贴着曲线往下铺的一层同色渐变
        val fill = Path().apply {
            addPath(downPath)
            lineTo(xAt(n - 1), baseY)
            lineTo(xAt(0), baseY)
            close()
        }
        drawPath(
            fill,
            brush = Brush.verticalGradient(
                0f to Ink.copy(alpha = 0.18f),
                1f to Color.Transparent,
            ),
        )

        // 上行：细一档的虚线压在下行下面，只交代趋势，不抢主线
        drawPath(
            upPath,
            color = Text2.copy(alpha = 0.55f),
            style = Stroke(
                width = 1.6.dp.toPx(),
                cap = StrokeCap.Round,
                join = StrokeJoin.Round,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx())),
            ),
        )
        drawPath(
            downPath,
            color = Ink,
            style = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
        )

        // 末端：上行一枚小灰点，下行白点压黑晕 + 一条垂到基线的虚线
        // 用 xAt(n-1) 而不是画布右边缘——滚动过程中新点要从右侧滑进来
        val lastX = xAt(n - 1)
        val upLastY = baseY - (upVals[n - 1] / peakUp).coerceIn(0f, 1f) * span
        drawCircle(Text2.copy(alpha = 0.20f), radius = 4.dp.toPx(), center = Offset(lastX, upLastY))
        drawCircle(Text2, radius = 1.6.dp.toPx(), center = Offset(lastX, upLastY))

        val downLastY = baseY - (downVals[n - 1] / peakDown).coerceIn(0f, 1f) * span
        drawLine(
            color = Ink.copy(alpha = 0.16f),
            start = Offset(lastX, downLastY),
            end = Offset(lastX, baseY),
            strokeWidth = 1.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(2.dp.toPx(), 4.dp.toPx())),
        )
        drawCircle(Ink.copy(alpha = 0.22f), radius = 6.dp.toPx(), center = Offset(lastX, downLastY))
        drawCircle(Color.White, radius = 2.4.dp.toPx(), center = Offset(lastX, downLastY))
    }
}

/**
 * 贴纸风格主开关（mobile-advanced-interaction：Drag Stretch + 提交阈值 OR 判定 + 完成反馈）：
 * - 点按：按下先蓄力挤压，松手弹簧落位；开态拇指描出对勾，OFF→ON 上升沿从拇指弹出一圈粉色波纹。
 * - 横向拖拽：拇指 1:1 跟手 + 速度驱动拉伸形变（横向拉长、纵向按体积守恒压扁），
 *   松手按「行程 ≥ 45% 或 速度 ≥ 500px/s」提交（OR），否则弹簧弹回原位。
 * - 连接中（pending）：轨道转琥珀、拇指呼吸脉冲。
 * - 所有动画只写 graphicsLayer / draw，手指拖动期间不做任何重新测量，避免掉帧。
 */
@Composable
private fun IosSwitch(checked: Boolean, pending: Boolean = false, onToggle: () -> Unit) {
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val maxTravel = 22f // dp：58 - 4*2 - 28
    val pos = remember { Animatable(if (checked) maxTravel else 0f) }
    val stretch = remember { Animatable(0f) }
    val ripple = remember { Animatable(0f) }
    val check = remember { Animatable(0f) }
    var pressedLocal by remember { mutableStateOf(false) }
    var dragging by remember { mutableStateOf(false) }
    // 拖动期拇指位置直接跟手（无过渡、只写状态不重测）；非拖动期由 pos 弹簧驱动
    var dragPos by remember { mutableStateOf<Float?>(null) }
    var dragStretch by remember { mutableFloatStateOf(0f) }
    var wasChecked by remember { mutableStateOf(checked) }
    // pointerInput(Unit) 的手势协程不随重组重启：用 rememberUpdatedState 读最新的 checked / onToggle，
    // 否则拖拽提交会按首次组合时的旧状态做方向判断（拖了却切反 / 不切换）
    val checkedNow = rememberUpdatedState(checked)
    val toggleNow = rememberUpdatedState(onToggle)

    // 非拖拽时：checked 变化驱动拇指弹簧落位（允许一次轻微过冲）
    LaunchedEffect(checked, dragging) {
        if (dragging) return@LaunchedEffect
        val target = if (checked) maxTravel else 0f
        if (abs(pos.value - target) > 0.01f) {
            pos.animateTo(target, spring(dampingRatio = 0.56f, stiffness = 340f))
        }
    }
    // OFF→ON 上升沿：对勾描出 + 波纹扩散；断开时收起对勾
    LaunchedEffect(checked) {
        if (checked && !wasChecked) {
            check.snapTo(0f)
            ripple.snapTo(0f)
            launch { check.animateTo(1f, tween(220, easing = PopIn)) }
            launch { ripple.animateTo(1f, tween(560, easing = EaseOut)) }
        } else if (!checked) {
            check.snapTo(0f)
        }
        wasChecked = checked
    }
    // 按压蓄力：没开的时候按住先把拇指压扁一点，给「按得动」的预期
    LaunchedEffect(pressedLocal, dragging) {
        if (!dragging) {
            if (pressedLocal && !checked) {
                stretch.animateTo(0.08f, spring(dampingRatio = 0.7f, stiffness = 640f))
            } else if (!pressedLocal) {
                stretch.animateTo(0f, spring(dampingRatio = 0.52f, stiffness = 420f))
            }
        }
    }

    val pressS by animateFloatAsState(
        targetValue = if (pressedLocal || dragging) 0.95f else 1f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = 520f),
        label = "swPress",
    )
    val track by animateColorAsState(
        targetValue = when {
            pending && !checked -> AmberSoft
            checked -> Pink
            else -> Surface3
        },
        animationSpec = tween(220, easing = EaseOut),
        label = "track",
    )
    val thumbColor by animateColorAsState(
        targetValue = if (checked) Surface else Surface2,
        animationSpec = tween(220, easing = EaseOut),
        label = "thumbColor",
    )
    // 只有「连接中且尚未亮起」时才挂无限呼吸动画；rememberInfiniteTransition 一旦组合就会永久每帧推进，
// 常驻挂在这里会让整个开关在空闲/已连接时也 60fps 持续重绘。
val pendingPulse = if (pending && !checked) {
        val breath = androidx.compose.animation.core.rememberInfiniteTransition(label = "pendingBreath")
        val v by breath.animateFloat(
            initialValue = 0.84f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(520, easing = EaseOut), RepeatMode.Reverse),
            label = "pendingPulse",
        )
        v
    } else 1f
    val pill = RoundedCornerShape(20.dp)
    val thumbShape = RoundedCornerShape(13.dp)
    val slop = with(density) { 6.dp.toPx() }

    Box(
        Modifier
            .size(width = 58.dp, height = 38.dp)
            .graphicsLayer {
                scaleX = pressS
                scaleY = 1f - (1f - pressS) * 1.35f
            }
            .clip(pill)
            .background(track)
            .border(2.dp, Ink, pill)
            .drawBehind {
                // 连接成功波纹：从拇指中心扩散的粉色描边圆环（超出开关边界的部分照常露出，不裁剪）
                val p = ripple.value
                if (p > 0f && p < 1f) {
                    val cx = (18f + (dragPos ?: pos.value)).dp.toPx()
                    val cy = size.height / 2f
                    drawCircle(
                        color = PinkDeep.copy(alpha = 0.5f * (1f - p)),
                        radius = 15.dp.toPx() + 23.dp.toPx() * p,
                        center = Offset(cx, cy),
                        style = Stroke(width = 2.4.dp.toPx()),
                    )
                }
            }
            .pointerInput(Unit) {
                val tracker = VelocityTracker()
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    pressedLocal = true
                    tracker.resetTracking()
                    tracker.addPosition(down.uptimeMillis, down.position)
                    var totalDx = 0f
                    var draggingNow = false
                    var dragStartDp = pos.value
                    while (true) {
                        val ev = awaitPointerEvent()
                        val change = ev.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) {
                            pressedLocal = false
                            if (draggingNow) {
                                val vx = tracker.calculateVelocity().x
                                val progress = ((dragPos ?: pos.value) / maxTravel).coerceIn(0f, 1f)
                                val curChecked = checkedNow.value
                                val wantOn = !curChecked
                                // 行程 45% 或速度 500px/s，满足其一即提交（OR）
                                val commit = if (wantOn) {
                                    progress >= 0.45f || vx >= 500f
                                } else {
                                    progress <= 0.55f || vx <= -500f
                                }
                                if (commit) {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    toggleNow.value()
                                }
                                val target = if (commit) (if (wantOn) maxTravel else 0f) else (if (curChecked) maxTravel else 0f)
                                val from = dragPos ?: pos.value
                                dragStretch = 0f
                                scope.launch {
                                    pos.snapTo(from)
                                    dragPos = null
                                    pos.animateTo(target, spring(dampingRatio = 0.56f, stiffness = 340f))
                                    stretch.snapTo(0f)
                                    dragging = false
                                }
                            } else if (!change.isConsumed) {
                                // 点按：立刻切换，拇指动画交给 checked 的 LaunchedEffect
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                toggleNow.value()
                            }
                            break
                        }
                        val dx = change.position.x - change.previousPosition.x
                        tracker.addPosition(change.uptimeMillis, change.position)
                        totalDx += dx
                        if (!draggingNow && abs(totalDx) > slop) {
                            draggingNow = true
                            dragging = true
                            dragStartDp = pos.value
                            dragPos = dragStartDp
                        }
                        if (draggingNow) {
                            change.consume()
                            val cur = dragPos ?: dragStartDp
                            dragPos = (cur + dx / density.density).coerceIn(0f, maxTravel)
                            // Drag Stretch：速度越快拉得越长（上限 0.18），方向跟随拖动方向
                            val v = tracker.calculateVelocity().x
                            val s = (abs(v) * 0.00022f).coerceIn(0f, 0.18f)
                            dragStretch = if (v >= 0f) s else -s
                        }
                    }
                }
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            Modifier
                .graphicsLayer {
                    val cur = dragPos ?: pos.value
                    val st = if (dragPos != null) dragStretch else stretch.value
                    translationX = (4f + cur).dp.toPx()
                    scaleX = 1f + st
                    scaleY = (1f - abs(st) * 0.45f) * pendingPulse
                }
                .size(width = 28.dp, height = 26.dp)
                .clip(thumbShape)
                .background(thumbColor)
                .border(1.5.dp, Ink, thumbShape),
            contentAlignment = Alignment.Center,
        ) {
            if (check.value > 0.01f) {
                AnimatedCheck(progress = check.value, color = Ink, size = 13.dp)
            }
        }
    }
}

@Composable
private fun ModeSegmented(
    index: Int,
    labels: List<String>,
    onSelect: (Int) -> Unit,
) {
    val segShape = RoundedCornerShape(22.dp)
    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .height(50.dp)
            .drawBehind {
                val o = 2.5.dp.toPx()
                drawRoundRect(
                    color = Ink,
                    topLeft = Offset(0f, o),
                    size = size,
                    cornerRadius = CornerRadius(22.dp.toPx(), 22.dp.toPx()),
                )
            }
            .clip(segShape)
            .background(Surface)
            .border(2.dp, Ink, segShape)
            .padding(4.dp),
    ) {
        val segW = maxWidth / labels.size
        val x by animateDpAsState(
            targetValue = segW * index,
            animationSpec = spring(dampingRatio = 0.7f, stiffness = 420f),
            label = "modeIndicator",
        )
        // Radio Migrate + Drag Stretch：换挡瞬间指示块横向拉长、纵向压扁，落位时弹簧回弹
        val stretch = remember { Animatable(0f) }
        var segFirst by remember { mutableStateOf(true) }
        LaunchedEffect(index) {
            if (segFirst) {
                segFirst = false
                return@LaunchedEffect
            }
            stretch.snapTo(0.22f)
            stretch.animateTo(0f, spring(dampingRatio = 0.42f, stiffness = 300f))
        }
        Box(
            Modifier
                .width(segW)
                .fillMaxHeight()
                .graphicsLayer {
                    translationX = x.toPx()
                    scaleX = 1f + stretch.value
                    scaleY = 1f - stretch.value * 0.42f
                }
                .clip(RoundedCornerShape(16.dp))
                .background(Ink),
        )
        Row(Modifier.fillMaxSize()) {
            labels.forEachIndexed { i, label ->
                val active = i == index
                val color by animateColorAsState(
                    targetValue = if (active) OnInk else Text2,
                    animationSpec = tween(180, easing = EaseOut),
                    label = "modeColor",
                )
                val segSrc = remember { MutableInteractionSource() }
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .pressScale(segSrc, 0.93f)
                        .clickable(
                            interactionSource = segSrc,
                            indication = null,
                        ) { onSelect(i) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        label,
                        color = color,
                        fontSize = 15.sp,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                    )
                }
            }
        }
    }
}

@Composable
private fun KindTag(text: String) {
    val shape = RoundedCornerShape(8.dp)
    Box(
        Modifier
            .clip(shape)
            .background(Surface3)
            .border(1.dp, Ink.copy(alpha = 0.35f), shape)
            .padding(horizontal = 7.dp, vertical = 3.dp),
    ) { Text(text, style = metaMedium(Text2)) }
}

@Composable
private fun ActiveSubCard(sub: Subscription?, onOpen: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    Column(
        Modifier
            .fillMaxWidth()
            .surfaceCard(22.dp, Surface)
            .pressScale(src, 0.985f)
            .clickable(interactionSource = src, indication = null, onClick = onOpen),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("当前订阅", style = sectionStyle())
            Spacer(Modifier.weight(1f))
            Row(
                Modifier.padding(horizontal = 8.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("切换", style = metaMedium(Text2))
                Spacer(Modifier.width(2.dp))
                AppIcon(IconKind.ChevronRight, Text3, 14.dp)
            }
        }
        if (sub == null) {
            Text(
                "还没有选中的订阅，点右上角 + 导入",
                style = metaStyle(Text3),
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            )
        } else {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Surface2),
                    contentAlignment = Alignment.Center,
                ) {
                    AppIcon(
                        if (sub.kind == SubscriptionStore.KIND_REMOTE) IconKind.Link else IconKind.FileDoc,
                        TextMain,
                        17.dp,
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        sub.name,
                        style = dataStyle(15, TextMain, FontWeight.Medium),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (sub.desc.isNotBlank()) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            sub.desc,
                            style = metaStyle(Text3),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                KindTag(if (sub.kind == SubscriptionStore.KIND_REMOTE) "远端" else "本地")
            }
            Spacer(Modifier.height(8.dp))
            Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(1.dp).background(Hairline))
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("${sub.proxies} 节点 · ${sub.intervalLabel()}", style = metaStyle(Text2))
                Spacer(Modifier.weight(1f))
                Text("更新于 ${sub.updatedLabel()}", style = metaStyle(Text3))
            }
        }
    }
}

@Composable
private fun ConfigPanel(
    counts: ConfigCounts,
    dns: String,
    onOpen: () -> Unit,
) {
    val cardSrc = remember { MutableInteractionSource() }
    Column(
        Modifier
            .fillMaxWidth()
            .surfaceCard(22.dp, Surface)
            .pressScale(cardSrc, 0.985f)
            .clickable(interactionSource = cardSrc, indication = null, onClick = onOpen),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("运行配置", style = sectionStyle())
            Spacer(Modifier.weight(1f))
            Row(
                Modifier.padding(horizontal = 8.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("节点", style = metaMedium(Text2))
                Spacer(Modifier.width(2.dp))
                AppIcon(IconKind.ChevronRight, Text3, 14.dp)
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
            StatCell("节点", counts.proxies.toString(), Modifier.weight(1f))
            StatCell("分组", counts.groups.toString(), Modifier.weight(1f))
            StatCell("规则", counts.rules.toString(), Modifier.weight(1f))
        }
        Spacer(Modifier.height(12.dp))
        Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(1.dp).background(Hairline))
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("上游 DNS", style = metaStyle(Text3))
                Spacer(Modifier.height(3.dp))
                Text(
                    dns,
                    style = dataStyle(if (dns.length > 13) 12 else 13, TextMain, FontWeight.Medium),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text("FakeIP", style = metaStyle(Text3))
                Spacer(Modifier.height(3.dp))
                Text(compactCidr(counts.fakeIp), style = dataStyle(12, Text2, FontWeight.Normal))
            }
        }
    }
}

@Composable
private fun StatCell(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(label, style = metaStyle(Text3))
        Spacer(Modifier.height(4.dp))
        RollingNumber(text = value, style = dataStyle(19, TextMain, FontWeight.Medium))
    }
}

@Composable
private fun ScreenHeader(
    title: String,
    subtitle: String,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    Row(
        Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(top = 20.dp, bottom = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = titleStyle())
            Spacer(Modifier.height(4.dp))
            Text(subtitle, style = metaStyle(Text3), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        trailing()
    }
}

@Composable
private fun TestButton(testing: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    val pulse = androidx.compose.animation.core.rememberInfiniteTransition(label = "test")
    val alpha by pulse.animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(600), RepeatMode.Reverse),
        label = "testAlpha",
    )
    Row(
        Modifier
            .height(42.dp)
            .pressScale(src, if (enabled) 0.95f else 1f)
            .clip(RoundedCornerShape(21.dp))
            .background(Surface)
            .border(1.5.dp, Ink, RoundedCornerShape(21.dp))
            .clickable(interactionSource = src, indication = null, enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (testing) {
            Box(Modifier.size(7.dp).graphicsLayer { this.alpha = alpha }.clip(CircleShape).background(Amber))
            Spacer(Modifier.width(6.dp))
            Text("测速中 · 取消", style = metaMedium(Amber))
        } else {
            AppIcon(IconKind.Pulse, if (enabled) Text2 else Text3, 16.dp)
            Spacer(Modifier.width(6.dp))
            Text("测速", style = metaMedium(if (enabled) TextMain else Text3))
        }
    }
}

@Composable
private fun FilterChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    val bg by animateColorAsState(
        targetValue = if (selected) Ink else Surface,
        animationSpec = tween(190, easing = EaseOut),
        label = "chipBg",
    )
    val fg by animateColorAsState(
        targetValue = if (selected) OnInk else Text2,
        animationSpec = tween(190, easing = EaseOut),
        label = "chipFg",
    )
    Box(
        Modifier
            .height(36.dp)
            .pressScale(src, 0.95f)
            .clip(RoundedCornerShape(18.dp))
            .background(bg)
            .border(1.5.dp, Ink, RoundedCornerShape(18.dp))
            .clickable(interactionSource = src, indication = null, onClick = onClick)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = fg,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
        )
    }
}

@Composable
private fun SearchField(query: String, onQueryChange: (String) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(46.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(Surface)
            .border(2.dp, Ink, RoundedCornerShape(18.dp))
            .padding(start = 14.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppIcon(IconKind.Search, Text2, 18.dp)
        Spacer(Modifier.width(8.dp))
        Box(Modifier.weight(1f)) {
            if (query.isEmpty()) {
                Text("搜索节点或协议", color = Text3, style = bodyStyle(Text3))
            }
            BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                singleLine = true,
                textStyle = bodyStyle(TextMain),
                cursorBrush = SolidColor(Accent),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (query.isNotEmpty()) {
            val src = remember { MutableInteractionSource() }
            Box(
                Modifier
                    .height(34.dp)
                    .pressScale(src, 0.93f)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(interactionSource = src, indication = null) { onQueryChange("") }
                    .padding(horizontal = 8.dp),
                contentAlignment = Alignment.Center,
            ) { Text("清空", style = metaMedium(Text2)) }
        }
    }
}

@Composable
private fun NodeRow(
    name: String,
    type: String,
    delayMs: Long,
    selected: Boolean,
    pending: Boolean,
    failed: Boolean = false,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val bg by animateColorAsState(
        targetValue = when {
            selected -> Ink
            pressed && enabled -> Surface2
            else -> Color.Transparent
        },
        animationSpec = tween(190, easing = EaseOut),
        label = "rowBg",
    )
    val fg by animateColorAsState(
        targetValue = when {
            selected -> OnInk
            enabled -> TextMain
            else -> Text3
        },
        animationSpec = tween(180, easing = EaseOut),
        label = "rowFg",
    )
    val subFg by animateColorAsState(
        targetValue = if (selected) OnInkMuted else Text3,
        animationSpec = tween(180, easing = EaseOut),
        label = "rowSub",
    )
    val pulse = androidx.compose.animation.core.rememberInfiniteTransition(label = "nodePending")
    val pendingAlpha by pulse.animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(650), RepeatMode.Reverse),
        label = "pendingAlpha",
    )
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 60.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(bg)
            .clickable(interactionSource = src, indication = null, enabled = enabled) {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                onClick()
            }
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                name,
                color = fg,
                fontSize = 14.sp,
                lineHeight = 19.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(typeLabel(type), style = metaStyle(subFg), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(10.dp))
        // 延迟列固定宽度右对齐：长节点名先省略，不许把数字挤到脸上
        Box(Modifier.widthIn(min = 76.dp), contentAlignment = Alignment.CenterEnd) {
            if (pending) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(6.dp)
                            .graphicsLayer { alpha = pendingAlpha }
                            .clip(CircleShape)
                            .background(if (selected) AmberInk else Amber),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("测速中", style = metaStyle(if (selected) OnInkMuted else Amber))
                }
            } else if (failed) {
                // 单个节点测完就出结论，失败的立刻标「超时」，不再挂着「测速中」
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(if (selected) OnInkMuted.copy(alpha = 0.45f) else Text3),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("超时", style = metaStyle(if (selected) OnInkMuted.copy(alpha = 0.6f) else Text3))
                }
            } else {
                val latColor = when {
                    selected -> if (delayMs <= 0L) OnInkMuted else delayColor(delayMs, onInk = true)
                    delayMs <= 0L -> subFg
                    else -> delayColor(delayMs)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(6.dp).clip(CircleShape).background(latColor))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        if (delayMs > 0) "$delayMs ms" else "--",
                        style = dataStyle(12, latColor, FontWeight.Normal),
                        maxLines = 1,
                    )
                }
            }
        }
        AnimatedVisibility(
            visible = selected,
            enter = fadeIn(tween(180, easing = EaseOut)) +
                scaleIn(initialScale = 0.5f, animationSpec = spring(dampingRatio = 0.66f, stiffness = 520f)),
            exit = fadeOut(tween(120)) + scaleOut(targetScale = 0.7f, animationSpec = tween(120)),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.width(8.dp))
                AppIcon(IconKind.Check, OnInk, 16.dp, 2.4.dp)
            }
        }
    }
}

@Composable
private fun EmptyState(
    title: String,
    body: String,
    actionLabel: String,
    onAction: () -> Unit,
    icon: IconKind = IconKind.Server,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .surfaceCard(20.dp, Surface)
            .padding(20.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            MascotAvatar(size = 54.dp, radius = 17.dp)
            Spacer(Modifier.width(10.dp))
            PawPrint(size = 22.dp, modifier = Modifier.padding(top = 14.dp))
            PawPrint(size = 14.dp, color = Color(0xFFD5DBE8), modifier = Modifier.padding(top = 30.dp))
        }
        Spacer(Modifier.height(16.dp))
        Text(title, style = sectionStyle())
        Spacer(Modifier.height(6.dp))
        Text(body, style = bodyStyle(Text2))
        Spacer(Modifier.height(18.dp))
        val src = remember { MutableInteractionSource() }
        Box(
            Modifier
                .height(40.dp)
                .pressScale(src, 0.95f)
                .clip(RoundedCornerShape(20.dp))
                .background(Ink)
                .border(1.5.dp, Ink, RoundedCornerShape(20.dp))
                .clickable(interactionSource = src, indication = null, onClick = onAction)
                .padding(horizontal = 18.dp),
            contentAlignment = Alignment.Center,
        ) { Text(actionLabel, color = OnInk, style = bodyMedium(OnInk)) }
    }
}

// ---------------------------------------------------------------------------
// 日志
// ---------------------------------------------------------------------------

@Composable
private fun LogsScreen(state: VpnState, onToast: (String) -> Unit) {
    var logs by remember { mutableStateOf<List<LogLine>>(emptyList()) }
    var tick by remember { mutableIntStateOf(0) }
    var filter by remember { mutableStateOf("all") }
    val context = LocalContext.current

    LaunchedEffect(tick) {
        logs = withContext(Dispatchers.IO) {
            runCatching { parseLogs(Bridge.logsJSON(160)) }.getOrDefault(emptyList())
        }
    }
    LaunchedEffect(Unit) {
        while (true) { delay(1500); tick++ }
    }

    val counts = remember(logs) {
        mapOf(
            "all" to logs.size,
            "info" to logs.count { it.level == "info" },
            "warning" to logs.count { it.level == "warning" },
            "error" to logs.count { it.level == "error" },
        )
    }
    val filtered = remember(logs, filter) {
        if (filter == "all") logs else logs.filter { it.level == filter }
    }
    val filterDefs = remember { listOf("all" to "全部", "info" to "信息", "warning" to "警告", "error" to "错误") }

    fun copyFiltered() {
        if (filtered.isEmpty()) {
            onToast("没有可复制的日志")
            return
        }
        val levelName = mapOf("error" to "ERROR", "warning" to "WARN", "info" to "INFO")
        val text = filtered.joinToString("\n") {
            "${it.time} ${levelName[it.level] ?: "INFO"} ${it.text}"
        }
        runCatching {
            context.getSystemService(ClipboardManager::class.java)
                ?.setPrimaryClip(android.content.ClipData.newPlainText("siphon-log", text))
        }
        onToast("已复制 ${filtered.size} 条日志")
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 96.dp),
    ) {
        item {
            Box(Modifier.padding(horizontal = 20.dp)) {
                ScreenHeader(
                    title = "日志",
                    subtitle = buildString {
                        append("${filtered.size} 条记录")
                        if (state.running) append(" · 实时")
                    },
                ) {
                    ActionPill(
                        label = "复制",
                        icon = IconKind.Copy,
                        enabled = filtered.isNotEmpty(),
                        onClick = { copyFiltered() },
                    )
                }
            }
        }
        item {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(filterDefs, key = { it.first }) { (key, label) ->
                    FilterChip(
                        label = "$label ${counts[key] ?: 0}",
                        selected = filter == key,
                        onClick = { filter = key },
                    )
                }
            }
            Spacer(Modifier.height(14.dp))
        }
        if (filtered.isEmpty()) {
            item {
                Box(Modifier.padding(horizontal = 20.dp)) {
                    EmptyState(
                        title = if (logs.isEmpty()) "暂无内核日志" else "当前筛选下没有日志",
                        body = if (logs.isEmpty()) "连接后内核运行日志会出现在这里，保留最近 160 条。" else "切换上方级别查看其他日志。",
                        actionLabel = if (logs.isEmpty()) "刷新" else "查看全部",
                        onAction = { if (logs.isEmpty()) tick++ else filter = "all" },
                    )
                }
            }
        } else {
            itemsIndexed(filtered, key = { _, line -> line.key }) { i, line ->
                Column(Modifier.padding(horizontal = 20.dp)) {
                    LogRow(line)
                    if (i < filtered.lastIndex) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .padding(start = 70.dp)
                                .height(1.dp)
                                .background(Hairline),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LogRow(line: LogLine) {
    val lvColor = when (line.level) {
        "error" -> Red
        "warning" -> Amber
        else -> Text3
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 9.dp)) {
        Text(
            line.time,
            style = dataStyle(11, Text3, FontWeight.Normal),
            modifier = Modifier.width(62.dp),
            maxLines = 1,
        )
        Spacer(Modifier.width(8.dp))
        Box(
            Modifier
                .padding(top = 3.dp)
                .width(2.dp)
                .height(20.dp)
                .clip(RoundedCornerShape(1.dp))
                .background(lvColor),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            line.text,
            color = if (line.level == "error") TextMain else Text2,
            fontSize = 13.sp,
            lineHeight = 20.sp,
            fontFamily = Mono,
            modifier = Modifier.weight(1f),
        )
    }
}

// ---------------------------------------------------------------------------
// 设置
// ---------------------------------------------------------------------------

@Composable
private fun SettingsScreen(
    state: VpnState,
    counts: ConfigCounts,
    summary: String,
    onResetNetwork: () -> Unit,
    onReloadConfig: () -> Unit,
    onRequestDisconnect: () -> Unit,
    onToast: (String) -> Unit,
) {
    val context = LocalContext.current
    val dns by produceState(initialValue = "1.1.1.1", state.running) {
        value = withContext(Dispatchers.IO) {
            runCatching { Bridge.upstreamDNS().ifBlank { "1.1.1.1" } }.getOrDefault("1.1.1.1")
        }
    }
    val coreVersion by produceState(initialValue = "—") {
        value = withContext(Dispatchers.IO) {
            runCatching { Bridge.version() }.getOrDefault("—")
        }
    }
    val appVersion = remember {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "—"
    }
    val canDisconnect = state.running && state.desiredRunning
    var showPrivacy by remember { mutableStateOf(false) }

    Box(Modifier.fillMaxSize()) {
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 96.dp),
    ) {
        item {
            ScreenHeader(
                title = "设置",
                subtitle = "v$appVersion · " + if (state.running) "已连接" else "未连接",
            )
        }
        item {
            SettingsSection("配置") {
                SettingRow(
                    title = "重载配置",
                    subtitle = if (state.running) "重新读取 config.yaml 并热切换" else "连接后可用",
                    value = "重载",
                    action = true,
                    enabled = state.running,
                    onClick = onReloadConfig,
                )
                SettingDivider()
                SettingRow(
                    title = "上游 DNS",
                    subtitle = "系统解析上游 · 隧道内劫持 :53",
                    value = dns,
                    monoValue = true,
                    showChevron = false,
                    onClick = {
                        runCatching {
                            context.getSystemService(ClipboardManager::class.java)
                                ?.setPrimaryClip(android.content.ClipData.newPlainText("dns", dns))
                        }
                        onToast("已复制上游 DNS：$dns")
                    },
                )
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
        item {
            SettingsSection("连接") {
                SettingRow(
                    title = "重置连接",
                    subtitle = "断开所有出站并重绑网络",
                    value = "重绑",
                    action = true,
                    onClick = onResetNetwork,
                )
                SettingDivider()
                SettingRow(
                    title = if (canDisconnect) "断开连接" else if (state.running) "正在断开…" else "当前未连接",
                    subtitle = if (canDisconnect) "滑动确认后断开 · 流量回到直连" else "打开开关即可接管流量",
                    value = "",
                    showChevron = canDisconnect,
                    enabled = canDisconnect,
                    danger = canDisconnect,
                    onClick = onRequestDisconnect,
                )
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
        item {
            SettingsSection("关于") {
                SettingRow(
                    title = "内核版本",
                    subtitle = "单进程 Go 内核 · arm64",
                    value = coreVersion,
                    monoValue = true,
                    showChevron = false,
                    onClick = {},
                )
                SettingDivider()
                SettingRow(
                    title = "客户端版本",
                    subtitle = "VpnService 壳 · Jetpack Compose",
                    value = "v$appVersion",
                    monoValue = true,
                    showChevron = false,
                    onClick = {},
                )
                SettingDivider()
                SettingRow(
                    title = "隐私政策",
                    subtitle = "不收集个人数据 · 第三方 SDK 清单",
                    value = "查看",
                    showChevron = true,
                    onClick = { showPrivacy = true },
                )
            }
        }
    }
        if (showPrivacy) {
            PrivacyOverlay(onDismiss = { showPrivacy = false })
        }
    }
}

/** 隐私政策浮层（P2-5）：纯本地说明，与仓库根目录 PRIVACY.md 保持一致。 */
@Composable
private fun PrivacyOverlay(onDismiss: () -> Unit) {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    BackHandler(enabled = shown) { onDismiss() }
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.5f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
                ),
        )
        AnimatedVisibility(
            visible = shown,
            enter = scaleIn(
                animationSpec = tween(250, easing = PopIn),
                initialScale = 0.88f,
            ) + fadeIn(tween(200, easing = PopIn)),
            exit = scaleOut(animationSpec = tween(190, easing = EaseOut), targetScale = 0.94f) + fadeOut(tween(160)),
            modifier = Modifier.align(Alignment.Center),
        ) {
            Column(
                Modifier
                    .widthIn(max = 440.dp)
                    .fillMaxWidth(0.92f)
                    .stickerPopup(28.dp)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { /* 吞掉空白区点击 */ }
                    .padding(20.dp),
            ) {
                Text("隐私政策", style = dialogStyle())
                Spacer(Modifier.height(10.dp))
                Column(
                    Modifier
                        .heightIn(max = 430.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text("生效版本：v${BuildConfig.VERSION_NAME}（2026-12-17）", style = metaStyle(Text3))
                    Text("SiphonGe 是一款本地运行的个人代理客户端。我们不设账号体系，不收集、不上传、不共享你的浏览记录、代理流量内容、通讯录、位置或设备标识。", style = bodyStyle(Text2))

                    Text("1. 本地存储与加密", style = bodyMedium(TextMain))
                    Text("· 订阅配置、节点凭据、订阅链接与自定义 UA 均保存在应用私有目录；自 v0.5.1 起订阅文件与索引中的订阅链接使用 Android Keystore 生成的 AES-256-GCM 密钥加密落盘（密文格式 SPG1），密钥不可导出，卸载应用即销毁。\n· 内核读取的网关配置 config.yaml 仅在隧道运行期间由加密保险库解密生成，断开或销毁服务时立即删除；校验订阅的临时文件同样加密暂存并在完成后清理。\n· 应用已关闭系统备份（allowBackup=false），并启用 FLAG_SECURE 防止截屏与最近任务缩略图泄露节点信息。\n· 诊断日志不记录订阅链接、节点凭据或 UA 原文：导入日志仅输出脱敏后的 scheme://host 与长度。", style = bodyStyle(Text2))

                    Text("2. 网络访问", style = bodyMedium(TextMain))
                    Text("· 仅在你主动添加或刷新订阅时，访问你填写的订阅地址；订阅自动刷新只按你在订阅设置里配置的间隔（默认 12 小时，可关闭）执行，失败后退避 1 小时。\n· 出口 IP 画像（egressJSON）会向 api.ip.sb 查询当前出口 IP 的归属地与属性，仅用于界面展示，不包含任何个人标识；不使用该功能不会产生此请求。\n· 节点延迟测速目标为 https://www.gstatic.com/generate_204，通过所选节点发起，不携带任何用户数据。", style = bodyStyle(Text2))

                    Text("3. 权限说明", style = bodyMedium(TextMain))
                    Text("· INTERNET / ACCESS_NETWORK_STATE：建立代理连接、读取订阅、监听网络切换\n· FOREGROUND_SERVICE / FOREGROUND_SERVICE_SPECIAL_USE：保持 VPN 隧道运行并展示常驻通知\n· POST_NOTIFICATIONS：展示运行状态与速率通知\n· CAMERA：仅在你主动使用「扫码导入」时打开相机，二维码在本地识别，不上传图片\n· BIND_VPN_SERVICE：Android 系统 VPN 服务声明\n应用未申请位置、通讯录、短信、通话记录、存储读取等与功能无关的权限。", style = bodyStyle(Text2))

                    Text("4. 第三方组件清单", style = bodyMedium(TextMain))
                    Text("· AndroidX / Jetpack Compose / Material3：界面渲染（本地库，无统计上报）\n· HttpURLConnection / Android 系统网络栈：订阅拉取与 HTTP 请求（未引入 OkHttp 等第三方网络库）\n· Google ML Kit Barcode Scanning / ZXing：二维码识别（仅扫码时在本地运行；ML Kit 以打包模型方式随 APK 分发，不向 Google 上传图像）\n· CameraX：相机预览与帧分析（仅扫码时启用）\n· Go 内核（SiphonGe Android-core）：仓库内自研代码，随 APK 打包，不包含任何统计、崩溃上报或广告 SDK", style = bodyStyle(Text2))

                    Text("5. 你的权利与变更", style = bodyMedium(TextMain))
                    Text("· 所有订阅与配置可在应用内「订阅」面板逐条删除；卸载应用会清除全部本地数据。删除订阅后对应的加密文件与索引记录会被立即移除；如删除的是当前激活订阅，运行中的隧道在断开后不再保留任何明文配置。\n· 隐私政策如有实质变更，会随版本更新在本文件及应用内「设置 → 关于 → 隐私政策」中公示。", style = bodyStyle(Text2))
                }
                Spacer(Modifier.height(16.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(46.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Ink)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = onDismiss,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("知道了", color = OnInk, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun SettingsSection(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Text(title, style = metaMedium(Text3), modifier = Modifier.padding(start = 4.dp, bottom = 10.dp))
        Column(Modifier.fillMaxWidth().surfaceCard(22.dp, Surface), content = content)
    }
}

@Composable
private fun SettingDivider() {
    Box(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp).height(1.dp).background(Hairline))
}

@Composable
private fun SettingRow(
    title: String,
    subtitle: String,
    value: String,
    monoValue: Boolean = false,
    showChevron: Boolean = true,
    enabled: Boolean = true,
    danger: Boolean = false,
    action: Boolean = false,
    onClick: () -> Unit,
) {
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val rowBg by animateColorAsState(
        targetValue = if (pressed && enabled) PinkSoft else Color.Transparent,
        animationSpec = tween(140),
        label = "settingBg",
    )
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 60.dp)
            .graphicsLayer { alpha = if (enabled) 1f else 0.55f }
            .background(rowBg)
            .clickable(interactionSource = src, indication = null, enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                title,
                color = when {
                    !enabled -> Text3
                    danger -> Red
                    else -> TextMain
                },
                fontSize = 14.sp,
                lineHeight = 19.sp,
                fontWeight = FontWeight.Medium,
            )
            Spacer(Modifier.height(2.dp))
            Text(subtitle, style = metaStyle(Text3), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (value.isNotEmpty()) {
            Spacer(Modifier.width(10.dp))
            if (action) {
                // 动作：字大一点、亮一点，暗示「这里能点」
                Text(
                    value,
                    color = if (enabled) Text2 else Text3,
                    style = bodyMedium(if (enabled) Text2 else Text3),
                    maxLines = 1,
                )
            } else {
                // 值：等宽小字压暗，明确「这里只是读数」
                Text(
                    value,
                    color = Text3,
                    style = if (monoValue) dataStyle(12, Text3, FontWeight.Normal) else metaStyle(Text3),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (showChevron) {
            Spacer(Modifier.width(4.dp))
            val arrowX by animateFloatAsState(
                targetValue = if (pressed) 2.5f else 0f,
                animationSpec = spring(dampingRatio = 0.75f, stiffness = 480f),
                label = "rowArrow",
            )
            AppIcon(
                IconKind.ChevronRight,
                when {
                    !enabled -> Text3.copy(alpha = 0.5f)
                    danger -> Red.copy(alpha = 0.75f)
                    else -> Text3
                },
                16.dp,
                modifier = Modifier.graphicsLayer { translationX = arrowX },
            )
        }
    }
}

// ---------------------------------------------------------------------------
// 底部导航（墨色填充胶囊 = 选中态）
// ---------------------------------------------------------------------------

private data class TabItem(val label: String, val icon: IconKind)

@Composable
private fun DockTabBar(tab: Int, onSelect: (Int) -> Unit) {
    val items = listOf(
        TabItem("概览", IconKind.Route),
        TabItem("日志", IconKind.Logs),
        TabItem("设置", IconKind.Sliders),
    )
    // 悬浮胶囊：脱离屏幕底边浮起，选中指示器是一枚实心块，在四格之间弹着走
    Box(
        Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 18.dp, vertical = 10.dp),
    ) {
        BoxWithConstraints(
            Modifier
                .fillMaxWidth()
                .height(62.dp)
                .drawBehind {
                    val o = 4.dp.toPx()
                    drawRoundRect(
                        color = Ink,
                        topLeft = Offset(0f, o),
                        size = size,
                        cornerRadius = CornerRadius(28.dp.toPx(), 28.dp.toPx()),
                    )
                }
                .clip(RoundedCornerShape(28.dp))
                .background(Surface)
                .border(2.dp, Ink, RoundedCornerShape(28.dp)),
        ) {
            val slotW = maxWidth / items.size
            val pillW = 56.dp
            val x by animateDpAsState(
                targetValue = slotW * tab + (slotW - pillW) / 2,
                animationSpec = spring(dampingRatio = 0.62f, stiffness = 400f),
                label = "tabPill",
            )
            // 胶囊迁移时横向拉伸、纵向压扁，到位后带回弹（Drag Stretch 观感）
            val pillStretch = remember { Animatable(0f) }
            var tabFirst by remember { mutableStateOf(true) }
            LaunchedEffect(tab) {
                if (tabFirst) {
                    tabFirst = false
                    return@LaunchedEffect
                }
                pillStretch.snapTo(0.2f)
                pillStretch.animateTo(0f, spring(dampingRatio = 0.4f, stiffness = 280f))
            }
            Box(
                Modifier
                    .graphicsLayer {
                        translationX = x.toPx()
                        translationY = 9.dp.toPx()
                        scaleX = 1f + pillStretch.value
                        scaleY = 1f - pillStretch.value * 0.5f
                    }
                    .width(pillW)
                    .height(44.dp)
                    .clip(RoundedCornerShape(17.dp))
                    .background(Ink),
            )
            Row(Modifier.fillMaxSize()) {
                items.forEachIndexed { i, item ->
                    val active = tab == i
                    val contentColor by animateColorAsState(
                        targetValue = if (active) OnInk else Text2,
                        animationSpec = tween(200, easing = EaseOut),
                        label = "tabColor",
                    )
                    val lift by animateFloatAsState(
                        targetValue = if (active) 1f else 0f,
                        animationSpec = spring(dampingRatio = 0.42f, stiffness = 340f),
                        label = "tabLift",
                    )
                    val src = remember { MutableInteractionSource() }
                    Column(
                        Modifier
                            .weight(1f)
                            .fillMaxSize()
                            .pressScale(src, 0.94f)
                            .clickable(interactionSource = src, indication = null) { onSelect(i) },
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Box(
                            Modifier.graphicsLayer {
                                // 选中图标带过冲弹一下，未选中回落
                                val sc = 0.9f + 0.15f * lift
                                scaleX = sc
                                scaleY = sc
                                translationY = -1.dp.toPx() * lift
                            },
                        ) { AppIcon(item.icon, contentColor, 19.dp, 2.2.dp) }
                        Spacer(Modifier.height(2.dp))
                        Text(
                            item.label,
                            color = contentColor,
                            fontSize = 11.sp,
                            lineHeight = 14.sp,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                        )
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// 浮层：Toast / 导入订阅 / 滑动确认断开
// ---------------------------------------------------------------------------

@Composable
private fun ToastHost(text: String?, modifier: Modifier = Modifier) {
    // Toast 轻提示：顶部滑入、胶囊形、不遮挡底部 dock 与主操作（advanced-popup-design §5）
    Box(
        modifier
            .statusBarsPadding()
            .padding(horizontal = 20.dp, vertical = 8.dp),
    ) {
        AnimatedVisibility(
            visible = text != null,
            enter = fadeIn(tween(200, easing = PopIn)) +
                slideInVertically(tween(220, easing = PopIn)) { -it },
            exit = fadeOut(tween(180)) + slideOutVertically(tween(200)) { -it / 2 },
        ) { ToastPill(text.orEmpty()) }
    }
}

@Composable
private fun ToastPill(text: String) {
    Row(
        Modifier
            .drawBehind {
                val o = 3.dp.toPx()
                drawRoundRect(
                    color = Pink,
                    topLeft = Offset(0f, o),
                    size = size,
                    cornerRadius = CornerRadius(24.dp.toPx(), 24.dp.toPx()),
                )
            }
            .clip(RoundedCornerShape(24.dp))
            .background(Ink)
            .padding(horizontal = 18.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(Pink))
        Spacer(Modifier.width(10.dp))
        Text(text, color = OnInk, fontSize = 14.sp, lineHeight = 19.sp, fontWeight = FontWeight.Medium, maxLines = 2)
    }
}

@Composable
private fun SpeedReportHost(
    report: SpeedReport?,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier) {
        androidx.compose.animation.AnimatedVisibility(
            visible = report != null,
            enter = slideInVertically(
                animationSpec = spring(dampingRatio = 0.86f, stiffness = 320f),
                initialOffsetY = { it / 2 },
            ) + fadeIn(tween(180)),
            exit = slideOutVertically(tween(180)) { it / 2 } + fadeOut(tween(140)),
        ) {
            val r = report
            if (r != null) SpeedReportCard(report = r, onDismiss = onDismiss)
        }
    }
}

@Composable
private fun SpeedReportCard(report: SpeedReport, onDismiss: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .surfaceCard(22.dp, Surface)
            .padding(start = 16.dp, end = 8.dp, top = 13.dp, bottom = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    "${report.ok}",
                    fontSize = 26.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (report.ok > 0) Ink else Red,
                    lineHeight = 28.sp,
                )
                Text(
                    " / ${report.total} 可用",
                    fontSize = 13.sp,
                    color = Text2,
                    modifier = Modifier.padding(bottom = 4.dp, start = 2.dp),
                )
            }
            Spacer(Modifier.height(3.dp))
            Text(
                if (report.ok == 0) "没有节点通过测速" else "测速完成 · 最快 ${report.best} ms",
                style = metaStyle(Text3),
            )
        }
        val src = remember { MutableInteractionSource() }
        Box(
            Modifier
                .size(34.dp)
                .pressScale(src)
                .clip(CircleShape)
                .clickable(interactionSource = src, indication = null, onClick = onDismiss),
            contentAlignment = Alignment.Center,
        ) {
            AppIcon(IconKind.Close, Text3, 12.dp)
        }
    }
}

@Composable
private fun ActionPill(
    label: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    icon: IconKind? = null,
) {
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val bg by animateColorAsState(
        targetValue = if (pressed && enabled) PinkSoft else Surface,
        animationSpec = tween(140),
        label = "actionBg",
    )
    Row(
        Modifier
            .height(40.dp)
            .pressScale(src, if (enabled) 0.95f else 1f)
            .clip(RoundedCornerShape(20.dp))
            .background(bg)
            .border(1.5.dp, Ink, RoundedCornerShape(20.dp))
            .clickable(interactionSource = src, indication = null, enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            AppIcon(icon, if (enabled) Text2 else Text3, 16.dp)
            Spacer(Modifier.width(6.dp))
        }
        Text(label, style = metaMedium(if (enabled) TextMain else Text3))
    }
}

@Composable
private fun SoftChip(text: String, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    Box(
        Modifier
            .height(32.dp)
            .pressScale(src, 0.94f)
            .clip(RoundedCornerShape(16.dp))
            .background(Surface2)
            .border(1.25.dp, Ink.copy(alpha = 0.6f), RoundedCornerShape(16.dp))
            .clickable(interactionSource = src, indication = null, onClick = onClick)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = Text2, fontSize = 12.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun Spinner(size: Dp, color: Color, strokeWidth: Dp = 2.dp) {
    val pulse = androidx.compose.animation.core.rememberInfiniteTransition(label = "spinner")
    val angle by pulse.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(850, easing = LinearEasing)),
        label = "spinnerAngle",
    )
    Canvas(Modifier.size(size).graphicsLayer { rotationZ = angle }) {
        val sw = strokeWidth.toPx()
        drawArc(
            color = color,
            startAngle = 0f,
            sweepAngle = 110f,
            useCenter = false,
            topLeft = Offset(sw / 2f, sw / 2f),
            size = Size(this.size.width - sw, this.size.height - sw),
            style = Stroke(width = sw, cap = StrokeCap.Round),
        )
    }
}

// ---------------------------------------------------------------------------
// 订阅面板 / 节点面板
//
// 两件事彻底分开：
//   · 概览右上角 → 订阅面板，只管切订阅、删订阅、导入
//   · 运行配置右上角 → 节点面板，只管组、搜索、测速、选节点
// 谁也不在对方的界面里出现。
// ---------------------------------------------------------------------------

@Composable
private fun SubscriptionSheet(
    subs: List<Subscription>,
    activeId: String,
    onDismiss: () -> Unit,
    onImport: () -> Unit,
    onSwitchSub: (Subscription) -> Unit,
    onRefreshSub: (Subscription) -> Unit,
    onDeleteRequest: (Subscription) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    val close = {
        scope.launch {
            shown = false
            delay(200)
            onDismiss()
        }
        Unit
    }
    BackHandler(enabled = shown) { close() }
    val activeName = subs.firstOrNull { it.id == activeId }?.name

    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.5f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) { close() },
        )
        AnimatedVisibility(
            visible = shown,
            enter = scaleIn(
                animationSpec = tween(250, easing = PopIn),
                initialScale = 0.88f,
            ) + fadeIn(tween(200, easing = PopIn)),
            exit = scaleOut(animationSpec = tween(200, easing = EaseOut), targetScale = 0.94f) + fadeOut(tween(160)),
            modifier = Modifier.align(Alignment.Center),
        ) {
            Column(
                Modifier
                    .widthIn(max = 420.dp)
                    .fillMaxWidth(0.92f)
                    .stickerPopup(28.dp)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { /* 吞掉空白区点击，别穿透到遮罩把弹窗关掉 */ }
                    .padding(top = 18.dp, bottom = 18.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("订阅", style = dialogStyle())
                        Spacer(Modifier.height(3.dp))
                        Text(
                            when {
                                subs.isEmpty() -> "还没有订阅，先导入一份"
                                activeName != null -> "${subs.size} 份订阅 · 当前 $activeName"
                                else -> "${subs.size} 份订阅"
                            },
                            style = metaStyle(Text3),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    val xSrc = remember { MutableInteractionSource() }
                    Box(
                        Modifier
                            .size(36.dp)
                            .pressScale(xSrc)
                            .clip(CircleShape)
                            .background(Surface3)
                            .clickable(interactionSource = xSrc, indication = null) { close() },
                        contentAlignment = Alignment.Center,
                    ) {
                        AppIcon(IconKind.Close, Text2, 14.dp)
                    }
                }
                Spacer(Modifier.height(16.dp))
                if (subs.isEmpty()) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp)
                            .height(96.dp)
                            .clip(RoundedCornerShape(18.dp))
                            .background(Surface2)
                            .border(1.dp, Hairline, RoundedCornerShape(18.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("还没有保存的订阅", style = bodyStyle(Text3))
                    }
                } else {
                    LazyColumn(
                        Modifier.heightIn(max = 330.dp),
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        itemsIndexed(subs, key = { _, s -> s.id }) { _, s ->
                            SubRow(
                                sub = s,
                                active = s.id == activeId,
                                onSwitch = { onSwitchSub(s) },
                                onRefresh = if (s.kind == SubscriptionStore.KIND_REMOTE) {
                                    { onRefreshSub(s) }
                                } else null,
                                onDelete = { onDeleteRequest(s) },
                            )
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
                val ctaSrc = remember { MutableInteractionSource() }
                Box(
                    Modifier
                        .padding(horizontal = 20.dp)
                        .fillMaxWidth()
                        .height(50.dp)
                        .pressScale(ctaSrc, 0.98f)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Ink)
                        .clickable(interactionSource = ctaSrc, indication = null, onClick = onImport),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("导入新订阅", color = OnInk, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun NodePickerSheet(
    state: VpnState,
    groups: List<ProxyGroupUi>,
    delays: Map<String, Long>,
    failedNodes: Set<String>,
    testing: String?,
    onDismiss: () -> Unit,
    onTest: (ProxyGroupUi) -> Unit,
    onCancelTest: () -> Unit,
    onSelect: (ProxyGroupUi, ProxyMemberUi) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    val close = {
        scope.launch {
            shown = false
            delay(200)
            onDismiss()
        }
        Unit
    }
    BackHandler(enabled = shown) { close() }

    var active by remember { mutableStateOf<String?>(null) }
    val group = groups.firstOrNull { it.name == active } ?: groups.firstOrNull()
    var query by remember { mutableStateOf("") }
    LaunchedEffect(group?.name) { query = "" }
    val members = remember(group, query) {
        val all = group?.members.orEmpty()
        val q = query.trim()
        if (q.isEmpty()) all else all.filter {
            stripEmoji(it.name).contains(q, ignoreCase = true) ||
                it.type.contains(q, ignoreCase = true) ||
                typeLabel(it.type).contains(q, ignoreCase = true)
        }
    }
    val isTesting = group != null && testing == group.name
    val dragY = remember { mutableFloatStateOf(0f) }
    var sheetH by remember { mutableFloatStateOf(1f) }

    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .drawBehind {
                    // 遮罩透明度跟随拖拽进度渐隐：往下拖得越多背景越透，松手回弹时再压回来
                    val p = (dragY.floatValue / sheetH.coerceAtLeast(1f)).coerceIn(0f, 1f)
                    drawRect(Color.Black.copy(alpha = 0.5f * (1f - p)))
                }
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) { close() },
        )
        AnimatedVisibility(
            visible = shown,
            enter = slideInVertically(
                animationSpec = tween(280, easing = PopIn),
                initialOffsetY = { it },
            ) + fadeIn(tween(200, easing = PopIn)),
            exit = slideOutVertically(tween(200, easing = EaseOut)) { it } + fadeOut(tween(160)),
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.9f)
                    .graphicsLayer { translationY = dragY.floatValue }
                    .onSizeChanged { sheetH = it.height.toFloat() }
                    .sheetSurface(30.dp)
                    .navigationBarsPadding()
                    .padding(top = 10.dp, bottom = 10.dp),
            ) {
                // 头部整块可下拉关闭：跟手 1:1，松手按 20% 高度或 600px/s 提交
                Column(
                    Modifier
                        .fillMaxWidth()
                        .sheetDrag(dragY, { sheetH }, scope) { close() },
                ) {
                Box(Modifier.fillMaxWidth().height(24.dp), contentAlignment = Alignment.Center) {
                    Box(
                        Modifier
                            .size(width = 42.dp, height = 5.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(Ink.copy(alpha = 0.35f))
                    )
                }
                Row(
                    Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("节点", style = dialogStyle())
                        Spacer(Modifier.height(3.dp))
                        Text(
                            when {
                                group == null -> if (state.running) "没有可切换的分组" else "连接后才能切换"
                                members.size == group.members.size -> "${stripEmoji(group.name)} · ${group.members.size} 项"
                                else -> "${stripEmoji(group.name)} · ${members.size}/${group.members.size} 项"
                            },
                            style = metaStyle(Text3),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    TestButton(testing = isTesting, enabled = group != null) {
                        if (isTesting) onCancelTest() else group?.let(onTest)
                    }
                    Spacer(Modifier.width(8.dp))
                    val xSrc = remember { MutableInteractionSource() }
                    Box(
                        Modifier
                            .size(36.dp)
                            .pressScale(xSrc)
                            .clip(CircleShape)
                            .background(Surface)
                            .border(1.5.dp, Ink, CircleShape)
                            .clickable(interactionSource = xSrc, indication = null) { close() },
                        contentAlignment = Alignment.Center,
                    ) {
                        AppIcon(IconKind.Close, Text2, 14.dp)
                    }
                }
                }

                Box(Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
                    SearchField(query) { query = it }
                }

                if (groups.isNotEmpty()) {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(groups, key = { it.name }) { g ->
                            HubChip(
                                label = stripEmoji(g.name),
                                selected = g.name == group?.name,
                                onClick = { active = g.name },
                            )
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                }

                if (group == null) {
                    Box(
                        Modifier.weight(1f).fillMaxWidth().padding(horizontal = 20.dp),
                        contentAlignment = Alignment.TopCenter,
                    ) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .height(96.dp)
                                .clip(RoundedCornerShape(18.dp))
                                .background(Surface)
                                .border(1.dp, Hairline, RoundedCornerShape(18.dp)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                if (state.running) "当前配置没有可用分组" else "连接后才能切换节点",
                                style = bodyStyle(Text3),
                            )
                        }
                    }
                } else if (members.isEmpty()) {
                    Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 20.dp)) {
                        EmptyState(
                            title = "没有匹配的节点",
                            body = "换个关键词试试，节点名和协议都支持筛选。",
                            actionLabel = "清空筛选",
                            onAction = { query = "" },
                        )
                    }
                } else {
                    Column(
                        Modifier
                            .weight(1f)
                            .padding(horizontal = 20.dp)
                            .surfaceCard(radius = 22.dp, bordered = false),
                    ) {
                        LazyColumn(
                            Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(vertical = 6.dp),
                        ) {
                            itemsIndexed(members, key = { _, m -> m.name }) { i, m ->
                                Box(Modifier.padding(horizontal = 8.dp).fillMaxWidth()) {
                                    NodeRow(
                                        name = stripEmoji(m.name),
                                        type = m.type,
                                        delayMs = delays[m.name] ?: m.delayMs,
                                        selected = m.name == group.now,
                                        pending = isTesting && !delays.containsKey(m.name) && m.name !in failedNodes && !isBypassType(m.type),
                                        failed = m.name in failedNodes,
                                        enabled = true,
                                        onClick = { onSelect(group, m) },
                                    )
                                }
                                if (i < members.lastIndex) {
                                    Box(
                                        Modifier
                                            .padding(start = 22.dp, end = 14.dp)
                                            .fillMaxWidth()
                                            .height(1.dp)
                                            .background(Hairline),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HubLabel(text: String) {
    Text(
        text,
        style = metaStyle(Text3),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 8.dp),
    )
}

@Composable
private fun HubChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    Box(
        Modifier
            .pressScale(src, 0.96f)
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) Ink else Surface)
            .border(1.5.dp, Ink, RoundedCornerShape(14.dp))
            .clickable(interactionSource = src, indication = null, onClick = onClick)
            .padding(horizontal = 13.dp, vertical = 8.dp),
    ) {
        Text(
            label,
            color = if (selected) OnInk else Text2,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SubRow(
    sub: Subscription,
    active: Boolean,
    onSwitch: () -> Unit,
    onRefresh: (() -> Unit)?,
    onDelete: () -> Unit,
) {
    val rowSrc = remember { MutableInteractionSource() }
    Row(
        Modifier
            .fillMaxWidth()
            .pressScale(rowSrc, 0.985f)
            .clip(RoundedCornerShape(16.dp))
            .background(if (active) PinkSoft else Surface2)
            .border(
                if (active) 2.dp else 1.25.dp,
                if (active) Ink else Ink.copy(alpha = 0.4f),
                RoundedCornerShape(16.dp),
            )
            .clickable(interactionSource = rowSrc, indication = null, onClick = onSwitch)
            .padding(start = 14.dp, end = 8.dp, top = 11.dp, bottom = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(if (active) Green else HairlineStrong)
        )
        Spacer(Modifier.width(11.dp))
        Column(Modifier.weight(1f)) {
            Text(
                sub.name,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = TextMain,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(3.dp))
            Text(
                "${sub.proxies} 节点 · ${sub.groups} 分组 · ${sub.addedLabel()}",
                style = metaStyle(Text3),
            )
        }
        // 手动刷新（P2-1）：远端订阅随时可重拉，不用等自动刷新间隔
        if (onRefresh != null) {
            val refSrc = remember { MutableInteractionSource() }
            Box(
                Modifier
                    .pressScale(refSrc, 0.94f)
                    .clip(RoundedCornerShape(9.dp))
                    .background(Surface)
                    .border(1.dp, Hairline, RoundedCornerShape(9.dp))
                    .clickable(interactionSource = refSrc, indication = null, onClick = onRefresh)
                    .padding(horizontal = 8.dp, vertical = 5.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text("刷新", style = metaMedium(Text2))
            }
            Spacer(Modifier.width(6.dp))
        }
        if (active) {
            Box(
                Modifier
                    .clip(RoundedCornerShape(9.dp))
                    .background(Ink)
                    .padding(horizontal = 9.dp, vertical = 4.dp),
            ) {
                Text("当前", color = OnInk, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold)
            }
        } else {
            val delSrc = remember { MutableInteractionSource() }
            Box(
                Modifier
                    .size(34.dp)
                    .pressScale(delSrc)
                    .clip(CircleShape)
                    .clickable(interactionSource = delSrc, indication = null, onClick = onDelete),
                contentAlignment = Alignment.Center,
            ) {
                AppIcon(IconKind.Close, Text3, 13.dp)
            }
        }
    }
}

private const val IMPORT_KIND_TEXT = "text"

/** 选择器放宽到 * / *：部分 Android 11 设备上 .yaml 没有映射到已知 MIME，按 yaml 列表过滤会导致
 *  Downloads 里的 local_sample.yaml 显示「无任何文件」；内容仍由 probeText 校验。 */
private val YAML_MIMES = arrayOf("*/*")

private fun isHttpUrl(raw: String): Boolean {
    val t = raw.trim()
    return t.startsWith("http://", ignoreCase = true) || t.startsWith("https://", ignoreCase = true)
}

/** 判断一段文本是不是 Clash YAML / 分享链接 / Base64 订阅文本（用于导入入口与剪贴板识别）。 */
private fun looksLikeSubText(raw: String): Boolean {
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
private fun notifyServiceReload(context: Context) {
    runCatching {
        context.startService(
            Intent(context, SiphonVpnService::class.java).setAction(SiphonVpnService.ACTION_RELOAD)
        )
    }.onFailure { Log.w("SiphonReload", "notify service reload failed: ${it.message}") }
}

@Composable
private fun ImportSheet(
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
private fun FormField(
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
private fun IntervalChip(text: String, active: Boolean, enabled: Boolean, onClick: () -> Unit) {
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
private fun KindTabs(kind: String, enabled: Boolean, onSelect: (String) -> Unit) {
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
private fun extractSubUrl(raw: String): String? {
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
private fun rgbaToBitmap(proxy: ImageProxy): android.graphics.Bitmap? = runCatching {
    val w = proxy.width
    val h = proxy.height
    if (w <= 0 || h <= 0) return null
    val plane = proxy.planes[0]
    if (plane.rowStride != w * 4) return null
    val buf = plane.buffer
    buf.rewind()
    val raw = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
    raw.copyPixelsFromBuffer(buf)
    val turned = android.graphics.Bitmap.createBitmap(h, w, android.graphics.Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(turned)
    canvas.translate(h.toFloat(), 0f)
    canvas.rotate(90f)
    canvas.drawBitmap(raw, 0f, 0f, null)
    turned
}.getOrNull()

private fun decodeQrBitmap(bmp: android.graphics.Bitmap): String? = runCatching {
    val w = bmp.width
    val h = bmp.height
    if (w <= 0 || h <= 0) return null
    val pixels = IntArray(w * h)
    bmp.getPixels(pixels, 0, w, 0, 0, w, h)
    val source = RGBLuminanceSource(w, h, pixels)
    val bitmap = BinaryBitmap(HybridBinarizer(source))
    val reader = MultiFormatReader()
    reader.setHints(mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE)))
    try {
        reader.decodeWithState(bitmap).text
    } finally {
        reader.reset()
    }
}.getOrNull()

/** 把 YUV_420_888 的 Y 平面拍平成 8bit 灰度，顺手去掉行里的 padding，喂给 ZXing。 */
private fun decodeQrFrame(proxy: ImageProxy): String? = runCatching {
    val w = proxy.width
    val h = proxy.height
    if (w <= 0 || h <= 0) return null
    val plane = proxy.planes[0]
    val buf = plane.buffer
    val cap = buf.capacity()
    val rowStride = plane.rowStride
    val pixelStride = plane.pixelStride
    if (rowStride <= 0 || pixelStride <= 0) return null
    val gray = ByteArray(w * h)
    val row = ByteArray(rowStride)
    var off = 0
    for (y in 0 until h) {
        val base = y * rowStride
        if (base >= cap) break
        buf.position(base)
        val len = minOf(rowStride, cap - base)
        buf.get(row, 0, len)
        var x = 0
        while (x < w && x * pixelStride < len) {
            gray[off++] = row[x * pixelStride]
            x++
        }
        if (off >= gray.size) break
    }
    if (off < gray.size) return null
    val source = PlanarYUVLuminanceSource(gray, w, h, 0, 0, w, h, false)
    val bitmap = BinaryBitmap(HybridBinarizer(source))
    val reader = MultiFormatReader()
    reader.setHints(mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE)))
    reader.decodeWithState(bitmap).text
}.getOrNull()

/** 相册/截图里的二维码也吃：拍不方便时直接选图。大图先降采样，免得 OOM。 */
private fun decodeQrImage(ctx: Context, uri: Uri): String? = runCatching {
    val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
    ctx.contentResolver.openInputStream(uri)?.use {
        android.graphics.BitmapFactory.decodeStream(it, null, bounds)
    }
    var sample = 1
    while (bounds.outWidth / sample > 1800 || bounds.outHeight / sample > 1800) sample *= 2
    val opts = android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
    val bitmap = ctx.contentResolver.openInputStream(uri)?.use {
        android.graphics.BitmapFactory.decodeStream(it, null, opts)
    } ?: return null
    val w = bitmap.width
    val h = bitmap.height
    val pixels = IntArray(w * h)
    bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
    val source = RGBLuminanceSource(w, h, pixels)
    val binary = BinaryBitmap(HybridBinarizer(source))
    val reader = MultiFormatReader()
    reader.setHints(mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE)))
    reader.decodeWithState(binary).text
}.getOrNull()

/** 扫码导入：相机取景 → 识别二维码 → 回到导入表单并预填链接。 */
@Composable
private fun QrScanSheet(onDismiss: () -> Unit, onScanned: (String) -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val haptic = LocalHapticFeedback.current
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }

    var granted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var denied by remember { mutableStateOf(false) }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        granted = ok
        denied = !ok
    }
    LaunchedEffect(Unit) { if (!granted) permLauncher.launch(Manifest.permission.CAMERA) }

    var hint by remember { mutableStateOf("把订阅二维码放进框里") }
    var hit by remember { mutableStateOf(false) }
    var frame by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    val scope = rememberCoroutineScope()
    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            hint = "正在识别…"
            scope.launch {
                val text = withContext(Dispatchers.IO) { decodeQrImage(context, uri) }
                val sub = text?.let { extractSubUrl(it) }
                if (sub == null) {
                    hint = if (text == null) "这张图里没找到二维码" else "识别到了内容，但不是订阅链接"
                } else {
                    runCatching { haptic.performHapticFeedback(HapticFeedbackType.LongPress) }
                    onScanned(sub)
                }
            }
        }
    }
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val executor = remember { Executors.newSingleThreadExecutor() }
    DisposableEffect(Unit) { onDispose { executor.shutdown() } }

    fun close() {
        shown = false
        mainHandler.postDelayed({ onDismiss() }, 150)
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (granted) {
            frame?.let { bmp ->
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
            }
            LaunchedEffect(Unit) {
                val provider = runCatching {
                    withContext(Dispatchers.IO) { ProcessCameraProvider.getInstance(context).get() }
                }.getOrNull() ?: return@LaunchedEffect
                // 这台机器的 TextureView/PreviewView 都接不到画面，改成从分析帧里转 Bitmap 自己画
                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                    .setTargetResolution(android.util.Size(640, 480))
                    .build()
                var tick = 0
                analysis.setAnalyzer(executor) { proxy ->
                    try {
                        tick++
                        val shown = rgbaToBitmap(proxy)
                        if (tick <= 2) {
                            Log.i(
                                "SiphonQr",
                                "bitmap " + tick + " " + proxy.width + "x" + proxy.height +
                                    " ok=" + (shown != null),
                            )
                        }
                        if (shown != null && tick % 2 == 1) {
                            mainHandler.post { frame = shown }
                        }
                        if (hit || tick % 2 != 0) return@setAnalyzer
                        if (tick <= 6) {
                            Log.i("SiphonQr", "frame " + tick + " " + proxy.width + "x" + proxy.height)
                        }
                        val text = shown?.let { decodeQrBitmap(it) } ?: return@setAnalyzer
                        val sub = extractSubUrl(text)
                        if (sub == null) {
                            mainHandler.post { hint = "识别到了内容，但不是订阅链接" }
                            return@setAnalyzer
                        }
                        hit = true
                        mainHandler.post {
                            runCatching { haptic.performHapticFeedback(HapticFeedbackType.LongPress) }
                            onScanned(sub)
                        }
                    } catch (_: Throwable) {
                    } finally {
                        proxy.close()
                    }
                }
                provider.unbindAll()
                runCatching {
                    provider.bindToLifecycle(
                        lifecycleOwner,
                        CameraSelector.DEFAULT_BACK_CAMERA,
                        analysis,
                    )
                    Log.i("SiphonQr", "camera bound ok")
                }.onFailure { Log.e("SiphonQr", "camera bind failed", it) }
            }
            DisposableEffect(Unit) {
                onDispose {
                    runCatching { ProcessCameraProvider.getInstance(context).get().unbindAll() }
                }
            }
        }

        // 取景遮罩：四周压暗，中间留方框，四角画白线
        Canvas(Modifier.fillMaxSize()) {
            val boxW = size.width * 0.66f
            val left = (size.width - boxW) / 2f
            val top = size.height * 0.29f
            val mask = Color.Black.copy(alpha = 0.60f)
            drawRect(mask, Offset.Zero, Size(size.width, top))
            drawRect(mask, Offset(0f, top + boxW), Size(size.width, size.height - top - boxW))
            drawRect(mask, Offset(0f, top), Size(left, boxW))
            drawRect(mask, Offset(left + boxW, top), Size(size.width - left - boxW, boxW))
            val corner = 30.dp.toPx()
            val stroke = 2.5.dp.toPx()
            fun seg(a: Offset, b: Offset) =
                drawLine(Color.White, a, b, strokeWidth = stroke, cap = StrokeCap.Round)
            seg(Offset(left, top + corner), Offset(left, top))
            seg(Offset(left, top), Offset(left + corner, top))
            seg(Offset(left + boxW - corner, top), Offset(left + boxW, top))
            seg(Offset(left + boxW, top), Offset(left + boxW, top + corner))
            seg(Offset(left, top + boxW - corner), Offset(left, top + boxW))
            seg(Offset(left, top + boxW), Offset(left + corner, top + boxW))
            seg(Offset(left + boxW - corner, top + boxW), Offset(left + boxW, top + boxW))
            seg(Offset(left + boxW, top + boxW), Offset(left + boxW, top + boxW - corner))
        }

        Row(
            Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(start = 16.dp, end = 16.dp, top = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val backSrc = remember { MutableInteractionSource() }
            Box(
                Modifier
                    .size(40.dp)
                    .pressScale(backSrc, 0.92f)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.16f))
                    .clickable(interactionSource = backSrc, indication = null) { close() },
                contentAlignment = Alignment.Center,
            ) { AppIcon(IconKind.Close, Color.White, 16.dp) }
            Spacer(Modifier.width(12.dp))
            Column {
                Text("扫码导入", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(2.dp))
                Text("对着订阅二维码", color = Color.White.copy(alpha = 0.62f), fontSize = 11.5.sp)
            }
        }

        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 52.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (denied && !granted) {
                Text(
                    "需要相机权限才能扫码",
                    color = Color.White.copy(alpha = 0.86f),
                    fontSize = 13.sp,
                )
                Spacer(Modifier.height(10.dp))
                val setSrc = remember { MutableInteractionSource() }
                Box(
                    Modifier
                        .height(40.dp)
                        .pressScale(setSrc, 0.95f)
                        .clip(RoundedCornerShape(20.dp))
                        .background(Color.White)
                        .clickable(interactionSource = setSrc, indication = null) {
                            runCatching {
                                context.startActivity(
                                    Intent(
                                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                        Uri.fromParts("package", context.packageName, null),
                                    )
                                )
                            }
                        }
                        .padding(horizontal = 20.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("去授权", color = Ink, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                }
            } else {
                Text(hint, color = Color.White.copy(alpha = 0.72f), fontSize = 12.5.sp)
                Spacer(Modifier.height(16.dp))
                val albumSrc = remember { MutableInteractionSource() }
                Box(
                    Modifier
                        .height(42.dp)
                        .pressScale(albumSrc, 0.95f)
                        .clip(RoundedCornerShape(21.dp))
                        .background(Color.White.copy(alpha = 0.16f))
                        .clickable(interactionSource = albumSrc, indication = null) {
                            imagePicker.launch("image/*")
                        }
                        .padding(horizontal = 18.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("从相册选二维码", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}

@Composable
private fun SwipeConfirm(enabled: Boolean, onCommit: () -> Unit) {
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    var dragX by remember { mutableFloatStateOf(0f) }
    var busy by remember { mutableStateOf(false) }
    BoxWithConstraints(Modifier.fillMaxWidth().height(56.dp)) {
        val inset = 4.dp
        val thumbSize = 48.dp
        val maxDragPx = with(density) {
            (maxWidth - thumbSize - inset * 2).toPx().coerceAtLeast(1f)
        }
        val progress = (dragX / maxDragPx).coerceIn(0f, 1f)
        val trackLine by animateColorAsState(
            targetValue = if (dragX > 0f) Red.copy(alpha = 0.35f + 0.35f * progress) else Hairline,
            animationSpec = tween(180, easing = EaseOut),
            label = "swipeLine",
        )
        Box(
            Modifier
                .fillMaxSize()
                .clip(RoundedCornerShape(28.dp))
                .background(Surface2)
                .border(2.dp, Ink, RoundedCornerShape(28.dp))
                .pointerInput(enabled) {
                    if (!enabled) return@pointerInput
                    val tracker = VelocityTracker()
                    fun settleBack() {
                        scope.launch {
                            Animatable(dragX).animateTo(0f, spring(dampingRatio = 0.72f, stiffness = 300f)) {
                                dragX = value
                            }
                        }
                    }
                    detectHorizontalDragGestures(
                        onDragStart = { tracker.resetTracking() },
                        onHorizontalDrag = { change, dragAmount ->
                            change.consume()
                            tracker.addPosition(change.uptimeMillis, change.position)
                            if (!busy) dragX = (dragX + dragAmount).coerceIn(0f, maxDragPx)
                        },
                        onDragEnd = {
                            if (!busy) {
                                // Swipe Confirm 提交判定：位移 ≥ 0.85 或 速度 ≥ 600px/s（OR）
                                val p = dragX / maxDragPx
                                val vx = tracker.calculateVelocity().x
                                if (p >= 0.85f || vx >= 600f) {
                                    busy = true
                                    scope.launch {
                                        Animatable(dragX).animateTo(
                                            maxDragPx,
                                            spring(dampingRatio = 0.6f, stiffness = 280f),
                                        ) { dragX = value }
                                        onCommit()
                                    }
                                } else {
                                    settleBack()
                                }
                            }
                        },
                        onDragCancel = { if (!busy) settleBack() },
                    )
                },
        ) {
            Canvas(
                Modifier
                    .matchParentSize()
                    .clip(RoundedCornerShape(28.dp)),
            ) {
                val w = size.width * progress
                if (w > 0f) {
                    drawRect(
                        brush = Brush.horizontalGradient(
                            colors = listOf(Red.copy(alpha = 0.14f), Red.copy(alpha = 0.40f)),
                            startX = 0f,
                            endX = size.width,
                        ),
                        size = Size(w, size.height),
                    )
                }
            }
            Text(
                if (progress >= 0.85f) "松手断开" else if (progress >= 0.62f) "继续滑动…" else "滑动断开",
                color = if (progress >= 0.85f) Red else Text2,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .align(Alignment.Center)
                    .graphicsLayer { alpha = 1f - 0.55f * progress },
            )
            Box(
                Modifier
                    .align(Alignment.CenterStart)
                    .padding(start = inset)
                    .graphicsLayer {
                        translationX = dragX
                        // 拖动中圆形拇指被拉成胶囊（Drag Stretch），纵向略收，松手弹簧回圆
                        val s = 1f + 0.07f * progress
                        scaleX = s * (1f + 0.18f * progress)
                        scaleY = s * (1f - 0.05f * progress)
                    }
                    .size(thumbSize)
                    .clip(CircleShape)
                    .background(Ink),
                contentAlignment = Alignment.Center,
            ) {
                AppIcon(IconKind.ChevronDoubleRight, OnInk, 20.dp, 2.2.dp)
            }
        }
    }
}

/** 设置页「断开连接」的滑动确认弹层（P2-2）：复用 SwipeConfirm，滑到 85% 才提交。 */
@Composable
private fun SwipeDisconnectSheet(onDismiss: () -> Unit, onCommit: () -> Unit) {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    BackHandler(enabled = shown) { onDismiss() }
    val scope = rememberCoroutineScope()
    val dragY = remember { mutableFloatStateOf(0f) }
    var sheetH by remember { mutableFloatStateOf(1f) }
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .drawBehind {
                    // 遮罩随拖拽进度渐隐，松手回弹时压回
                    val p = (dragY.floatValue / sheetH.coerceAtLeast(1f)).coerceIn(0f, 1f)
                    drawRect(Color.Black.copy(alpha = 0.5f * (1f - p)))
                }
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
                ),
        )
        AnimatedVisibility(
            visible = shown,
            enter = slideInVertically(
                animationSpec = tween(280, easing = PopIn),
                initialOffsetY = { it },
            ) + fadeIn(tween(200, easing = PopIn)),
            exit = slideOutVertically(tween(200, easing = EaseOut)) { it } + fadeOut(tween(160)),
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .graphicsLayer { translationY = dragY.floatValue }
                    .onSizeChanged { sheetH = it.height.toFloat() }
                    .sheetSurface(30.dp)
                    .navigationBarsPadding()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { /* 吞掉空白区点击 */ }
                    .padding(start = 20.dp, end = 20.dp, top = 10.dp, bottom = 18.dp),
            ) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .sheetDrag(dragY, { sheetH }, scope) { onDismiss() },
                ) {
                    Box(Modifier.fillMaxWidth().height(24.dp), contentAlignment = Alignment.Center) {
                        Box(
                            Modifier
                                .size(width = 42.dp, height = 5.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(Ink.copy(alpha = 0.35f))
                        )
                    }
                    Text("断开连接", style = dialogStyle())
                    Spacer(Modifier.height(4.dp))
                    Text("系统流量将回到直连，累计读数清零。向右滑动下方轨道确认。", style = metaStyle(Text3))
                }
                Spacer(Modifier.height(12.dp))
                SwipeConfirm(enabled = true) { onCommit() }
                Spacer(Modifier.height(10.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(46.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Surface2)
                        .border(1.5.dp, Ink, RoundedCornerShape(16.dp))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = onDismiss,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("取消", color = Text2, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}

/** 通用二次确认弹窗（P2-1 删除订阅等破坏性操作）。 */
@Composable
private fun ConfirmDialog(
    title: String,
    message: String,
    confirmLabel: String,
    danger: Boolean = false,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    BackHandler(enabled = shown) { onDismiss() }
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.5f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
                ),
        )
        AnimatedVisibility(
            visible = shown,
            enter = scaleIn(
                animationSpec = tween(240, easing = PopIn),
                initialScale = 0.88f,
            ) + fadeIn(tween(200, easing = PopIn)),
            exit = scaleOut(animationSpec = tween(190, easing = EaseOut), targetScale = 0.94f) + fadeOut(tween(150)),
            modifier = Modifier.align(Alignment.Center),
        ) {
            Column(
                Modifier
                    .widthIn(max = 360.dp)
                    .fillMaxWidth(0.86f)
                    .stickerPopup(28.dp)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { /* 吞掉空白区点击 */ }
                    .padding(20.dp),
            ) {
                Text(title, style = dialogStyle())
                Spacer(Modifier.height(8.dp))
                Text(message, style = bodyStyle(Text2))
                Spacer(Modifier.height(18.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(
                        Modifier
                            .weight(1f)
                            .height(46.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(Surface2)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = onDismiss,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("取消", color = Text2, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    }
                    Box(
                        Modifier
                            .weight(1f)
                            .height(46.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (danger) Red else Ink)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = onConfirm,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(confirmLabel, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// 解析与格式化
// ---------------------------------------------------------------------------

private fun resolveName(start: String, nowMap: Map<String, String>): String {
    var name = start
    repeat(4) {
        val next = nowMap[name]
        if (next.isNullOrEmpty() || next == name) return name
        name = next
    }
    return name
}

private fun stripEmoji(raw: String): String {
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

private fun shortNodeName(raw: String): String {
    val clean = stripEmoji(raw)
    return clean.substringBefore(" | ").trim().ifEmpty { clean }
}

private fun typeLabel(raw: String): String = when (raw.lowercase(Locale.US)) {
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

private fun delayColor(delayMs: Long, onInk: Boolean = false): Color = when {
    delayMs <= 0 -> if (onInk) OnInkMuted else Text3
    delayMs < 200 -> if (onInk) GreenInk else Green
    delayMs < 500 -> if (onInk) AmberInk else Amber
    else -> if (onInk) RedInk else Red
}

private fun compactCidr(cidr: String): String {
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

private fun byteText(bytes: Long): String {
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
private fun isInfoNode(name: String, type: String = ""): Boolean {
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

private fun parseGroups(raw: String): List<ProxyGroupUi> = runCatching {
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

private fun parseDelays(raw: String): Map<String, Long> = runCatching {
    val obj = JSONObject(raw)
    buildMap {
        val keys = obj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            put(k, obj.optLong(k))
        }
    }
}.getOrDefault(emptyMap())

private fun parseLogs(raw: String): List<LogLine> = runCatching {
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