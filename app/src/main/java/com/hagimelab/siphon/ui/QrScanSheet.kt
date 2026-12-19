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

internal fun rgbaToBitmap(proxy: ImageProxy): android.graphics.Bitmap? = runCatching {
    val w = proxy.width
    val h = proxy.height
    if (w <= 0 || h <= 0) return null
    val plane = proxy.planes[0]
    if (plane.rowStride != w * 4) return null
    val buf = plane.buffer
    buf.rewind()
    val raw = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
    raw.copyPixelsFromBuffer(buf)
    val turned = android.graphics.Bitmap.createBitmap(h, w, android.graphics.Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(turned)
    canvas.translate(h.toFloat(), 0f)
    canvas.rotate(90f)
    canvas.drawBitmap(raw, 0f, 0f, null)
    turned
}.getOrNull()

internal fun decodeQrBitmap(bmp: android.graphics.Bitmap): String? = runCatching {
    val w = bmp.width
    val h = bmp.height
    if (w <= 0 || h <= 0) return null
    val pixels = IntArray(w * h)
    bmp.getPixels(pixels, 0, w, 0, 0, w, h)
    val source = RGBLuminanceSource(w, h, pixels)
    val bitmap = BinaryBitmap(HybridBinarizer(source))
    val reader = MultiFormatReader()
    reader.setHints(mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE)))
    try {
        reader.decodeWithState(bitmap).text
    } finally {
        reader.reset()
    }
}.getOrNull()

/** 把 YUV_420_888 的 Y 平面拍平成 8bit 灰度，顺手去掉行里的 padding，喂给 ZXing。 */

internal fun decodeQrFrame(proxy: ImageProxy): String? = runCatching {
    val w = proxy.width
    val h = proxy.height
    if (w <= 0 || h <= 0) return null
    val plane = proxy.planes[0]
    val buf = plane.buffer
    val cap = buf.capacity()
    val rowStride = plane.rowStride
    val pixelStride = plane.pixelStride
    if (rowStride <= 0 || pixelStride <= 0) return null
    val gray = ByteArray(w * h)
    val row = ByteArray(rowStride)
    var off = 0
    for (y in 0 until h) {
        val base = y * rowStride
        if (base >= cap) break
        buf.position(base)
        val len = minOf(rowStride, cap - base)
        buf.get(row, 0, len)
        var x = 0
        while (x < w && x * pixelStride < len) {
            gray[off++] = row[x * pixelStride]
            x++
        }
        if (off >= gray.size) break
    }
    if (off < gray.size) return null
    val source = PlanarYUVLuminanceSource(gray, w, h, 0, 0, w, h, false)
    val bitmap = BinaryBitmap(HybridBinarizer(source))
    val reader = MultiFormatReader()
    reader.setHints(mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE)))
    reader.decodeWithState(bitmap).text
}.getOrNull()

/** 相册/截图里的二维码也吃：拍不方便时直接选图。大图先降采样，免得 OOM。 */

internal fun decodeQrImage(ctx: Context, uri: Uri): String? = runCatching {
    val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
    ctx.contentResolver.openInputStream(uri)?.use {
        android.graphics.BitmapFactory.decodeStream(it, null, bounds)
    }
    var sample = 1
    while (bounds.outWidth / sample > 1800 || bounds.outHeight / sample > 1800) sample *= 2
    val opts = android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
    val bitmap = ctx.contentResolver.openInputStream(uri)?.use {
        android.graphics.BitmapFactory.decodeStream(it, null, opts)
    } ?: return null
    val w = bitmap.width
    val h = bitmap.height
    val pixels = IntArray(w * h)
    bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
    val source = RGBLuminanceSource(w, h, pixels)
    val binary = BinaryBitmap(HybridBinarizer(source))
    val reader = MultiFormatReader()
    reader.setHints(mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE)))
    reader.decodeWithState(binary).text
}.getOrNull()

/** 扫码导入：相机取景 → 识别二维码 → 回到导入表单并预填链接。 */

