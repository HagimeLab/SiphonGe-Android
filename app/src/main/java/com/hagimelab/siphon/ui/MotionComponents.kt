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

internal val EaseOut = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)

/** 弹窗标准入场曲线 cubic-bezier(0.16, 1, 0.3, 1)：起步快、尾巴收得干净。 */

internal val PopIn = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)

/** 回弹过冲曲线 cubic-bezier(0.34, 1.56, 0.64, 1)：Done Burst / 落位。 */

internal val BackOut = CubicBezierEasing(0.34f, 1.56f, 0.64f, 1f)

/**
 * 贴纸卡（猫耳贴纸风）：2dp 粗墨描边 + 下方 3dp 实心硬阴影。
 * 阴影画在组件边界之外，父容器不裁剪就能露出底边厚度。
 */

internal fun Modifier.surfaceCard(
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

internal fun Modifier.stickerPopup(radius: Dp = 28.dp, color: Color = Surface): Modifier {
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

internal fun Modifier.sheetSurface(radius: Dp = 30.dp, color: Color = Surface): Modifier {
    val shape = RoundedCornerShape(topStart = radius, topEnd = radius)
    return this.clip(shape).background(color).border(2.dp, Ink, shape)
}

/** 按下挤压（squash）：纵向比横向多收一点，松手用带回弹的弹簧弹回。 */

@Composable
internal fun Modifier.pressScale(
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

internal fun Modifier.sheetDrag(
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
internal fun MascotAvatar(size: Dp = 42.dp, radius: Dp = 14.dp, modifier: Modifier = Modifier) {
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
internal fun PawPrint(size: Dp = 22.dp, color: Color = Color(0xFFB7BFD4), modifier: Modifier = Modifier) {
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

internal enum class IconKind {
    Route, Server, Logs, Sliders, Plus, ChevronRight, Close, Copy, Check, Search, ArrowRight, ChevronDoubleRight, Pulse,
    QrCode, FileDoc, Link
}

@Composable
internal fun AppIcon(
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
internal fun AnimatedCheck(progress: Float, color: Color, size: Dp) {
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
internal fun DoneBurstBadge() {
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
internal fun RevealBlock(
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
internal fun RollingNumber(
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

internal object SessionClock {
    var startedAt by mutableStateOf(0L)
}

/** 连接时长：自己按秒走，只重组这一小块。 */
