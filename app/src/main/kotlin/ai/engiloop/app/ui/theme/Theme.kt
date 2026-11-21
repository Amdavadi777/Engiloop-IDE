package ai.engiloop.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.sp

// Original EngiLoop palette: deep charcoal surfaces with a cool periwinkle accent.
private val Accent = Color(0xFF7C9CFF)
private val AccentDeep = Color(0xFF3D5BD9)

private val Dark = darkColorScheme(
    primary = Accent,
    onPrimary = Color(0xFF0B1030),
    primaryContainer = Color(0xFF232C55),
    onPrimaryContainer = Color(0xFFDCE2FF),
    secondary = Color(0xFF9AA3B5),
    background = Color(0xFF15161A),
    onBackground = Color(0xFFE4E6EB),
    surface = Color(0xFF1B1D22),
    onSurface = Color(0xFFE4E6EB),
    surfaceVariant = Color(0xFF23262D),
    onSurfaceVariant = Color(0xFFA9AFBC),
    surfaceContainer = Color(0xFF1F2126),
    surfaceContainerHigh = Color(0xFF262930),
    outline = Color(0xFF3A3E47),
    outlineVariant = Color(0xFF2C2F36),
    error = Color(0xFFFF8A80),
)

private val Light = lightColorScheme(
    primary = AccentDeep,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDCE2FF),
    onPrimaryContainer = Color(0xFF0B1A66),
    background = Color(0xFFFFFFFF),
    onBackground = Color(0xFF1A1C20),
    surface = Color(0xFFF7F8FA),
    onSurface = Color(0xFF1A1C20),
    surfaceVariant = Color(0xFFECEEF2),
    onSurfaceVariant = Color(0xFF4A505C),
    surfaceContainer = Color(0xFFF1F2F5),
    surfaceContainerHigh = Color(0xFFE9EBEF),
    outline = Color(0xFFC9CDD5),
    outlineVariant = Color(0xFFDDE0E6),
)

val CodeTextStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 19.sp)

@Composable
fun EngiLoopTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (dark) Dark else Light, typography = Typography(), content = content)
}