@Composable
internal fun QrScanSheet(onDismiss: () -> Unit, onScanned: (String) -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val haptic = LocalHapticFeedback.current
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }

    var granted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var denied by remember { mutableStateOf(false) }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        granted = ok
        denied = !ok
    }
    LaunchedEffect(Unit) { if (!granted) permLauncher.launch(Manifest.permission.CAMERA) }

    var hint by remember { mutableStateOf("把订阅二维码放进框里") }
    var hit by remember { mutableStateOf(false) }
    var frame by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    val scope = rememberCoroutineScope()
    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            hint = "正在识别…"
            scope.launch {
                val text = withContext(Dispatchers.IO) { decodeQrImage(context, uri) }
                val sub = text?.let { extractSubUrl(it) }
                if (sub == null) {
                    hint = if (text == null) "这张图里没找到二维码" else "识别到了内容，但不是订阅链接"
                } else {
                    runCatching { haptic.performHapticFeedback(HapticFeedbackType.LongPress) }
                    onScanned(sub)
                }
            }
        }
    }
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val executor = remember { Executors.newSingleThreadExecutor() }
    DisposableEffect(Unit) { onDispose { executor.shutdown() } }

    fun close() {
        shown = false
        mainHandler.postDelayed({ onDismiss() }, 150)
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (granted) {
            frame?.let { bmp ->
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
            }
            LaunchedEffect(Unit) {
                val provider = runCatching {
                    withContext(Dispatchers.IO) { ProcessCameraProvider.getInstance(context).get() }
                }.getOrNull() ?: return@LaunchedEffect
                // 这台机器的 TextureView/PreviewView 都接不到画面，改成从分析帧里转 Bitmap 自己画
                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                    .setTargetResolution(android.util.Size(640, 480))
                    .build()
                var tick = 0
                analysis.setAnalyzer(executor) { proxy ->
                    try {
                        tick++
                        val shown = rgbaToBitmap(proxy)
                        if (tick <= 2) {
                            Log.i(
                                "SiphonQr",
                                "bitmap " + tick + " " + proxy.width + "x" + proxy.height +
                                    " ok=" + (shown != null),
                            )
                        }
                        if (shown != null && tick % 2 == 1) {
                            mainHandler.post { frame = shown }
                        }
                        if (hit || tick % 2 != 0) return@setAnalyzer
                        if (tick <= 6) {
                            Log.i("SiphonQr", "frame " + tick + " " + proxy.width + "x" + proxy.height)
                        }
                        val text = shown?.let { decodeQrBitmap(it) } ?: return@setAnalyzer
                        val sub = extractSubUrl(text)
                        if (sub == null) {
                            mainHandler.post { hint = "识别到了内容，但不是订阅链接" }
                            return@setAnalyzer
                        }
                        hit = true
                        mainHandler.post {
                            runCatching { haptic.performHapticFeedback(HapticFeedbackType.LongPress) }
                            onScanned(sub)
                        }
                    } catch (_: Throwable) {
                    } finally {
                        proxy.close()
                    }
                }
                provider.unbindAll()
                runCatching {
                    provider.bindToLifecycle(
                        lifecycleOwner,
                        CameraSelector.DEFAULT_BACK_CAMERA,
                        analysis,
                    )
                    Log.i("SiphonQr", "camera bound ok")
                }.onFailure { Log.e("SiphonQr", "camera bind failed", it) }
            }
            DisposableEffect(Unit) {
                onDispose {
                    runCatching { ProcessCameraProvider.getInstance(context).get().unbindAll() }
                }
            }
        }

        // 取景遮罩：四周压暗，中间留方框，四角画白线
        Canvas(Modifier.fillMaxSize()) {
            val boxW = size.width * 0.66f
            val left = (size.width - boxW) / 2f
            val top = size.height * 0.29f
            val mask = Color.Black.copy(alpha = 0.60f)
            drawRect(mask, Offset.Zero, Size(size.width, top))
            drawRect(mask, Offset(0f, top + boxW), Size(size.width, size.height - top - boxW))
            drawRect(mask, Offset(0f, top), Size(left, boxW))
            drawRect(mask, Offset(left + boxW, top), Size(size.width - left - boxW, boxW))
            val corner = 30.dp.toPx()
            val stroke = 2.5.dp.toPx()
            fun seg(a: Offset, b: Offset) =
                drawLine(Color.White, a, b, strokeWidth = stroke, cap = StrokeCap.Round)
            seg(Offset(left, top + corner), Offset(left, top))
            seg(Offset(left, top), Offset(left + corner, top))
            seg(Offset(left + boxW - corner, top), Offset(left + boxW, top))
            seg(Offset(left + boxW, top), Offset(left + boxW, top + corner))
            seg(Offset(left, top + boxW - corner), Offset(left, top + boxW))
            seg(Offset(left, top + boxW), Offset(left + corner, top + boxW))
            seg(Offset(left + boxW - corner, top + boxW), Offset(left + boxW, top + boxW))
            seg(Offset(left + boxW, top + boxW), Offset(left + boxW, top + boxW - corner))
        }

        Row(
            Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(start = 16.dp, end = 16.dp, top = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val backSrc = remember { MutableInteractionSource() }
            Box(
                Modifier
                    .size(40.dp)
                    .pressScale(backSrc, 0.92f)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.16f))
                    .clickable(interactionSource = backSrc, indication = null) { close() },
                contentAlignment = Alignment.Center,
            ) { AppIcon(IconKind.Close, Color.White, 16.dp) }
            Spacer(Modifier.width(12.dp))
            Column {
                Text("扫码导入", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(2.dp))
                Text("对着订阅二维码", color = Color.White.copy(alpha = 0.62f), fontSize = 11.5.sp)
            }
        }

        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 52.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (denied && !granted) {
                Text(
                    "需要相机权限才能扫码",
                    color = Color.White.copy(alpha = 0.86f),
                    fontSize = 13.sp,
                )
                Spacer(Modifier.height(10.dp))
                val setSrc = remember { MutableInteractionSource() }
                Box(
                    Modifier
                        .height(40.dp)
                        .pressScale(setSrc, 0.95f)
                        .clip(RoundedCornerShape(20.dp))
                        .background(Color.White)
                        .clickable(interactionSource = setSrc, indication = null) {
                            runCatching {
                                context.startActivity(
                                    Intent(
                                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                        Uri.fromParts("package", context.packageName, null),
                                    )
                                )
                            }
                        }
                        .padding(horizontal = 20.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("去授权", color = Ink, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                }
            } else {
                Text(hint, color = Color.White.copy(alpha = 0.72f), fontSize = 12.5.sp)
                Spacer(Modifier.height(16.dp))
                val albumSrc = remember { MutableInteractionSource() }
                Box(
                    Modifier
                        .height(42.dp)
                        .pressScale(albumSrc, 0.95f)
                        .clip(RoundedCornerShape(21.dp))
                        .background(Color.White.copy(alpha = 0.16f))
                        .clickable(interactionSource = albumSrc, indication = null) {
                            imagePicker.launch("image/*")
                        }
                        .padding(horizontal = 18.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("从相册选二维码", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}
