package com.hagimelab.siphon

import android.content.ClipboardManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import bridge.Bridge
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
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

data class ConfigCounts(val proxies: Int, val groups: Int, val rules: Int)

private data class LogLine(val level: String, val text: String, val time: String)

private const val TAB_OVERVIEW = 0
private const val TAB_NODES = 1
private const val TAB_LOGS = 2
private const val TAB_SETTINGS = 3

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SiphonApp(
    state: VpnState,
    configFile: File,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    onResetConnections: () -> Unit,
) {
    val scope = rememberCoroutineScope()

    var tab by remember { mutableIntStateOf(TAB_OVERVIEW) }
    var groups by remember { mutableStateOf<List<ProxyGroupUi>>(emptyList()) }
    var delays by remember { mutableStateOf<Map<String, Long>>(emptyMap()) }
    var testing by remember { mutableStateOf<String?>(null) }
    var counts by remember { mutableStateOf(ConfigCounts(0, 0, 0)) }
    var summary by remember { mutableStateOf("—") }

    var importOpen by remember { mutableStateOf(false) }
    var confirmDisconnect by remember { mutableStateOf(false) }
    var toast by remember { mutableStateOf<String?>(null) }

    var modeIndex by remember { mutableIntStateOf(0) }
    val modes = listOf("rule", "global", "direct")

    val nowMap = remember(groups) { groups.associate { it.name to it.now } }
    val activeNode = remember(groups) {
        resolveName(groups.firstOrNull()?.now.orEmpty(), nowMap)
    }
    val activeMember = groups.firstOrNull()?.members?.firstOrNull { it.name == activeNode }

    LaunchedEffect(Unit) {
        modeIndex = runCatching { modes.indexOf(Bridge.mode()).coerceAtLeast(0) }.getOrDefault(0)
    }

    suspend fun refreshSummary() {
        val json = withContext(Dispatchers.IO) {
            runCatching {
                if (!configFile.exists()) null
                else JSONObject(Bridge.configSummary(configFile.absolutePath))
            }.getOrNull()
        }
        counts = if (json == null || json.has("error")) ConfigCounts(0, 0, 0) else ConfigCounts(
            json.optInt("proxies"), json.optInt("groups"), json.optInt("rules"),
        )
        summary = when {
            json == null -> "默认直连配置"
            json.has("error") -> "配置异常"
            else -> "${counts.proxies} 节点 · ${counts.groups} 组 · ${counts.rules} 规则"
        }
    }

    suspend fun refreshGroups() {
        groups = withContext(Dispatchers.IO) {
            if (!state.running) emptyList() else
                runCatching { parseGroups(Bridge.proxiesJSON()) }.getOrDefault(emptyList())
        }
    }

    LaunchedEffect(Unit) { refreshSummary() }
    LaunchedEffect(state.running) {
        refreshGroups()
        if (state.running) refreshSummary()
        modeIndex = runCatching { modes.indexOf(Bridge.mode()).coerceAtLeast(0) }.getOrDefault(0)
    }
    LaunchedEffect(toast) {
        if (toast != null) { delay(2200); toast = null }
    }

    fun runSpeedTest(group: ProxyGroupUi) {
        if (!state.running) { toast = "先连接再测速"; return }
        testing = group.name
        toast = "测速中 · ${stripEmoji(group.name)}"
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching { parseDelays(Bridge.testGroupDelay(group.name, "", 5000)) }.getOrDefault(emptyMap())
            }
            delays = delays + res
            testing = null
            toast = if (res.isEmpty()) "测速失败" else "测速完成 · ${res.count { it.value > 0 }} 可用"
        }
    }

    fun toggleVpn() {
        when {
            state.running -> confirmDisconnect = true
            state.connecting -> onDisconnect()
            else -> onConnect()
        }
    }

    Box(Modifier.fillMaxSize().background(Bg)) {
        when (tab) {
            TAB_OVERVIEW -> OverviewScreen(
                state = state,
                groups = groups,
                delays = delays,
                counts = counts,
                summary = summary,
                activeNode = activeNode,
                activeMember = activeMember,
                modeIndex = modeIndex,
                onMode = { idx ->
                    modeIndex = idx
                    scope.launch {
                        val err = withContext(Dispatchers.IO) {
                            runCatching { Bridge.setMode(modes[idx]) }.exceptionOrNull()
                        }
                        toast = if (err == null) "路由模式 · ${modeLabels[idx]}" else "切换失败：${err.message}"
                    }
                },
                onToggle = { toggleVpn() },
                onImport = { importOpen = true },
                onMore = { tab = TAB_NODES },
                onSelectMember = { member ->
                    scope.launch {
                        val err = withContext(Dispatchers.IO) {
                            runCatching { Bridge.selectProxy(groups.firstOrNull()?.name.orEmpty(), member.name) }.exceptionOrNull()
                        }
                        toast = if (err == null) "已切换到 ${stripEmoji(member.name)}" else "切换失败：${err.message}"
                        refreshGroups()
                    }
                },
                onResetNetwork = {
                    scope.launch {
                        val err = withContext(Dispatchers.IO) { runCatching { Bridge.resetNetwork() }.exceptionOrNull() }
                        toast = if (err == null) "已重绑网络" else "重绑失败：${err.message}"
                    }
                },
            )
            TAB_NODES -> NodesScreen(
                state = state,
                groups = groups,
                delays = delays,
                testing = testing,
                onTest = { g -> runSpeedTest(g) },
                onSelect = { group, member ->
                    scope.launch {
                        val err = withContext(Dispatchers.IO) {
                            runCatching { Bridge.selectProxy(group.name, member.name) }.exceptionOrNull()
                        }
                        toast = if (err == null) "已切换到 ${stripEmoji(member.name)}" else "切换失败：${err.message}"
                        refreshGroups()
                    }
                },
                onConnect = { toggleVpn() },
            )
            TAB_LOGS -> LogsScreen(state = state)
            TAB_SETTINGS -> SettingsScreen(
                state = state,
                counts = counts,
                summary = summary,
                onImport = { importOpen = true },
                onResetNetwork = {
                    scope.launch {
                        val err = withContext(Dispatchers.IO) { runCatching { Bridge.resetNetwork() }.exceptionOrNull() }
                        toast = if (err == null) "已重绑网络" else "重绑失败：${err.message}"
                    }
                },
                onRequestDisconnect = { if (state.running) confirmDisconnect = true },
            )
        }

        FloatingTabBar(
            tab = tab,
            onSelect = { tab = it },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 10.dp),
        )

        AnimatedVisibility(
            visible = toast != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 96.dp),
        ) { ToastPill(toast.orEmpty()) }

        if (importOpen) {
            ImportSheet(
                configFile = configFile,
                running = state.running,
                onDismiss = { importOpen = false },
                onDone = { msg ->
                    importOpen = false
                    toast = msg
                    scope.launch { refreshSummary(); refreshGroups() }
                },
            )
        }
    }

    if (confirmDisconnect) {
        DisconnectDialog(
            summary = summary,
            onDismiss = { confirmDisconnect = false },
            onConfirm = {
                confirmDisconnect = false
                onDisconnect()
                toast = "正在断开…"
            },
        )
    }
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
    summary: String,
    activeNode: String,
    activeMember: ProxyMemberUi?,
    modeIndex: Int,
    onMode: (Int) -> Unit,
    onToggle: () -> Unit,
    onImport: () -> Unit,
    onMore: () -> Unit,
    onSelectMember: (ProxyMemberUi) -> Unit,
    onResetNetwork: () -> Unit,
) {
    val group = groups.firstOrNull()
    val dns = remember { runCatching { Bridge.upstreamDNS().ifBlank { "1.1.1.1" } }.getOrDefault("1.1.1.1") }
    val latency = delays[activeNode] ?: activeMember?.delayMs ?: 0L

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 0.dp, bottom = 132.dp),
    ) {
        item {
            InlineNav(onAdd = onImport)
        }
        item {
            HeroCard(
                state = state,
                groupName = when {
                    group != null -> stripEmoji(group.name)
                    state.running -> "未配置策略组"
                    else -> "尚未连接"
                },
                nodeName = when {
                    activeNode.isNotEmpty() -> stripEmoji(activeNode)
                    state.running -> "直连"
                    else -> "连接后读取节点"
                },
                latencyMs = latency,
                onToggle = onToggle,
            )
        }
        item { Spacer(Modifier.height(14.dp)) }
        item {
            Segmented(
                index = modeIndex,
                labels = modeLabels,
                onSelect = onMode,
            )
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                BentoCard(
                    kicker = "配置摘要",
                    value = counts.proxies.toString(),
                    sub = "${counts.groups} 分组 · ${counts.rules} 规则",
                    foot = "config.yaml",
                    action = "更新",
                    modifier = Modifier.weight(1f),
                    onAction = onImport,
                )
                BentoCard(
                    kicker = "上游 DNS",
                    value = dns,
                    valueSize = 18,
                    sub = "FakeIP 198.19/16",
                    foot = "MTU 1500",
                    action = "重绑",
                    modifier = Modifier.weight(1f),
                    onAction = onResetNetwork,
                )
            }
        }
        // 未连接时策略组还读不到（节点表来自运行中的内核），这时不摆一个空壳标题，
        // 直接给一句状态说明，首屏也不会被 TabBar 压住。
        if (state.running || group != null) {
            item { Spacer(Modifier.height(18.dp)) }
            item {
                SectionHead(
                    title = "快速切换 · ${stripEmoji(group?.name ?: "未选择分组")}",
                    action = "全部 ›",
                    onAction = onMore,
                )
            }
            item {
                if (group == null) {
                    EmptyCard(
                        "还没有节点",
                        "导入订阅后，这里会列出可直接切换的出口节点。",
                        onClick = onImport,
                    )
                } else {
                    ListCard {
                        group.members.take(3).forEachIndexed { i, m ->
                            if (i > 0) HLine()
                            NodeRow(
                                name = stripEmoji(m.name),
                                type = m.type,
                                delayMs = delays[m.name] ?: m.delayMs,
                                selected = m.name == group.now,
                                trailingChevron = false,
                                onClick = { onSelectMember(m) },
                            )
                        }
                    }
                }
            }
        } else {
            item { Spacer(Modifier.height(18.dp)) }
            item {
                Text(
                    "连接后在这里快速切换出口节点",
                    style = monoMeta(11, Text3),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

private val modeLabels = listOf("规则模式", "全局代理", "直连模式")

@Composable
private fun InlineNav(onAdd: () -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(top = 8.dp, bottom = 14.dp)
            .height(44.dp),
    ) {
        Row(
            Modifier.align(Alignment.CenterStart),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(Surface)
                    .border(1.dp, Hairline, RoundedCornerShape(999.dp))
                    .padding(horizontal = 9.dp, vertical = 4.dp)
            ) {
                Text("v${Bridge.version().removeSuffix("-core")}", style = monoMeta(11, Text2))
            }
        }
        Text(
            "SiphonGe",
            color = TextMain,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.4).sp,
            modifier = Modifier.align(Alignment.Center),
        )
        Row(Modifier.align(Alignment.CenterEnd)) {
            IconButtonBordered(onAdd)
        }
    }
}

