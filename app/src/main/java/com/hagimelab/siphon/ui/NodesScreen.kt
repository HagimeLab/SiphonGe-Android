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
internal fun NodeRow(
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
internal fun SubscriptionSheet(
    subs: List<Subscription>,
    activeId: String,
    onDismiss: () -> Unit,
    onImport: () -> Unit,
    onSwitchSub: (Subscription) -> Unit,
    onRefreshSub: (Subscription) -> Unit,
    onDeleteRequest: (Subscription) -> Unit,
    onDeleteBatchRequest: (List<Subscription>) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    var manageMode by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    LaunchedEffect(subs) {
        val valid = subs.map { it.id }.toSet()
        selectedIds = selectedIds.intersect(valid)
        if (subs.isEmpty()) manageMode = false
    }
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
                                manageMode -> "已选 ${selectedIds.size} 份 · 点订阅可多选"
                                subs.isEmpty() -> "还没有订阅，先导入一份"
                                activeName != null -> "${subs.size} 份订阅 · 当前 $activeName"
                                else -> "${subs.size} 份订阅"
                            },
                            style = metaStyle(Text3),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (subs.isNotEmpty()) {
                        val mSrc = remember { MutableInteractionSource() }
                        Box(
                            Modifier
                                .pressScale(mSrc, 0.94f)
                                .clip(RoundedCornerShape(9.dp))
                                .background(if (manageMode) Ink else Surface)
                                .border(1.dp, if (manageMode) Ink else Hairline, RoundedCornerShape(9.dp))
                                .clickable(interactionSource = mSrc, indication = null) {
                                    manageMode = !manageMode
                                    selectedIds = emptySet()
                                }
                                .padding(horizontal = 9.dp, vertical = 5.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                if (manageMode) "完成" else "管理",
                                style = metaMedium(if (manageMode) OnInk else Text2),
                            )
                        }
                        Spacer(Modifier.width(6.dp))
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
                                manageMode = manageMode,
                                selected = s.id in selectedIds,
                                onToggleSelect = {
                                    selectedIds = if (s.id in selectedIds) selectedIds - s.id else selectedIds + s.id
                                },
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
                if (manageMode) {
                    val canDelete = selectedIds.isNotEmpty()
                    Box(
                        Modifier
                            .padding(horizontal = 20.dp)
                            .fillMaxWidth()
                            .height(50.dp)
                            .pressScale(ctaSrc, 0.98f)
                            .clip(RoundedCornerShape(16.dp))
                            .background(if (canDelete) Red else Text3.copy(alpha = 0.35f))
                            .clickable(
                                interactionSource = ctaSrc,
                                indication = null,
                                enabled = canDelete,
                            ) {
                                val targets = subs.filter { it.id in selectedIds }
                                if (targets.isNotEmpty()) onDeleteBatchRequest(targets)
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            if (canDelete) "删除所选（${selectedIds.size}）" else "请选择要删除的订阅",
                            color = Color.White,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                } else {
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
}

@Composable
internal fun NodePickerSheet(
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
internal fun SubRow(
    sub: Subscription,
    active: Boolean,
    manageMode: Boolean = false,
    selected: Boolean = false,
    onToggleSelect: () -> Unit = {},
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
            .background(if (selected) PinkSoft else if (active) PinkSoft else Surface2)
            .border(
                if (active || selected) 2.dp else 1.25.dp,
                if (active || selected) Ink else Ink.copy(alpha = 0.4f),
                RoundedCornerShape(16.dp),
            )
            .clickable(interactionSource = rowSrc, indication = null) {
                if (manageMode) onToggleSelect() else onSwitch()
            }
            .padding(start = 14.dp, end = 8.dp, top = 11.dp, bottom = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (manageMode) {
            Box(
                Modifier
                    .size(19.dp)
                    .clip(CircleShape)
                    .background(if (selected) Ink else Color.Transparent)
                    .border(1.5.dp, if (selected) Ink else HairlineStrong, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                if (selected) AppIcon(IconKind.Check, OnInk, 11.dp, 2.4.dp)
            }
        } else {
            Box(
                Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(if (active) Green else HairlineStrong)
            )
        }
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
        if (!manageMode) {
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
                Spacer(Modifier.width(2.dp))
            }
            // 删除入口对所有订阅开放（包括当前订阅；删除后由上层确认并处理运行时配置）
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
