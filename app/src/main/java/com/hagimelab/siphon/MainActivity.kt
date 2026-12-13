package com.hagimelab.siphon

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import bridge.Bridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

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

class MainActivity : ComponentActivity() {

    private val consent = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == Activity.RESULT_OK) {
            startVpnService(SiphonVpnService.ACTION_START)
        } else {
            VpnStateHolder.update { it.copy(connecting = false, message = "未授权 VPN") }
        }
    }

    private val notifPerm = registerForActivityResult(ActivityResultContracts.RequestPermission()) { _ ->
        launchVpnOrConsent()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val vpnState by VpnStateHolder.state.collectAsState()
            SiphonTheme {
                HomeScreen(
                    state = vpnState,
                    configFile = SiphonVpnService.configFile(filesDir),
                    onToggle = {
                        if (vpnState.running || vpnState.connecting) {
                            startVpnService(SiphonVpnService.ACTION_STOP)
                        } else {
                            requestConnect()
                        }
                    },
                )
            }
        }
    }

    private fun requestConnect() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        launchVpnOrConsent()
    }

    private fun launchVpnOrConsent() {
        val prep = VpnService.prepare(this)
        if (prep != null) {
            VpnStateHolder.update { it.copy(connecting = true, message = "等待 VPN 授权…") }
            consent.launch(prep)
        } else {
            startVpnService(SiphonVpnService.ACTION_START)
        }
    }

    private fun startVpnService(action: String) {
        val i = Intent(this, SiphonVpnService::class.java).setAction(action)
        startForegroundService(i)
    }
}

@Composable
private fun SiphonTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            background = Color(0xFF0B0F16),
            surface = Color(0xFF121A26),
            primary = Color(0xFF38BDF8),
        ),
        content = content,
    )
}

