package app.pianomaster.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.lightColorScheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

object Palette {
    val Ink = Color(0xFF1F2A44)
    val Paper = Color(0xFFFFFDF8)
    val Background = Color(0xFFF7F5F0)
    val Right = Color(0xFF2F6FDE)
    val Left = Color(0xFFD97A1E)
    val Ok = Color(0xFF1F9D63)
    val Bad = Color(0xFFD64545)
    val Amber = Color(0xFFF2A33A)
    val Muted = Color(0xFF6B7080)
    val Line = Color(0xFFE4E0D6)
}

private val colors = lightColorScheme(
    primary = Palette.Ink, onPrimary = Color.White,
    primaryContainer = Color(0xFFDDE4F5), onPrimaryContainer = Palette.Ink,
    secondary = Palette.Right, onSecondary = Color.White,
    secondaryContainer = Color(0xFFDCE7FB), onSecondaryContainer = Palette.Ink,
    tertiary = Palette.Left, onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFBE7D0), onTertiaryContainer = Color(0xFF5A3208),
    background = Palette.Background, onBackground = Palette.Ink,
    surface = Palette.Background, onSurface = Palette.Ink,
    surfaceVariant = Color(0xFFEFECE4), onSurfaceVariant = Palette.Muted,
    surfaceContainerLowest = Color.White, surfaceContainerLow = Palette.Paper, surfaceContainer = Color(0xFFF1EEE7),
    surfaceContainerHigh = Color(0xFFFFFFFF), surfaceContainerHighest = Color(0xFFEBE7DD),
    outline = Color(0xFFB9B4A7), outlineVariant = Palette.Line,
    error = Palette.Bad, onError = Color.White,
)

@Composable
fun PianoTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = colors,
    shapes = Shapes(small = RoundedCornerShape(8.dp), medium = RoundedCornerShape(14.dp), large = RoundedCornerShape(20.dp)),
    content = content,
)
