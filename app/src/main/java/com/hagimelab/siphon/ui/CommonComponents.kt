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
internal fun UptimeLabel(running: Boolean, modifier: Modifier = Modifier) {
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
internal fun LatencyBadge(delayMs: Long, modifier: Modifier = Modifier) {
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
internal fun BreathingDot(color: Color, active: Boolean, size: Dp = 7.dp) {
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
internal fun InlineTag(text: String, tint: Color) {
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
internal fun HeroMetric(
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

@Composable
internal fun KindTag(text: String) {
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
internal fun StatCell(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(label, style = metaStyle(Text3))
        Spacer(Modifier.height(4.dp))
        RollingNumber(text = value, style = dataStyle(19, TextMain, FontWeight.Medium))
    }
}

@Composable
internal fun ScreenHeader(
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
internal fun TestButton(testing: Boolean, enabled: Boolean, onClick: () -> Unit) {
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
internal fun FilterChip(label: String, selected: Boolean, onClick: () -> Unit) {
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
internal fun SearchField(query: String, onQueryChange: (String) -> Unit) {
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
internal fun EmptyState(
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
internal fun ActionPill(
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
internal fun SoftChip(text: String, onClick: () -> Unit) {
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
internal fun Spinner(size: Dp, color: Color, strokeWidth: Dp = 2.dp) {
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
internal fun HubLabel(text: String) {
    Text(
        text,
        style = metaStyle(Text3),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 8.dp),
    )
}

@Composable
internal fun HubChip(label: String, selected: Boolean, onClick: () -> Unit) {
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
