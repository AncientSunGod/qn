package com.lagradost.cloudstream4.theme

import androidx.compose.animation.core.InfiniteTransition
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import com.lagradost.cloudstream4.compose.GlassStyleConfig
import com.lagradost.cloudstream4.compose.LocalGlassStyle

enum class CloudStreamThemeMode {
    /** "Black" standard dark, #111111 backgrounds */
    Dark,

    /** "Amoled" / "AmoledLight" pure black (#000000) */
    Amoled,

    /** "AmoledLight" pure black (#000000) */
    AmoledLight,

    /** "Light" white/gray backgrounds, dark text */
    Light,

    /** "Dracula" */
    Dracula,

    /** "Lavender" */
    Lavender,

    /** "SilentBlue" */
    SilentBlue,

    /** "System" resolved on each platform via [isSystemInDarkTheme] */
    FollowSystem,

    /**
     * Uses platform dynamic color system, Material You on Android 12+,
     * falls back to [Dark] on unsupported platforms.
     */
    Dynamic,
}

@Composable
fun modeToTheme(mode: CloudStreamThemeMode, primaryColor: CloudStreamPrimaryColor): CloudStreamColorScheme {
    val dynamicTheme = if (mode == CloudStreamThemeMode.Dynamic) {
        DeviceTheme.resolveDynamicTheme()
    } else {
        null
    }
    val dynamicPrimary = if (mode != CloudStreamThemeMode.Dynamic && primaryColor == CloudStreamPrimaryColor.DYNAMIC) {
        DeviceTheme.resolveDynamicPrimaryColor()
    } else {
        null
    }
    val dynamicSecondary = if (mode != CloudStreamThemeMode.Dynamic && primaryColor == CloudStreamPrimaryColor.DYNAMIC_TWO) {
        DeviceTheme.resolveDynamicSecondaryColor()
    } else {
        null
    }
    val systemDark = if (mode == CloudStreamThemeMode.FollowSystem) isSystemInDarkTheme() else false
    return remember(mode, primaryColor, systemDark, dynamicTheme, dynamicPrimary, dynamicSecondary) {
        val base = when (mode) {
            CloudStreamThemeMode.Dark -> darkScheme()
            CloudStreamThemeMode.Amoled -> amoledScheme()
            CloudStreamThemeMode.AmoledLight -> amoledLightScheme()
            CloudStreamThemeMode.Light -> lightScheme()
            CloudStreamThemeMode.Dracula -> draculaScheme()
            CloudStreamThemeMode.Lavender -> lavenderScheme()
            CloudStreamThemeMode.SilentBlue -> silentBlueScheme()
            CloudStreamThemeMode.FollowSystem -> if (systemDark) darkScheme() else lightScheme()
            CloudStreamThemeMode.Dynamic -> dynamicTheme ?: darkScheme()
        }
        when {
            mode == CloudStreamThemeMode.Dynamic -> base
            primaryColor == CloudStreamPrimaryColor.DYNAMIC -> base.copy(primary = dynamicPrimary ?: CloudStreamPrimaryColor.NORMAL.color)
            primaryColor == CloudStreamPrimaryColor.DYNAMIC_TWO -> base.copy(primary = dynamicSecondary ?: CloudStreamPrimaryColor.NORMAL.color)
            else -> base.copy(primary = primaryColor.color)
        }
    }
}

private fun CloudStreamColorScheme.toMaterial3ColorScheme(): androidx.compose.material3.ColorScheme {
    val onAccent = if (primary.luminance() > 0.62f) Color(0xFF121214) else Color.White
    return if (isLight) {
        lightColorScheme(
            primary = primary,
            onPrimary = onAccent,
            primaryContainer = primary.copy(alpha = 0.14f),
            onPrimaryContainer = onBackground,
            secondary = primary,
            onSecondary = onAccent,
            secondaryContainer = primary.copy(alpha = 0.12f),
            onSecondaryContainer = onBackground,
            background = background,
            surface = surface,
            surfaceVariant = surfaceVariant,
            surfaceContainer = surfaceContainer,
            onBackground = onBackground,
            onSurface = onBackground,
            onSurfaceVariant = onSurfaceVariant,
            outline = onBackground.copy(alpha = 0.16f),
            outlineVariant = onBackground.copy(alpha = 0.08f),
        )
    } else {
        darkColorScheme(
            primary = primary,
            onPrimary = onAccent,
            primaryContainer = primary.copy(alpha = 0.22f),
            onPrimaryContainer = onBackground,
            secondary = primary,
            onSecondary = onAccent,
            secondaryContainer = primary.copy(alpha = 0.18f),
            onSecondaryContainer = onBackground,
            background = background,
            surface = surface,
            surfaceVariant = surfaceVariant,
            surfaceContainer = surfaceContainer,
            onBackground = onBackground,
            onSurface = onBackground,
            onSurfaceVariant = onSurfaceVariant,
            outline = onBackground.copy(alpha = 0.16f),
            outlineVariant = onBackground.copy(alpha = 0.08f),
        )
    }
}

