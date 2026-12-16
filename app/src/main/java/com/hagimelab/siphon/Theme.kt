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
// 纸白仪表盘 · v3
//
// 追随参考稿的「黑白色系」：白纸底 + 纯白卡片 + 黑色实心块做唯一强调。
// 原来的青柠品牌色退场，颜色只保留在必须表意的小面积上（连接点、延迟条、错误）。
//
// 四条纪律：
// 1. 白纸底比纯白低半档，卡片靠极淡阴影浮起来，不靠描边；
// 2. 黑色实心块 = 强调（选中行、分段滑块、主按钮、导航指示器）；
// 3. 彩色只在状态语义里出现，且不铺面（圆点 / 条 / 单字）；
// 4. 圆角 20 起，留白优先。
//
// 字号收敛到 6 档：30 / 25 / 20 / 16 / 14 / 12 + 数据 19·13·12。
// ---------------------------------------------------------------------------

// 纸面：底比纯白低半档，白卡片才浮得起来
val Bg = Color(0xFFF3F4F6)
val Surface = Color(0xFFFFFFFF)
val Surface2 = Color(0xFFFAFBFC)
val Surface3 = Color(0xFFEDEFF2)
val Surface4 = Color(0xFFE1E5EA)

// 黑块：主 CTA、选中行、滑块、导航指示器
val Ink = Color(0xFF101316)
val OnInk = Color(0xFFFFFFFF)
val OnInkMuted = Color(0xFF9AA4AE)

val TextMain = Color(0xFF101316)
val Text2 = Color(0xFF5C6771)
val Text3 = Color(0xFF97A1AA)

val Hairline = Color(0x14000000)
val HairlineStrong = Color(0x26000000)

// 黑白色系里「强调」就是黑本身：曲线、大数字、选中态都用它
val Accent = Color(0xFF101316)
val AccentSoft = Color(0x0F101316)
val AccentLine = Color(0x2E101316)

// 语义色：只做小面积表意，不参与铺面
val Green = Color(0xFF1B8A4B)
val Amber = Color(0xFFB8760A)
val Red = Color(0xFFC93B27)

// 黑块 / 深色底上的语义色（保持可读）
val GreenInk = Color(0xFF7FD3A6)
val AmberInk = Color(0xFFEFC06B)
val RedInk = Color(0xFFF2A08F)
val MutedInk = Color(0xFF4C5661)

val Mono = FontFamily.Monospace

/** 页面主标题。 */
fun titleStyle() = TextStyle(
    fontSize = 30.sp,
    lineHeight = 36.sp,
    fontWeight = FontWeight.SemiBold,
    letterSpacing = (-0.8).sp,
    color = TextMain,
)

/** 浮层标题（底部面板 / 居中弹窗）。 */
fun dialogStyle() = TextStyle(
    fontSize = 20.sp,
    lineHeight = 26.sp,
    fontWeight = FontWeight.SemiBold,
    letterSpacing = (-0.3).sp,
    color = TextMain,
)

/** 卡片内主数据（当前出口节点这类一眼要看的东西）。 */
fun heroStyle() = TextStyle(
    fontSize = 25.sp,
    lineHeight = 31.sp,
    fontWeight = FontWeight.SemiBold,
    letterSpacing = (-0.4).sp,
    color = TextMain,
)

/** 区块标题 / 卡片标题。 */
fun sectionStyle() = TextStyle(
    fontSize = 16.sp,
    lineHeight = 22.sp,
    fontWeight = FontWeight.SemiBold,
    letterSpacing = (-0.1).sp,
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
    fontWeight = FontWeight.Medium,
    color = color,
)

fun metaStyle(color: Color = Text3) = TextStyle(
    fontSize = 12.sp,
    lineHeight = 16.sp,
    fontWeight = FontWeight.Normal,
    color = color,
)

fun metaMedium(color: Color = Text2) = TextStyle(
    fontSize = 12.sp,
    lineHeight = 16.sp,
    fontWeight = FontWeight.Medium,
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
            small = RoundedCornerShape(10.dp),
            medium = RoundedCornerShape(16.dp),
            large = RoundedCornerShape(20.dp),
            extraLarge = RoundedCornerShape(28.dp),
        ),
        content = content,
    )
}