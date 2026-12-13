package com.hagimelab.siphon

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

// 参考「如是 UI」的黑白页面体系：米白画布 + 纯黑主卡片 + 浅灰次卡片。
val Bg = Color(0xFFF5F5F1)
val Black = Color(0xFF101010)
val White = Color(0xFFFFFFFF)
val Grey = Color(0xFFECECE7)
val TextMain = Color(0xFF131313)
val TextSub = Color(0xFF6F6F6A)
val Line = Color(0xFFDEDED8)
val Danger = Color(0xFFB42318)

@Composable
fun SiphonTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = lightColorScheme(
            background = Bg,
            surface = White,
            primary = Black,
            onPrimary = White,
            secondary = Grey,
            onSecondary = TextMain,
            onSurface = TextMain,
            error = Danger,
        ),
        shapes = Shapes(
            extraSmall = RoundedCornerShape(10.dp),
            small = RoundedCornerShape(16.dp),
            medium = RoundedCornerShape(22.dp),
            large = RoundedCornerShape(28.dp),
            extraLarge = RoundedCornerShape(34.dp),
        ),
        content = content,
    )
}