internal val LocalSharedInfiniteTransition = staticCompositionLocalOf<InfiniteTransition> { throw NotImplementedError() }

/**
 * Global synchronized animation, so many items in e.g. a LazyList can animate at the same time,
 * even if they appeared at different times
 * */
@Composable
@ReadOnlyComposable
fun MaterialTheme.infiniteSharedTransition() = LocalSharedInfiniteTransition.current

@Composable
fun CloudStreamPreviewTheme(content: @Composable () -> Unit) {
    CloudStreamTheme(content = content)
}

@Composable
fun CloudStreamTheme(
    mode: CloudStreamThemeMode = CloudStreamThemeMode.FollowSystem,
    primaryColor: CloudStreamPrimaryColor = CloudStreamPrimaryColor.NORMAL,
    customAccent: Color? = null,
    customBackground: Color? = null,
    customSurface: Color? = null,
    customText: Color? = null,
    lightGlareDimPercent: Int = 0,
    glassStyle: GlassStyleConfig = GlassStyleConfig(),
    content: @Composable () -> Unit,
) {
    val baseColors = modeToTheme(mode, primaryColor)
    val csColors = remember(
        baseColors,
        customAccent,
        customBackground,
        customSurface,
        customText,
        lightGlareDimPercent,
    ) {
        val dimFraction = (lightGlareDimPercent.coerceIn(0, 25)) / 100f
        val glareAdjusted = if (baseColors.isLight && dimFraction > 0f) {
            val targetTint = Color(0xFFD5D7DD)
            baseColors.copy(
                background = lerp(baseColors.background, targetTint, dimFraction),
                surface = lerp(baseColors.surface, targetTint, dimFraction * 0.8f),
                surfaceContainer = lerp(baseColors.surfaceContainer, targetTint, dimFraction * 0.8f),
            )
        } else {
            baseColors
        }
        val bg = customBackground ?: glareAdjusted.background
        val surface = customSurface ?: glareAdjusted.surfaceContainer
        val textColor = customText ?: glareAdjusted.onBackground
        val resolvedIsLight = bg.luminance() > 0.5f
        glareAdjusted.copy(
            primary = customAccent ?: glareAdjusted.primary,
            background = bg,
            surface = customSurface ?: glareAdjusted.surface,
            surfaceContainer = surface,
            onBackground = textColor,
            onSurfaceVariant = if (customText != null) textColor.copy(alpha = 0.72f) else glareAdjusted.onSurfaceVariant,
            isLight = resolvedIsLight,
        )
    }
    val baseScheme = csColors.toMaterial3ColorScheme()
    val colorScheme = remember(baseScheme, glassStyle.accentGradientEnabled, glassStyle.accentGradientEndColor) {
        if (glassStyle.accentGradientEnabled && glassStyle.accentGradientEndColor != Color.Unspecified) {
            baseScheme.copy(secondary = glassStyle.accentGradientEndColor)
        } else {
            baseScheme
        }
    }
    val globalTransition = rememberInfiniteTransition(label = "GlobalSharedTransition")
    val scaledTypography = AppFont.typographyForScale(glassStyle.fontScalePercent)
    // We do not provide csColors as a global, because people should use MaterialTheme directly instead
    CompositionLocalProvider(
        LocalSharedInfiniteTransition provides globalTransition,
        LocalGlassStyle provides glassStyle,
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            content = content,
            typography = scaledTypography
        )
    }
}