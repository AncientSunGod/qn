package com.lagradost.cloudstream4.compose

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import com.lagradost.cloudstream4.rememberAppSettings
import com.lagradost.cloudstream4.theme.CloudStreamTheme
import com.lagradost.cloudstream4.theme.perfToColor
import com.lagradost.cloudstream4.theme.perfToMode
import com.mihon.presentation.LocalBackPress
import com.mihon.presentation.settings.collectAsState

/** Backwards compatible fragment for compose, before we switch entirely to compose navigation */
fun Screen.createComposeView(
    inflater: LayoutInflater,
    container: ViewGroup?,
    savedInstanceState: Bundle?,
): View {
    val screen = this
    return ComposeView(inflater.context).apply {
        setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        setContent {
            CloudStreamThemeAppSettings(renderWallpaperBackdrop = true) {
                screen.Content()
            }
        }
    }
}

@Composable
fun CloudStreamThemeAppSettings(
    renderWallpaperBackdrop: Boolean = false,
    content: @Composable () -> Unit,
) {
    val settings = rememberAppSettings()
    val mode by settings.ui.theme.collectAsState()
    val primaryColor by settings.ui.primaryColor.collectAsState()
    val customAccentEnabled by settings.ui.customAccentEnabled.collectAsState()
    val customAccentColor by settings.ui.customAccentColor.collectAsState()
    val accentGradientEnabled by settings.ui.accentGradientEnabled.collectAsState()
    val accentGradientEndColor by settings.ui.accentGradientEndColor.collectAsState()
    val customNavSelectedEnabled by settings.ui.customNavSelectedEnabled.collectAsState()
    val customNavSelectedColor by settings.ui.customNavSelectedColor.collectAsState()
    val customBgEnabled by settings.ui.customBackgroundEnabled.collectAsState()
    val customBgColor by settings.ui.customBackgroundColor.collectAsState()
    val customSurfaceEnabled by settings.ui.customSurfaceEnabled.collectAsState()
    val customSurfaceColor by settings.ui.customSurfaceColor.collectAsState()
    val customTextEnabled by settings.ui.customTextEnabled.collectAsState()
    val customTextColor by settings.ui.customTextColor.collectAsState()
    val lightGlareDim by settings.ui.lightGlareDim.collectAsState()
    val glassOpacity by settings.ui.glassOpacity.collectAsState()
    val glassBorder by settings.ui.glassBorderIntensity.collectAsState()
    val glassRadius by settings.ui.glassCornerRadius.collectAsState()
    val glassGlow by settings.ui.glassAccentGlow.collectAsState()
    val cardBorderStyle by settings.ui.cardBorderStyle.collectAsState()
    val compactDensity by settings.ui.compactDensity.collectAsState()
    val performanceMode by settings.ui.performanceMode.collectAsState()
    val coverAuraGlow by settings.ui.coverAuraGlow.collectAsState()
    val tactileResponse by settings.ui.tactileResponse.collectAsState()
    val appFontScalePercent by settings.ui.appFontScalePercent.collectAsState()
    val wallpaperUri by settings.ui.wallpaperUri.collectAsState()
    val wallpaperBlur by settings.ui.wallpaperBlur.collectAsState()
    val wallpaperDim by settings.ui.wallpaperDim.collectAsState()
    val wallpaperVignette by settings.ui.wallpaperVignette.collectAsState()
    val wallpaperGrain by settings.ui.wallpaperGrain.collectAsState()

    val hasWallpaper = wallpaperUri.isNotBlank()

    CloudStreamTheme(
        mode = perfToMode(mode),
        primaryColor = perfToColor(primaryColor),
        customAccent = if (customAccentEnabled) Color(customAccentColor) else null,
        customBackground = if (customBgEnabled) Color(customBgColor) else null,
        customSurface = if (customSurfaceEnabled) Color(customSurfaceColor) else null,
        customText = if (customTextEnabled) Color(customTextColor) else null,
        lightGlareDimPercent = lightGlareDim,
        glassStyle = GlassStyleConfig(
            cornerRadiusDp = glassRadius.coerceIn(8, 28),
            containerAlpha = (glassOpacity.coerceIn(40, 98)) / 100f,
            borderAlpha = (glassBorder.coerceIn(0, 40)) / 100f,
            accentGlow = glassGlow,
            compactDensity = compactDensity,
            borderStyle = cardBorderStyle,
            performanceMode = performanceMode,
            coverAuraGlow = coverAuraGlow,
            tactileResponse = tactileResponse,
            accentGradientEnabled = accentGradientEnabled,
            accentGradientEndColor = if (accentGradientEnabled) Color(accentGradientEndColor) else Color.Unspecified,
            navSelectedColor = if (customNavSelectedEnabled) Color(customNavSelectedColor) else Color.Unspecified,
            fontScalePercent = appFontScalePercent.coerceIn(85, 125),
            hasWallpaper = hasWallpaper,
        ),
    ) {
        val backDispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher

        CompositionLocalProvider(
            LocalBackPress provides { backDispatcher?.onBackPressed() },
        ) {
            if (renderWallpaperBackdrop && hasWallpaper) {
                Box(modifier = Modifier.fillMaxSize()) {
                    WallpaperBackdropOverlay(
                        wallpaperUri = wallpaperUri,
                        blurLevel = wallpaperBlur,
                        dimPercent = wallpaperDim,
                        vignettePercent = wallpaperVignette,
                        grainPercent = wallpaperGrain,
                        performanceMode = performanceMode,
                    )
                    content()
                }
            } else {
                content()
            }
        }
    }
}