@Composable
private fun IconButtonBordered(onClick: () -> Unit) {
    Box(
        Modifier
            .size(36.dp)
            .clip(CircleShape)
            .background(Surface)
            .border(1.dp, Hairline, CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text("＋", color = TextMain, fontSize = 17.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun HeroCard(
    state: VpnState,
    groupName: String,
    nodeName: String,
    latencyMs: Long,
    onToggle: () -> Unit,
) {
    val connected = state.running
    val statusText = when {
        state.connecting -> "连接中"
        connected -> "已连接"
        else -> "未连接"
    }
    val dotColor = when {
        connected -> Green
        state.connecting -> Amber
        else -> Text3
    }

    var samples by remember { mutableStateOf(List(24) { 0f }) }
    var lastBytes by remember { mutableStateOf(0L) }
    // LaunchedEffect 只随 running 重启，闭包里必须拿最新状态，否则读到的永远是
    // 启动那一刻的 downBytes，折线就永远是一条 0。
    val live = rememberUpdatedState(state)
    LaunchedEffect(state.running) {
        lastBytes = live.value.downBytes
        while (true) {
            delay(900)
            val cur = live.value
            val delta = (cur.downBytes - lastBytes).coerceAtLeast(0L).toFloat()
            lastBytes = cur.downBytes
            samples = if (cur.running) samples.drop(1) + delta else List(24) { 0f }
        }
    }
    val pulse = androidx.compose.animation.core.rememberInfiniteTransition(label = "live")
    val dotAlpha by pulse.animateFloat(
        initialValue = 1f,
        targetValue = 0.35f,
        animationSpec = infiniteRepeatable(tween(1200), RepeatMode.Reverse),
        label = "dotAlpha",
    )

    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(26.dp))
            .background(Surface)
            .border(1.dp, HairlineStrong, RoundedCornerShape(26.dp))
            .padding(20.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color(0x12FFFFFF))
                    .border(1.dp, Color(0x1AFFFFFF), RoundedCornerShape(999.dp))
                    .padding(horizontal = 11.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(7.dp)
                        .graphicsLayer { alpha = if (connected || state.connecting) dotAlpha else 1f }
                        .clip(CircleShape)
                        .background(dotColor)
                )
                Spacer(Modifier.width(7.dp))
                Text(statusText, color = TextMain, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.weight(1f))
            IosSwitch(checked = connected || state.connecting, onToggle = onToggle)
        }
        Spacer(Modifier.height(16.dp))
        Text("当前出口节点 · $groupName", style = kicker(Text2))
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                nodeName,
                color = TextMain,
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.6).sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Spacer(Modifier.width(10.dp))
            // 没测过延迟就不占位：一个 "--" 会让首屏读起来像没加载完。
            if (latencyMs > 0) {
                Box(
                    Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color(0x0FFFFFFF))
                        .border(1.dp, Hairline, RoundedCornerShape(999.dp))
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                ) {
                    Text("$latencyMs ms", style = monoMeta(11, Green))
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        SparkBars(samples, Modifier.fillMaxWidth().height(34.dp))
        Spacer(Modifier.height(14.dp))
        Box(Modifier.fillMaxWidth().height(1.dp).background(Hairline))
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth()) {
            HeroMetric("上行 ↑", byteText(state.upBytes), Modifier.weight(1f))
            HeroMetric("下行 ↓", byteText(state.downBytes), Modifier.weight(1f))
            HeroMetric("活跃连接", state.activeConns.toString(), Modifier.weight(1f))
        }
    }
}

