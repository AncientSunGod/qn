package com.lagradost.cloudstream4.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

@Immutable
data class GlassStyleConfig(
    val cornerRadiusDp: Int = 18,
    val containerAlpha: Float = 0.80f,
    val borderAlpha: Float = 0.14f,
    val accentGlow: Boolean = false,
    val compactDensity: Boolean = false,
    val borderStyle: String = "subtle",
    val performanceMode: Boolean = false,
    val coverAuraGlow: Boolean = true,
    val tactileResponse: Boolean = true,
    val accentGradientEnabled: Boolean = false,
    val accentGradientEndColor: Color = Color.Unspecified,
    val navSelectedColor: Color = Color.Unspecified,
    val fontScalePercent: Int = 100,
    val hasWallpaper: Boolean = false,
)

val LocalGlassStyle = staticCompositionLocalOf { GlassStyleConfig() }

// no dimens.xml allowed in compose :/
fun RoundedShape() = RoundedCornerShape(14.dp)

fun PosterShape() = RoundedCornerShape(12.dp)

@Composable
fun GlassCardShape() = RoundedCornerShape(LocalGlassStyle.current.cornerRadiusDp.dp)

@Composable
fun Modifier.liquidGlass(
    shape: Shape = GlassCardShape(),
    containerAlpha: Float = LocalGlassStyle.current.containerAlpha,
    borderAlpha: Float = LocalGlassStyle.current.borderAlpha,
    accentGlow: Boolean = LocalGlassStyle.current.accentGlow,
): Modifier {
    val style = LocalGlassStyle.current
    val clampedAlpha = if (style.performanceMode) {
        containerAlpha.coerceIn(0.82f, 0.99f)
    } else {
        containerAlpha.coerceIn(0.35f, 0.99f)
    }
    val clampedBorder = borderAlpha.coerceIn(0f, 0.45f)
    val containerBase = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = clampedAlpha)
    val primary = MaterialTheme.colorScheme.primary
    val onBackground = MaterialTheme.colorScheme.onBackground
    val secondaryAccent = if (style.accentGradientEnabled && style.accentGradientEndColor != Color.Unspecified) {
        style.accentGradientEndColor
    } else {
        MaterialTheme.colorScheme.secondary
    }

    if (style.performanceMode) {
        val flatBorder = when (style.borderStyle) {
            "none" -> Color.Transparent
            "neon", "glow", "gradient" -> primary.copy(alpha = maxOf(0.28f, clampedBorder))
            else -> onBackground.copy(alpha = clampedBorder * 0.85f)
        }
        return this
            .clip(shape)
            .background(containerBase, shape)
            .let { base ->
                if (flatBorder != Color.Transparent && clampedBorder > 0.005f) {
                    base.border(1.dp, flatBorder, shape)
                } else {
                    base
                }
            }
    }

    val effectiveBorderStyle = style.borderStyle
    val drawSheen = accentGlow || effectiveBorderStyle == "glow" || effectiveBorderStyle == "subtle" || effectiveBorderStyle == "gradient"
    val sheenColor = if (accentGlow) {
        primary.copy(alpha = 0.095f)
    } else {
        Color.White.copy(alpha = 0.06f)
    }

    return this
        .clip(shape)
        .drawWithCache {
            val outline = shape.createOutline(size, layoutDirection, this)
            val sheenBrush = if (drawSheen) {
                Brush.verticalGradient(
                    colors = listOf(
                        sheenColor,
                        Color.White.copy(alpha = 0.015f),
                        Color.Transparent,
                    ),
                    startY = 0f,
                    endY = (size.height * 0.42f).coerceAtLeast(24.dp.toPx()),
                )
            } else {
                null
            }

            val strokeWidthPx = when (effectiveBorderStyle) {
                "neon" -> 1.35.dp.toPx()
                "gradient", "glow" -> 1.15.dp.toPx()
                else -> 1.dp.toPx()
            }

            val borderBrush: Brush? = when {
                effectiveBorderStyle == "none" -> null
                effectiveBorderStyle == "gradient" -> Brush.linearGradient(
                    colors = listOf(
                        primary.copy(alpha = maxOf(0.45f, clampedBorder)),
                        secondaryAccent.copy(alpha = maxOf(0.35f, clampedBorder * 0.9f)),
                        onBackground.copy(alpha = clampedBorder * 0.4f),
                    )
                )

                effectiveBorderStyle == "neon" -> SolidColor(
                    primary.copy(alpha = maxOf(0.65f, clampedBorder + 0.2f).coerceAtMost(0.9f))
                )

                effectiveBorderStyle == "glow" || accentGlow -> Brush.verticalGradient(
                    colors = listOf(
                        primary.copy(alpha = maxOf(0.42f, clampedBorder)),
                        onBackground.copy(alpha = clampedBorder * 0.35f),
                    ),
                    startY = 0f,
                    endY = size.height.coerceAtLeast(1f),
                )

                clampedBorder > 0.005f -> Brush.verticalGradient(
                    colors = listOf(
                        Color.White.copy(alpha = (clampedBorder * 0.9f + 0.05f).coerceAtMost(0.35f)),
                        onBackground.copy(alpha = clampedBorder * 0.55f),
                        onBackground.copy(alpha = clampedBorder * 0.25f),
                    ),
                    startY = 0f,
                    endY = size.height.coerceAtLeast(1f),
                )

                else -> null
            }

            onDrawBehind {
                drawOutline(outline = outline, color = containerBase)
                if (sheenBrush != null) {
                    drawOutline(outline = outline, brush = sheenBrush)
                }
                if (borderBrush != null) {
                    drawOutline(
                        outline = outline,
                        brush = borderBrush,
                        style = Stroke(width = strokeWidthPx),
                    )
                }
            }
        }
}

@Composable
fun Modifier.rounded(): Modifier =
    clip(RoundedShape())


@Composable
fun Modifier.circle(): Modifier =
    clip(CircleShape)

@Composable
fun Modifier.circleBorder(size: Dp): Modifier =
    this.size(size)
        .border(
            2.dp,
            MaterialTheme.colorScheme.onBackground.copy(alpha = 0.2f),
            CircleShape
        )
        .circle()


/**
 * If we should have outlines on items when focused by default, this should be false for desktop
 * as we do not use a dpad for that
 * */
val LocalFocusOutlineDefault: ProvidableCompositionLocal<Boolean> =
    staticCompositionLocalOf { true }

@Composable
fun Modifier.focusOutline(
    enabled: Boolean = LocalFocusOutlineDefault.current,
    shape: Shape = RoundedShape()
): Modifier {
    if (!enabled) return this

    var hasFocus by remember { mutableStateOf(false) }

    return this.onFocusChanged { newFocus ->
        hasFocus = newFocus.isFocused
    }.whiteOutline(hasFocus = hasFocus, shape = shape)
}

@Composable
fun Modifier.whiteOutline(hasFocus: Boolean, shape: Shape = RoundedShape()): Modifier {
    return if (hasFocus) {
        this.border(
            width = 1.dp,
            color = MaterialTheme.colorScheme.onBackground,
            shape = shape
        )
    } else {
        this
    }
}
