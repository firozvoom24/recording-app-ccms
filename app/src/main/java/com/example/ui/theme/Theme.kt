package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val CcmsDarkColorScheme = darkColorScheme(
    primary = CyanBright,
    onPrimary = NavyVoid,
    primaryContainer = CyanDarkContainer,
    onPrimaryContainer = Color(0xFFA5F3FC),
    secondary = TealSecondary,
    onSecondary = NavyVoid,
    secondaryContainer = Color(0xFF0D3B38),
    onSecondaryContainer = Color(0xFF99F6E4),
    tertiary = IndigoAccent,
    onTertiary = TextLightPrimary,
    background = NavyDeep,
    onBackground = TextLightPrimary,
    surface = SlateSurface,
    onSurface = TextLightPrimary,
    surfaceVariant = SlateCard,
    onSurfaceVariant = TextLightSecondary,
    outline = SlateOutline,
    error = StatusBlockedCrimson,
    onError = Color.White,
)

private val CcmsLightColorScheme = lightColorScheme(
    primary = CyanLightPrimary,
    onPrimary = Color.White,
    primaryContainer = CyanLightContainer,
    onPrimaryContainer = Color(0xFF083344),
    secondary = Color(0xFF0F766E),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFCCFBF1),
    onSecondaryContainer = Color(0xFF134E4A),
    tertiary = IndigoAccent,
    onTertiary = Color.White,
    background = LightBackground,
    onBackground = TextDarkPrimary,
    surface = LightSurface,
    onSurface = TextDarkPrimary,
    surfaceVariant = LightSurfaceVariant,
    onSurfaceVariant = TextDarkSecondary,
    outline = LightOutline,
    error = Color(0xFFDC2626),
    onError = Color.White,
)

private val CcmsShapes = Shapes(
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
)

@Composable
fun CcmsTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) CcmsDarkColorScheme else CcmsLightColorScheme
    MaterialTheme(
        colorScheme = colorScheme,
        typography = CcmsTypography,
        shapes = CcmsShapes,
        content = content,
    )
}