@Composable
private fun HeroMetric(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(label, style = kicker(Text3))
        Spacer(Modifier.height(3.dp))
        Text(value, style = monoNum(14), maxLines = 1)
    }
}

@Composable
private fun SparkBars(samples: List<Float>, modifier: Modifier = Modifier) {
    val peak = (samples.maxOrNull() ?: 0f).coerceAtLeast(1f)
    Canvas(modifier) {
        val n = samples.size
        val gap = 2.dp.toPx()
        val bw = ((size.width - gap * (n - 1)) / n).coerceAtLeast(1f)
        samples.forEachIndexed { i, v ->
            val active = v > 0f
            val h = if (active) ((v / peak) * size.height * 0.92f).coerceAtLeast(2f) else 2f
            drawRoundRect(
                color = TextMain.copy(alpha = if (active) 0.16f + 0.5f * (i.toFloat() / n) else 0.05f),
                topLeft = Offset(i * (bw + gap), size.height - h),
                size = Size(bw, h),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(bw / 2f),
            )
        }
    }
}

@Composable
private fun IosSwitch(checked: Boolean, onToggle: () -> Unit) {
    val offset by animateDpAsState(if (checked) 20.dp else 0.dp, spring(0.7f, 300f), label = "thumb")
    val track by androidx.compose.animation.animateColorAsState(
        if (checked) Green else Color(0x61787880),
        tween(240),
        label = "track",
    )
    Box(
        Modifier
            .size(width = 52.dp, height = 32.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(track)
            .clickable(onClick = onToggle)
            .padding(2.dp),
    ) {
        Box(
            Modifier
                .offset(x = offset)
                .size(28.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(Color(0xFFFFFFFF))
        )
    }
}

@Composable
private fun Segmented(index: Int, labels: List<String>, onSelect: (Int) -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Surface)
            .border(1.dp, Hairline, RoundedCornerShape(14.dp))
            .padding(3.dp)
    ) {
        // 滑块
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
            val segW = (maxWidth - 0.dp) / labels.size
            val x by animateDpAsState(segW * index.toFloat(), spring(dampingRatio = 0.75f, stiffness = 400f), label = "seg")
            Box(
                Modifier
                    .offset(x = x)
                    .width(segW)
                    .height(36.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(Surface2)
                    .border(1.dp, HairlineStrong, RoundedCornerShape(11.dp))
            )
            Row(Modifier.fillMaxWidth().height(36.dp)) {
                labels.forEachIndexed { i, label ->
                    Box(
                        Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(11.dp))
                            .clickable { onSelect(i) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            label,
                            color = if (i == index) TextMain else Text2,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BentoCard(
    kicker: String,
    value: String,
    sub: String,
    foot: String,
    action: String,
    modifier: Modifier = Modifier,
    valueSize: Int = 26,
    onAction: () -> Unit,
) {
    Column(
        modifier
            .heightIn(min = 124.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(Surface)
            .border(1.dp, Hairline, RoundedCornerShape(22.dp))
            .padding(16.dp),
    ) {
        Text(kicker, style = kicker(Text2))
        Spacer(Modifier.height(4.dp))
        Text(
            value,
            style = monoNum(valueSize).copy(fontWeight = FontWeight.Bold),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(2.dp))
        Text(sub, style = monoMeta(11, Text2), maxLines = 1)
        Spacer(Modifier.weight(1f))
        Box(Modifier.fillMaxWidth().height(1.dp).background(Hairline))
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(foot, style = monoMeta(11, Text2), maxLines = 1, modifier = Modifier.weight(1f))
            Text(
                action,
                color = TextMain,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.clickable(onClick = onAction).padding(4.dp),
            )
        }
    }
}

@Composable
private fun SectionHead(title: String, action: String, onAction: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, color = TextMain, fontSize = 15.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp)
        Spacer(Modifier.weight(1f))
        Text(
            action,
            color = Text2,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.clickable(onClick = onAction).padding(horizontal = 4.dp, vertical = 6.dp),
        )
    }
}

@Composable
private fun ListCard(content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(Surface)
            .border(1.dp, Hairline, RoundedCornerShape(22.dp)),
        content = content,
    )
}

@Composable
private fun HLine() {
    Box(Modifier.fillMaxWidth().padding(start = 16.dp).height(1.dp).background(Hairline))
}

@Composable
private fun NodeRow(
    name: String,
    type: String,
    delayMs: Long,
    selected: Boolean,
    trailingChevron: Boolean,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioDot(selected)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                name,
                color = TextMain,
                fontSize = 13.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(type.uppercase(Locale.US), style = monoMeta(11, Text2))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(delayColor(delayMs))
            )
            Spacer(Modifier.width(6.dp))
            Text(if (delayMs > 0) "$delayMs ms" else "--", style = monoMeta(12, if (delayMs > 0) TextMain else Text3))
            if (trailingChevron) {
                Spacer(Modifier.width(6.dp))
                Text("›", color = Text3, fontSize = 13.sp)
            }
        }
    }
}