@Composable
private fun HomeScreen(
    state: VpnState,
    configFile: File,
    onToggle: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var importInput by remember { mutableStateOf("") }
    var importStatus by remember { mutableStateOf("") }
    var configSummary by remember { mutableStateOf("未导入配置") }
    var groups by remember { mutableStateOf<List<ProxyGroupUi>>(emptyList()) }
    var delays by remember { mutableStateOf<Map<String, Long>>(emptyMap()) }
    var testingGroup by remember { mutableStateOf<String?>(null) }

    suspend fun refreshSummary() {
        configSummary = withContext(Dispatchers.IO) {
            if (!configFile.exists()) {
                "使用默认直连配置"
            } else {
                val obj = JSONObject(Bridge.configSummary(configFile.absolutePath))
                if (obj.has("error")) {
                    "配置异常: ${obj.optString("error")}"
                } else {
                    "节点 ${obj.optInt("proxies")} · 分组 ${obj.optInt("groups")} · 规则 ${obj.optInt("rules")}"
                }
            }
        }
    }

    suspend fun refreshGroups() {
        groups = withContext(Dispatchers.IO) {
            if (!state.running) emptyList() else parseGroupsJson(Bridge.proxiesJSON())
        }
    }

    LaunchedEffect(Unit) {
        refreshSummary()
    }

    LaunchedEffect(state.running) {
        refreshGroups()
    }

    Surface(color = Color(0xFF0B0F16), modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "SIPHONGE",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFFE6EDF7),
                    )
                    Text(
                        "内核 ${Bridge.version()}",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFF7C8CA3),
                    )
                }
            }

            // 状态卡片
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xFF121A26), RoundedCornerShape(16.dp))
                        .padding(18.dp),
                ) {
                    Text(
                        when {
                            state.connecting -> "连接中"
                            state.running -> "运行中"
                            else -> "已停止"
                        },
                        style = MaterialTheme.typography.headlineSmall,
                        color = when {
                            state.running -> Color(0xFF34D399)
                            state.connecting -> Color(0xFF38BDF8)
                            else -> Color(0xFF7C8CA3)
                        },
                    )
                    Text(
                        if (state.lastError.isNotEmpty()) state.lastError else state.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (state.lastError.isNotEmpty()) Color(0xFFF87171) else Color(0xFF94A3B8),
                        modifier = Modifier.padding(top = 4.dp),
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        configSummary,
                        style = MaterialTheme.typography.labelMedium,
                        color = Color(0xFFCBD5E1),
                    )
                    if (state.running) {
                        Text(
                            "↑ ${formatBytes(state.upBytes)}   ↓ ${formatBytes(state.downBytes)}   连接 ${state.activeConns}",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color(0xFF38BDF8),
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                }
            }

            // 开关按钮
            item {
                Button(
                    onClick = onToggle,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.horizontalGradient(listOf(Color(0xFF38BDF8), Color(0xFF22D3EE))),
                            RoundedCornerShape(14.dp),
                        ),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color.Transparent,
                        contentColor = Color(0xFF06121A),
                    ),
                ) {
                    Text(
                        if (state.running || state.connecting) "断开" else "连接",
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(vertical = 6.dp),
                    )
                }
            }

            // 订阅 / 节点导入卡片
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xFF121A26), RoundedCornerShape(16.dp))
                        .padding(16.dp),
                ) {
                    Text(
                        "导入节点 / 订阅",
                        style = MaterialTheme.typography.titleSmall,
                        color = Color(0xFFE6EDF7),
                    )
                    OutlinedTextField(
                        value = importInput,
                        onValueChange = { importInput = it },
                        placeholder = {
                            Text(
                                "粘贴订阅链接 (https://...)、分享链接 (vless://...) 或 Clash YAML",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        },
                        maxLines = 4,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 10.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = Color(0xFF38BDF8),
                            unfocusedBorderColor = Color(0xFF263449),
                            focusedTextColor = Color(0xFFE6EDF7),
                            unfocusedTextColor = Color(0xFFE6EDF7),
                        ),
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            importStatus,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (importStatus.startsWith("失败")) Color(0xFFF87171) else Color(0xFF34D399),
                            modifier = Modifier.weight(1f),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        OutlinedButton(
                            onClick = {
                                val text = importInput.trim()
                                if (text.isEmpty()) {
                                    importStatus = "请先输入内容"
                                    return@OutlinedButton
                                }
                                importStatus = "导入中…"
                                scope.launch {
                                    val err = withContext(Dispatchers.IO) {
                                        runCatching {
                                            Bridge.importConfig(text, configFile.absolutePath)
                                        }.exceptionOrNull()
                                    }
                                    if (err != null) {
                                        importStatus = "失败: ${err.message}"
                                    } else {
                                        importStatus = if (state.running) "已保存并热重载" else "已保存，点击连接即可生效"
                                        importInput = ""
                                        refreshSummary()
                                        refreshGroups()
                                    }
                                }
                            },
                            border = BorderStroke(1.dp, Color(0xFF38BDF8)),
                        ) {
                            Text("保存并应用", color = Color(0xFF38BDF8))
                        }
                    }
                }
            }

            // 策略组与节点选择
            if (groups.isNotEmpty()) {
                items(groups, key = { it.name }) { group ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color(0xFF121A26), RoundedCornerShape(16.dp))
                            .padding(16.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    group.name,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = Color(0xFFE6EDF7),
                                )
                                Text(
                                    "${group.type} · 当前: ${group.now}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color(0xFF94A3B8),
                                )
                            }
                            TextButton(
                                enabled = testingGroup == null,
                                onClick = {
                                    testingGroup = group.name
                                    scope.launch {
                                        val res = withContext(Dispatchers.IO) {
                                            parseDelayMap(Bridge.testGroupDelay(group.name, "", 5000))
                                        }
                                        delays = delays + res
                                        testingGroup = null
                                    }
                                },
                            ) {
                                Text(
                                    if (testingGroup == group.name) "测速中…" else "测速",
                                    color = Color(0xFF38BDF8),
                                )
                            }
                        }

                        Spacer(Modifier.height(8.dp))
                        group.members.forEach { member ->
                            val selected = member.name == group.now
                            val testedDelay = delays[member.name]
                            val shownDelay = when {
                                testedDelay != null -> if (testedDelay > 0) "${testedDelay}ms" else "超时"
                                member.ok -> "${member.delayMs}ms"
                                else -> ""
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 3.dp)
                                    .background(
                                        if (selected) Color(0xFF1A2B42) else Color(0xFF0E1520),
                                        RoundedCornerShape(10.dp),
                                    )
                                    .clickable(enabled = group.type == "select") {
                                        scope.launch {
                                            withContext(Dispatchers.IO) {
                                                runCatching { Bridge.selectProxy(group.name, member.name) }
                                            }
                                            refreshGroups()
                                        }
                                    }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        member.name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = if (selected) Color(0xFF38BDF8) else Color(0xFFE6EDF7),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        member.type,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Color(0xFF64748B),
                                    )
                                }
                                if (shownDelay.isNotEmpty()) {
                                    Text(
                                        shownDelay,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (shownDelay == "超时") Color(0xFFF87171) else Color(0xFF34D399),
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

private fun parseGroupsJson(raw: String): List<ProxyGroupUi> {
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

private fun parseDelayMap(raw: String): Map<String, Long> {
    return runCatching {
        val obj = JSONObject(raw)
        val out = mutableMapOf<String, Long>()
        obj.keys().forEach { k -> out[k] = obj.optLong(k, -1L) }
        out
    }.getOrDefault(emptyMap())
}

private fun formatBytes(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024) return "%.1f KB".format(kb)
    val mb = kb / 1024.0
    if (mb < 1024) return "%.1f MB".format(mb)
    return "%.2f GB".format(mb / 1024.0)
}
