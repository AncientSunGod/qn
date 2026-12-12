package com.lagradost.cloudstream4

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.lagradost.quicknovel.ui.common.ChapterSortingMethodType
import com.lagradost.quicknovel.ui.common.SortingMethodType
import com.lagradost.quicknovel.util.Apis.Companion.apis
import com.mihon.common.preference.AndroidPreferenceStore
import com.mihon.common.preference.PreferenceStore
import com.mihon.common.preference.getEnum
import kotlinx.collections.immutable.toPersistentHashSet

@Composable
fun rememberAppSettings(): AppSettings {
    val context = LocalContext.current
    val value = remember(context) { AppSettings(context) }
    return value
}

fun AppSettings(context: Context): AppSettings {
    return AppSettings(preferences = AndroidPreferenceStore(context))
}

/**
 * App settings for every setting we have, that way we can just inject AppSettings into a viewmodel,
 * or similar.
 *
 * We use an internal constructor to force the user to construct it using the plantform specific
 * initalizer
 * */
class AppSettings internal constructor(
    preferences: PreferenceStore,
) {
    val ui = UIPreferences(preferences)
    val provider = ProviderPreferences(preferences)
    val updates = UpdatePreferences(preferences)
    val download = DownloadPreferences(preferences)
    val reader = ReaderPreferences(preferences)
    val results = ResultsPagePreferences(preferences)
    val history = HistoryPagePreferences(preferences)
    val downloads = DownloadPagePreferences(preferences)
    val main = MainPagePreferences(preferences)
}

class MainPagePreferences(preferences: PreferenceStore) {
    val isRow = preferences.getBoolean("search_list_view_key", false)
}

class DownloadPagePreferences(preferences: PreferenceStore) {
    val currentPage = preferences.getInt(
        "download_current_tab",
        0,
    )
    val downloadSortingMethod = preferences.getEnum(
        "download_sorting_method",
        SortingMethodType.Default,
    )
    val bookmarkSortingMethod = preferences.getEnum(
        "bookmark_sorting_method",
        SortingMethodType.Default,
    )
    val isRow = preferences.getBoolean("download_list_view_key", true)
    val displayMode = preferences.getInt("library_display_mode", 1)
    val quickFilter = preferences.getString("library_quick_filter", "all")
}

class HistoryPagePreferences(preferences: PreferenceStore) {
    val sortingMethod = preferences.getEnum(
        "history_sort_method",
        SortingMethodType.Default,
    )
    val isRow = preferences.getBoolean("history_list_view_key", true)
}

class ResultsPagePreferences(preferences: PreferenceStore) {
    val sortingMethod = preferences.getEnum(
        "results_sort_method",
        ChapterSortingMethodType.Default,
    )
}

class ReaderPreferences(preferences: PreferenceStore) {
    val externalReader = preferences.getBoolean(
        "external_reader",
        true,
    )
    val authorNotes = preferences.getBoolean(
        "author_notes",
        false,
    )
    val cleanerMode = preferences.getBoolean(
        "reader_cleaner_mode",
        false,
    )
    val translationEngineMode = preferences.getString(
        "translation_engine_mode",
        com.lagradost.quicknovel.util.translation.models.TranslationEngineMode.ORIGINAL.prefValue,
    )
    val ttsScrollMode = preferences.getInt(
        "reader_tts_scroll_mode",
        0,
    )
}

class ProviderPreferences(preferences: PreferenceStore) {
    val searchProvidersList by lazy {
        preferences.getStringSet("search_providers_list", apis.map { it.name }.toSet())
    }
    val searchLangList by lazy {
        preferences.getStringSet("provider_lang_key", apis.map { it.lang }.toPersistentHashSet())
    }
}

class UpdatePreferences(preferences: PreferenceStore) {
    val showAppUpdates = preferences.getBoolean(
        "auto_update",
        true,
    )
    val dontDisturbUpdates = preferences.getBoolean(
        "dont_disturb_updates",
        false,
    )
    val skipUpdate = preferences.getString("skip_update_key", "")
    val apkInstaller = preferences.getInt("apk_installer_key", 1)
}

class DownloadPreferences(preferences: PreferenceStore) {
    val autoUpdate = preferences.getBoolean(
        "auto_update",
        true,
    )
}

class UIPreferences(preferences: PreferenceStore) {
    val primaryColor = preferences.getString(
        "primary_color_key", "Normal"
    )
    val theme = preferences.getString(
        "theme_key", "AmoledLight"
    )
    val ratingFormat = preferences.getString(
        "rating_format",
        "star",
    )
    val locale = preferences.getString(
        "locale_key",
        "en",
    )

    val customAccentEnabled = preferences.getBoolean("custom_accent_enabled", false)
    val customAccentColor = preferences.getInt("custom_accent_color", 0xFF3D50FA.toInt())

    val accentGradientEnabled = preferences.getBoolean("accent_gradient_enabled", false)
    val accentGradientEndColor = preferences.getInt("accent_gradient_end_color", 0xFF00C2FF.toInt())

    val customNavSelectedEnabled = preferences.getBoolean("custom_nav_selected_enabled", false)
    val customNavSelectedColor = preferences.getInt("custom_nav_selected_color", 0xFF3D50FA.toInt())

    val customBackgroundEnabled = preferences.getBoolean("custom_background_enabled", false)
    val customBackgroundColor = preferences.getInt("custom_background_color", 0xFF111111.toInt())

    val customSurfaceEnabled = preferences.getBoolean("custom_surface_enabled", false)
    val customSurfaceColor = preferences.getInt("custom_surface_color", 0xFF161616.toInt())

