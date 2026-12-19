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

internal object TrafficTrend {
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

internal fun chartPeakOf(values: List<Float>, floor: Float): Float {
    val mx = values.maxOrNull() ?: 0f
    return max(mx * 1.15f, floor)
}

@Composable
internal fun TrafficChart(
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
internal fun IosSwitch(checked: Boolean, pending: Boolean = false, onToggle: () -> Unit) {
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
internal fun ModeSegmented(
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
