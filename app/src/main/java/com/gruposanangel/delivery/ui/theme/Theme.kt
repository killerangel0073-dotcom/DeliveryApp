package com.gruposanangel.delivery.ui.theme

import android.app.Activity
import android.content.Context
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

// --- COMPOSITION LOCALS DE TEMA ---
/**
 * Indica si el árbol actual está renderizando en modo oscuro.
 * Funciona de forma consistente tanto con ThemeConfig en producción
 * como con DeliveryTheme(darkTheme = true/false) en @Preview.
 */
val LocalIsDarkTheme = compositionLocalOf { false }

private val LocalDeliveryThemeApplied = staticCompositionLocalOf { false }

// --- GESTIÓN DE TEMA GLOBAL ---
object ThemeConfig {
    var isDarkTheme = mutableStateOf<Boolean?>(null) // null = automático (sensor de luz estabilizado o sistema)
    var isSensorDark = mutableStateOf(false)         // Estado controlado por AmbientLightThemeController
    var hasLightSensor = mutableStateOf(true)        // False si el dispositivo no tiene sensor de luz
    var hasSensorReading = mutableStateOf(false)     // True una vez recibida la calibración inicial

    val isAutoMode: Boolean
        get() = isDarkTheme.value == null

    // Helper para obtener el estado actual considerando manual, sensor estabilizado y respaldo del sistema
    val isActuallyDark: Boolean
        @Composable
        get() = isDarkTheme.value
            ?: if (hasLightSensor.value && hasSensorReading.value) {
                isSensorDark.value
            } else {
                isSystemInDarkTheme()
            }

    fun updateSensorDark(dark: Boolean) {
        hasSensorReading.value = true
        if (isSensorDark.value != dark) {
            isSensorDark.value = dark
        }
    }

    fun loadTheme(context: Context) {
        val prefs = context.getSharedPreferences("theme_prefs", Context.MODE_PRIVATE)
        isDarkTheme.value = if (prefs.contains("is_dark")) {
            prefs.getBoolean("is_dark", false)
        } else {
            null
        }
    }

    fun saveTheme(context: Context, dark: Boolean?) {
        isDarkTheme.value = dark
        val prefs = context.getSharedPreferences("theme_prefs", Context.MODE_PRIVATE)
        if (dark == null) {
            prefs.edit().remove("is_dark").apply()
        } else {
            prefs.edit().putBoolean("is_dark", dark).apply()
        }
    }
}

val DarkColorScheme = darkColorScheme(
    primary = DelisaRed,
    onPrimary = Color.White,
    primaryContainer = DelisaRedDark,
    onPrimaryContainer = Color.White,

    secondary = DelisaBlue,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFF003366), // Azul muy oscuro para contraste

    tertiary = DelisaGreen,
    onTertiary = Color.White,

    background = DarkBackground,
    onBackground = DarkOnBackground,
    surface = DarkSurface,
    onSurface = DarkOnSurface,
    surfaceVariant = DarkVariant,
    onSurfaceVariant = DarkOnBackground,

    error = ErrorRed,
    onError = Color.White,

    // Eliminación de morados residuales de M3
    outline = Color.Gray,
    surfaceTint = Color.Transparent, // Evita el tinte morado en superficies
    inversePrimary = DelisaRedLight
)

val LightColorScheme = lightColorScheme(
    primary = DelisaRed,
    onPrimary = Color.White,
    primaryContainer = DelisaRedLight,
    onPrimaryContainer = DelisaRedDark,

    secondary = DelisaBlue,
    onSecondary = Color.White,
    secondaryContainer = DelisaBlueLight,

    tertiary = DelisaGreen,
    onTertiary = Color.White,

    background = NeutralBackground,
    onBackground = NeutralOnBackground,
    surface = NeutralSurface,
    onSurface = NeutralOnSurface,
    surfaceVariant = NeutralVariant,
    onSurfaceVariant = Color.Gray,

    error = ErrorRed,
    onError = Color.White,

    // Eliminación de morados residuales de M3
    outline = Color.LightGray,
    surfaceTint = Color.Transparent, // Evita el tinte morado en superficies
    inversePrimary = DelisaRedLight
)

@Composable
private fun animateThemeColor(target: Color, label: String): Color {
    val color by animateColorAsState(
        targetValue = target,
        animationSpec = tween(durationMillis = 350, easing = FastOutSlowInEasing),
        label = label
    )
    return color
}

@Composable
private fun ColorScheme.toAnimatedColorScheme(): ColorScheme = copy(
    primaryContainer = animateThemeColor(primaryContainer, "primaryContainer"),
    onPrimaryContainer = animateThemeColor(onPrimaryContainer, "onPrimaryContainer"),
    secondaryContainer = animateThemeColor(secondaryContainer, "secondaryContainer"),
    background = animateThemeColor(background, "background"),
    onBackground = animateThemeColor(onBackground, "onBackground"),
    surface = animateThemeColor(surface, "surface"),
    onSurface = animateThemeColor(onSurface, "onSurface"),
    surfaceVariant = animateThemeColor(surfaceVariant, "surfaceVariant"),
    onSurfaceVariant = animateThemeColor(onSurfaceVariant, "onSurfaceVariant"),
    surfaceContainer = animateThemeColor(surfaceContainer, "surfaceContainer"),
    surfaceContainerLow = animateThemeColor(surfaceContainerLow, "surfaceContainerLow"),
    surfaceContainerLowest = animateThemeColor(surfaceContainerLowest, "surfaceContainerLowest"),
    surfaceContainerHigh = animateThemeColor(surfaceContainerHigh, "surfaceContainerHigh"),
    surfaceContainerHighest = animateThemeColor(surfaceContainerHighest, "surfaceContainerHighest"),
    inverseSurface = animateThemeColor(inverseSurface, "inverseSurface"),
    inverseOnSurface = animateThemeColor(inverseOnSurface, "inverseOnSurface"),
    outline = animateThemeColor(outline, "outline"),
    outlineVariant = animateThemeColor(outlineVariant, "outlineVariant")
)

@Composable
fun DeliveryTheme(
    darkTheme: Boolean = ThemeConfig.isActuallyDark,
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val alreadyApplied = LocalDeliveryThemeApplied.current
    val currentDark = LocalIsDarkTheme.current

    // Si ya existe un DeliveryTheme padre con el mismo estado, evitar animaciones
    // y SideEffects de barras duplicados en pantallas hijas.
    if (alreadyApplied && currentDark == darkTheme) {
        content()
        return
    }

    val view = LocalView.current
    val targetScheme = if (darkTheme) DarkColorScheme else LightColorScheme
    val colorScheme = if (view.isInEditMode) targetScheme else targetScheme.toAnimatedColorScheme()

    if (!view.isInEditMode && !alreadyApplied) {
        val navBarColor = colorScheme.surface
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            @Suppress("DEPRECATION")
            window.statusBarColor = colorScheme.primary.toArgb()
            @Suppress("DEPRECATION")
            window.navigationBarColor = navBarColor.toArgb()
            val controller = WindowCompat.getInsetsController(window, view)
            // Status bar es DelisaRed (oscuro/saturado) -> iconos siempre blancos para máxima legibilidad
            controller.isAppearanceLightStatusBars = false
            // Navigation bar acompaña al tema (blanca con iconos oscuros en claro, oscura con iconos claros en oscuro)
            controller.isAppearanceLightNavigationBars = !darkTheme
        }
    }

    CompositionLocalProvider(
        LocalIsDarkTheme provides darkTheme,
        LocalDeliveryThemeApplied provides true
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = Typography,
            content = content
        )
    }
}
