package com.hagimelab.siphon

import android.content.ClipboardManager
import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDrawerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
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

private data class LogLine(val level: String, val text: String, val time: String)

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
    val context = LocalContext.current

    var summary by remember { mutableStateOf("默认直连配置") }
    var groups by remember { mutableStateOf<List<ProxyGroupUi>>(emptyList()) }
    var delays by remember { mutableStateOf<Map<String, Long>>(emptyMap()) }
    var testing by remember { mutableStateOf<String?>(null) }
    val nowMap = remember(groups) { groups.associate { it.name to it.now } }

    var importOpen by remember { mutableStateOf(false) }
    var nodesOpen by remember { mutableStateOf(false) }
    var confirmDisconnect by remember { mutableStateOf(false) }
    var toast by remember { mutableStateOf<String?>(null) }

    val drawerState = rememberDrawerState(DrawerValue.Closed)

    suspend fun refreshSummary() {
        summary = withContext(Dispatchers.IO) {
            runCatching {
                if (!configFile.exists()) {
                    "默认直连配置"
                } else {
                    val obj = JSONObject(Bridge.configSummary(configFile.absolutePath))
                    if (obj.has("error")) {
                        "配置异常：${obj.optString("error")}"
                    } else {
                        "${obj.optInt("proxies")} 节点 · ${obj.optInt("groups")} 分组 · ${obj.optInt("rules")} 规则"
                    }
                }
            }.getOrDefault("配置读取失败")
        }
    }

    suspend fun refreshGroups() {
        groups = withContext(Dispatchers.IO) {
            if (!state.running) {
                emptyList()
            } else {
                runCatching { parseGroups(Bridge.proxiesJSON()) }.getOrDefault(emptyList())
            }
        }
    }

    LaunchedEffect(Unit) { refreshSummary() }
    LaunchedEffect(state.running) {
        refreshGroups()
        if (state.running) refreshSummary()
    }
    LaunchedEffect(toast) {
        if (toast != null) {
            delay(2200)
            toast = null
        }
    }

    fun runSpeedTest(group: ProxyGroupUi) {
        if (!state.running) {
            toast = "先连接再测速"
            return
        }
        testing = group.name
        toast = "正在测速：${group.name}"
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching { parseDelays(Bridge.testGroupDelay(group.name, "", 5000)) }
                    .getOrDefault(emptyMap())
            }
            delays = delays + res
            testing = null
            toast = if (res.isEmpty()) "测速失败" else "测速完成，${res.count { it.value > 0 }} 个可用"
        }
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        scrimColor = Color.Black.copy(alpha = 0.45f),
        drawerContent = {
            SettingsDrawer(
                state = state,
                summary = summary,
                onClose = { scope.launch { drawerState.close() } },
                onResetConnections = {
                    onResetConnections()
                    toast = "已断开全部连接"
                },
            )
        },
    ) {
        Box(Modifier.fillMaxSize().background(Bg)) {
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f)) {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 20.dp)
                            .statusBarsPadding(),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        contentPadding = PaddingValues(top = 8.dp, bottom = 16.dp),
                    ) {
                        item {
                            Header(
                                state = state,
                                onMenu = { scope.launch { drawerState.open() } },
                                onLogs = { scope.launch { drawerState.open() } },
                            )
                        }
                        item {
                            HeroCard(
                                state = state,
                                nodeName = resolveName(
                                    groups.firstOrNull()?.now ?: "直连 · 默认配置",
                                    nowMap,
                                ),
                                onToggle = {
                                    when {
                                        state.running -> confirmDisconnect = true
                                        state.connecting -> onDisconnect()
                                        else -> onConnect()
                                    }
                                },
                            )
                        }
                        item {
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                MetricCard(
                                    label = "下行",
                                    value = formatBytes(state.downBytes),
                                    caption = "本次会话",
                                    container = Black,
                                    content = White,
                                    modifier = Modifier.weight(1f),
                                )
                                MetricCard(
                                    label = "上行",
                                    value = formatBytes(state.upBytes),
                                    caption = "本次会话",
                                    container = White,
                                    content = TextMain,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                        item {
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                QuickCard(
                                    title = "导入订阅",
                                    caption = "链接 / Clash / Base64",
                                    glyph = "＋",
                                    container = Black,
                                    content = White,
                                    modifier = Modifier.weight(1f),
                                    onClick = { importOpen = true },
                                )
                                QuickCard(
                                    title = "选择节点",
                                    caption = if (groups.isEmpty()) "暂无分组" else "${groups.size} 个分组",
                                    glyph = "◎",
                                    container = White,
                                    content = TextMain,
                                    border = Line,
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        if (groups.isEmpty()) toast = "先导入一份订阅" else nodesOpen = true
                                    },
                                )
                            }
                        }
                        item {
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                QuickCard(
                                    title = "节点测速",
                                    caption = if (testing != null) "测速中…" else "并发 8 路",
                                    glyph = "↯",
                                    container = Grey,
                                    content = TextMain,
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        val g = groups.firstOrNull()
                                        if (g == null) toast = "先导入订阅" else runSpeedTest(g)
                                    },
                                )
                                QuickCard(
                                    title = "内核日志",
                                    caption = "${state.activeConns} 条连接",
                                    glyph = "≡",
                                    container = White,
                                    content = TextMain,
                                    border = Line,
                                    modifier = Modifier.weight(1f),
                                    onClick = { scope.launch { drawerState.open() } },
                                )
                            }
                        }
                        item { SectionTitle("当前节点") }
                        if (groups.isEmpty()) {
                            item { EmptyNodesCard(onImport = { importOpen = true }) }
                        } else {
                            items(groups, key = { it.name }) { group ->
                                GroupRow(
                                    group = group,
                                    delays = delays,
                                    nowMap = nowMap,
                                    onClick = { nodesOpen = true },
                                )
                            }
                        }
                        item {
                            Text(
                                "内核 ${Bridge.version()} · $summary",
                                color = TextSub,
                                fontSize = 11.sp,
                                modifier = Modifier.fillMaxWidth(),
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }

                BottomBar(
                    state = state,
                    onToggle = {
                        when {
                            state.running -> confirmDisconnect = true
                            state.connecting -> onDisconnect()
                            else -> onConnect()
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            AnimatedVisibility(
                visible = toast != null,
                enter = fadeIn() + slideInVertically { it / 2 },
                exit = fadeOut() + slideOutVertically { it / 2 },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 104.dp, start = 24.dp, end = 24.dp),
            ) {
                ToastPill(toast.orEmpty())
            }
        }
    }

    if (importOpen) {
        ImportSheet(
            configFile = configFile,
            running = state.running,
            onDismiss = { importOpen = false },
            onDone = { msg ->
                importOpen = false
                toast = msg
                scope.launch {
                    refreshSummary()
                    refreshGroups()
                }
            },
        )
    }

    if (nodesOpen) {
        NodesSheet(
            groups = groups,
            delays = delays,
            testing = testing,
            onDismiss = { nodesOpen = false },
            onSelect = { group, member ->
                scope.launch {
                    val err = withContext(Dispatchers.IO) {
                        runCatching { Bridge.selectProxy(group.name, member.name) }.exceptionOrNull()
                    }
                    nodesOpen = false
                    toast = if (err == null) "已切换到 ${member.name}" else "切换失败：${err.message}"
                    refreshGroups()
                }
            },
            onTest = { group ->
                nodesOpen = false
                runSpeedTest(group)
            },
        )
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

// ---------------- 基础组件 ----------------

@Composable
private fun Header(state: VpnState, onMenu: () -> Unit, onLogs: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(46.dp)
                .clip(CircleShape)
                .background(Black),
            contentAlignment = Alignment.Center,
        ) {
            Text("⌁", color = White, fontSize = 22.sp, fontWeight = FontWeight.Black)
        }
        Column(Modifier.weight(1f)) {
            Text("SiphonGe", color = TextMain, fontSize = 21.sp, fontWeight = FontWeight.Black)
            Text(
                "${Build.MODEL} · Android ${Build.VERSION.RELEASE}",
                color = TextSub,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        CircleIcon("≡", onMenu)
        CircleIcon("⚙", onLogs)
    }
}

@Composable
private fun CircleIcon(glyph: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(CircleShape)
            .background(White)
            .border(1.dp, Line, CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(glyph, color = TextMain, fontSize = 16.sp)
    }
}

@Composable
private fun HeroCard(state: VpnState, nodeName: String, onToggle: () -> Unit) {
    val status = when {
        state.connecting -> "连接中"
        state.running -> "已连接"
        else -> "未连接"
    }
    val running = state.running

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(28.dp))
            .background(Black)
            .padding(20.dp),
    ) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(if (running) White else White.copy(alpha = 0.35f))
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    "CONNECTION",
                    color = White.copy(alpha = 0.5f),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.weight(1f))
                Text(
                    "${state.activeConns} 连接",
                    color = White.copy(alpha = 0.5f),
                    fontSize = 11.sp,
                )
            }
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        status,
                        color = if (running || state.connecting) White else White.copy(alpha = 0.55f),
                        fontSize = 30.sp,
                        fontWeight = FontWeight.Black,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        nodeName,
                        color = White,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        if (state.lastError.isNotEmpty()) state.lastError else state.message,
                        color = if (state.lastError.isNotEmpty()) Color(0xFFFFB4AB) else White.copy(alpha = 0.5f),
                        fontSize = 11.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(12.dp))
                PowerButton(state = state, onClick = onToggle)
            }
        }
    }
}

