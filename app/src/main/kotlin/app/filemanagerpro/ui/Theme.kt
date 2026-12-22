package app.filemanagerpro.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

private val Light = lightColorScheme(
    primary = Color(0xFF1F66D1),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD6E5FA),
    onPrimaryContainer = Color(0xFF0B346E),
    secondaryContainer = Color(0xFFD6E5FA),
    onSecondaryContainer = Color(0xFF0B346E),
    background = Color(0xFFF1F2F4),
    onBackground = Color(0xFF1B1C1D),
    surface = Color(0xFFF1F2F4),
    onSurface = Color(0xFF1B1C1D),
    surfaceVariant = Color(0xFFE2E5E9),
    onSurfaceVariant = Color(0xFF5A5F63),
    surfaceContainerLow = Color(0xFFFFFFFF),
    surfaceContainer = Color(0xFFFFFFFF),
    surfaceContainerHigh = Color(0xFFFFFFFF),
    surfaceContainerHighest = Color(0xFFE2E5E9),
    outline = Color(0xFF7F8488),
    outlineVariant = Color(0xFFDCE0E4),
    error = Color(0xFFB3261E),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF8AB8FA),
    onPrimary = Color(0xFF062A58),
    primaryContainer = Color(0xFF1D3C68),
    onPrimaryContainer = Color(0xFFD0E2FC),
    secondaryContainer = Color(0xFF1D3C68),
    onSecondaryContainer = Color(0xFFD0E2FC),
    background = Color(0xFF1C1D1E),
    onBackground = Color(0xFFE3E7EB),
    surface = Color(0xFF1C1D1E),
    onSurface = Color(0xFFE3E7EB),
    surfaceVariant = Color(0xFF35383A),
    onSurfaceVariant = Color(0xFFAEB3B7),
    surfaceContainerLow = Color(0xFF262829),
    surfaceContainer = Color(0xFF262829),
    surfaceContainerHigh = Color(0xFF2E3132),
    surfaceContainerHighest = Color(0xFF3A3D3F),
    outline = Color(0xFF84909C),
    outlineVariant = Color(0xFF3A3D3F),
    error = Color(0xFFF2B8B5),
)

// Equal-width digits keep sizes and dates aligned from row to row.
private fun style(size: Int, line: Int, weight: FontWeight = FontWeight.Normal) =
    TextStyle(fontSize = size.sp, lineHeight = line.sp, fontWeight = weight, fontFeatureSettings = "tnum")

private val Type = Typography(
    headlineSmall = style(22, 28, FontWeight.Medium),
    titleLarge = style(19, 24, FontWeight.Medium),
    titleMedium = style(16, 22, FontWeight.Medium),
    titleSmall = style(14, 20, FontWeight.Medium),
    bodyLarge = style(16, 22),
    bodyMedium = style(14, 20),
    bodySmall = style(13, 18),
    labelLarge = style(14, 20, FontWeight.Medium),
    labelMedium = style(12, 16, FontWeight.Medium),
    labelSmall = style(11, 14, FontWeight.Medium),
)

/** The blue frame around the files. */
object Frame {
    val bar: Color @Composable get() = if (isSystemInDarkTheme()) Color(0xFF193A6B) else Color(0xFF2670E0)
    val pill = Color.White.copy(alpha = 0.18f)
    val text = Color.White
    val quiet = Color.White.copy(alpha = 0.75f)
    val usage = Color(0xFFD9432A)
}

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, typography = Type, content = content)
}
