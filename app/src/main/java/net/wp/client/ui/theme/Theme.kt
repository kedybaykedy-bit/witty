package net.wp.client.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

private val Green = Color(0xFF1F7A5C)
private val GreenLight = Color(0xFF7BE3B3)

private val Dark = darkColorScheme(
    primary = GreenLight,
    onPrimary = Color(0xFF00251A),
    primaryContainer = Color(0xFF14513D),
    onPrimaryContainer = Color(0xFFA7F3D0),
    secondary = Color(0xFF9FD6BE),
    secondaryContainer = Color(0xFF1D3A2E),
    onSecondaryContainer = Color(0xFFA7F3D0),
    background = Color(0xFF0B141A),
    onBackground = Color(0xFFE9EDEF),
    surface = Color(0xFF111B21),
    onSurface = Color(0xFFE9EDEF),
    surfaceVariant = Color(0xFF1D282F),
    onSurfaceVariant = Color(0xFFB7C3C9),
    outline = Color(0xFF3B4A54),
    error = Color(0xFFFF8A80),
    surfaceContainerLowest = Color(0xFF060F14),
    surfaceContainerLow = Color(0xFF0E171D),
    surfaceContainer = Color(0xFF141F26),
    surfaceContainerHigh = Color(0xFF1B262D),
    surfaceContainerHighest = Color(0xFF223038),
    inverseSurface = Color(0xFFE9EDEF),
    inverseOnSurface = Color(0xFF111B21),
)

private val Light = lightColorScheme(
    primary = Green,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD3F2E4),
    onPrimaryContainer = Color(0xFF00251A),
    secondary = Color(0xFF4A6B5C),
    secondaryContainer = Color(0xFFD3F2E4),
    onSecondaryContainer = Color(0xFF0B3B2B),
    background = Color(0xFFF7F9F8),
    onBackground = Color(0xFF111B21),
    surface = Color.White,
    onSurface = Color(0xFF111B21),
    surfaceVariant = Color(0xFFEDF2F0),
    onSurfaceVariant = Color(0xFF44534C),
    outline = Color(0xFFB9C7C1),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF7F9F8),
    surfaceContainer = Color(0xFFEDF2F0),
    surfaceContainerHigh = Color(0xFFE6EDE9),
    surfaceContainerHighest = Color(0xFFDDE6E1),
    inverseSurface = Color(0xFF1B262D),
    inverseOnSurface = Color(0xFFF7F9F8),
)

private val Amoled = Dark.copy(
    background = Color(0xFF000000),
    surface = Color(0xFF000000),
    surfaceContainerLowest = Color(0xFF000000),
    surfaceContainerLow = Color(0xFF080808),
    surfaceContainer = Color(0xFF101010),
    surfaceContainerHigh = Color(0xFF161616),
    surfaceContainerHighest = Color(0xFF1C1C1C),
    surfaceVariant = Color(0xFF121212),
    onSurfaceVariant = Color(0xFFAEB6BA),
)

@Composable
fun WpTheme(
    dark: Boolean = isSystemInDarkTheme(),
    amoled: Boolean = false,
    dynamic: Boolean = false,
    content: @Composable () -> Unit,
) {
    val ctx = LocalContext.current
    val scheme = when {
        amoled -> Amoled
        dynamic && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        dark -> Dark
        else -> Light
    }
    MaterialTheme(colorScheme = scheme, content = content)
}
