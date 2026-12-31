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
internal fun SettingsScreen(
    state: VpnState,
    counts: ConfigCounts,
    summary: String,
    onResetNetwork: () -> Unit,
    onReloadConfig: () -> Unit,
    onRequestDisconnect: () -> Unit,
    updateChecking: Boolean,
    onCheckUpdate: () -> Unit,
    onToast: (String) -> Unit,
) {
    val context = LocalContext.current
    val dns by produceState(initialValue = "1.1.1.1", state.running) {
        value = withContext(Dispatchers.IO) {
            runCatching { Bridge.upstreamDNS().ifBlank { "1.1.1.1" } }.getOrDefault("1.1.1.1")
        }
    }
    val coreVersion by produceState(initialValue = "—") {
        value = withContext(Dispatchers.IO) {
            runCatching { Bridge.version() }.getOrDefault("—")
        }
    }
    val appVersion = remember {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "—"
    }
    val canDisconnect = state.running && state.desiredRunning
    var showPrivacy by remember { mutableStateOf(false) }
    var mcpEnabled by remember { mutableStateOf(McpConfig.enabled(context)) }
    var mcpAllowLan by remember { mutableStateOf(McpConfig.allowLan(context)) }
    var mcpToken by remember { mutableStateOf(McpConfig.token(context)) }
    var mcpConfirmLan by remember { mutableStateOf(false) }
    var mcpConfirmReset by remember { mutableStateOf(false) }
    var mcpTlsFingerprint by remember { mutableStateOf("") }
    LaunchedEffect(mcpAllowLan) {
        mcpTlsFingerprint = if (mcpAllowLan) {
            withContext(Dispatchers.IO) {
                runCatching { McpConfig.tlsFingerprint(context) }.getOrDefault("")
            }
        } else {
            ""
        }
    }
    // 每秒同步配置与服务真实状态：服务启动失败（如端口占用）会把 enabled 回写为 false，
    // 只靠本地状态会一直显示「正在启动…」。
    val mcpRunning by produceState(initialValue = McpServerManager.isRunning) {
        while (true) {
            value = McpServerManager.isRunning
            val persistedEnabled = McpConfig.enabled(context)
            if (persistedEnabled != mcpEnabled) mcpEnabled = persistedEnabled
            delay(1000)
        }
    }
    fun copyText(label: String, text: String) {
        runCatching {
            context.getSystemService(ClipboardManager::class.java)
                ?.setPrimaryClip(android.content.ClipData.newPlainText(label, text))
        }
        onToast("已复制$label")
    }

    Box(Modifier.fillMaxSize()) {
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 132.dp),
    ) {
        item {
            ScreenHeader(
                title = "设置",
                subtitle = "v$appVersion · " + if (state.running) "已连接" else "未连接",
            )
        }
        item {
            SettingsSection("配置") {
                SettingRow(
                    title = "重载配置",
                    subtitle = if (state.running) "重新读取 config.yaml 并热切换" else "连接后可用",
                    value = "重载",
                    action = true,
                    enabled = state.running,
                    onClick = onReloadConfig,
                )
                SettingDivider()
                SettingRow(
                    title = "上游 DNS",
                    subtitle = "系统解析上游 · 隧道内劫持 :53",
                    value = dns,
                    monoValue = true,
                    showChevron = false,
                    onClick = {
                        runCatching {
                            context.getSystemService(ClipboardManager::class.java)
                                ?.setPrimaryClip(android.content.ClipData.newPlainText("dns", dns))
                        }
                        onToast("已复制上游 DNS：$dns")
                    },
                )
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
        item {
            SettingsSection("连接") {
                SettingRow(
                    title = "重置连接",
                    subtitle = "断开所有出站并重绑网络",
                    value = "重绑",
                    action = true,
                    onClick = onResetNetwork,
                )
                SettingDivider()
                SettingRow(
                    title = if (canDisconnect) "断开连接" else if (state.running) "正在断开…" else "当前未连接",
                    subtitle = if (canDisconnect) "滑动确认后断开 · 流量回到直连" else "打开开关即可接管流量",
                    value = "",
                    showChevron = canDisconnect,
                    enabled = canDisconnect,
                    danger = canDisconnect,
                    onClick = onRequestDisconnect,
                )
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
        item {
            SettingsSection("Agent · MCP") {
                SettingRow(
                    title = "MCP 服务",
                    subtitle = when {
                        mcpEnabled && mcpRunning -> "运行中 · 外部 Agent 可控制代理开关与全部订阅节点"
                        mcpEnabled -> "正在启动…"
                        McpServerManager.lastError.isNotBlank() -> "启动失败：${McpServerManager.lastError}"
                        else -> "开启后供外部 Agent 通过 Streamable HTTP 连接控制"
                    },
                    value = if (mcpEnabled) "已开启" else "已关闭",
                    action = true,
                    onClick = {
                        val next = !mcpEnabled
                        McpConfig.setEnabled(context, next)
                        mcpEnabled = next
                        if (next) {
                            mcpToken = McpConfig.token(context)
                            McpService.start(context)
                            onToast("MCP 服务启动中…")
                        } else {
                            McpService.stop(context)
                            onToast("MCP 服务已关闭")
                        }
                    },
                )
                SettingDivider()
                SettingRow(
                    title = "连接地址",
                    subtitle = McpConfig.displayUrl(context) +
                        if (mcpAllowLan) " · 局域网已开放" else " · 仅本机（USB 用 adb forward）",
                    value = "复制",
                    action = true,
                    onClick = { copyText("MCP 地址", McpConfig.displayUrl(context)) },
                )
                SettingDivider()
                SettingRow(
                    title = "访问令牌",
                    subtitle = "Bearer ${mcpToken.take(8)}…" + when {
                        mcpRunning -> " · 服务运行中"
                        mcpEnabled -> " · 正在启动"
                        else -> " · 开启服务后生效"
                    },
                    value = "复制",
                    action = true,
                    onClick = { copyText("MCP 令牌", mcpToken) },
                )
                SettingDivider()
                SettingRow(
                    title = "局域网访问",
                    subtitle = if (mcpAllowLan) "监听 0.0.0.0 · HTTPS (TLS 自签证书) + Bearer 令牌" else "仅监听 127.0.0.1 · 更安全",
                    value = if (mcpAllowLan) "开" else "关",
                    action = true,
                    showChevron = false,
                    onClick = {
                        if (mcpAllowLan) {
                            McpConfig.setAllowLan(context, false)
                            mcpAllowLan = false
                            if (mcpEnabled) McpService.restart(context)
                            onToast("已限制为仅本机访问")
                        } else {
                            // 开放局域网会暴露监听端口，需二次确认（TLS 自签证书 + Bearer 令牌）
                            mcpConfirmLan = true
                        }
                    },
                )
                if (mcpAllowLan) {
                    SettingDivider()
                    SettingRow(
                        title = "TLS 证书指纹",
                        subtitle = "SHA-256 " + (if (mcpTlsFingerprint.isNotBlank()) mcpTlsFingerprint.take(23) + "…" else "生成中…"),
                        value = "复制",
                        action = true,
                        showChevron = false,
                        onClick = {
                            val fp = mcpTlsFingerprint.ifBlank {
                                runCatching { McpConfig.tlsFingerprint(context) }.getOrDefault("")
                            }
                            if (fp.isNotBlank()) copyText("TLS 证书指纹", fp)
                        },
                    )
                    SettingDivider()
                    SettingRow(
                        title = "复制 TLS 证书",
                        subtitle = "自签 PEM 证书 · 客户端导入信任库后校验 HTTPS",
                        value = "复制",
                        action = true,
                        showChevron = false,
                        onClick = {
                            val pem = runCatching { McpConfig.tlsCertificatePem(context) }.getOrDefault("")
                            if (pem.isNotBlank()) copyText("TLS 证书", pem)
                        },
                    )
                }
                SettingDivider()
                SettingRow(
                    title = "重置访问令牌",
                    subtitle = "旧令牌立即失效并重启服务",
                    value = "重置",
                    action = true,
                    enabled = mcpEnabled,
                    danger = mcpEnabled,
                    onClick = { mcpConfirmReset = true },
                )
                SettingDivider()
                SettingRow(
                    title = "复制接入配置",
                    subtitle = "URL 与 Bearer 令牌的 JSON 片段，可直接贴入 Agent",
                    value = "复制",
                    action = true,
                    onClick = { copyText("MCP 接入配置", McpConfig.agentConfigJson(context)) },
                )
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
        item {
            SettingsSection("关于") {
                SettingRow(
                    title = "内核版本",
                    subtitle = "单进程 Go 内核 · arm64",
                    value = coreVersion,
                    monoValue = true,
                    showChevron = false,
                    onClick = {},
                )
                SettingDivider()
                SettingRow(
                    title = "客户端版本",
                    subtitle = "VpnService 壳 · Jetpack Compose",
                    value = "v$appVersion",
                    monoValue = true,
                    showChevron = false,
                    onClick = {},
                )
                SettingDivider()
                SettingRow(
                    title = "检查更新",
                    subtitle = if (updateChecking) "正在检查 GitHub 最新版本…" else "从 GitHub Releases 下载最新安装包",
                    value = if (updateChecking) "检查中" else "检查",
                    action = true,
                    enabled = !updateChecking,
                    onClick = onCheckUpdate,
                )
                SettingDivider()
                SettingRow(
                    title = "隐私政策",
                    subtitle = "不收集个人数据 · 第三方 SDK 清单",
                    value = "查看",
                    showChevron = true,
                    onClick = { showPrivacy = true },
                )
            }
        }
    }
        if (showPrivacy) {
            PrivacyOverlay(onDismiss = { showPrivacy = false })
        }
        if (mcpConfirmLan) {
            ConfirmDialog(
                title = "开放局域网访问？",
                message = "MCP 服务将监听 0.0.0.0，同一局域网（含 Wi-Fi）内的设备都能访问。局域网模式会启用 TLS（HTTPS，自签证书）加密传输，并继续强制 Bearer 令牌校验；外部客户端需先导入本机 TLS 证书或校验证书指纹。仅在可信网络中使用，用完建议关闭。",
                confirmLabel = "仍然开放",
                danger = true,
                onDismiss = { mcpConfirmLan = false },
                onConfirm = {
                    mcpConfirmLan = false
                    McpConfig.setAllowLan(context, true)
                    mcpAllowLan = true
                    if (mcpEnabled) McpService.restart(context)
                    onToast("已开放局域网访问（HTTPS/TLS），服务重启中…")
                },
            )
        }
        if (mcpConfirmReset) {
            ConfirmDialog(
                title = "重置访问令牌？",
                message = "旧令牌会立即失效，所有已配置该令牌的 Agent 都需要更新为新令牌。",
                confirmLabel = "重置",
                danger = true,
                onDismiss = { mcpConfirmReset = false },
                onConfirm = {
                    mcpConfirmReset = false
                    mcpToken = McpConfig.regenerateToken(context)
                    McpService.restart(context)
                    onToast("MCP 令牌已重置")
                },
            )
        }
    }
}

/** 隐私政策浮层（P2-5）：纯本地说明，与仓库根目录 PRIVACY.md 保持一致。 */

@Composable
internal fun PrivacyOverlay(onDismiss: () -> Unit) {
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
                animationSpec = tween(250, easing = PopIn),
                initialScale = 0.88f,
            ) + fadeIn(tween(200, easing = PopIn)),
            exit = scaleOut(animationSpec = tween(190, easing = EaseOut), targetScale = 0.94f) + fadeOut(tween(160)),
            modifier = Modifier.align(Alignment.Center),
        ) {
            Column(
                Modifier
                    .widthIn(max = 440.dp)
                    .fillMaxWidth(0.92f)
                    .stickerPopup(28.dp)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { /* 吞掉空白区点击 */ }
                    .padding(20.dp),
            ) {
                Text("隐私政策", style = dialogStyle())
                Spacer(Modifier.height(10.dp))
                Column(
                    Modifier
                        .heightIn(max = 430.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text("生效版本：v${BuildConfig.VERSION_NAME}", style = metaStyle(Text3))
                    Text("SiphonGe 是一款本地运行的个人代理客户端。我们不设账号体系，不收集、不上传、不共享你的浏览记录、代理流量内容、通讯录、位置或设备标识。", style = bodyStyle(Text2))

                    Text("1. 本地存储与加密", style = bodyMedium(TextMain))
                    Text("· 订阅配置、节点凭据、订阅链接与自定义 UA 均保存在应用私有目录；自 v0.5.1 起订阅文件与索引中的订阅链接使用 Android Keystore 生成的 AES-256-GCM 密钥加密落盘（密文格式 SPG1），密钥不可导出，卸载应用即销毁。\n· 内核读取的网关配置 config.yaml 仅在隧道运行期间由加密保险库解密生成，断开或销毁服务时立即删除；校验订阅的临时文件同样加密暂存并在完成后清理。\n· 应用已关闭系统备份（allowBackup=false），并启用 FLAG_SECURE 防止截屏与最近任务缩略图泄露节点信息。\n· 诊断日志不记录订阅链接、节点凭据或 UA 原文：导入日志仅输出脱敏后的 scheme://host 与长度。", style = bodyStyle(Text2))

                    Text("2. 网络访问", style = bodyMedium(TextMain))
                    Text("· 仅在你主动添加或刷新订阅时，访问你填写的订阅地址；订阅自动刷新只按你在订阅设置里配置的间隔（默认 12 小时，可关闭）执行，失败后退避 1 小时。\n· 出口 IP 画像（egressJSON）会向 api.ip.sb 查询当前出口 IP 的归属地与属性，仅用于界面展示，不包含任何个人标识；不使用该功能不会产生此请求。\n· 节点延迟测速目标为 https://www.gstatic.com/generate_204，通过所选节点发起，不携带任何用户数据。\n· 应用内更新会访问 api.github.com 获取最新版本号与更新日志，并在你确认后从 GitHub Releases 下载安装包；不会上传任何本地数据，覆盖安装保留已导入的订阅。\n· MCP 服务默认关闭；开启后仅在本机 127.0.0.1:18765 提供 Streamable HTTP 接口（可手动开放局域网），所有 /mcp 请求强制校验 Bearer 令牌；局域网模式启用 TLS（HTTPS，自签证书，证书与私钥保存在应用私有目录），需二次确认开启，可随时在设置页关闭或重置令牌。", style = bodyStyle(Text2))

                    Text("3. 权限说明", style = bodyMedium(TextMain))
                    Text("· INTERNET / ACCESS_NETWORK_STATE：建立代理连接、读取订阅、监听网络切换\n· FOREGROUND_SERVICE / FOREGROUND_SERVICE_SPECIAL_USE：保持 VPN 隧道与可选的 MCP 服务运行并展示常驻通知\n· POST_NOTIFICATIONS：展示运行状态与速率通知\n· CAMERA：仅在你主动使用「扫码导入」时打开相机，二维码在本地识别，不上传图片\n· BIND_VPN_SERVICE：Android 系统 VPN 服务声明\n应用未申请位置、通讯录、短信、通话记录、存储读取等与功能无关的权限。", style = bodyStyle(Text2))

                    Text("4. 第三方组件清单", style = bodyMedium(TextMain))
                    Text("· AndroidX / Jetpack Compose / Material3：界面渲染（本地库，无统计上报）\n· HttpURLConnection / Android 系统网络栈：订阅拉取与 HTTP 请求（未引入 OkHttp 等第三方网络库）\n· Google ML Kit Barcode Scanning / ZXing：二维码识别（仅扫码时在本地运行；ML Kit 以打包模型方式随 APK 分发，不向 Google 上传图像）\n· CameraX：相机预览与帧分析（仅扫码时启用）\n· Go 内核（SiphonGe Android-core）：仓库内自研代码，随 APK 打包，不包含任何统计、崩溃上报或广告 SDK", style = bodyStyle(Text2))

                    Text("5. 你的权利与变更", style = bodyMedium(TextMain))
                    Text("· 所有订阅与配置可在应用内「订阅」面板逐条删除；卸载应用会清除全部本地数据。删除订阅后对应的加密文件与索引记录会被立即移除；如删除的是当前激活订阅，运行中的隧道在断开后不再保留任何明文配置。\n· 隐私政策如有实质变更，会随版本更新在本文件及应用内「设置 → 关于 → 隐私政策」中公示。", style = bodyStyle(Text2))
                }
                Spacer(Modifier.height(16.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(46.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Ink)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = onDismiss,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("知道了", color = OnInk, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
internal fun SettingsSection(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Text(title, style = metaMedium(Text3), modifier = Modifier.padding(start = 4.dp, bottom = 10.dp))
        Column(Modifier.fillMaxWidth().surfaceCard(22.dp, Surface), content = content)
    }
}

@Composable
internal fun SettingDivider() {
    Box(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp).height(1.dp).background(Hairline))
}

@Composable
internal fun SettingRow(
    title: String,
    subtitle: String,
    value: String,
    monoValue: Boolean = false,
    showChevron: Boolean = true,
    enabled: Boolean = true,
    danger: Boolean = false,
    action: Boolean = false,
    onClick: () -> Unit,
) {
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val rowBg by animateColorAsState(
        targetValue = if (pressed && enabled) PinkSoft else Color.Transparent,
        animationSpec = tween(140),
        label = "settingBg",
    )
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 60.dp)
            .graphicsLayer { alpha = if (enabled) 1f else 0.55f }
            .background(rowBg)
            .clickable(interactionSource = src, indication = null, enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                title,
                color = when {
                    !enabled -> Text3
                    danger -> Red
                    else -> TextMain
                },
                fontSize = 14.sp,
                lineHeight = 19.sp,
                fontWeight = FontWeight.Medium,
            )
            Spacer(Modifier.height(2.dp))
            Text(subtitle, style = metaStyle(Text3), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (value.isNotEmpty()) {
            Spacer(Modifier.width(10.dp))
            if (action) {
                // 动作：字大一点、亮一点，暗示「这里能点」
                Text(
                    value,
                    color = if (enabled) Text2 else Text3,
                    style = bodyMedium(if (enabled) Text2 else Text3),
                    maxLines = 1,
                )
            } else {
                // 值：等宽小字压暗，明确「这里只是读数」
                Text(
                    value,
                    color = Text3,
                    style = if (monoValue) dataStyle(12, Text3, FontWeight.Normal) else metaStyle(Text3),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (showChevron) {
            Spacer(Modifier.width(4.dp))
            val arrowX by animateFloatAsState(
                targetValue = if (pressed) 2.5f else 0f,
                animationSpec = spring(dampingRatio = 0.75f, stiffness = 480f),
                label = "rowArrow",
            )
            AppIcon(
                IconKind.ChevronRight,
                when {
                    !enabled -> Text3.copy(alpha = 0.5f)
                    danger -> Red.copy(alpha = 0.75f)
                    else -> Text3
                },
                16.dp,
                modifier = Modifier.graphicsLayer { translationX = arrowX },
            )
        }
    }
}

// ---------------------------------------------------------------------------
// 底部导航（墨色填充胶囊 = 选中态）
// ---------------------------------------------------------------------------