@Composable
private fun PowerButton(state: VpnState, onClick: () -> Unit) {
    val transition = rememberInfiniteTransition(label = "pulse")
    val pulse by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1500), RepeatMode.Restart),
        label = "pulseValue",
    )

    Box(contentAlignment = Alignment.Center) {
        if (state.connecting) {
            Box(
                Modifier
                    .size(92.dp)
                    .graphicsLayer {
                        scaleX = 1f + pulse * 0.22f
                        scaleY = 1f + pulse * 0.22f
                        alpha = (1f - pulse) * 0.5f
                    }
                    .clip(CircleShape)
                    .background(White)
            )
        }
        Box(
            modifier = Modifier
                .size(86.dp)
                .clip(CircleShape)
                .background(White)
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Text("↯", fontSize = 32.sp, color = Black, fontWeight = FontWeight.Black)
        }
    }
}

@Composable
private fun MetricCard(
    label: String,
    value: String,
    caption: String,
    container: Color,
    content: Color,
    modifier: Modifier = Modifier,
) {
    val bordered = container != Black
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(22.dp))
            .background(container)
            .let { m -> if (bordered) m.border(1.dp, Line, RoundedCornerShape(22.dp)) else m }
            .padding(16.dp),
    ) {
        Text(label, color = content.copy(alpha = 0.55f), fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(10.dp))
        Text(value, color = content, fontSize = 25.sp, fontWeight = FontWeight.Black, maxLines = 1)
        Spacer(Modifier.height(4.dp))
        Text(caption, color = content.copy(alpha = 0.45f), fontSize = 10.sp)
    }
}

