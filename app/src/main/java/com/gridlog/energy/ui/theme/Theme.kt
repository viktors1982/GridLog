package com.gridlog.energy.ui.theme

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
import com.gridlog.energy.data.model.AppThemeMode

object GridColors {
    val SolarOrange = Color(0xFFF97316)     // Signature GridLog accent #F97316
    val OrangeBright = Color(0xFFFDBA74)
    val OrangeDark = Color(0xFFC2410C)
    val Emerald = Color(0xFF10B981)         // Negative spot / Solar savings
    val Teal = Color(0xFF14B8A6)
    val Amber = Color(0xFFF59E0B)
    val Sky = Color(0xFF38BDF8)             // Water / Heat Pump thermal
    val Violet = Color(0xFFA855F7)
    val Slate = Color(0xFF94A3B8)
    val RedAlert = Color(0xFFEF4444)

    val OledSurface = Color(0xFF070402)
    val OledCard = Color(0xFF0F0804)
    val OledBorder = Color(0xFF3A1E0A)
}

private val OledColorScheme = darkColorScheme(
    primary = GridColors.SolarOrange,
    onPrimary = Color(0xFF280D00),
    primaryContainer = Color(0xFF421904),
    onPrimaryContainer = Color(0xFFFFE0C7),
    secondary = GridColors.Emerald,
    onSecondary = Color(0xFF002116),
    secondaryContainer = Color(0xFF063123),
    onSecondaryContainer = Color(0xFFA7F3D0),
    tertiary = GridColors.Sky,
    onTertiary = Color(0xFF001F2E),
    background = Color.Black,
    onBackground = Color(0xFFFAF5F0),
    surface = Color.Black,
    onSurface = Color(0xFFFAF5F0),
    surfaceVariant = GridColors.OledCard,
    onSurfaceVariant = Color(0xFFC2ADA0),
    outline = GridColors.OledBorder,
    error = GridColors.RedAlert
)

private val DarkColorScheme = darkColorScheme(
    primary = GridColors.SolarOrange,
    onPrimary = Color(0xFF280D00),
    primaryContainer = Color(0xFF4F2006),
    onPrimaryContainer = Color(0xFFFFE0C7),
    secondary = GridColors.Emerald,
    onSecondary = Color(0xFF002116),
    secondaryContainer = Color(0xFF0B3B2B),
    onSecondaryContainer = Color(0xFFA7F3D0),
    tertiary = GridColors.Sky,
    background = Color(0xFF110A06),
    onBackground = Color(0xFFFAF5F0),
    surface = Color(0xFF180F09),
    onSurface = Color(0xFFFAF5F0),
    surfaceVariant = Color(0xFF24160E),
    onSurfaceVariant = Color(0xFFC6B3A7),
    outline = Color(0xFF462814),
    error = GridColors.RedAlert
)

private val LightColorScheme = lightColorScheme(
    primary = Color(0xFFEA580C),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFFEDD5),
    onPrimaryContainer = Color(0xFF431407),
    secondary = Color(0xFF059669),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFD1FAE5),
    onSecondaryContainer = Color(0xFF064E3B),
    tertiary = Color(0xFF0284C7),
    background = Color(0xFFFFFAF5),
    onBackground = Color(0xFF1C120C),
    surface = Color.White,
    onSurface = Color(0xFF1C120C),
    surfaceVariant = Color(0xFFFDF0E4),
    onSurfaceVariant = Color(0xFF5C4739),
    outline = Color(0xFFE7D0BE),
    error = Color(0xFFDC2626)
)

@Composable
fun GridLogTheme(
    themeMode: AppThemeMode,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val systemDark = isSystemInDarkTheme()

    val colors = when (themeMode) {
        AppThemeMode.OLED_BLACK -> OledColorScheme
        AppThemeMode.DARK -> DarkColorScheme
        AppThemeMode.LIGHT -> LightColorScheme
        AppThemeMode.SYSTEM -> {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                if (systemDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            } else {
                if (systemDark) DarkColorScheme else LightColorScheme
            }
        }
    }

    MaterialTheme(
        colorScheme = colors,
        content = content
    )
}
