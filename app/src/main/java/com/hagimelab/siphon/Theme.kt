package com.hagimelab.siphon

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// ---------------------------------------------------------------------------
// Apple App Mode · OLED 深色
// 纯黑画布 + 1C1C1E 卡片，0.5px 发丝线（Compose 用 1dp 近似），文字三层灰阶，
// 状态色只做信号（绿/琥珀/红），不做主题色。数字与地址用等宽字体。
// ---------------------------------------------------------------------------

val Bg = Color(0xFF000000)
val Surface = Color(0xFF1C1C1E)
val Surface2 = Color(0xFF2C2C2E)
val Surface3 = Color(0xFF3A3A3C)
val TextMain = Color(0xFFFFFFFF)
val Text2 = Color(0xB0EBEBF5)   // 0.69
val Text3 = Color(0x61EBEBF5)   // 0.38
val Hairline = Color(0x17FFFFFF)       // 9%
val HairlineStrong = Color(0x29FFFFFF) // 16%
val Green = Color(0xFF30D158)
val Amber = Color(0xFFFF9F0A)
val Red = Color(0xFFFF453A)

val Mono = FontFamily.Monospace

/** 11sp 卡片小标题 */
fun kicker(color: Color = Text2) = TextStyle(
    fontSize = 11.sp,
    fontWeight = FontWeight.SemiBold,
    letterSpacing = (-0.1).sp,
    color = color,
)

/** 等宽数值 */
fun monoNum(size: Int, color: Color = TextMain, weight: FontWeight = FontWeight.SemiBold) = TextStyle(
    fontFamily = Mono,
    fontSize = size.sp,
    fontWeight = weight,
    letterSpacing = (-0.2).sp,
    color = color,
)

/** 小号等宽元信息 */
fun monoMeta(size: Int = 11, color: Color = Text2) = TextStyle(
    fontFamily = Mono,
    fontSize = size.sp,
    color = color,
)

@Composable
fun SiphonTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            background = Bg,
            surface = Surface,
            surfaceVariant = Surface2,
            primary = TextMain,
            onPrimary = Bg,
            secondary = Surface2,
            onSecondary = TextMain,
            onSurface = TextMain,
            onSurfaceVariant = Text2,
            outline = HairlineStrong,
            error = Red,
        ),
        shapes = Shapes(
            extraSmall = RoundedCornerShape(8.dp),
            small = RoundedCornerShape(12.dp),
            medium = RoundedCornerShape(16.dp),
            large = RoundedCornerShape(22.dp),
            extraLarge = RoundedCornerShape(26.dp),
        ),
        content = content,
    )
}
