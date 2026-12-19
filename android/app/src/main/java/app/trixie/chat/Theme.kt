package app.trixie.chat

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val LightColors = lightColorScheme(
    primary = Color(0xFF6C4DFF),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE5DEFF),
    onPrimaryContainer = Color(0xFF1E0A6B),
    secondary = Color(0xFF00897B),
    background = Color(0xFFFCFAFF),
    onBackground = Color(0xFF1C1B20),
    surface = Color(0xFFFCFAFF),
    onSurface = Color(0xFF1C1B20),
    surfaceVariant = Color(0xFFEBE7F3),
    onSurfaceVariant = Color(0xFF48454F),
    outline = Color(0xFF7A7683),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFC9BEFF),
    onPrimary = Color(0xFF2B1587),
    primaryContainer = Color(0xFF42309F),
    onPrimaryContainer = Color(0xFFE5DEFF),
    secondary = Color(0xFF4DB6AC),
    background = Color(0xFF121016),
    onBackground = Color(0xFFE6E1E9),
    surface = Color(0xFF121016),
    onSurface = Color(0xFFE6E1E9),
    surfaceVariant = Color(0xFF2C2933),
    onSurfaceVariant = Color(0xFFCBC4D2),
    outline = Color(0xFF948E9C),
)

@Composable
fun TrixieTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) DarkColors else LightColors,
        content = content,
    )
}
