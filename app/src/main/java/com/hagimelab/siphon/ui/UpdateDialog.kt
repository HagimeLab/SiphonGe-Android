package com.hagimelab.siphon

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** 更新提示浮层：同时展示新版本号、完整更新日志与下载/安装进度。 */
@Composable
internal fun UpdateDialog(
    info: UpdateInfo,
    busy: Boolean,
    progress: Float, // 0..1；<0 表示总大小未知
    statusText: String,
    primaryLabel: String,
    primaryEnabled: Boolean,
    error: String?,
    onDismiss: () -> Unit,
    onPrimary: () -> Unit,
) {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    BackHandler(enabled = shown && !busy) { onDismiss() }
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.5f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) { if (!busy) onDismiss() },
        )
        AnimatedVisibility(
            visible = shown,
            enter = scaleIn(animationSpec = tween(240, easing = PopIn), initialScale = 0.88f) +
                fadeIn(tween(200, easing = PopIn)),
            exit = scaleOut(animationSpec = tween(190, easing = EaseOut), targetScale = 0.94f) +
                fadeOut(tween(150)),
            modifier = Modifier.align(Alignment.Center),
        ) {
            Column(
                Modifier
                    .widthIn(max = 420.dp)
                    .fillMaxWidth(0.9f)
                    .stickerPopup(28.dp)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { /* 吞掉空白区点击 */ }
                    .padding(20.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("发现新版本", style = dialogStyle())
                    Spacer(Modifier.weight(1f))
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(9.dp))
                            .background(PinkSoft)
                            .padding(horizontal = 9.dp, vertical = 4.dp),
                    ) {
                        Text("v${info.latestVersion}", color = TextMain, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "当前 v${info.currentVersion} → 最新 v${info.latestVersion} · 覆盖安装会保留已有订阅与设置",
                    style = metaStyle(Text3),
                )
                Spacer(Modifier.height(14.dp))
                Text("更新日志", style = metaMedium(Text2))
                Spacer(Modifier.height(8.dp))
                Column(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = 260.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Surface2)
                        .verticalScroll(rememberScrollState())
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        info.notes.ifBlank { "作者没有填写更新日志，点击下方按钮下载最新安装包。" },
                        style = bodyStyle(Text2),
                    )
                }
                if (statusText.isNotBlank() || progress >= 0f) {
                    Spacer(Modifier.height(12.dp))
                    if (progress >= 0f) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(Hairline),
                        ) {
                            Box(
                                Modifier
                                    .fillMaxWidth(progress.coerceIn(0f, 1f))
                                    .height(6.dp)
                                    .clip(RoundedCornerShape(3.dp))
                                    .background(Ink),
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                    }
                    if (statusText.isNotBlank()) {
                        Text(statusText, style = metaStyle(Text2), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (!error.isNullOrBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Text(error, color = Red, style = metaStyle(Red))
                }
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(
                        Modifier
                            .weight(1f)
                            .height(46.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(Surface2)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                enabled = !busy,
                                onClick = onDismiss,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(if (busy) "后台下载中…" else "稍后", color = if (busy) Text3 else Text2, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    }
                    Box(
                        Modifier
                            .weight(1.4f)
                            .height(46.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (primaryEnabled) Ink else Text3.copy(alpha = 0.35f))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                enabled = primaryEnabled,
                                onClick = onPrimary,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(primaryLabel, color = OnInk, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

/** 字节数的人话格式（用于下载进度提示）。 */
internal fun formatBytes(n: Long): String {
    if (n < 1024L) return "$n B"
    if (n < 1024L * 1024L) return String.format(java.util.Locale.US, "%.1f KB", n / 1024.0)
    return String.format(java.util.Locale.US, "%.1f MB", n / (1024.0 * 1024.0))
}