@Composable
private fun RadioDot(selected: Boolean) {
    Box(
        Modifier
            .size(18.dp)
            .clip(CircleShape)
            .border(1.5.dp, if (selected) TextMain else Text3, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(TextMain))
        }
    }
}

@Composable
private fun EmptyCard(
    title: String,
    body: String,
    action: String = "导入订阅",
    onClick: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(Surface)
            .border(1.dp, Hairline, RoundedCornerShape(22.dp))
            .clickable(onClick = onClick)
            .padding(18.dp),
    ) {
        Text(title, color = TextMain, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))
        Text(body, color = Text2, fontSize = 12.sp, lineHeight = 18.sp)
        Spacer(Modifier.height(12.dp))
        Text(action, color = TextMain, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}

// ---------------------------------------------------------------------------
// 节点页
// ---------------------------------------------------------------------------

@Composable
private fun NodesScreen(
    state: VpnState,
    groups: List<ProxyGroupUi>,
    delays: Map<String, Long>,
    testing: String?,
    onTest: (ProxyGroupUi) -> Unit,
    onSelect: (ProxyGroupUi, ProxyMemberUi) -> Unit,
    onConnect: () -> Unit,
) {
    var active by remember(groups) { mutableStateOf(groups.firstOrNull()?.name) }
    val group = groups.firstOrNull { it.name == active } ?: groups.firstOrNull()

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 132.dp),
    ) {
        item {
            PageTitle(
                title = "节点",
                subtitle = if (group == null) "未连接 · 没有可用分组" else "${stripEmoji(group.name)} · ${group.members.size} 项",
                trailing = if (group == null) null else if (testing == group.name) "测速中…" else "测速",
                onTrailing = { group?.let(onTest) },
            )
        }
        if (groups.isEmpty()) {
            item {
                EmptyCard(
                    "没有可切换的节点",
                    if (state.running) "当前配置里没有策略组，检查订阅内容。" else "先连接后再读取策略组，或先导入一份订阅。",
                    action = if (state.running) "重新读取" else "去连接",
                    onClick = onConnect,
                )
            }
        } else {
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(groups, key = { it.name }) { g ->
                        GroupPill(
                            label = stripEmoji(g.name),
                            active = g.name == active,
                            onClick = { active = g.name },
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
            }
            item {
                if (group != null) {
                    ListCard {
                        group.members.forEachIndexed { i, m ->
                            if (i > 0) HLine()
                            NodeRow(
                                name = stripEmoji(m.name),
                                type = m.type,
                                delayMs = delays[m.name] ?: m.delayMs,
                                selected = m.name == group.now,
                                trailingChevron = false,
                                onClick = { onSelect(group, m) },
                            )
                        }
                    }
                }
            }
            item {
                Spacer(Modifier.height(12.dp))
                Text(
                    if (group?.type == "select") "点选即切换出口" else "自动策略组按延迟择优，不可手动指定",
                    style = monoMeta(11, Text3),
                )
            }
        }
    }
}

