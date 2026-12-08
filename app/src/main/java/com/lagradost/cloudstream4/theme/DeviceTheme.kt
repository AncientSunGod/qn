package com.lagradost.cloudstream4.theme

import android.content.Context
import android.os.Build
import androidx.annotation.ColorRes
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat

object DeviceTheme {
    private fun safeSystemColor(context: Context, @ColorRes resId: Int, fallback: Color): Color {
        return runCatching { Color(ContextCompat.getColor(context, resId)) }.getOrDefault(fallback)
    }

    @RequiresApi(Build.VERSION_CODES.S)
    @Composable
    @ReadOnlyComposable
    private fun buildMonetScheme(): CloudStreamColorScheme {
        val context = LocalContext.current
        val fallback = darkScheme()
        return CloudStreamColorScheme(
            background = safeSystemColor(context, android.R.color.system_neutral1_900, fallback.background),
            surfaceVariant = safeSystemColor(context, android.R.color.system_neutral1_800, fallback.surfaceVariant),
            surface = safeSystemColor(context, android.R.color.system_neutral1_800, fallback.surface),
            surfaceContainer = safeSystemColor(context, android.R.color.system_neutral1_800, fallback.surfaceContainer),
            onBackground = safeSystemColor(context, android.R.color.system_neutral1_100, fallback.onBackground),
            onSurfaceVariant = safeSystemColor(context, android.R.color.system_neutral2_400, fallback.onSurfaceVariant),
            icon = safeSystemColor(context, android.R.color.system_neutral1_100, fallback.icon),
            primary = safeSystemColor(context, android.R.color.system_accent1_200, CloudStreamPrimaryColor.NORMAL.color),
            ongoing = CloudStreamPalette.Ongoing,
            isLight = false,
        )
    }

    @Composable
    @ReadOnlyComposable
    fun resolveDynamicTheme(): CloudStreamColorScheme {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            buildMonetScheme()
        } else {
            darkScheme()
        }
    }

    @Composable
    @ReadOnlyComposable
    fun resolveDynamicPrimaryColor(): Color {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            safeSystemColor(LocalContext.current, android.R.color.system_accent1_200, CloudStreamPrimaryColor.NORMAL.color)
        } else {
            CloudStreamPrimaryColor.NORMAL.color
        }
    }

    @Composable
    @ReadOnlyComposable
    fun resolveDynamicSecondaryColor(): Color {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            safeSystemColor(LocalContext.current, android.R.color.system_accent2_200, CloudStreamPrimaryColor.NORMAL.color)
        } else {
            CloudStreamPrimaryColor.NORMAL.color
        }
    }
}