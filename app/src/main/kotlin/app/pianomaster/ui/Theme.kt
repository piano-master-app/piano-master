package app.pianomaster.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.pianomaster.data.ThemeMode

/** 不随深浅色变化的颜色：琴键、下落音符、插图。它们画在固定的底色上。 */
object Fixed {
    val Ink = Color(0xFF1F2A44)
    val Paper = Color(0xFFFFFDF8)
    val Right = Color(0xFF2F6FDE)
    val Left = Color(0xFFD97A1E)
    val Ok = Color(0xFF1F9D63)
    val Bad = Color(0xFFD64545)
    val Amber = Color(0xFFF2A33A)
    val Muted = Color(0xFF6B7080)
    val Line = Color(0xFFE4E0D6)
}

/** 界面颜色，跟随深浅色。蓝 = 右手，橙 = 左手，绿 = 对，红 = 错，这些含义在全应用一致，所以不跟随壁纸取色。 */
object Palette {
    internal var dark by mutableStateOf(false)
    private fun pick(light: Long, night: Long) = Color(if (dark) night else light)

    /** 正文。 */
    val Ink get() = pick(0xFF1F2A44, 0xFFE8E6E0)
    val Muted get() = pick(0xFF636878, 0xFFA6ABB8)
    /** 很淡的图标：没达成、没点亮。 */
    val Faint get() = pick(0xFFC9C4B7, 0xFF565B68)
    val Line get() = pick(0xFFE4E0D6, 0xFF3A3F4B)

    val Background get() = pick(0xFFF7F5F0, 0xFF14161B)
    val Card get() = pick(0xFFFFFFFF, 0xFF20232B)
    /** 曲谱的纸面。 */
    val Paper get() = pick(0xFFFFFDF8, 0xFF1B1D23)
    /** 首屏重点卡片，两种主题下都是深底白字。 */
    val Night get() = pick(0xFF1F2A44, 0xFF2A3757)

    val Right get() = pick(0xFF2A66D0, 0xFF8AB0F7)
    val Left get() = pick(0xFFA85609, 0xFFF0A862)
    val Ok get() = pick(0xFF157A49, 0xFF6CCB9B)
    val Bad get() = pick(0xFFC43636, 0xFFF38B8B)
    val Amber = Color(0xFFF2A33A)

    val OkSoft get() = pick(0xFFDDF3E6, 0xFF1D3B2C)
    val OnOkSoft get() = pick(0xFF14613C, 0xFFA6E3C3)
    val AmberSoft get() = pick(0xFFFFF3DF, 0xFF3D2F18)
    val OnAmberSoft get() = pick(0xFF8A4B0C, 0xFFF6C98A)
    val RightSoft get() = pick(0xFFC9DAF8, 0xFF28385A)
}

private val light = lightColorScheme(
    primary = Color(0xFF1F2A44), onPrimary = Color.White, primaryContainer = Color(0xFFDDE4F5), onPrimaryContainer = Color(0xFF1F2A44),
    secondary = Color(0xFF2A66D0), onSecondary = Color.White, secondaryContainer = Color(0xFFDCE7FB), onSecondaryContainer = Color(0xFF1F2A44),
    tertiary = Color(0xFFA85609), onTertiary = Color.White, tertiaryContainer = Color(0xFFFBE7D0), onTertiaryContainer = Color(0xFF5A3208),
    background = Color(0xFFF7F5F0), onBackground = Color(0xFF1F2A44), surface = Color(0xFFF7F5F0), onSurface = Color(0xFF1F2A44),
    surfaceVariant = Color(0xFFEFECE4), onSurfaceVariant = Color(0xFF636878),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFFFFDF8), surfaceContainer = Color(0xFFF1EEE7), surfaceContainerHigh = Color.White, surfaceContainerHighest = Color(0xFFEBE7DD),
    outline = Color(0xFFA39E90), outlineVariant = Color(0xFFE4E0D6), error = Color(0xFFC43636), onError = Color.White,
)

private val night = darkColorScheme(
    primary = Color(0xFFB9CBF3), onPrimary = Color(0xFF17213A), primaryContainer = Color(0xFF2F3D60), onPrimaryContainer = Color(0xFFDDE6FC),
    secondary = Color(0xFF8AB0F7), onSecondary = Color(0xFF0F2147), secondaryContainer = Color(0xFF28385A), onSecondaryContainer = Color(0xFFDDE6FC),
    tertiary = Color(0xFFF0A862), onTertiary = Color(0xFF40230A), tertiaryContainer = Color(0xFF4A3217), onTertiaryContainer = Color(0xFFFBDDBB),
    background = Color(0xFF14161B), onBackground = Color(0xFFE8E6E0), surface = Color(0xFF14161B), onSurface = Color(0xFFE8E6E0),
    surfaceVariant = Color(0xFF2A2E37), onSurfaceVariant = Color(0xFFA6ABB8),
    surfaceContainerLowest = Color(0xFF0F1115), surfaceContainerLow = Color(0xFF1B1D23), surfaceContainer = Color(0xFF20232B), surfaceContainerHigh = Color(0xFF282C35), surfaceContainerHighest = Color(0xFF323743),
    outline = Color(0xFF6E7482), outlineVariant = Color(0xFF3A3F4B), error = Color(0xFFF38B8B), onError = Color(0xFF4A0F0F),
)

/** 中文笔画密，行高比默认值稍大；标题统一加粗，用在哪里都一样。 */
private val type = Typography().run {
    fun TextStyle.tune(line: TextUnit, weight: FontWeight? = null) = copy(lineHeight = line, fontWeight = weight ?: fontWeight, letterSpacing = 0.sp)
    copy(
        displaySmall = displaySmall.tune(46.sp, FontWeight.Bold), headlineLarge = headlineLarge.tune(42.sp, FontWeight.Bold), headlineMedium = headlineMedium.tune(38.sp, FontWeight.Bold), headlineSmall = headlineSmall.tune(33.sp, FontWeight.Bold),
        titleLarge = titleLarge.tune(30.sp, FontWeight.SemiBold), titleMedium = titleMedium.tune(25.sp, FontWeight.SemiBold), titleSmall = titleSmall.tune(21.sp, FontWeight.SemiBold),
        bodyLarge = bodyLarge.tune(26.sp), bodyMedium = bodyMedium.tune(22.sp), bodySmall = bodySmall.tune(18.sp),
        labelLarge = labelLarge.tune(21.sp), labelMedium = labelMedium.tune(17.sp), labelSmall = labelSmall.tune(16.sp),
    )
}

@Composable
fun isDark(mode: ThemeMode) = when (mode) { ThemeMode.SYSTEM -> isSystemInDarkTheme(); ThemeMode.LIGHT -> false; ThemeMode.DARK -> true }

@Composable
fun PianoTheme(dark: Boolean, content: @Composable () -> Unit) {
    // Palette 也用在画布里，那里取不到主题，所以放在全局状态里；先于内容写入，首帧颜色就是对的
    if (Palette.dark != dark) Palette.dark = dark
    MaterialTheme(
        colorScheme = if (dark) night else light, typography = type,
        shapes = Shapes(small = RoundedCornerShape(10.dp), medium = RoundedCornerShape(16.dp), large = RoundedCornerShape(22.dp)), content = content,
    )
}
