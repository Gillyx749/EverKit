package app.everkit.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Light = lightColorScheme(
    primary = Color(0xFF14665E), onPrimary = Color.White, primaryContainer = Color(0xFFC3E9E3), onPrimaryContainer = Color(0xFF00201D),
    secondary = Color(0xFF47616C), secondaryContainer = Color(0xFFD5E3E9), onSecondaryContainer = Color(0xFF14272F),
    background = Color(0xFFF6F8F9), onBackground = Color(0xFF172126), surface = Color(0xFFF6F8F9), onSurface = Color(0xFF172126),
    surfaceVariant = Color(0xFFE1E8EB), onSurfaceVariant = Color(0xFF43525A), outline = Color(0xFF6F7F87), outlineVariant = Color(0xFFC9D3D8),
    surfaceContainer = Color(0xFFEAEFF1), surfaceContainerLow = Color(0xFFFFFFFF), surfaceContainerHigh = Color(0xFFE4EAED), surfaceContainerHighest = Color(0xFFDDE5E8),
)
private val Dark = darkColorScheme(
    primary = Color(0xFF7DD5C9), onPrimary = Color(0xFF003732), primaryContainer = Color(0xFF1B4F49), onPrimaryContainer = Color(0xFFC3E9E3),
    secondary = Color(0xFFAFC9D5), secondaryContainer = Color(0xFF314852), onSecondaryContainer = Color(0xFFD5E3E9),
    background = Color(0xFF12191D), onBackground = Color(0xFFDFE6E9), surface = Color(0xFF12191D), onSurface = Color(0xFFDFE6E9),
    surfaceVariant = Color(0xFF38474E), onSurfaceVariant = Color(0xFFB7C5CC), outline = Color(0xFF83929A), outlineVariant = Color(0xFF38474E),
    surfaceContainer = Color(0xFF1B2429), surfaceContainerLow = Color(0xFF192125), surfaceContainerHigh = Color(0xFF242E34), surfaceContainerHighest = Color(0xFF2E393F),
)

@Composable
fun EverKitTheme(theme: String, content: @Composable () -> Unit) {
    val dark = when (theme) { "dark" -> true; "light" -> false; else -> isSystemInDarkTheme() }
    MaterialTheme(colorScheme = if (dark) Dark else Light, content = content)
}