@Composable
private fun GroupPill(label: String, active: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .height(36.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(if (active) Surface2 else Surface)
            .border(
                1.dp,
                if (active) HairlineStrong else Hairline,
                RoundedCornerShape(999.dp),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = if (active) TextMain else Text2,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

// ---------------------------------------------------------------------------
// 日志页
// ---------------------------------------------------------------------------

@Composable
private fun LogsScreen(state: VpnState) {
    var logs by remember { mutableStateOf<List<LogLine>>(emptyList()) }
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(tick) {
        logs = withContext(Dispatchers.IO) {
            runCatching { parseLogs(Bridge.logsJSON(120)) }.getOrDefault(emptyList())
        }
    }
    LaunchedEffect(Unit) {
        while (true) { delay(1500); tick++ }
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 132.dp),
    ) {
        item {
            PageTitle(
                title = "日志",
                subtitle = "KERNEL · ${logs.size} LINES · LIVE",
            )
        }
        item {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp))
                    .background(Surface)
                    .border(1.dp, Hairline, RoundedCornerShape(22.dp))
                    .padding(vertical = 4.dp),
            ) {
                logs.forEachIndexed { i, line ->
                    if (i > 0) HLine()
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 9.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                line.level.uppercase(Locale.US),
                                style = monoMeta(9, when (line.level) {
                                    "error" -> Red
                                    "warning" -> Amber
                                    else -> Text3
                                }),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(logTime(line.time), style = monoMeta(9, Text3))
                        }
                        Spacer(Modifier.height(3.dp))
                        Text(
                            line.text,
                            color = Text2,
                            fontSize = 10.sp,
                            fontFamily = Mono,
                            lineHeight = 15.sp,
                        )
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// 设置页
// ---------------------------------------------------------------------------

@Composable
private fun SettingsScreen(
    state: VpnState,
    counts: ConfigCounts,
    summary: String,
    onImport: () -> Unit,
    onResetNetwork: () -> Unit,
    onRequestDisconnect: () -> Unit,
) {
    val dns = remember { runCatching { Bridge.upstreamDNS().ifBlank { "1.1.1.1" } }.getOrDefault("1.1.1.1") }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 132.dp),
    ) {
        item { PageTitle(title = "设置", subtitle = "APP · KERNEL") }
        item {
            ListCard {
                SettingRow(
                    title = "config.yaml",
                    meta = "${counts.proxies} 节点 · ${counts.groups} 分组 · ${counts.rules} 规则",
                    value = "更新",
                    onClick = onImport,
                )
                HLine()
                SettingRow(
                    title = "上游 DNS",
                    meta = "隧道内解析 · AAAA 已收敛",
                    value = dns,
                    onClick = onResetNetwork,
                )
                HLine()
                SettingRow(
                    title = "重置连接",
                    meta = "断开所有出站并重绑网络",
                    value = "重绑",
                    onClick = onResetNetwork,
                )
                HLine()
                SettingRow(
                    title = "内核版本",
                    meta = "SiphonGe core · arm64",
                    value = Bridge.version(),
                    onClick = {},
                )
            }
        }
        item { Spacer(Modifier.height(18.dp)) }
        item {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp))
                    .background(Surface)
                    .border(1.dp, Hairline, RoundedCornerShape(22.dp))
            ) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clickable(enabled = state.running, onClick = onRequestDisconnect)
                        .padding(horizontal = 16.dp, vertical = 14.dp)
                ) {
                    Column {
                        Text(
                            if (state.running) "断开连接" else "当前未连接",
                            color = if (state.running) Red else Text3,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            if (state.running) "系统流量回到直连，会话读数清零" else "打开开关即可接管流量",
                            style = monoMeta(11, Text3),
                        )
                    }
                }
            }
        }
        item {
            Spacer(Modifier.height(20.dp))
            Text(
                summary,
                style = monoMeta(11, Text3),
                modifier = Modifier.fillMaxWidth(),
                textAlign = TextAlign.Center,
            )
        }
        item {
            Spacer(Modifier.height(6.dp))
            Text(
                "SIPHONGE · 单进程 Go 内核 · TUN/TCP 分流",
                style = monoMeta(10, Text3),
                modifier = Modifier.fillMaxWidth(),
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun SettingRow(title: String, meta: String, value: String, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = TextMain, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(2.dp))
            Text(meta, style = monoMeta(11, Text2), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(value, style = monoMeta(12, Text2), maxLines = 1)
        Spacer(Modifier.width(4.dp))
        Text("›", color = Text3, fontSize = 13.sp)
    }
}

// ---------------------------------------------------------------------------
// 页标题 & 悬浮 TabBar
// ---------------------------------------------------------------------------

@Composable
private fun PageTitle(title: String, subtitle: String, trailing: String? = null, onTrailing: () -> Unit = {}) {
    Column(
        Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(top = 18.dp, bottom = 16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                title,
                color = TextMain,
                fontSize = 28.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.8).sp,
                modifier = Modifier.weight(1f),
            )
            if (trailing != null) {
                Text(
                    trailing,
                    color = Text2,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clickable(onClick = onTrailing).padding(6.dp),
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(subtitle, style = monoMeta(11, Text3), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun FloatingTabBar(tab: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp)
            .height(64.dp)
            .clip(RoundedCornerShape(32.dp))
            .background(Color(0xE61C1C1E))
            .border(1.dp, HairlineStrong, RoundedCornerShape(32.dp)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val labels = listOf("概览", "节点", "日志", "设置")
        labels.forEachIndexed { i, label ->
            val active = tab == i
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxSize()
                    .clickable { onSelect(i) },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                TabIcon(i, active)
                Spacer(Modifier.height(3.dp))
                Text(
                    label,
                    color = if (active) TextMain else Text3,
                    fontSize = 10.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                )
            }
        }
    }
}

@Composable
private fun TabIcon(tab: Int, active: Boolean) {
    val tint = if (active) TextMain else Text3
    Canvas(Modifier.size(20.dp)) {
        val s = size.minDimension
        when (tab) {
            0 -> {
                val g = s * 0.44f
                val r = androidx.compose.ui.geometry.CornerRadius(s * 0.1f)
                drawRoundRect(tint.copy(alpha = 0.9f), Offset(0f, 0f), Size(g, g), r)
                drawRoundRect(tint.copy(alpha = 0.9f), Offset(s - g, 0f), Size(g, g), r)
                drawRoundRect(tint.copy(alpha = 0.9f), Offset(0f, s - g), Size(g, g), r)
                drawRoundRect(tint.copy(alpha = 0.9f), Offset(s - g, s - g), Size(g, g), r)
            }
            1 -> {
                drawCircle(tint, radius = s * 0.44f, style = Stroke(width = s * 0.09f))
                drawLine(tint, Offset(0f, s * 0.5f), Offset(s, s * 0.5f), strokeWidth = s * 0.07f)
                drawLine(tint, Offset(s * 0.18f, s * 0.2f), Offset(s * 0.18f, s * 0.8f), strokeWidth = s * 0.06f)
            }
            2 -> {
                val w = s * 0.9f
                listOf(0.28f to w, 0.5f to w, 0.72f to w * 0.6f).forEach { (y, len) ->
                    drawLine(tint, Offset(0f, s * y), Offset(len, s * y), strokeWidth = s * 0.1f)
                }
            }
            else -> {
                drawCircle(tint, radius = s * 0.2f, style = Stroke(width = s * 0.09f))
                repeat(8) { i ->
                    val angle = (Math.PI / 4 * i).toFloat()
                    val inner = s * 0.32f
                    val outer = s * 0.46f
                    val cx = s / 2f
                    val cy = s / 2f
                    drawLine(
                        tint,
                        Offset(cx + inner * kotlin.math.cos(angle), cy + inner * kotlin.math.sin(angle)),
                        Offset(cx + outer * kotlin.math.cos(angle), cy + outer * kotlin.math.sin(angle)),
                        strokeWidth = s * 0.08f,
                    )
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// 浮层
// -------------------------------------------------------------------------------------------------------------------------------------------

@Composable
private fun ToastPill(text: String) {
    Box(
        Modifier
            .clip(RoundedCornerShape(20.dp))
            .background(Color(0xF22C2C2E))
            .border(1.dp, HairlineStrong, RoundedCornerShape(20.dp))
            .padding(horizontal = 16.dp, vertical = 10.dp)
    ) {
        Text(text, color = TextMain, fontSize = 12.sp, maxLines = 2, textAlign = TextAlign.Center)
    }
}

@Composable
private fun ImportSheet(
    configFile: File,
    running: Boolean,
    onDismiss: () -> Unit,
    onDone: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    var input by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    fun paste() {
        val cm = context.getSystemService(ClipboardManager::class.java)
        val text = cm?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()
        if (text.isNullOrBlank()) status = "剪贴板是空的" else {
            input = text
            status = "已粘贴 ${text.length} 字符"
        }
    }

    // 不用 ModalBottomSheet：它跑在独立 Dialog 窗口里，窗口装饰底色是白的，
    // OLED 黑界面下面会露出一条白色系统导航栏。这里直接在同一个窗口里画遮罩 + 面板。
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

    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color(0x99000000))
                .clickable { close() },
        )
        AnimatedVisibility(
            visible = shown,
            enter = slideInVertically(
                animationSpec = spring(dampingRatio = 0.86f, stiffness = 300f),
                initialOffsetY = { it },
            ) + fadeIn(tween(140)),
            exit = slideOutVertically(
                animationSpec = tween(200),
                targetOffsetY = { it },
            ) + fadeOut(tween(140)),
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                    .background(Surface)
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(horizontal = 20.dp)
                    .padding(top = 8.dp, bottom = 18.dp),
            ) {
                Box(
                    Modifier
                        .align(Alignment.CenterHorizontally)
                        .padding(bottom = 10.dp)
                        .size(width = 36.dp, height = 5.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(Surface3)
                )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("导入配置 / 订阅", color = TextMain, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(3.dp))
                    Text("支持订阅链接、分享链接或 Clash YAML", color = Text2, fontSize = 12.sp)
                }
                Box(
                    Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(Surface2)
                        .clickable { close() },
                    contentAlignment = Alignment.Center,
                ) { Text("✕", color = Text2, fontSize = 13.sp) }
            }
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SheetChip("粘贴剪贴板") { paste() }
                SheetChip("清空") { input = ""; status = "" }
            }
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                modifier = Modifier.fillMaxWidth().heightIn(min = 110.dp, max = 190.dp),
                placeholder = { Text("粘贴 https:// 订阅地址、vless:// 节点或 YAML 配置…", style = monoMeta(11, Text3)) },
                textStyle = TextStyle(fontSize = 11.sp, color = TextMain, fontFamily = Mono, lineHeight = 17.sp),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Text2,
                    unfocusedBorderColor = HairlineStrong,
                    cursorColor = TextMain,
                    focusedContainerColor = Surface2,
                    unfocusedContainerColor = Surface2,
                ),
                shape = RoundedCornerShape(12.dp),
            )
            if (status.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text(status, style = monoMeta(11, Text2), maxLines = 2)
            }
            Spacer(Modifier.height(16.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(if (busy) Surface2 else TextMain)
                    .clickable(enabled = !busy) {
                        val text = input.trim()
                        if (text.isEmpty()) {
                            status = "内容为空"
                        } else {
                            busy = true
                            status = "校验中…"
                            scope.launch {
                                val err = withContext(Dispatchers.IO) {
                                    runCatching { Bridge.importConfig(text, configFile.absolutePath) }.exceptionOrNull()
                                }
                                busy = false
                                if (err != null) status = "失败 · ${err.message}"
                                else onDone(if (running) "已导入并热重载" else "已保存，连接后生效")
                            }
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    if (busy) "导入中…" else "保存并应用",
                    color = if (busy) Text3 else Bg,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            }
        }
    }
}

@Composable
private fun SheetChip(text: String, onClick: () -> Unit) {
    Box(
        Modifier
            .height(34.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(Surface2)
            .border(1.dp, Hairline, RoundedCornerShape(999.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 13.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = Text2, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun DisconnectDialog(summary: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color(0xB3000000))
                .clickable(onClick = onDismiss),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier
                    .widthIn(max = 320.dp)
                    .padding(horizontal = 24.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(Surface)
                    .border(1.dp, HairlineStrong, RoundedCornerShape(20.dp))
                    .clickable(enabled = false) {}
                    .padding(20.dp),
            ) {
                Text("断开 VPN？", color = TextMain, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                Text(
                    "系统流量会回到直连，本次会话的读数清零。",
                    color = Text2,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                )
                Spacer(Modifier.height(12.dp))
                Text(summary, style = monoMeta(11, Text3))
                Spacer(Modifier.height(18.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SheetChip("继续使用") { onDismiss() }
                    Box(
                        Modifier
                            .weight(1f)
                            .height(38.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(TextMain)
                            .clickable(onClick = onConfirm),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("断开", color = Bg, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// 解析与格式化
// -------------------------------------------------------------------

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
    val sb = StringBuilder(raw.length)
    var i = 0
    while (i < raw.length) {
        val c = raw[i]
        when {
            c.code in 0x1F000..0x1FAFF -> i++
            c.code in 0x2600..0x27BF -> i++
            c.code in 0x2B00..0x2BFF -> i++
            c.code == 0xFE0F || c.code == 0x200D || c.code == 0x20E3 -> i++
            else -> { sb.append(c); i++ }
        }
    }
    return sb.toString().trim()
}

private fun delayColor(delayMs: Long): Color = when {
    delayMs <= 0 -> Text3
    delayMs < 200 -> Green
    delayMs < 500 -> Amber
    else -> Red
}

private fun byteText(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024) return String.format(Locale.US, "%.1f KB", kb)
    val mb = kb / 1024.0
    if (mb < 1024) return String.format(Locale.US, "%.1f MB", mb)
    return String.format(Locale.US, "%.2f GB", mb / 1024.0)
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
                    add(ProxyMemberUi(m.optString("name"), m.optString("type"), m.optLong("delay", 0L), m.optBoolean("ok", false)))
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
    buildList {
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val time = o.optString("time")
            add(
                LogLine(
                    level = o.optString("type", "info"),
                    text = o.optString("payload"),
                    time = if (time.length >= 19) time.substring(11, 19) else time,
                )
            )
        }
    }
}.getOrDefault(emptyList())

private fun logTime(raw: String): String {
    if (raw.length >= 8 && raw[2] == ':') return raw
    return runCatching {
        val parsed = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).parse(raw.take(19))
        SimpleDateFormat("HH:mm:ss", Locale.US).format(parsed ?: Date())
    }.getOrDefault(raw)
}


