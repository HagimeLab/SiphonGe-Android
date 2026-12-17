package com.hagimelab.siphon

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// ---------------------------------------------------------------------------
// 纸白仪表盘 · v4「猫耳贴纸」
//
// 跟随应用图标的手绘贴纸气质：暖纸底 + 粗墨描边 + 实心硬阴影 +
// 少量粉 / 琥珀点缀。原 v3 的纸白结构与留白纪律保留，只把材质
// 从「极淡投影的纸片」换成「描边贴纸」：
//
// 1. 底：奶油纸 #F7F2E8（比纯白暖半档），卡片 #FFFDF8，向内再叠
//    Surface2 / Surface3 做嵌套块；
// 2. 线：所有强调 = 墨色 #1B1A18 粗描边（卡片 2dp）+ 同色硬阴影（偏移 3dp）；
// 3. 色：粉 #F3A9AD（开关开态 / 高亮）、琥珀 #F2B84B（提示点）、
//    语义色只做小面积表意，且都过了 4.5:1 对比度；
// 4. 字：标题字重加到 Bold，圆角放大（卡片 22 / 浮层 30 起）。
//
// 字号：30 / 24 / 20 / 16 / 14 / 12 + 数据 19·15·13·11。
// ---------------------------------------------------------------------------

// 纸面：奶油底，白卡片才浮得起来
val Bg = Color(0xFFF7F2E8)
val Surface = Color(0xFFFFFDF8)
val Surface2 = Color(0xFFFBF7EE)
val Surface3 = Color(0xFFF1EADC)
val Surface4 = Color(0xFFE6DECD)

// 墨色：主 CTA、选中行、滑块、导航指示器、描边、硬阴影
val Ink = Color(0xFF1B1A18)
val OnInk = Color(0xFFFFFDF8)
val OnInkMuted = Color(0xFFA9A399)

val TextMain = Color(0xFF1B1A18)
val Text2 = Color(0xFF5C564B)
val Text3 = Color(0xFF6E675C)

val Hairline = Color(0x221B1A18)
val HairlineStrong = Color(0x4D1B1A18)

// 「强调」就是墨本身：曲线、大数字、选中态都用它
val Accent = Color(0xFF1B1A18)
val AccentSoft = Color(0x141B1A18)
val AccentLine = Color(0x661B1A18)

// 贴纸点缀：腮红粉（开关开态 / 徽标 / Toast 影子）、暖琥珀（提示点）
val Pink = Color(0xFFF3A9AD)
val PinkDeep = Color(0xFFE4666E)
val PinkSoft = Color(0xFFFCE5E6)
val AmberBright = Color(0xFFF2B84B)

// 语义色：只做小面积表意，不参与铺面（均已按纸底 #F7F2E8 校过对比度）
val Green = Color(0xFF1B7A4A)
val Amber = Color(0xFF9A5B00)
val Red = Color(0xFFC8372F)

val GreenSoft = Color(0xFFDDF2E4)
val AmberSoft = Color(0xFFFBEBCF)
val RedSoft = Color(0xFFFCE1DD)

// 黑块 / 深色底上的语义色（保持可读）
val GreenInk = Color(0xFF8FD9B0)
val AmberInk = Color(0xFFF2CE86)
val RedInk = Color(0xFFF3A79E)
val MutedInk = Color(0xFF6B665E)

val Mono = FontFamily.Monospace

/** 页面主标题。 */
fun titleStyle() = TextStyle(
    fontSize = 30.sp,
    lineHeight = 36.sp,
    fontWeight = FontWeight.Bold,
    letterSpacing = (-0.6).sp,
    color = TextMain,
)

/** 浮层标题（底部面板 / 居中弹窗）。 */
fun dialogStyle() = TextStyle(
    fontSize = 20.sp,
    lineHeight = 26.sp,
    fontWeight = FontWeight.Bold,
    letterSpacing = (-0.2).sp,
    color = TextMain,
)

/** 卡片内主数据（当前出口节点这类一眼要看的东西）。 */
fun heroStyle() = TextStyle(
    fontSize = 24.sp,
    lineHeight = 30.sp,
    fontWeight = FontWeight.Bold,
    letterSpacing = (-0.3).sp,
    color = TextMain,
)

/** 区块标题 / 卡片标题。 */
fun sectionStyle() = TextStyle(
    fontSize = 16.sp,
    lineHeight = 22.sp,
    fontWeight = FontWeight.Bold,
    letterSpacing = 0.sp,
    color = TextMain,
)

fun bodyStyle(color: Color = TextMain) = TextStyle(
    fontSize = 14.sp,
    lineHeight = 20.sp,
    fontWeight = FontWeight.Normal,
    color = color,
)

fun bodyMedium(color: Color = TextMain) = TextStyle(
    fontSize = 14.sp,
    lineHeight = 20.sp,
    fontWeight = FontWeight.SemiBold,
    color = color,
)

fun metaStyle(color: Color = Text3) = TextStyle(
    fontSize = 12.sp,
    lineHeight = 16.sp,
    fontWeight = FontWeight.Medium,
    color = color,
)

fun metaMedium(color: Color = Text2) = TextStyle(
    fontSize = 12.sp,
    lineHeight = 16.sp,
    fontWeight = FontWeight.Bold,
    color = color,
)

/** 等宽数据：19（大）/ 13（中）/ 12（小）。 */
fun dataStyle(size: Int = 13, color: Color = TextMain, weight: FontWeight = FontWeight.Medium) = TextStyle(
    fontFamily = Mono,
    fontSize = size.sp,
    lineHeight = (size + 6).sp,
    fontWeight = weight,
    color = color,
)

@Composable
fun SiphonTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = lightColorScheme(
            background = Bg,
            surface = Surface,
            surfaceVariant = Surface2,
            primary = Ink,
            onPrimary = OnInk,
            secondary = Ink,
            onSecondary = OnInk,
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
            extraLarge = RoundedCornerShape(30.dp),
        ),
        content = content,
    )
}