    val customTextEnabled = preferences.getBoolean("custom_text_enabled", false)
    val customTextColor = preferences.getInt("custom_text_color", 0xFFE9EAEE.toInt())

    val lightGlareDim = preferences.getInt("light_glare_dim_percent", 0)
    val glassOpacity = preferences.getInt("glass_opacity_percent", 80)
    val glassBorderIntensity = preferences.getInt("glass_border_percent", 14)
    val glassCornerRadius = preferences.getInt("glass_corner_radius_dp", 18)
    val glassAccentGlow = preferences.getBoolean("glass_accent_glow", false)
    val cardBorderStyle = preferences.getString("card_border_style", "subtle")

    val wallpaperUri = preferences.getString("ui_wallpaper_uri", "")
    val wallpaperBlur = preferences.getInt("background_blur", 0)
    val wallpaperDim = preferences.getInt("background_dim", 35)
    val wallpaperVignette = preferences.getInt("background_vignette", 20)
    val wallpaperGrain = preferences.getInt("noise_texture_intensity", 0)

    val navbarWidthDp = preferences.getInt("navbar_width", 420)
    val appFontScalePercent = preferences.getInt("app_font_scale", 100)
    val compactDensity = preferences.getBoolean("compact_layout_density", false)
    val performanceMode = preferences.getBoolean("performance_mode_enabled", false)
    val coverAuraGlow = preferences.getBoolean("cover_aura_glow", true)
    val tactileResponse = preferences.getBoolean("library_tactile_response_enabled", true)

    fun applyAppearancePreset(presetId: String) {
        when (presetId) {
            "midnight_glass" -> {
                theme.set("Black")
                primaryColor.set("Normal")
                customAccentEnabled.set(true)
                customAccentColor.set(0xFF60A5FA.toInt())
                accentGradientEnabled.set(true)
                accentGradientEndColor.set(0xFFA78BFA.toInt())
                customBackgroundEnabled.set(true)
                customBackgroundColor.set(0xFF0A0E17.toInt())
                customSurfaceEnabled.set(true)
                customSurfaceColor.set(0xFF131B2E.toInt())
                customTextEnabled.set(false)
                glassOpacity.set(74)
                glassBorderIntensity.set(18)
                glassCornerRadius.set(20)
                glassAccentGlow.set(true)
                cardBorderStyle.set("gradient")
            }

            "amoled_pure" -> {
                theme.set("Amoled")
                primaryColor.set("Normal")
                customAccentEnabled.set(true)
                customAccentColor.set(0xFF38BDF8.toInt())
                accentGradientEnabled.set(false)
                customBackgroundEnabled.set(true)
                customBackgroundColor.set(0xFF000000.toInt())
                customSurfaceEnabled.set(true)
                customSurfaceColor.set(0xFF0D0F14.toInt())
                customTextEnabled.set(false)
                glassOpacity.set(84)
                glassBorderIntensity.set(14)
                glassCornerRadius.set(16)
                glassAccentGlow.set(false)
                cardBorderStyle.set("subtle")
            }

            "warm_paper" -> {
                theme.set("Light")
                primaryColor.set("Normal")
                customAccentEnabled.set(true)
                customAccentColor.set(0xFFB45309.toInt())
                accentGradientEnabled.set(false)
                customBackgroundEnabled.set(true)
                customBackgroundColor.set(0xFFF5EFE6.toInt())
                customSurfaceEnabled.set(true)
                customSurfaceColor.set(0xFFEBE2D3.toInt())
                customTextEnabled.set(true)
                customTextColor.set(0xFF231F20.toInt())
                lightGlareDim.set(8)
                glassOpacity.set(88)
                glassBorderIntensity.set(12)
                glassCornerRadius.set(16)
                glassAccentGlow.set(false)
                cardBorderStyle.set("subtle")
            }

            else -> {
                // default_dark
                resetColorsToDefaults()
                resetGlassToDefaults()
                theme.set("Black")
                primaryColor.set("Normal")
            }
        }
    }

    fun resetColorsToDefaults() {
        customAccentEnabled.delete()
        customAccentColor.delete()
        accentGradientEnabled.delete()
        accentGradientEndColor.delete()
        customNavSelectedEnabled.delete()
        customNavSelectedColor.delete()
        customBackgroundEnabled.delete()
        customBackgroundColor.delete()
        customSurfaceEnabled.delete()
        customSurfaceColor.delete()
        customTextEnabled.delete()
        customTextColor.delete()
        lightGlareDim.delete()
    }

    fun resetGlassToDefaults() {
        glassOpacity.delete()
        glassBorderIntensity.delete()
        glassCornerRadius.delete()
        glassAccentGlow.delete()
        cardBorderStyle.delete()
        coverAuraGlow.delete()
        performanceMode.delete()
    }

    fun resetWallpaperToDefaults() {
        wallpaperUri.delete()
        wallpaperBlur.delete()
        wallpaperDim.delete()
        wallpaperVignette.delete()
        wallpaperGrain.delete()
    }

    fun resetLayoutToDefaults() {
        compactDensity.delete()
        navbarWidthDp.delete()
        appFontScalePercent.delete()
        tactileResponse.delete()
    }

    /**
     * Resets all appearance, color, glass, wallpaper, and layout preferences to defaults.
     * Reader/TTS preferences are stored separately and strictly preserved.
     */
    fun resetAppearanceToDefaults() {
        theme.delete()
        primaryColor.delete()
        resetColorsToDefaults()
        resetGlassToDefaults()
        resetWallpaperToDefaults()
        resetLayoutToDefaults()
    }
}