@Composable
private fun QuickCard(
    title: String,
    caption: String,
    glyph: String,
    container: Color,
    content: Color,
    modifier: Modifier = Modifier,
    border: Color? = null,
    onClick: () -> Unit,
) {
    Column(
        modifier = modifier
            .height(98.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(container)
            .let { m -> if (border != null) m.border(1.dp, border, RoundedCornerShape(22.dp)) else m }
            .clickable(onClick = onClick)
            .padding(14.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(glyph, color = content, fontSize = 21.sp, fontWeight = FontWeight.Black)
        Column {
            Text(title, color = content, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(2.dp))
            Text(
                caption,
                color = content.copy(alpha = 0.5f),
                fontSize = 10.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun SectionTitle(title: String) {
    Text(
        title,
        color = TextMain,
        fontSize = 17.sp,
        fontWeight = FontWeight.Black,
        modifier = Modifier.padding(top = 6.dp),
    )
}

@Composable
private fun GroupRow(
    group: ProxyGroupUi,
    delays: Map<String, Long>,
    nowMap: Map<String, String>,
    onClick: () -> Unit,
) {
    val current = group.members.firstOrNull { it.name == group.now }
    val delay = delays[group.now] ?: current?.delayMs ?: 0L
    val nowLabel = resolveName(group.now, nowMap)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(White)
            .border(1.dp, Line, RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(group.name, color = TextMain, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(2.dp))
            Text(
                "${group.type} · ${group.members.size} 项",
                color = TextSub,
                fontSize = 10.sp,
            )
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(
                nowLabel,
                color = TextMain,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(3.dp))
            DelayBadge(delays[nowLabel] ?: delay)
        }
    }
}

@Composable
private fun DelayBadge(delayMs: Long, onDark: Boolean = false) {
    val ok = delayMs > 0
    val bg = when {
        onDark && ok -> White.copy(alpha = 0.16f)
        onDark -> White.copy(alpha = 0.08f)
        ok -> Black
        else -> Grey
    }
    val fg = when {
        onDark -> White
        ok -> White
        else -> TextSub
    }
    Box(
        Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(bg)
            .padding(horizontal = 8.dp, vertical = 3.dp)
    ) {
        Text(
            if (ok) "${delayMs}ms" else "未测",
            color = fg,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun EmptyNodesCard(onImport: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(White)
            .border(1.dp, Line, RoundedCornerShape(22.dp))
            .clickable(onClick = onImport)
            .padding(20.dp),
    ) {
        Text("还没有节点", color = TextMain, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        Text(
            "粘贴订阅链接或 Clash 配置，导入后在这里切换策略组。",
            color = TextSub,
            fontSize = 12.sp,
        )
        Spacer(Modifier.height(12.dp))
        Text("导入 →", color = TextMain, fontSize = 12.sp, fontWeight = FontWeight.Black)
    }
}

@Composable
private fun BottomBar(state: VpnState, onToggle: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .background(Bg)
            .padding(horizontal = 20.dp)
            .padding(top = 10.dp, bottom = 16.dp)
            .navigationBarsPadding(),
    ) {
        Button(
            onClick = onToggle,
            modifier = Modifier.fillMaxWidth().height(56.dp),
            shape = RoundedCornerShape(28.dp),
            border = if (state.running) androidx.compose.foundation.BorderStroke(1.dp, Line) else null,
            colors = ButtonDefaults.buttonColors(
                containerColor = if (state.running) White else Black,
                contentColor = if (state.running) TextMain else White,
            ),
        ) {
            Text(
                when {
                    state.running -> "断开连接"
                    state.connecting -> "取消连接"
                    else -> "连接"
                },
                fontSize = 16.sp,
                fontWeight = FontWeight.Black,
            )
        }
    }
}

@Composable
private fun ToastPill(text: String) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(24.dp))
            .background(Black)
            .padding(horizontal = 18.dp, vertical = 10.dp)
    ) {
        Text(text, color = White, fontSize = 12.sp, maxLines = 2, textAlign = TextAlign.Center)
    }
}

// ---------------- 弹层 ----------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ImportSheet(
    configFile: File,
    running: Boolean,
    onDismiss: () -> Unit,
    onDone: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var input by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    fun pasteFromClipboard() {
        val cm = context.getSystemService(ClipboardManager::class.java)
        val text = cm?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()
        if (text.isNullOrBlank()) {
            status = "剪贴板是空的"
        } else {
            input = text
            status = "已粘贴 ${text.length} 个字符"
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = White,
        contentColor = TextMain,
        scrimColor = Color.Black.copy(alpha = 0.45f),
        dragHandle = {
            Box(
                Modifier
                    .padding(top = 10.dp, bottom = 6.dp)
                    .size(width = 40.dp, height = 4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(Line)
            )
        },
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .navigationBarsPadding()
                .imePadding()
                .padding(bottom = 18.dp),
        ) {
            Text("导入订阅", color = TextMain, fontSize = 22.sp, fontWeight = FontWeight.Black)
            Spacer(Modifier.height(4.dp))
            Text(
                "支持订阅链接、vless/vmess/ss 分享链接、Clash YAML 与 Base64 内容。",
                color = TextSub,
                fontSize = 11.sp,
            )
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MiniChip("从剪贴板粘贴") { pasteFromClipboard() }
                MiniChip("清空") {
                    input = ""
                    status = ""
                }
            }
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 200.dp),
                placeholder = {
                    Text("https://… 或 vless://… 或 Clash 配置片段", color = TextSub, fontSize = 12.sp)
                },
                textStyle = TextStyle(fontSize = 12.sp, color = TextMain),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Black,
                    unfocusedBorderColor = Line,
                    cursorColor = Black,
                    focusedContainerColor = White,
                    unfocusedContainerColor = White,
                ),
                shape = RoundedCornerShape(16.dp),
            )
            if (status.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text(status, color = TextSub, fontSize = 11.sp, maxLines = 2)
            }
            Spacer(Modifier.height(16.dp))
            Button(
                onClick = {
                    val text = input.trim()
                    if (text.isEmpty()) {
                        status = "内容为空"
                        return@Button
                    }
                    busy = true
                    status = "导入中…"
                    scope.launch {
                        val err = withContext(Dispatchers.IO) {
                            runCatching { Bridge.importConfig(text, configFile.absolutePath) }.exceptionOrNull()
                        }
                        busy = false
                        if (err != null) {
                            status = "失败：${err.message}"
                        } else {
                            onDone(if (running) "已导入并热重载" else "已保存，连接后生效")
                        }
                    }
                },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth().height(52.dp),
                shape = RoundedCornerShape(26.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Black, contentColor = White),
            ) {
                Text(if (busy) "导入中…" else "保存并应用", fontWeight = FontWeight.Black)
            }
        }
    }
}

