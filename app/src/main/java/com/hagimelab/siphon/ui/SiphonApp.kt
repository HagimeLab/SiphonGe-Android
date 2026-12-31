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
    // 隐藏的单节点测速（开启时 / 打开节点面板时）：只刷新该节点延迟，不展示测速弹窗。
    var silentPingJob by remember { mutableStateOf<Job?>(null) }
    var silentPingToken by remember { mutableIntStateOf(0) }
    var startupPingDone by remember { mutableStateOf(false) }
    var nodeSheetPinged by remember { mutableStateOf(false) }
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
    // 删除订阅二次确认（P2-1；支持单条与批量，含当前激活订阅）
    var pendingDelete by remember { mutableStateOf<List<Subscription>>(emptyList()) }
    // 应用内更新（GitHub Releases）：检查结果、下载进度、已下载待安装的 APK
    var updateDialog by remember { mutableStateOf<UpdateInfo?>(null) }
    var updateChecking by remember { mutableStateOf(false) }
    var updateBusy by remember { mutableStateOf(false) }
    var updateProgress by remember { mutableFloatStateOf(-1f) }
    var updateStatus by remember { mutableStateOf("") }
    var updateError by remember { mutableStateOf<String?>(null) }
    var updateApk by remember { mutableStateOf<File?>(null) }
    val updateMainHandler = remember { Handler(Looper.getMainLooper()) }
    // 设置页「断开连接」走滑动确认（P2-2，SwipeConfirm 不再是死代码）
    var disconnectConfirm by remember { mutableStateOf(false) }
    // 无法开启代理的提示弹窗（无订阅 / 订阅配置损坏或无法解密）
    var noticeMessage by remember { mutableStateOf<String?>(null) }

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

    // 走势采样挂在页面容器之外：切 tab 只是把概览移出组合树，采样不能停。
    // 以 200ms 节拍读取 5Hz 速率流，累计满 1 秒取平均写入一个采样点：
    // 每格 = 这一秒的真实平均速率（只取秒边界那一个瞬时值会漏掉突发）。
    LaunchedEffect(Unit) {
        var accDown = 0f
        var accUp = 0f
        var count = 0
        var windowStart = 0L
        while (true) {
            delay(200)
            if (!VpnStateHolder.state.value.running) {
                accDown = 0f
                accUp = 0f
                count = 0
                windowStart = 0L
                continue
            }
            val now = System.nanoTime()
            if (windowStart == 0L) windowStart = now
            val r = VpnStateHolder.rates.value
            accDown += r.downRate.toFloat()
            accUp += r.upRate.toFloat()
            count++
            if ((now - windowStart) / 1_000_000L >= 1000L) {
                TrafficTrend.push(accDown / count, accUp / count)
                accDown = 0f
                accUp = 0f
                count = 0
                windowStart = now
            }
        }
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
            json == null -> "尚未导入订阅"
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

    // 外部（MCP）可能修改路由模式或激活订阅：轻量轮询偏好与激活项并同步 UI。
    LaunchedEffect(Unit) {
        while (true) {
            delay(1500)
            val persistedMode = prefs.getString(SiphonVpnService.KEY_MODE, "rule") ?: "rule"
            val idx = modes.indexOf(persistedMode).coerceAtLeast(0)
            if (idx != modeIndex) modeIndex = idx
            val persistedActive = SubscriptionStore.activeId(context)
            if (persistedActive != activeIdState) {
                activeIdState = persistedActive
                subs = withContext(Dispatchers.IO) {
                    runCatching { SubscriptionStore.load(context) }.getOrDefault(emptyList())
                }
                refreshSummary()
                refreshGroups()
            }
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

    fun cancelSilentPing() {
        silentPingToken++
        silentPingJob?.cancel()
        silentPingJob = null
    }

    fun testGroupForNode(nodeName: String): String {
        val groupTypes = setOf("select", "url-test", "fallback", "load-balance", "relay")
        fun containsAsNode(g: ProxyGroupUi): Boolean = g.members.any {
            it.name == nodeName && it.type.lowercase(Locale.US) !in groupTypes
        }
        val primary = groups.firstOrNull()?.name.orEmpty()
        val pg = groups.firstOrNull { it.name == primary }
        if (pg != null && containsAsNode(pg)) return primary
        return groups.firstOrNull(::containsAsNode)?.name ?: primary
    }

    // 隐藏测速：只测当前选中的节点并回填延迟，不进入「测速中」整组状态，也不弹测速报告。
    // 只有用户主动点「测速」才会弹出结果，这两次后台刷新保持静默。
    fun startSilentPing(groupName: String, nodeName: String) {
        if (!stateRef.value.running || testing != null) return
        if (groupName.isBlank() || nodeName.isBlank()) return
        if (isInfoNode(nodeName)) return
        if (nodeName.equals("DIRECT", ignoreCase = true) || nodeName.equals("REJECT", ignoreCase = true)) return
        val kind = groups.asSequence()
            .flatMap { it.members.asSequence() }
            .firstOrNull { it.name == nodeName }
            ?.type?.lowercase(Locale.US).orEmpty()
        if (kind == "direct" || kind == "reject" || kind in setOf("select", "url-test", "fallback", "load-balance")) return
        silentPingToken++
        val token = silentPingToken
        silentPingJob?.cancel()
        silentPingJob = scope.launch {
            val ms = withContext(Dispatchers.IO) {
                runCatching {
                    var r = Bridge.testNodeDelay(
                        groupName, nodeName, SPEED_TARGET_URLS[0].first, SPEED_TARGET_URLS[0].second
                    )
                    if (r == -5L && silentPingToken == token) {
                        r = Bridge.testNodeDelay(
                            groupName, nodeName, SPEED_TARGET_URLS[1].first, SPEED_TARGET_URLS[1].second
                        )
                    }
                    r
                }.getOrDefault(-9L)
            }
            if (silentPingToken == token && stateRef.value.running && ms > 0L) {
                delays = delays + (nodeName to ms)
            }
            if (silentPingToken == token) silentPingJob = null
        }
    }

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
    // 内核/服务层因无订阅或配置不可用阻断启动时，同样弹出明确提示（覆盖磁贴/通知/外部触发路径）
    LaunchedEffect(state.lastError) {
        val err = state.lastError
        if (err == SiphonVpnService.MSG_NO_SUBSCRIPTION || err == SiphonVpnService.MSG_CONFIG_UNAVAILABLE) {
            noticeMessage = err
        }
    }
    // 出口 IP：连上后等隧道稳定再查，避免查到切换前的旧出口；断开就清空。
    // 分组名进 key：配置刚加载完那会儿 groups 还是空的，等它到齐再查一次，
    // 否则会带着空组名去问内核，被兜底成本机直连的地址。
    // activeNode 也进 key：健康检查每轮（约 3 分钟）把「自动选择」切到更快的节点后，
    // 出口 IP 必须跟着换，否则界面还挂着上一个节点的地址。
    val primaryGroup = groups.firstOrNull()?.name.orEmpty()
    // 开启 VPN 后隐藏测速一次当前选中的节点：只回填延迟，不弹测速菜单/报告。
    // 等 groups 加载出 activeNode 再触发；每次连接只触发一次。
    LaunchedEffect(state.running, primaryGroup, activeNode) {
        if (!state.running) {
            startupPingDone = false
            cancelSilentPing()
            return@LaunchedEffect
        }
        if (startupPingDone) return@LaunchedEffect
        if (primaryGroup.isBlank() || activeNode.isBlank()) return@LaunchedEffect
        if (isInfoNode(activeNode) ||
            activeNode.equals("DIRECT", ignoreCase = true) ||
            activeNode.equals("REJECT", ignoreCase = true)
        ) {
            startupPingDone = true
            return@LaunchedEffect
        }
        startupPingDone = true
        startSilentPing(testGroupForNode(activeNode), activeNode)
    }
    // 打开节点面板时同样静默刷新当前节点延迟，节点列表直接显示，不弹测速结果。
    LaunchedEffect(nodeSheetOpen, state.running, primaryGroup, activeNode) {
        if (!nodeSheetOpen) {
            nodeSheetPinged = false
            return@LaunchedEffect
        }
        if (nodeSheetPinged || !state.running) return@LaunchedEffect
        if (primaryGroup.isBlank() || activeNode.isBlank()) return@LaunchedEffect
        if (isInfoNode(activeNode) ||
            activeNode.equals("DIRECT", ignoreCase = true) ||
            activeNode.equals("REJECT", ignoreCase = true)
        ) {
            nodeSheetPinged = true
            return@LaunchedEffect
        }
        nodeSheetPinged = true
        startSilentPing(testGroupForNode(activeNode), activeNode)
    }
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
        cancelSilentPing()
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
        // 用户主动测速接管当前节点刷新，隐藏测速的迟到结果直接作废。
        cancelSilentPing()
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
            else -> {
                if (SubscriptionStore.active(context) == null) {
                    noticeMessage = SiphonVpnService.MSG_NO_SUBSCRIPTION
                    return
                }
                onConnect()
            }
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

    fun checkUpdate(silent: Boolean) {
        if (updateChecking || updateBusy) return
        updateChecking = true
        scope.launch {
            val res = withContext(Dispatchers.IO) { runCatching { Updater.checkForUpdate(context) } }
            updateChecking = false
            res.onSuccess { info ->
                if (info == null) {
                    if (!silent) toast = "当前已是最新版本 v${Updater.currentVersion(context)}"
                } else {
                    updateDialog = info
                    updateError = null
                    updateApk = null
                    updateProgress = -1f
                    updateStatus = ""
                }
            }.onFailure { e ->
                if (!silent) toast = "检查更新失败：${friendlyError(e)}"
            }
        }
    }

    fun startUpdateDownload(info: UpdateInfo) {
        if (updateBusy) return
        updateBusy = true
        updateError = null
        updateApk = null
        updateProgress = if (info.apkSize > 0L) 0f else -1f
        updateStatus = "正在连接 GitHub…"
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    Updater.downloadApk(context, info) { done, total ->
                        updateMainHandler.post {
                            if (total > 0L) updateProgress = (done.toFloat() / total).coerceIn(0f, 1f)
                            updateStatus = "正在下载 ${formatBytes(done)}" +
                                if (total > 0L) " / ${formatBytes(total)}" else ""
                        }
                    }
                }
            }
            updateBusy = false
            res.onSuccess { apk ->
                updateApk = apk
                updateProgress = 1f
                updateStatus = "下载完成 · 点击「安装更新」覆盖安装，已有订阅与设置会自动保留"
                if (!Updater.canInstall(context)) {
                    Updater.openUnknownSourcesSettings(context)
                    toast = "请允许「安装未知应用」，返回后点「安装更新」"
                } else {
                    runCatching { Updater.install(context, apk) }.onFailure { e ->
                        updateError = "拉起系统安装器失败：${friendlyError(e)}"
                    }
                }
            }.onFailure { e ->
                updateProgress = -1f
                updateStatus = ""
                updateError = "下载失败：${friendlyError(e)}"
            }
        }
    }

    fun installDownloadedUpdate() {
        val apk = updateApk ?: return
        updateError = null
        if (!Updater.canInstall(context)) {
            Updater.openUnknownSourcesSettings(context)
            toast = "请允许「安装未知应用」，返回后点「安装更新」"
            return
        }
        runCatching { Updater.install(context, apk) }.onFailure { e ->
            updateError = "拉起系统安装器失败：${friendlyError(e)}"
        }
    }

    // 启动后静默检查一次 GitHub 最新 Release；有新版本才弹更新提示（含更新日志）
    LaunchedEffect(Unit) {
        delay(1500)
        if (updateDialog == null && !updateBusy && !updateChecking) {
            updateChecking = true
            val res = withContext(Dispatchers.IO) { runCatching { Updater.checkForUpdate(context) } }
            updateChecking = false
            res.onSuccess { info ->
                if (info != null && updateDialog == null) {
                    updateDialog = info
                    updateError = null
                    updateApk = null
                    updateProgress = -1f
                    updateStatus = ""
                }
            }
        }
    }

    val overlayOpen = importKind != null || subsSheetOpen || nodeSheetOpen || qrOpen || updateDialog != null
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
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val s = 1f - 0.035f * recede
                    scaleX = s
                    scaleY = s
                    alpha = 1f - 0.26f * recede
                },
        ) {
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
                                scope.launch {
                                    if (!state.running) {
                                        modeIndex = idx
                                        prefs.edit().putString(SiphonVpnService.KEY_MODE, modes[idx]).apply()
                                        toast = "路由模式：${modeLabels[idx]}，连接后生效"
                                        return@launch
                                    }
                                    val prev = modeIndex
                                    val err = withContext(Dispatchers.IO) {
                                        runCatching { Bridge.setMode(modes[idx]) }.exceptionOrNull()
                                    }
                                    if (err == null) {
                                        modeIndex = idx
                                        prefs.edit().putString(SiphonVpnService.KEY_MODE, modes[idx]).apply()
                                        toast = "路由模式：${modeLabels[idx]}"
                                    } else {
                                        // 内核切换失败时保持原模式，不把未生效的模式写进偏好
                                        modeIndex = prev
                                        toast = "切换失败：${friendlyError(err)}"
                                    }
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
                            updateChecking = updateChecking,
                            onCheckUpdate = { checkUpdate(silent = false) },
                            onToast = { toast = it },
                        )
                    }
                }

                ToastHost(toast, Modifier.align(Alignment.TopCenter))

                DockTabBar(
                    tab = tab,
                    onSelect = { tab = it },
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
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
                onDeleteRequest = { sub -> pendingDelete = listOf(sub) },
                onDeleteBatchRequest = { list -> if (list.isNotEmpty()) pendingDelete = list },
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

        // 删除订阅二次确认（支持批量与当前激活订阅）：删除前展示影响范围
        if (pendingDelete.isNotEmpty()) {
            val targets = pendingDelete
            val names = targets.joinToString("、") { "「${it.name}」" }
            val includesActive = targets.any { it.id == activeIdState }
            val tunnelBusy = state.running || state.desiredRunning || state.connecting
            ConfirmDialog(
                title = if (targets.size == 1) "删除订阅" else "删除 ${targets.size} 份订阅",
                message = buildString {
                    append(if (targets.size == 1) "确定删除$names？" else "确定删除以下订阅：$names？")
                    if (includesActive) {
                        append(if (tunnelBusy) "其中包含当前订阅，删除后会立即断开连接并清除运行时配置；" else "其中包含当前订阅，删除后会清除已保存的运行时配置；")
                    } else {
                        append("删除后需要重新导入才能恢复。")
                    }
                },
                confirmLabel = "删除",
                danger = true,
                onDismiss = { pendingDelete = emptyList() },
                onConfirm = {
                    pendingDelete = emptyList()
                    scope.launch {
                        val ids = targets.map { it.id }.toSet()
                        val wasActive = withContext(Dispatchers.IO) {
                            SubscriptionStore.removeMany(context, ids, configFile)
                        }
                        if (wasActive) {
                            val cur = stateRef.value
                            if (cur.running || cur.desiredRunning || cur.connecting) onDisconnect()
                            runCatching { if (configFile.exists()) configFile.delete() }
                        }
                        subs = withContext(Dispatchers.IO) {
                            runCatching { SubscriptionStore.load(context) }.getOrDefault(emptyList())
                        }
                        activeIdState = SubscriptionStore.activeId(context)
                        refreshSummary()
                        refreshGroups()
                        toast = when {
                            targets.size == 1 && !wasActive -> "已删除 ${targets.first().name}"
                            targets.size == 1 -> "已删除当前订阅，连接已断开"
                            wasActive -> "已删除 ${targets.size} 份订阅（含当前订阅），连接已断开"
                            else -> "已删除 ${targets.size} 份订阅"
                        }
                    }
                },
            )
        }

        // 无订阅 / 配置损坏时的阻断提示（单按钮，不提供继续开启）
        noticeMessage?.let { msg ->
            ConfirmDialog(
                title = "无法开启代理",
                message = msg,
                confirmLabel = "知道了",
                dismissLabel = null,
                onDismiss = { noticeMessage = null },
                onConfirm = { noticeMessage = null },
            )
        }

        // 应用内更新浮层：展示更新日志 + 下载进度 / 安装入口
        updateDialog?.let { info ->
            val ready = updateApk != null
            UpdateDialog(
                info = info,
                busy = updateBusy,
                progress = if (ready) 1f else updateProgress,
                statusText = updateStatus,
                primaryLabel = when {
                    ready -> "安装更新"
                    updateBusy -> "下载中…"
                    else -> "立即更新"
                },
                primaryEnabled = !updateBusy,
                error = updateError,
                onDismiss = { if (!updateBusy) updateDialog = null },
                onPrimary = {
                    if (ready) installDownloadedUpdate() else startUpdateDownload(info)
                },
            )
        }

        // 测速结果浮层放在所有面板之上：用户点「测速」后即使节点面板仍开着，也能看到结果卡片。
        // 隐藏测速（开启时/打开节点页）不写 speedReport，所以不会触发这个弹窗。
        SpeedReportHost(
            report = speedReport,
            onDismiss = { speedReport = null },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 16.dp, vertical = 10.dp)
                .navigationBarsPadding(),
        )
    }
}

// ---------------------------------------------------------------------------
// 图标（统一 24 网格、1.8 描边、圆端帽）
// ---------------------------------------------------------------------------
