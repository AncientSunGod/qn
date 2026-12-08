package com.lagradost.quicknovel

import com.lagradost.cloudstream4.AppSettings
import com.lagradost.quicknovel.util.UIHelper
import com.mihon.common.preference.PreferenceData
import com.mihon.common.preference.PreferenceStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private class MutableMapPreferenceStore : PreferenceStore {
    val storage = linkedMapOf<String, Any?>()
    private val revision = MutableStateFlow(0)

    private inline fun <reified T> pref(key: String, defaultValue: T): PreferenceData<T> {
        return object : PreferenceData<T> {
            override fun key(): String = key
            override fun get(): T = (storage[key] as? T) ?: defaultValue
            override fun set(value: T) {
                storage[key] = value
                revision.value++
            }
            override fun isSet(): Boolean = storage.containsKey(key)
            override fun delete() {
                storage.remove(key)
                revision.value++
            }
            override fun defaultValue(): T = defaultValue
            override fun changes(): Flow<T> = revision.map { get() }
            override fun stateIn(scope: CoroutineScope): StateFlow<T> {
                return MutableStateFlow(get())
            }
        }
    }

    override fun getString(key: String, defaultValue: String): PreferenceData<String> = pref(key, defaultValue)
    override fun getLong(key: String, defaultValue: Long): PreferenceData<Long> = pref(key, defaultValue)
    override fun getInt(key: String, defaultValue: Int): PreferenceData<Int> = pref(key, defaultValue)
    override fun getFloat(key: String, defaultValue: Float): PreferenceData<Float> = pref(key, defaultValue)
    override fun getBoolean(key: String, defaultValue: Boolean): PreferenceData<Boolean> = pref(key, defaultValue)
    override fun getStringSet(key: String, defaultValue: Set<String>): PreferenceData<Set<String>> =
        pref(key, defaultValue)

    override fun <T> getObjectFromString(
        key: String,
        defaultValue: T,
        serializer: (T) -> String,
        deserializer: (String) -> T,
    ): PreferenceData<T> {
        return object : PreferenceData<T> {
            override fun key(): String = key
            override fun get(): T {
                val raw = storage[key] as? String ?: return defaultValue
                return deserializer(raw)
            }
            override fun set(value: T) {
                storage[key] = serializer(value)
                revision.value++
            }
            override fun isSet(): Boolean = storage.containsKey(key)
            override fun delete() {
                storage.remove(key)
                revision.value++
            }
            override fun defaultValue(): T = defaultValue
            override fun changes(): Flow<T> = revision.map { get() }
            override fun stateIn(scope: CoroutineScope): StateFlow<T> = MutableStateFlow(get())
        }
    }

    override fun <T> getObjectFromInt(
        key: String,
        defaultValue: T,
        serializer: (T) -> Int,
        deserializer: (Int) -> T,
    ): PreferenceData<T> {
        return object : PreferenceData<T> {
            override fun key(): String = key
            override fun get(): T {
                val raw = storage[key] as? Int ?: return defaultValue
                return deserializer(raw)
            }
            override fun set(value: T) {
                storage[key] = serializer(value)
                revision.value++
            }
            override fun isSet(): Boolean = storage.containsKey(key)
            override fun delete() {
                storage.remove(key)
                revision.value++
            }
            override fun defaultValue(): T = defaultValue
            override fun changes(): Flow<T> = revision.map { get() }
            override fun stateIn(scope: CoroutineScope): StateFlow<T> = MutableStateFlow(get())
        }
    }

    @Suppress("UNCHECKED_CAST")
    override fun <T> getObjectSetFromStringSet(
        key: String,
        defaultValue: Set<T>,
        serializer: (T) -> String,
        deserializer: (String) -> T?,
    ): PreferenceData<Set<T>> {
        return object : PreferenceData<Set<T>> {
            override fun key(): String = key
            override fun get(): Set<T> {
                val raw = storage[key] as? Set<String> ?: return defaultValue
                return raw.mapNotNull(deserializer).toSet()
            }
            override fun set(value: Set<T>) {
                storage[key] = value.map(serializer).toSet()
                revision.value++
            }
            override fun isSet(): Boolean = storage.containsKey(key)
            override fun delete() {
                storage.remove(key)
                revision.value++
            }
            override fun defaultValue(): Set<T> = defaultValue
            override fun changes(): Flow<Set<T>> = revision.map { get() }
            override fun stateIn(scope: CoroutineScope): StateFlow<Set<T>> = MutableStateFlow(get())
        }
    }

    private fun <T> Any.set(@Suppress("UNUSED_PARAMETER") block: T.() -> Unit) = Unit

    override fun getAll(): Map<String, *> = storage.toMap()
}

