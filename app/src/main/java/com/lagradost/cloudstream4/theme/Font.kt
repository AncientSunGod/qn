package com.lagradost.cloudstream4.theme

import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import com.lagradost.quicknovel.R

object AppFont {
    val googleSans: FontFamily = FontFamily(
        Font(R.font.productsans_thin, weight = FontWeight.W100, style = FontStyle.Normal),
        Font(R.font.productsans_thinitalic, weight = FontWeight.W100, style = FontStyle.Italic),

        Font(R.font.productsans_light, weight = FontWeight.W300, style = FontStyle.Normal),
        Font(R.font.productsans_lightitalic, weight = FontWeight.W300, style = FontStyle.Italic),

        Font(R.font.productsans_regular, weight = FontWeight.W400, style = FontStyle.Normal),
        Font(R.font.productsans_italic, weight = FontWeight.W400, style = FontStyle.Italic),

        Font(R.font.productsans_medium, weight = FontWeight.W500, style = FontStyle.Normal),
        Font(R.font.productsans_mediumitalic, weight = FontWeight.W500, style = FontStyle.Italic),

        Font(R.font.productsans_bold, weight = FontWeight.W700, style = FontStyle.Normal),
        Font(R.font.productsans_bolditalic, weight = FontWeight.W700, style = FontStyle.Italic),

        Font(R.font.productsans_black, weight = FontWeight.W900, style = FontStyle.Normal),
        Font(R.font.productsans_blackitalic, weight = FontWeight.W900, style = FontStyle.Italic)
    )

    private val defaultTypography = Typography()
    private val lineHeight = 1.3.em

    val baseTypography: Typography = Typography(
        displayLarge = defaultTypography.displayLarge.copy(fontFamily = googleSans, lineHeight = lineHeight),
        displayMedium = defaultTypography.displayMedium.copy(fontFamily = googleSans, lineHeight = lineHeight),
        displaySmall = defaultTypography.displaySmall.copy(fontFamily = googleSans, lineHeight = lineHeight),

        headlineLarge = defaultTypography.headlineLarge.copy(fontFamily = googleSans, lineHeight = lineHeight),
        headlineMedium = defaultTypography.headlineMedium.copy(fontFamily = googleSans, lineHeight = lineHeight),
        headlineSmall = defaultTypography.headlineSmall.copy(fontFamily = googleSans, lineHeight = lineHeight),

        titleLarge = defaultTypography.titleLarge.copy(fontFamily = googleSans, lineHeight = lineHeight),
        titleMedium = defaultTypography.titleMedium.copy(fontFamily = googleSans, lineHeight = lineHeight),
        titleSmall = defaultTypography.titleSmall.copy(fontFamily = googleSans, lineHeight = lineHeight),

        bodyLarge = defaultTypography.bodyLarge.copy(fontFamily = googleSans, lineHeight = lineHeight),
        bodyMedium = defaultTypography.bodyMedium.copy(fontFamily = googleSans, lineHeight = lineHeight),
        bodySmall = defaultTypography.bodySmall.copy(fontFamily = googleSans, lineHeight = lineHeight),

        labelLarge = defaultTypography.labelLarge.copy(fontFamily = googleSans, lineHeight = lineHeight),
        labelMedium = defaultTypography.labelMedium.copy(fontFamily = googleSans, lineHeight = lineHeight),
        labelSmall = defaultTypography.labelSmall.copy(fontFamily = googleSans, lineHeight = lineHeight)
    )

    private fun TextStyle.scaleFontSize(scale: Float): TextStyle {
        val current = fontSize
        return if (current == TextUnit.Unspecified || scale == 1.0f) {
            this
        } else {
            copy(fontSize = current * scale)
        }
    }

    @Composable
    fun typographyForScale(scalePercent: Int): Typography {
        val scale = (scalePercent.coerceIn(85, 125)) / 100f
        return remember(scale) {
            if (scale == 1.0f) {
                baseTypography
            } else {
                Typography(
                    displayLarge = baseTypography.displayLarge.scaleFontSize(scale),
                    displayMedium = baseTypography.displayMedium.scaleFontSize(scale),
                    displaySmall = baseTypography.displaySmall.scaleFontSize(scale),
                    headlineLarge = baseTypography.headlineLarge.scaleFontSize(scale),
                    headlineMedium = baseTypography.headlineMedium.scaleFontSize(scale),
                    headlineSmall = baseTypography.headlineSmall.scaleFontSize(scale),
                    titleLarge = baseTypography.titleLarge.scaleFontSize(scale),
                    titleMedium = baseTypography.titleMedium.scaleFontSize(scale),
                    titleSmall = baseTypography.titleSmall.scaleFontSize(scale),
                    bodyLarge = baseTypography.bodyLarge.scaleFontSize(scale),
                    bodyMedium = baseTypography.bodyMedium.scaleFontSize(scale),
                    bodySmall = baseTypography.bodySmall.scaleFontSize(scale),
                    labelLarge = baseTypography.labelLarge.scaleFontSize(scale),
                    labelMedium = baseTypography.labelMedium.scaleFontSize(scale),
                    labelSmall = baseTypography.labelSmall.scaleFontSize(scale),
                )
            }
        }
    }

    val typography: Typography
        @Composable get() = typographyForScale(100)
}
