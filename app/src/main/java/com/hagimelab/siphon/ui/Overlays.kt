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

internal data class TabItem(val label: String, val icon: IconKind)

@Composable
internal fun DockTabBar(
    tab: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val items = listOf(
        TabItem("概览", IconKind.Route),
        TabItem("日志", IconKind.Logs),
        TabItem("设置", IconKind.Sliders),
    )
    // 悬浮胶囊：浮在页面内容之上，四周留出可见间隙，选中指示器在三个 tab 间弹着走
    Box(
        modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(start = 26.dp, end = 26.dp, top = 8.dp, bottom = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        BoxWithConstraints(
            Modifier
                .widthIn(max = 340.dp)
                .fillMaxWidth()
                .height(60.dp)
                .drawBehind {
                    val o = 5.dp.toPx()
                    drawRoundRect(
                        color = Ink,
                        topLeft = Offset(0f, o),
                        size = size,
                        cornerRadius = CornerRadius(30.dp.toPx(), 30.dp.toPx()),
                    )
                }
                .clip(RoundedCornerShape(30.dp))
                .background(Surface)
                .border(2.dp, Ink, RoundedCornerShape(30.dp)),
        ) {
            val slotW = maxWidth / items.size
            val pillW = 58.dp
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
                        translationY = 8.dp.toPx()
                        scaleX = 1f + pillStretch.value
                        scaleY = 1f - pillStretch.value * 0.5f
                    }
                    .width(pillW)
                    .height(44.dp)
                    .clip(RoundedCornerShape(18.dp))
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
internal fun ToastHost(text: String?, modifier: Modifier = Modifier) {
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
internal fun ToastPill(text: String) {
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
internal fun SpeedReportHost(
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
internal fun SpeedReportCard(report: SpeedReport, onDismiss: () -> Unit) {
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
internal fun SwipeConfirm(enabled: Boolean, onCommit: () -> Unit) {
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
internal fun SwipeDisconnectSheet(onDismiss: () -> Unit, onCommit: () -> Unit) {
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
internal fun ConfirmDialog(
    title: String,
    message: String,
    confirmLabel: String,
    danger: Boolean = false,
    dismissLabel: String? = "取消",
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
                    if (dismissLabel != null) {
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
                            Text(dismissLabel, color = Text2, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        }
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