class CustomizationAndCopyTest {
    @Test
    fun normalizeNovelTitleCollapsesWhitespaceAndTrims() {
        assertEquals("Lord of the Mysteries", UIHelper.normalizeNovelTitleForCopy("  Lord   of\n\tthe  Mysteries  "))
        assertEquals("", UIHelper.normalizeNovelTitleForCopy("   \n\t  "))
        assertEquals("Shadow Slave", UIHelper.normalizeNovelTitleForCopy("Shadow Slave"))
    }

    @Test
    fun appearancePresetsConfigureExpectedThemeGlassAndBorderTokens() {
        val store = MutableMapPreferenceStore()
        val settings = AppSettings(store)

        settings.ui.applyAppearancePreset("midnight_glass")
        assertEquals("Black", settings.ui.theme.get())
        assertTrue(settings.ui.customAccentEnabled.get())
        assertTrue(settings.ui.accentGradientEnabled.get())
        assertEquals(74, settings.ui.glassOpacity.get())
        assertEquals("gradient", settings.ui.cardBorderStyle.get())

        settings.ui.applyAppearancePreset("amoled_pure")
        assertEquals("Amoled", settings.ui.theme.get())
        assertFalse(settings.ui.accentGradientEnabled.get())
        assertEquals(0xFF000000.toInt(), settings.ui.customBackgroundColor.get())
        assertEquals("subtle", settings.ui.cardBorderStyle.get())

        settings.ui.applyAppearancePreset("warm_paper")
        assertEquals("Light", settings.ui.theme.get())
        assertTrue(settings.ui.customTextEnabled.get())
        assertEquals(8, settings.ui.lightGlareDim.get())

        settings.ui.applyAppearancePreset("default_dark")
        assertEquals("Black", settings.ui.theme.get())
        assertFalse(settings.ui.customAccentEnabled.get())
        assertEquals(80, settings.ui.glassOpacity.get())
    }

    @Test
    fun categoryResetsOnlyAffectTheirOwnGroup() {
        val store = MutableMapPreferenceStore()
        val settings = AppSettings(store)

        settings.ui.customAccentEnabled.set(true)
        settings.ui.glassOpacity.set(55)
        settings.ui.wallpaperUri.set("content://media/wallpaper.png")
        settings.ui.navbarWidthDp.set(300)

        settings.ui.resetColorsToDefaults()
        assertFalse(settings.ui.customAccentEnabled.get())
        assertEquals(55, settings.ui.glassOpacity.get())
        assertEquals("content://media/wallpaper.png", settings.ui.wallpaperUri.get())
        assertEquals(300, settings.ui.navbarWidthDp.get())

        settings.ui.resetGlassToDefaults()
        assertEquals(80, settings.ui.glassOpacity.get())
        assertEquals("content://media/wallpaper.png", settings.ui.wallpaperUri.get())

        settings.ui.resetWallpaperToDefaults()
        assertEquals("", settings.ui.wallpaperUri.get())
        assertEquals(300, settings.ui.navbarWidthDp.get())

        settings.ui.resetLayoutToDefaults()
        assertEquals(420, settings.ui.navbarWidthDp.get())
    }

    @Test
    fun fullAppearanceResetPreservesReaderAndTtsPreferences() {
        val store = MutableMapPreferenceStore()
        val settings = AppSettings(store)

        // Populate TTS & reader prefs in the same PreferenceStore backing map
        store.storage["tts_speed"] = 1.45f
        store.storage["tts_pitch"] = 1.1f
        store.storage["tts_voice"] = "en-US-JennyNeural"
        settings.reader.cleanerMode.set(true)

        // Mutate appearance prefs
        settings.ui.applyAppearancePreset("midnight_glass")
        settings.ui.wallpaperUri.set("content://wallpaper/img.jpg")
        settings.ui.wallpaperBlur.set(16)
        settings.ui.appFontScalePercent.set(115)
        settings.ui.performanceMode.set(true)

        settings.ui.resetAppearanceToDefaults()

        assertEquals("AmoledLight", settings.ui.theme.get())
        assertFalse(settings.ui.customAccentEnabled.get())
        assertEquals("", settings.ui.wallpaperUri.get())
        assertEquals(0, settings.ui.wallpaperBlur.get())
        assertEquals(100, settings.ui.appFontScalePercent.get())
        assertFalse(settings.ui.performanceMode.get())

        // TTS and reader preferences must be completely untouched
        assertEquals(1.45f, store.storage["tts_speed"])
        assertEquals(1.1f, store.storage["tts_pitch"])
        assertEquals("en-US-JennyNeural", store.storage["tts_voice"])
        assertTrue(settings.reader.cleanerMode.get())
    }
}
