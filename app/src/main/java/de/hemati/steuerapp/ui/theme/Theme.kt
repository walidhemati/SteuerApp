package de.hemati.steuerapp.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Deliberately NOT using dynamic color (Material You). A fixed, predictable
// palette keeps the receipt/tax UI legible and consistent across devices and
// Android versions (dynamic color would vary per wallpaper and only exists on 12+).

private val Green40 = Color(0xFF386A20)
private val GreenGrey40 = Color(0xFF55624C)
private val Blue40 = Color(0xFF386569)

private val Green80 = Color(0xFF9DD67D)
private val GreenGrey80 = Color(0xFFBDCBB0)
private val Blue80 = Color(0xFFA0CFD3)

private val LightColors = lightColorScheme(
    primary = Green40,
    secondary = GreenGrey40,
    tertiary = Blue40,
)

private val DarkColors = darkColorScheme(
    primary = Green80,
    secondary = GreenGrey80,
    tertiary = Blue80,
)

/** Default Material 3 typography; no custom fonts bundled. */
private val AppTypography = Typography()

/**
 * App theme. Follows the system light/dark setting; dynamic color is disabled
 * on purpose (see palette note above).
 */
@Composable
fun SteuerAppTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) DarkColors else LightColors
    MaterialTheme(
        colorScheme = colorScheme,
        typography = AppTypography,
        content = content,
    )
}
