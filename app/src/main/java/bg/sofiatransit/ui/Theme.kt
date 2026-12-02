package bg.sofiatransit.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val LiveGreen = Color(0xFF1E9E4A)

private val Light = lightColorScheme(
    primary = Color(0xFFBE1E2D),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFFDAD7),
    onPrimaryContainer = Color(0xFF410005),
    secondary = Color(0xFF27AAE1),
    tertiary = Color(0xFFF7941D),
    background = Color(0xFFFDF8F6),
    surface = Color(0xFFFDF8F6),
)

private val Dark = darkColorScheme(
    primary = Color(0xFFFFB3AE),
    onPrimary = Color(0xFF68000F),
    primaryContainer = Color(0xFF93101E),
    onPrimaryContainer = Color(0xFFFFDAD7),
    secondary = Color(0xFF8CCFF0),
    tertiary = Color(0xFFFFB870),
)

@Composable
fun SofiaTransitTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, content = content)
}
