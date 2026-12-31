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

    fun reset() {
        down = List(N) { 0f }
        up = List(N) { 0f }
    }

    /**
     * 每秒推进一格，写入这一秒内 5Hz 速率读数的平均值。
     * 只做时间窗左移 + 补真实均值：不再做 EMA 平滑或停摆补帧，
     * 曲线上每一格都对应真实的一秒平均速率，峰值也按真实值等比绘制。
     */
    fun push(downRate: Float, upRate: Float) {
        down = down.drop(1) + max(0f, downRate)
        up = up.drop(1) + max(0f, upRate)
    }
}

/**
 * 纵轴「满格」量程：从 1 KB/s 起按 2 倍档位往上取，保证峰值 ≤ 满格的 ~91%。
 *
 * - 固定档位（而不是 max×1.15）避免 3 B/s 的小抖动被拉成顶天立地的大山峰；
 * - 下行 / 上行共用同一把尺，两条曲线的高低可以直接比较。
 */
internal fun nicePeak(v: Float): Float {
    var p = 1024f
    while (p < v * 1.10f && p < 1024f * 1024f * 1024f) p *= 2f
    return p
}

@Composable
internal fun TrafficChart(
    down: List<Float>,
    up: List<Float>,
    active: Boolean,
    modifier: Modifier = Modifier,
) {
    // 采样窗口每 tick 整体左移一格、右侧补一个新点，用时段平移代替逐点插值：
    // 整条曲线先停在「上一格」，再在一秒内滑回当前格，与数据左移一格正好抵消。
    val tickAt = remember(down) { System.nanoTime() }
    var prevTickAt by remember { mutableLongStateOf(0L) }
    var tickGap by remember { mutableFloatStateOf(1f) }
    val slideNow = remember { mutableFloatStateOf(0f) }
    SideEffect {
        if (tickAt != prevTickAt) {
            if (prevTickAt != 0L) {
                val measured = (tickAt - prevTickAt) / 1_000_000_000f
                if (measured in 0.35f..2.5f) tickGap = measured
            }
            prevTickAt = tickAt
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
    val peakTarget = remember(down, up) {
        val mx = max(down.maxOrNull() ?: 0f, up.maxOrNull() ?: 0f)
        if (mx <= 0.5f) 1024f else nicePeak(mx)
    }
    val peakAnim = remember { Animatable(1024f) }
    // 量程升要快（别把新峰削平），降要慢（尖峰滑出窗口时整条曲线别跟着一缩）
    LaunchedEffect(peakTarget) {
        val growing = peakTarget > peakAnim.value
        peakAnim.animateTo(peakTarget, tween(if (growing) 320 else 1800, easing = EaseOut))
    }
    val hasData = active && (down.any { it > 0.5f } || up.any { it > 0.5f })
    // 窗口内真实峰值：右上角报「这 28 秒最高到过多少」，和左上角的满格量程互为参照
    val windowPeak = max(down.maxOrNull() ?: 0f, up.maxOrNull() ?: 0f)
    val shape = RoundedCornerShape(16.dp)

    Column(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Surface2)
            .border(1.5.dp, Ink.copy(alpha = 0.78f), shape)
            .padding(horizontal = 12.dp, vertical = 9.dp),
    ) {
        // 图例用「线段」而不是圆点：一眼对上画布里墨粗线 = 下载、粉细线 = 上传
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(width = 14.dp, height = 3.dp).clip(CircleShape).background(Ink))
            Spacer(Modifier.width(5.dp))
            Text("下载", style = metaStyle(Text2))
            Spacer(Modifier.width(12.dp))
            Box(Modifier.size(width = 14.dp, height = 2.dp).clip(CircleShape).background(PinkDeep))
            Spacer(Modifier.width(5.dp))
            Text("上传", style = metaStyle(Text2))
            Spacer(Modifier.weight(1f))
            Text(
                if (hasData) "峰值 ${byteText(windowPeak.roundToLong())}/s" else "峰值 —",
                style = dataStyle(10, Text3, FontWeight.Normal),
                maxLines = 1,
            )
        }
        Spacer(Modifier.height(6.dp))
        Box(Modifier.fillMaxWidth().height(68.dp)) {
            Canvas(Modifier.fillMaxSize().graphicsLayer { clip = true }) {
                val n = down.size
                val w = size.width
                val h = size.height
                // 顶部留一条字的空档：满格量程直接标在最高那条虚线上，不用再猜纵轴
                val padTop = 16.dp.toPx()
                val baseY = h - 2.dp.toPx()
                val span = baseY - padTop

                // 参考系：满格线 + 半格线（手绘感虚线）+ 一条实基线，空数据时骨架也成立
                listOf(1f, 0.5f).forEach { frac ->
                    val y = baseY - span * frac
                    drawLine(
                        color = Ink.copy(alpha = 0.13f),
                        start = Offset(0f, y),
                        end = Offset(w, y),
                        strokeWidth = 1.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 5.dp.toPx())),
                    )
                }
                drawLine(
                    color = Ink.copy(alpha = 0.38f),
                    start = Offset(0f, baseY),
                    end = Offset(w, baseY),
                    strokeWidth = 1.5.dp.toPx(),
                )
                if (!hasData || n < 2) return@Canvas

                val peak = peakAnim.value.coerceAtLeast(1f)
                val slideV = slideNow.floatValue
                // 新点落在右缘内 padX 处（而不是滑出画布外）：末端圆点始终完整可见，
                // 新样本到点后在右缘出现，整条曲线向左推进一格。
                val padX = 8.dp.toPx()
                val plotW = w - padX * 2
                fun xAt(i: Int) = padX + plotW * (i + slideV - 1f) / (n - 1).toFloat()
                fun yAt(v: Float) = baseY - (v / peak).coerceIn(0f, 1f) * span

                // Catmull-Rom 转贝塞尔：两条线共用同一套插值，曲率语言一致
                fun pathOf(values: List<Float>): Path {
                    val p = Path()
                    p.moveTo(xAt(0), yAt(values[0]))
                    for (i in 0 until n - 1) {
                        val p0x = xAt(max(i - 1, 0)); val p0y = yAt(values[max(i - 1, 0)])
                        val p1x = xAt(i); val p1y = yAt(values[i])
                        val p2x = xAt(i + 1); val p2y = yAt(values[i + 1])
                        val p3x = xAt(minOf(i + 2, n - 1)); val p3y = yAt(values[minOf(i + 2, n - 1)])
                        p.cubicTo(
                            p1x + (p2x - p0x) / 6f, p1y + (p2y - p0y) / 6f,
                            p2x - (p3x - p1x) / 6f, p2y - (p3y - p1y) / 6f,
                            p2x, p2y,
                        )
                    }
                    return p
                }

                val downPath = pathOf(down)
                val upPath = pathOf(up)

                // 下载线下方铺一层腮红粉渐变（贴纸色），让主曲线有体积感
                val fill = Path().apply {
                    addPath(downPath)
                    lineTo(xAt(n - 1), baseY)
                    lineTo(xAt(0), baseY)
                    close()
                }
                drawPath(
                    fill,
                    brush = Brush.verticalGradient(
                        0f to Pink.copy(alpha = 0.50f),
                        1f to Pink.copy(alpha = 0.04f),
                    ),
                )

                // 上传：粉深色实线压在下层；下载：墨色粗实线是主线
                drawPath(
                    upPath,
                    color = PinkDeep,
                    style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                )
                drawPath(
                    downPath,
                    color = Ink,
                    style = Stroke(width = 2.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                )

                // 末端标记：白底墨圈圆点（贴纸式）+ 垂到基线的虚线。
                // 两条线几乎贴在一起时把上传点往上让（撞到顶再整体下移），保证两个圆点始终分得清
                val lastX = xAt(n - 1)
                if (lastX in -8f..(w + 8f)) {
                    val minGap = 9.dp.toPx()
                    var downY = yAt(down[n - 1])
                    var upY = yAt(up[n - 1])
                    if (abs(downY - upY) < minGap) upY = downY - minGap
                    val topLimit = padTop - 3.dp.toPx()
                    if (upY < topLimit) {
                        val push = topLimit - upY
                        upY += push
                        downY += push
                    }
                    downY = downY.coerceAtMost(baseY - 1.dp.toPx())
                    upY = upY.coerceAtMost(downY - minGap)

                    drawLine(
                        color = Ink.copy(alpha = 0.22f),
                        start = Offset(lastX, upY),
                        end = Offset(lastX, baseY),
                        strokeWidth = 1.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(2.dp.toPx(), 3.dp.toPx())),
                    )
                    drawCircle(Surface, 3.8.dp.toPx(), Offset(lastX, upY))
                    drawCircle(PinkDeep, 3.8.dp.toPx(), Offset(lastX, upY), style = Stroke(width = 1.8.dp.toPx()))
                    drawCircle(PinkDeep, 1.3.dp.toPx(), Offset(lastX, upY))

                    drawCircle(Surface, 4.8.dp.toPx(), Offset(lastX, downY))
                    drawCircle(Ink, 4.8.dp.toPx(), Offset(lastX, downY), style = Stroke(width = 2.1.dp.toPx()))
                    drawCircle(Ink, 1.8.dp.toPx(), Offset(lastX, downY))
                }
            }
            if (hasData) {
                // 满格量程贴在最高那条虚线上方；空数据时不让它和「等待流量…」抢位置
                Text(
                    "${byteText(peakAnim.value.roundToLong())}/s",
                    style = dataStyle(10, Text3, FontWeight.Normal),
                    maxLines = 1,
                    modifier = Modifier.align(Alignment.TopStart),
                )
            } else {
                // 空状态标签垫一条纸色底，把穿过它的中线虚线让开
                Text(
                    if (active) "等待流量…" else "未连接",
                    style = metaStyle(Text3),
                    modifier = Modifier
                        .align(Alignment.Center)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Surface2)
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }
        }
        Spacer(Modifier.height(3.dp))
        Row(Modifier.fillMaxWidth()) {
            Text("-28 秒", style = dataStyle(10, Text3, FontWeight.Normal))
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                Text("-14 秒", style = dataStyle(10, Text3, FontWeight.Normal))
            }
            Text("现在", style = dataStyle(10, Text3, FontWeight.Normal))
        }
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
