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
internal fun LogsScreen(state: VpnState, onToast: (String) -> Unit) {
    var logs by remember { mutableStateOf<List<LogLine>>(emptyList()) }
    var tick by remember { mutableIntStateOf(0) }
    var filter by remember { mutableStateOf("all") }
    val context = LocalContext.current

    LaunchedEffect(tick) {
        logs = withContext(Dispatchers.IO) {
            runCatching { parseLogs(Bridge.logsJSON(160)) }.getOrDefault(emptyList())
        }
    }
    LaunchedEffect(Unit) {
        while (true) { delay(1500); tick++ }
    }

    val counts = remember(logs) {
        mapOf(
            "all" to logs.size,
            "info" to logs.count { it.level == "info" },
            "warning" to logs.count { it.level == "warning" },
            "error" to logs.count { it.level == "error" },
        )
    }
    val filtered = remember(logs, filter) {
        if (filter == "all") logs else logs.filter { it.level == filter }
    }
    val filterDefs = remember { listOf("all" to "全部", "info" to "信息", "warning" to "警告", "error" to "错误") }

    fun copyFiltered() {
        if (filtered.isEmpty()) {
            onToast("没有可复制的日志")
            return
        }
        val levelName = mapOf("error" to "ERROR", "warning" to "WARN", "info" to "INFO")
        val text = filtered.joinToString("\n") {
            "${it.time} ${levelName[it.level] ?: "INFO"} ${it.text}"
        }
        runCatching {
            context.getSystemService(ClipboardManager::class.java)
                ?.setPrimaryClip(android.content.ClipData.newPlainText("siphon-log", text))
        }
        onToast("已复制 ${filtered.size} 条日志")
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 132.dp),
    ) {
        item {
            Box(Modifier.padding(horizontal = 20.dp)) {
                ScreenHeader(
                    title = "日志",
                    subtitle = buildString {
                        append("${filtered.size} 条记录")
                        if (state.running) append(" · 实时")
                    },
                ) {
                    ActionPill(
                        label = "复制",
                        icon = IconKind.Copy,
                        enabled = filtered.isNotEmpty(),
                        onClick = { copyFiltered() },
                    )
                }
            }
        }
        item {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(filterDefs, key = { it.first }) { (key, label) ->
                    FilterChip(
                        label = "$label ${counts[key] ?: 0}",
                        selected = filter == key,
                        onClick = { filter = key },
                    )
                }
            }
            Spacer(Modifier.height(14.dp))
        }
        if (filtered.isEmpty()) {
            item {
                Box(Modifier.padding(horizontal = 20.dp)) {
                    EmptyState(
                        title = if (logs.isEmpty()) "暂无内核日志" else "当前筛选下没有日志",
                        body = if (logs.isEmpty()) "连接后内核运行日志会出现在这里，保留最近 160 条。" else "切换上方级别查看其他日志。",
                        actionLabel = if (logs.isEmpty()) "刷新" else "查看全部",
                        onAction = { if (logs.isEmpty()) tick++ else filter = "all" },
                    )
                }
            }
        } else {
            itemsIndexed(filtered, key = { _, line -> line.key }) { _, line ->
                Box(Modifier.padding(horizontal = 20.dp, vertical = 5.dp)) {
                    LogRow(line)
                }
            }
        }
    }
}

/**
 * 单条日志：贴纸小卡片（白底 + 1.5dp 墨描边 + 硬阴影）。
 * 头部一行放「级别圆点 · 时间 · [模块]标签 · 警告/错误徽章」，正文单独一段。
 */
@Composable
internal fun LogRow(line: LogLine) {
    val levelColor = when (line.level) {
        "error" -> Red
        "warning" -> Amber
        else -> Text3
    }
    val levelLabel = when (line.level) {
        "error" -> "错误"
        "warning" -> "警告"
        else -> ""
    }
    val levelBg = when (line.level) {
        "error" -> RedSoft
        "warning" -> AmberSoft
        else -> Surface3
    }
    // 内核日志常用「[模块] 详情」格式：把模块名拆成小标签，正文单独排版
    val parsed = remember(line.text) {
        val m = Regex("^\\[([^\\]]{1,14})]\\s*").find(line.text)
        if (m != null) m.groupValues[1] to line.text.substring(m.range.last + 1)
        else null to line.text
    }
    val tag = parsed.first
    val body = parsed.second
    Column(
        Modifier
            .fillMaxWidth()
            .surfaceCard(
                radius = 16.dp,
                // 必须用不透明底色：surfaceCard 的硬阴影画在同一矩形内，半透明底会把墨色透出来发灰
                color = if (line.level == "error") lerp(Surface, RedSoft, 0.65f) else Surface,
            )
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(9.dp)
                    .clip(CircleShape)
                    .background(levelColor)
                    .border(1.5.dp, Ink, CircleShape),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                line.time,
                style = dataStyle(11, Text3, FontWeight.Medium),
                maxLines = 1,
            )
            if (tag != null) {
                Spacer(Modifier.width(8.dp))
                Box(
                    Modifier
                        .clip(RoundedCornerShape(7.dp))
                        .background(Surface2)
                        .border(1.25.dp, Ink.copy(alpha = 0.82f), RoundedCornerShape(7.dp))
                        .padding(horizontal = 6.dp, vertical = 1.dp),
                ) {
                    Text(
                        tag,
                        color = TextMain,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                }
            }
            if (levelLabel.isNotEmpty()) {
                Spacer(Modifier.width(6.dp))
                Box(
                    Modifier
                        .clip(RoundedCornerShape(7.dp))
                        .background(levelBg)
                        .border(1.25.dp, levelColor, RoundedCornerShape(7.dp))
                        .padding(horizontal = 6.dp, vertical = 1.dp),
                ) {
                    Text(
                        levelLabel,
                        color = levelColor,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            body,
            color = if (line.level == "error" || line.level == "warning") TextMain else Text2,
            fontSize = 13.sp,
            lineHeight = 19.sp,
            fontWeight = if (line.level == "error") FontWeight.Medium else FontWeight.Normal,
        )
    }
}

// ---------------------------------------------------------------------------
// 设置
// ---------------------------------------------------------------------------
