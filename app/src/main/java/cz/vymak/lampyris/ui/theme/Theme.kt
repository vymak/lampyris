package cz.vymak.lampyris.ui.theme

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Color as AndroidColor
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import cz.vymak.lampyris.domain.AccentColor
import cz.vymak.lampyris.domain.ThemeMode

/**
 * App theme. By default the Lampyris brand: [LampyrisDarkColorScheme] (dark first) or [LampyrisLightColorScheme].
 * Material You dynamic colours from the wallpaper are an opt-in on Android 12+ ([dynamicColor]); otherwise
 * [accentColor] may tint the brand schemes with another hue (AccentColors.kt). Provides
 * [LocalFinanceColors] (read it with `MaterialTheme.financeColors`), [LampyrisTypography] and [LampyrisShapes].
 *
 * Edge-to-edge is set up by `MainActivity.enableEdgeToEdge()` for the first frame; this applies it again with the
 * app's own light/dark choice, so the bar icons AND the navigation bar scrim (drawn by the system on Android 8-9 with
 * 3-button navigation) follow [themeMode] even when it differs from the system setting.
 */
@Composable
fun LampyrisTheme(
    themeMode: ThemeMode = ThemeMode.DARK,
    dynamicColor: Boolean = false,
    accentColor: AccentColor = AccentColor.LAMPYRIS,
    content: @Composable () -> Unit,
) {
    val darkTheme = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val context = LocalContext.current
    // Remembered: a new scheme on every recomposition would also recompute the finance colours keyed on it.
    val colorScheme = remember(dynamicColor, darkTheme, accentColor, context) {
        when {
            dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
                if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            else -> accentColorScheme(accentColor, darkTheme)
        }
    }
    val financeColors = remember(darkTheme, colorScheme) {
        if (darkTheme) darkFinanceColors(colorScheme) else lightFinanceColors(colorScheme)
    }

    val view = LocalView.current
    if (!view.isInEditMode) {
        val activity = view.context.findActivity() as? ComponentActivity
        DisposableEffect(activity, darkTheme) {
            // The default SystemBarStyle.auto follows the SYSTEM night mode: on API 26-28 a light system with the
            // dark app would get a white navigation bar with light (invisible) buttons.
            activity?.enableEdgeToEdge(
                statusBarStyle = SystemBarStyle.auto(
                    AndroidColor.TRANSPARENT,
                    AndroidColor.TRANSPARENT,
                ) { darkTheme },
                navigationBarStyle = SystemBarStyle.auto(LIGHT_SCRIM, DARK_SCRIM) { darkTheme },
            )
            onDispose {}
        }
    }

    CompositionLocalProvider(LocalFinanceColors provides financeColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            shapes = LampyrisShapes,
            typography = LampyrisTypography,
            content = content,
        )
    }
}

/** The scrims of activity's default edge-to-edge navigation bar (private in the library), used on API 26-28. */
private val LIGHT_SCRIM = AndroidColor.argb(0xE6, 0xFF, 0xFF, 0xFF)
private val DARK_SCRIM = AndroidColor.argb(0x80, 0x1B, 0x1B, 0x1B)

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
