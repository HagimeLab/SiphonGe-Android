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
internal fun OverviewScreen(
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
internal fun OverviewTopBar(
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
internal fun HeroCard(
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
internal fun RateRow(connected: Boolean) {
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
internal fun EgressBlock(info: EgressInfo?, loading: Boolean, onRetry: () -> Unit, directMode: Boolean = false) {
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
internal fun ActiveSubCard(sub: Subscription?, onOpen: () -> Unit) {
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
internal fun ConfigPanel(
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
