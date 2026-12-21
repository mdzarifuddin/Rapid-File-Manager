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
    primary = Color(0xFF0F6B5E),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDCEBE7),
    onPrimaryContainer = Color(0xFF0A3F37),
    secondaryContainer = Color(0xFFDCEBE7),
    onSecondaryContainer = Color(0xFF0A3F37),
    background = Color(0xFFFAFBFA),
    onBackground = Color(0xFF181C1B),
    surface = Color(0xFFFAFBFA),
    onSurface = Color(0xFF181C1B),
    surfaceVariant = Color(0xFFE9EDEB),
    onSurfaceVariant = Color(0xFF55605C),
    surfaceContainerLow = Color(0xFFF3F5F4),
    surfaceContainer = Color(0xFFF0F3F1),
    surfaceContainerHigh = Color(0xFFFFFFFF),
    surfaceContainerHighest = Color(0xFFE9EDEB),
    outline = Color(0xFF7A8581),
    outlineVariant = Color(0xFFDDE2E0),
    error = Color(0xFFB3261E),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF74C7B8),
    onPrimary = Color(0xFF05302A),
    primaryContainer = Color(0xFF1D3A35),
    onPrimaryContainer = Color(0xFFC3E6DF),
    secondaryContainer = Color(0xFF1D3A35),
    onSecondaryContainer = Color(0xFFC3E6DF),
    background = Color(0xFF121514),
    onBackground = Color(0xFFE3E7E5),
    surface = Color(0xFF121514),
    onSurface = Color(0xFFE3E7E5),
    surfaceVariant = Color(0xFF262B29),
    onSurfaceVariant = Color(0xFFA3AEA9),
    surfaceContainerLow = Color(0xFF181C1A),
    surfaceContainer = Color(0xFF1B1F1D),
    surfaceContainerHigh = Color(0xFF232826),
    surfaceContainerHighest = Color(0xFF2C3230),
    outline = Color(0xFF84908B),
    outlineVariant = Color(0xFF2B312F),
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

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, typography = Type, content = content)
}