@Composable
private fun MiniChip(text: String, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Grey)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp)
    ) {
        Text(text, color = TextMain, fontSize = 11.sp)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NodesSheet(
    groups: List<ProxyGroupUi>,
    delays: Map<String, Long>,
    testing: String?,
    onDismiss: () -> Unit,
    onSelect: (ProxyGroupUi, ProxyMemberUi) -> Unit,
    onTest: (ProxyGroupUi) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var activeGroup by remember(groups) { mutableStateOf(groups.firstOrNull()?.name) }
    val group = groups.firstOrNull { it.name == activeGroup } ?: groups.firstOrNull()

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = White,
        contentColor = TextMain,
        scrimColor = Color.Black.copy(alpha = 0.45f),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .navigationBarsPadding()
                .padding(bottom = 16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("选择节点", color = TextMain, fontSize = 22.sp, fontWeight = FontWeight.Black)
                Spacer(Modifier.weight(1f))
                if (group != null) {
                    TextButton(onClick = { onTest(group) }) {
                        Text(
                            if (testing == group.name) "测速中…" else "测速",
                            color = TextMain,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(groups, key = { it.name }) { g ->
                    val selected = g.name == activeGroup
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (selected) Black else Grey)
                            .clickable { activeGroup = g.name }
                            .padding(horizontal = 14.dp, vertical = 8.dp)
                    ) {
                        Text(
                            g.name,
                            color = if (selected) White else TextMain,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            if (group == null) {
                Text("没有可用分组", color = TextSub, fontSize = 12.sp)
            } else {
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(group.members, key = { it.name }) { member ->
                        val selected = member.name == group.now
                        val tested = delays[member.name]
                        val shown = tested ?: member.delayMs
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .background(if (selected) Black else White)
                                .border(1.dp, if (selected) Black else Line, RoundedCornerShape(16.dp))
                                .clickable(enabled = group.type == "select") { onSelect(group, member) }
                                .padding(horizontal = 16.dp, vertical = 13.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    member.name,
                                    color = if (selected) White else TextMain,
                                    fontSize = 13.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    member.type,
                                    color = if (selected) White.copy(alpha = 0.5f) else TextSub,
                                    fontSize = 10.sp,
                                )
                            }
                            DelayBadge(shown, onDark = selected)
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    if (group.type == "select") "点击节点即可切换" else "该分组为自动策略，不能手动切换",
                    color = TextSub,
                    fontSize = 10.sp,
                )
            }
        }
    }
}

@Composable
private fun SettingsDrawer(
    state: VpnState,
    summary: String,
    onClose: () -> Unit,
    onResetConnections: () -> Unit,
) {
    var logs by remember { mutableStateOf<List<LogLine>>(emptyList()) }
    var tick by remember { mutableStateOf(0) }

    LaunchedEffect(tick) {
        logs = withContext(Dispatchers.IO) {
            runCatching { parseLogs(Bridge.logsJSON(60)) }.getOrDefault(emptyList())
        }
    }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1500)
            tick++
        }
    }

    ModalDrawerSheet(
        drawerContainerColor = White,
        drawerContentColor = TextMain,
        modifier = Modifier.width(320.dp),
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp),
        ) {
            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(38.dp).clip(CircleShape).background(Black),
                    contentAlignment = Alignment.Center,
                ) { Text("⌁", color = White, fontWeight = FontWeight.Black) }
                Spacer(Modifier.width(10.dp))
                Column {
                    Text("SiphonGe", color = TextMain, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Text("内核 ${Bridge.version()}", color = TextSub, fontSize = 10.sp)
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onClose) { Text("关闭", color = TextSub, fontSize = 11.sp) }
            }
            Spacer(Modifier.height(18.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                DrawerStat("状态", if (state.running) "已连接" else "未连接", Modifier.weight(1f))
                DrawerStat("连接", "${state.activeConns}", Modifier.weight(1f))
                DrawerStat("规则", summary.split(" · ").lastOrNull()?.removeSuffix(" 规则") ?: "-", Modifier.weight(1f))
            }
            Spacer(Modifier.height(16.dp))
            Button(
                onClick = onResetConnections,
                modifier = Modifier.fillMaxWidth().height(46.dp),
                shape = RoundedCornerShape(23.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Grey, contentColor = TextMain),
            ) {
                Text("断开全部连接", fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(18.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("内核日志", color = TextMain, fontSize = 14.sp, fontWeight = FontWeight.Black)
                Spacer(Modifier.weight(1f))
                Text("实时", color = TextSub, fontSize = 10.sp)
            }
            Spacer(Modifier.height(8.dp))
            LazyColumn(Modifier.weight(1f)) {
                items(logs) { line ->
                    Column(Modifier.padding(vertical = 5.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                line.level.uppercase(Locale.US),
                                color = when (line.level) {
                                    "error" -> Danger
                                    "warning" -> TextMain
                                    else -> TextSub
                                },
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Black,
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(logTime(line.time), color = TextSub, fontSize = 9.sp)
                        }
                        Text(
                            line.text,
                            color = TextMain.copy(alpha = 0.82f),
                            fontSize = 10.sp,
                            lineHeight = 14.sp,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DrawerStat(label: String, value: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(Grey)
            .padding(12.dp),
    ) {
        Text(label, color = TextSub, fontSize = 9.sp)
        Spacer(Modifier.height(4.dp))
        Text(
            value,
            color = TextMain,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun DisconnectDialog(summary: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.45f))
                .clickable(onClick = onDismiss),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier
                    .widthIn(max = 340.dp)
                    .padding(horizontal = 24.dp)
                    .clip(RoundedCornerShape(28.dp))
                    .background(White)
                    .border(1.dp, Line, RoundedCornerShape(28.dp))
                    .clickable(enabled = false) {}
                    .padding(22.dp),
            ) {
                Text("断开连接？", color = TextMain, fontSize = 20.sp, fontWeight = FontWeight.Black)
                Spacer(Modifier.height(8.dp))
                Text(
                    "断开后系统流量会回到直连，当前会话的统计会清零。",
                    color = TextSub,
                    fontSize = 12.sp,
                )
                Spacer(Modifier.height(14.dp))
                Box(
                    Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(Grey)
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Text(summary, color = TextMain.copy(alpha = 0.75f), fontSize = 11.sp)
                }
                Spacer(Modifier.height(20.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f).height(48.dp),
                        shape = RoundedCornerShape(24.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, Line),
                        colors = ButtonDefaults.buttonColors(containerColor = White, contentColor = TextMain),
                    ) { Text("继续使用", fontSize = 13.sp) }
                    Button(
                        onClick = onConfirm,
                        modifier = Modifier.weight(1f).height(48.dp),
                        shape = RoundedCornerShape(24.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Black, contentColor = White),
                    ) { Text("断开", fontSize = 13.sp, fontWeight = FontWeight.Bold) }
                }
            }
        }
    }
}

// ---------------- 解析与格式化 ----------------

// 策略组的 now 可能指向另一个策略组，这里一路解析到最终节点名。
private fun resolveName(start: String, nowMap: Map<String, String>): String {
    var name = start
    repeat(4) {
        val next = nowMap[name]
        if (next.isNullOrEmpty() || next == name) return name
        name = next
    }
    return name
}

private fun parseGroups(raw: String): List<ProxyGroupUi> {
    return runCatching {
        val arr = JSONArray(raw)
        buildList {
            for (i in 0 until arr.length()) {
                val g = arr.getJSONObject(i)
                val memArr = g.optJSONArray("members") ?: JSONArray()
                val members = buildList {
                    for (j in 0 until memArr.length()) {
                        val m = memArr.getJSONObject(j)
                        add(
                            ProxyMemberUi(
                                name = m.optString("name"),
                                type = m.optString("type"),
                                delayMs = m.optLong("delay", 0L),
                                ok = m.optBoolean("ok", false),
                            )
                        )
                    }
                }
                add(
                    ProxyGroupUi(
                        name = g.optString("name"),
                        type = g.optString("type"),
                        now = g.optString("now"),
                        members = members,
                    )
                )
            }
        }
    }.getOrDefault(emptyList())
}

private fun parseDelays(raw: String): Map<String, Long> {
    return runCatching {
        val obj = JSONObject(raw)
        buildMap {
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                put(k, obj.optLong(k))
            }
        }
    }.getOrDefault(emptyMap())
}

private fun parseLogs(raw: String): List<LogLine> {
    return runCatching {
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
}

private fun logTime(raw: String): String {
    if (raw.length >= 8 && raw[2] == ':') return raw
    return runCatching {
        val parsed = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).parse(raw.take(19))
        SimpleDateFormat("HH:mm:ss", Locale.US).format(parsed ?: Date())
    }.getOrDefault(raw)
}

private fun formatBytes(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024) return String.format(Locale.US, "%.1f KB", kb)
    val mb = kb / 1024.0
    if (mb < 1024) return String.format(Locale.US, "%.1f MB", mb)
    return String.format(Locale.US, "%.2f GB", mb / 1024.0)
}

