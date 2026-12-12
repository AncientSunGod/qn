package com.lagradost.quicknovel.ui.settings

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.lagradost.cloudstream4.compose.BlackButton
import com.lagradost.cloudstream4.compose.GlassCardShape
import com.lagradost.cloudstream4.compose.WhiteButton
import com.lagradost.cloudstream4.compose.circle
import com.lagradost.cloudstream4.compose.liquidGlass
import com.lagradost.cloudstream4.compose.rounded
import com.mihon.presentation.settings.collectAsState
import androidx.compose.ui.draw.clip
import com.lagradost.cloudstream4.rememberAppSettings
import com.lagradost.cloudstream4.theme.CloudStreamPreviewTheme
import com.lagradost.cloudstream4.theme.CloudStreamPrimaryColor
import com.lagradost.cloudstream4.theme.modeToTheme
import com.lagradost.cloudstream4.theme.perfToColor
import com.lagradost.cloudstream4.theme.perfToMode
import com.lagradost.quicknovel.CrashLog
import com.lagradost.quicknovel.BuildConfig
import com.lagradost.quicknovel.APIRepository
import com.lagradost.quicknovel.CommonActivity.activity
import com.lagradost.quicknovel.CommonActivity.showToast
import com.lagradost.quicknovel.ErrorLoadingException
import com.lagradost.quicknovel.FileHelper
import com.lagradost.quicknovel.FileStorage
import com.lagradost.quicknovel.R
import com.lagradost.quicknovel.mvvm.logError
import com.lagradost.quicknovel.ui.txt
import com.lagradost.quicknovel.util.Apis.Companion.apis
import com.lagradost.quicknovel.util.Apis.Companion.getApiSettings
import com.lagradost.quicknovel.util.Apis.Companion.getInstalledExtensionProviderInfo
import com.lagradost.quicknovel.extensions.ExtensionRepositoryManager
import com.lagradost.quicknovel.extensions.ExtensionSettingsManager
import com.lagradost.quicknovel.extensions.ExtensionSetting
import com.lagradost.quicknovel.extensions.InstalledExtension
import com.lagradost.quicknovel.util.AppUtils.openInBrowser
import com.lagradost.quicknovel.util.BackupUtils
import com.lagradost.quicknovel.util.InAppUpdater.Companion.runAutoUpdate
import com.lagradost.quicknovel.util.SubtitleHelper
import com.lagradost.quicknovel.util.UIHelper.clipboardHelper
import com.mihon.common.preference.AndroidPreferenceStore
import com.mihon.presentation.settings.Preference
import com.mihon.presentation.settings.SearchableSettings
import com.mihon.presentation.settings.widget.TextPreferenceWidget
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.toPersistentList
import kotlinx.collections.immutable.toPersistentMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import com.lagradost.cloudstream4.compose.LocalGlassStyle
import com.mihon.presentation.settings.PreferenceScaffold
import com.mihon.presentation.settings.SettingSearchResults
import com.mihon.presentation.settings.SettingsData
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class SettingCategory(
    val id: String,
    val title: String,
    val subtitle: String,
    val iconRes: Int,
) {
    Appearance(
        id = "appearance",
        title = "UI & Appearance",
        subtitle = "Themes, custom colors, Liquid Glass, wallpaper & navigation dock",
        iconRes = R.drawable.palette_24px,
    ),
    Reader(
        id = "reader",
        title = "Reader",
        subtitle = "External reader, cleaner mode, author notes & AI translation",
        iconRes = R.drawable.ic_baseline_menu_book_24,
    ),
    Sources(
        id = "sources",
        title = "Sources & Extensions",
        subtitle = "Provider languages, enabled sources, LNReader repos & Cloudflare",
        iconRes = R.drawable.extension_24px,
    ),
    Storage(
        id = "storage",
        title = "Library & Storage",
        subtitle = "Download folder, backup location & logcat export path",
        iconRes = R.drawable.folder_24px,
    ),
    BackupAndUpdates(
        id = "backup_updates",
        title = "Backup, Updates & Language",
        subtitle = "App updates, backup & restore settings, interface language",
        iconRes = R.drawable.mobile_arrow_down_24px,
    ),
    Advanced(
        id = "advanced",
        title = "Advanced & Info",
        subtitle = "Live Logcat viewer, diagnostics & community links",
        iconRes = R.drawable.info_24px,
    );

    companion object {
        fun fromId(id: String?): SettingCategory? = entries.firstOrNull { it.id == id }
    }
}

object SettingScreen : SearchableSettings {
    @Composable
    override fun getTitleRes(): String = stringResource(R.string.title_settings)

    @Composable
    override fun Content() {
        var selectedCategoryId by rememberSaveable { mutableStateOf<String?>(null) }
        val selectedCategory = SettingCategory.fromId(selectedCategoryId)
        var searchQuery by rememberSaveable { mutableStateOf("") }
        val groupedPreferences = buildPreferencesByCategory()

        if (selectedCategory != null) {
            BackHandler {
                selectedCategoryId = null
            }
            PreferenceScaffold(
                title = selectedCategory.title,
                onBackPressed = { selectedCategoryId = null },
                actions = { AppBarAction() },
                itemsProvider = { groupedPreferences[selectedCategory].orEmpty() },
            )
            return
        }

        val glassStyle = LocalGlassStyle.current
        val focusManager = LocalFocusManager.current
        val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior(rememberTopAppBarState())

        Scaffold(
            modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
            containerColor = if (glassStyle.hasWallpaper) {
                Color.Transparent
            } else {
                MaterialTheme.colorScheme.background
            },
            contentColor = MaterialTheme.colorScheme.onBackground,
            topBar = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    val searchShape = RoundedCornerShape(
                        (glassStyle.cornerRadiusDp + 4).coerceAtLeast(18).dp
                    )
                    val searchAlpha = if (glassStyle.hasWallpaper) {
                        (glassStyle.containerAlpha * 0.62f).coerceIn(0.35f, 0.72f)
                    } else {
                        (glassStyle.containerAlpha * 0.85f).coerceIn(0.45f, 0.92f)
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                            .liquidGlass(
                                shape = searchShape,
                                containerAlpha = searchAlpha,
                                borderAlpha = maxOf(glassStyle.borderAlpha, 0.14f),
                            )
                            .padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.search_icon),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                        Box(
                            modifier = Modifier.weight(1f),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            if (searchQuery.isEmpty()) {
                                Text(
                                    text = "Search settings...",
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            BasicTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true,
                                textStyle = MaterialTheme.typography.bodyLarge.copy(
                                    color = MaterialTheme.colorScheme.onBackground,
                                ),
                                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                keyboardActions = KeyboardActions(
                                    onSearch = { focusManager.clearFocus() }
                                ),
                            )
                        }
                        if (searchQuery.isNotEmpty()) {
                            IconButton(
                                onClick = { searchQuery = "" },
                                modifier = Modifier.size(28.dp),
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.close_24px),
                                    contentDescription = stringResource(R.string.clear_history),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = getTitleRes(),
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onBackground,
                            )
                            Text(
                                text = "${SettingCategory.entries.size} dedicated sections",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            },
        ) { innerPadding ->
            if (searchQuery.isNotBlank()) {
                val searchSections = SettingCategory.entries.map { category ->
                    SettingsData(
                        title = category.title,
                        contents = groupedPreferences[category].orEmpty(),
                        navigation = category,
                    )
                }.toPersistentList()

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(
                            top = innerPadding.calculateTopPadding(),
                            start = 16.dp,
                            end = 16.dp,
                        )
                        .verticalScroll(rememberScrollState())
                        .padding(bottom = 112.dp)
                        .navigationBarsPadding(),
                ) {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .liquidGlass(shape = GlassCardShape()),
                        color = Color.Transparent,
                    ) {
                        SettingSearchResults(
                            searchKey = searchQuery.trim(),
                            onItemClick = { item ->
                                SearchableSettings.highlightKey = item.highlightKey
                                selectedCategoryId = item.navigation.id
                                searchQuery = ""
                            },
                            deferredItems = { searchSections },
                            nestedScrollConnection = scrollBehavior.nestedScrollConnection,
                            empty = {},
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = 16.dp,
                        end = 16.dp,
                        top = innerPadding.calculateTopPadding() + 4.dp,
                        bottom = innerPadding.calculateBottomPadding() + 112.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(
                        items = SettingCategory.entries,
                        key = { it.id },
                    ) { category ->
                        val groups = groupedPreferences[category].orEmpty()
                        val totalItems = groups.sumOf { pref ->
                            when (pref) {
                                is Preference.PreferenceGroup -> pref.preferenceItems.size
                                is Preference.PreferenceItem<*, *> -> 1
                            }
                        }
                        SettingCategoryCard(
                            category = category,
                            itemCount = totalItems,
                            onClick = { selectedCategoryId = category.id },
                        )
                    }
                }
            }
        }
    }

    @Composable
    fun getFilePreference(
        storage: FileStorage,
        store: AndroidPreferenceStore,
        name: String,
    ): Preference.PreferenceItem.ListPreference<String> {
        val context = LocalContext.current
        val epubPathStore = storage.toPreference(context, store)

        val pathPicker =
            rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
                // It lies, it can be null if file manager quits.
                if (uri == null) return@rememberLauncherForActivityResult
                try {
                    context.contentResolver.takePersistableUriPermission(
                        uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or
                                Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    )
                } catch (t: Throwable) {
                    // remote shit can throw
                    logError(t)
                }
                storage.setLocation(context, uri)
            }
        return Preference.PreferenceItem.ListPreference(
            title = name,
            icon = painterResource(R.drawable.folder_24px),
            preference = epubPathStore,
            subtitleProvider = { _, _ ->
                storage.getVisualLocation(context)
            },
            entries =
                persistentMapOf(
                    storage.defaultLocation to storage.defaultLocation,
                    "Custom" to stringResource(R.string.select_location)
                ).toPersistentMap(),
            onValueChanged = { value ->
                when (value) {
                    "Custom" -> {
                        try {
                            pathPicker.launch(Uri.EMPTY)
                        } catch (t: Throwable) {
                            logError(t)
                            showToast(t.toString())
                        }
                    }

                    else -> storage.setLocation(context, null)
                }
                return@ListPreference false
            }
        )
    }

    @Composable
    override fun getPreferences(): List<Preference> {
        val grouped = buildPreferencesByCategory()
        return SettingCategory.entries.flatMap { grouped[it].orEmpty() }
    }

    @Composable
    private fun buildPreferencesByCategory(): Map<SettingCategory, List<Preference>> {
        val context = LocalContext.current
        val store = AndroidPreferenceStore(context)
        val scope = rememberCoroutineScope()
        val settings = rememberAppSettings()
        val logcat =
            getFilePreference(FileHelper.logcat, store, stringResource(R.string.log_cat_location))
        val backup =
            getFilePreference(FileHelper.backup, store, stringResource(R.string.backup_location))
        val downloads =
            getFilePreference(FileHelper.epub, store, stringResource(R.string.download_path_pref))

        val restoreFileSelector =
            rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                if (uri == null) return@rememberLauncherForActivityResult
                scope.launch {
                    BackupUtils.restoreFromUri(context, uri).onFailure { error ->
                        logError(error)
                        showToast(
                            txt(R.string.restore_failed_format, error.toString())
                        )
                    }.onSuccess {
                        showToast(
                            R.string.restore_success,
                            Toast.LENGTH_LONG
                        )
                        activity?.recreate()
                    }
                }
            }

        val wallpaperPicker =
            rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                if (uri == null) return@rememberLauncherForActivityResult
                try {
                    context.contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION,
                    )
                } catch (t: Throwable) {
                    logError(t)
                }
                settings.ui.wallpaperUri.set(uri.toString())
                showToast("Wallpaper updated", Toast.LENGTH_SHORT)
            }

        val languageGroup = Preference.PreferenceGroup(
            title = stringResource(R.string.general_settings),
            preferenceItems = persistentListOf(
                Preference.PreferenceItem.ListPreference(
                    icon = painterResource(R.drawable.language_korean_latin_24px),
                    title = stringResource(R.string.locale_settings),
                    preference = settings.ui.locale,
                    entries = arrayListOf(
                        /* begin language list */
                        ("en" to "English"),
                        ("tr" to "Türkçe"),
                        ("es" to "Español"),
                        ("ru" to "Русский"),
                        /* end language list */
                    ).sortedBy { it.second.lowercase() }.map { (code, name) ->
                        val flag = SubtitleHelper.getFlagFromIso(code) ?: "🌐"
                        code to "$flag $name"
                    }.associate { it }.toPersistentMap(),
                ),
            ),
        )

        val sourcesGroup = Preference.PreferenceGroup(
            title = "Built-in & Active Sources",
            preferenceItems = persistentListOf(
                Preference.PreferenceItem.MultiSelectListPreference(
                    icon = painterResource(R.drawable.plugin_lang),
                    title = stringResource(R.string.provider_lang_settings),
                    preference = settings.provider.searchLangList,
                    entries = apis.map { api ->
                        val lang = api.lang
                        val langName = SubtitleHelper.fromTwoLettersToLanguage(lang) ?: lang.uppercase()
                        lang to langName
                    }.sortedBy { it.second.lowercase() }.map { (code, name) ->
                        val flag = SubtitleHelper.getFlagFromIso(code) ?: "🌐"
                        code to "$flag $name"
                    }.associate { it }.toPersistentMap(),
                ),
                Preference.PreferenceItem.MultiSelectListPreference(
                    icon = painterResource(R.drawable.extension_24px),
                    title = stringResource(R.string.search_providers),
                    preference = settings.provider.searchProvidersList,
                    entries = apis.associate { it.name to "${SubtitleHelper.getFlagFromIso(it.lang) ?: "🌐"} ${it.name}" }
                        .toPersistentMap(),
                    subtitleProvider = { v, _ ->
                        stringResource(R.string.active_providers, v.size)
                    }),
            )
        )

        val extensionsGroup = Preference.PreferenceGroup(
            title = "Extensions",
            preferenceItems = persistentListOf(
                    Preference.PreferenceItem.CustomPreference(
                        title = "Cloudflare verification helper",
                        content = {
                            var enabled by remember {
                                mutableStateOf(
                                    com.lagradost.quicknovel.extensions.ExtensionHttpClient
                                        .isCloudflareRecoveryEnabled()
                                )
                            }
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                shape = RoundedCornerShape(16.dp),
                                tonalElevation = 1.dp,
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = "Retry blocked LNReader requests in the in-app browser",
                                            style = MaterialTheme.typography.titleSmall,
                                            modifier = Modifier
                                                .weight(1f)
                                                .padding(end = 12.dp),
                                        )
                                        Switch(
                                            checked = enabled,
                                            onCheckedChange = { value ->
                                                enabled = value
                                                com.lagradost.quicknovel.extensions.ExtensionHttpClient
                                                    .setCloudflareRecoveryEnabled(value)
                                            },
                                        )
                                    }
                                    Text(
                                        "When a site returns a browser-verification response, QuickNovel can open its browser session once and retry with the site's returned cookies. The site still controls access.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        },
                    ),
                    Preference.PreferenceItem.CustomPreference(
                        title = "Extension repositories",
                        content = {
                            var repositoryDialogOpen by remember { mutableStateOf(false) }
                            var repositoryUrlInput by remember { mutableStateOf("") }
                            var extensionRepositories by remember { mutableStateOf(com.lagradost.quicknovel.extensions.ExtensionRepositoryManager.getRepositories(context)) }
                            var extensionListings by remember { mutableStateOf(emptyList<com.lagradost.quicknovel.extensions.ExtensionListing>()) }
                            var installedExtensions by remember { mutableStateOf(com.lagradost.quicknovel.extensions.ExtensionRepositoryManager.getInstalledExtensions(context)) }
                            var repositoryStatus by remember { mutableStateOf("Add an LNReader-compatible repository manifest URL.") }
                            var repositoryRefreshing by remember { mutableStateOf(false) }
                            var extensionSearchQuery by remember { mutableStateOf("") }
                            var selectedLanguageFilter by remember { mutableStateOf("All") }
                            var pendingExtensionInstall by remember { mutableStateOf<com.lagradost.quicknovel.extensions.ExtensionListing?>(null) }
                            var pendingExtensionUpdateAll by remember { mutableStateOf<List<com.lagradost.quicknovel.extensions.ExtensionListing>?>(null) }
                            var updatingAllExtensions by remember { mutableStateOf(false) }
                            var pendingExtensionSettings by remember { mutableStateOf<InstalledExtension?>(null) }
                            var pluginSettings by remember { mutableStateOf(emptyList<ExtensionSetting>()) }
                            var pluginSettingsLoading by remember { mutableStateOf(false) }
                            var pluginSettingsSaving by remember { mutableStateOf(false) }
                            var pluginSettingsStatus by remember { mutableStateOf("") }
                            val availableLanguages = remember(extensionListings) {
                                listOf("All") + extensionListings
                                    .mapNotNull { it.language.trim().takeIf(String::isNotEmpty) }
                                    .distinct()
                                    .sorted()
                            }
                            val outdatedUpdatesById = remember(installedExtensions, extensionListings) {
                                buildMap<String, com.lagradost.quicknovel.extensions.ExtensionListing> {
                                    for (installed in installedExtensions) {
                                        val candidates = extensionListings.filter { it.id == installed.id }
                                        val preferred = candidates.firstOrNull {
                                            it.repositoryUrl == installed.repositoryUrl
                                        } ?: candidates.firstOrNull()
                                        if (preferred != null && preferred.version != installed.version) {
                                            put(installed.id, preferred)
                                        }
                                    }
                                }
                            }
                            val outdatedUpdateListings = remember(outdatedUpdatesById) {
                                outdatedUpdatesById.values.toList()
                            }
                            val filteredExtensionListings = extensionListings.filter { entry ->
                                val matchesLanguage = selectedLanguageFilter == "All" ||
                                    entry.language.equals(selectedLanguageFilter, ignoreCase = true)
                                val query = extensionSearchQuery.trim()
                                val matchesQuery = query.isBlank() ||
                                    entry.name.contains(query, ignoreCase = true) ||
                                    entry.site.contains(query, ignoreCase = true) ||
                                    entry.language.contains(query, ignoreCase = true) ||
                                    entry.id.contains(query, ignoreCase = true)
                                matchesLanguage && matchesQuery
                            }

                            fun syncInstalledExtensionProviders() {
                                val extensionProviders = getInstalledExtensionProviderInfo(context)
                                settings.provider.searchProvidersList.set(
                                    settings.provider.searchProvidersList.get() + extensionProviders.map { it.name }
                                )
                                settings.provider.searchLangList.set(
                                    settings.provider.searchLangList.get() + extensionProviders.map { it.lang }
                                )
                                APIRepository.providersActive = context.getApiSettings()
                                com.lagradost.quicknovel.extensions.ExtensionProviderRegistry.notifyChanged()
                            }

                            fun updateAllExtensions(targets: List<com.lagradost.quicknovel.extensions.ExtensionListing>) {
                                if (targets.isEmpty() || updatingAllExtensions) return
                                updatingAllExtensions = true
                                repositoryStatus = "Updating ${targets.size} extension(s)…"
                                scope.launch {
                                    var updatedCount = 0
                                    var failedCount = 0
                                    withContext(Dispatchers.IO) {
                                        targets.forEach { entry ->
                                            val result = com.lagradost.quicknovel.extensions.ExtensionRepositoryManager.install(context, entry)
                                            if (result.isSuccess) {
                                                updatedCount++
                                            } else {
                                                failedCount++
                                            }
                                        }
                                    }
                                    installedExtensions = com.lagradost.quicknovel.extensions.ExtensionRepositoryManager.getInstalledExtensions(context)
                                    syncInstalledExtensionProviders()
                                    updatingAllExtensions = false
                                    repositoryStatus = buildString {
                                        append("Updated $updatedCount extension(s)")
                                        if (failedCount > 0) append(" ($failedCount failed)")
                                        append(". Providers refreshed.")
                                    }
                                }
                            }

                            fun openPluginSettings(extension: InstalledExtension) {
                                pendingExtensionSettings = extension
                                pluginSettings = emptyList()
                                pluginSettingsStatus = ""
                                pluginSettingsLoading = true
                                scope.launch {
                                    val result = withContext(Dispatchers.IO) {
                                        ExtensionSettingsManager.getSettings(context, extension)
                                    }
                                    result.onSuccess { entries ->
                                        pluginSettings = entries
                                        if (entries.isEmpty()) {
                                            pluginSettingsStatus = "This extension does not declare configurable settings."
                                        }
                                    }.onFailure { error ->
                                        pluginSettingsStatus = error.message ?: "Could not load extension settings."
                                    }
                                    pluginSettingsLoading = false
                                }
                            }

                            fun updatePluginSetting(key: String, value: Any?) {
                                pluginSettings = pluginSettings.map { setting ->
                                    if (setting.key == key) setting.copy(value = value) else setting
                                }
                            }

                            fun refreshExtensionCatalog() {
                                repositoryRefreshing = true
                                scope.launch {
                                    val result = withContext(Dispatchers.IO) {
                                        ExtensionRepositoryManager.refresh(context)
                                    }
                                    result.onSuccess { entries ->
                                        extensionListings = entries
                                        val warning = ExtensionRepositoryManager.lastRefreshWarning
                                        repositoryStatus = if (warning == null) {
                                            "Loaded ${entries.size} extension listings."
                                        } else {
                                            "Loaded ${entries.size} extension listings, with warning: $warning"
                                        }
                                    }.onFailure { error ->
                                        repositoryStatus = error.message ?: "Could not refresh repositories."
                                    }
                                    repositoryRefreshing = false
                                    extensionRepositories = ExtensionRepositoryManager.getRepositories(context)
                                    installedExtensions = ExtensionRepositoryManager.getInstalledExtensions(context)
                                }
                            }

                            val extensionsWidgetSubtitle = when {
                                outdatedUpdateListings.isNotEmpty() ->
                                    "${installedExtensions.size} installed · ${outdatedUpdateListings.size} update(s) available"
                                installedExtensions.isNotEmpty() ->
                                    "${installedExtensions.size} installed · Add LNReader repositories, filter by language, and update sources."
                                else ->
                                    "Add LNReader repositories, filter by language, and install sources."
                            }
                            TextPreferenceWidget(
                                title = "Extension repositories",
                                subtitle = extensionsWidgetSubtitle,
                                icon = painterResource(R.drawable.extension_24px),
                                onPreferenceClick = {
                                    extensionRepositories = ExtensionRepositoryManager.getRepositories(context)
                                    installedExtensions = ExtensionRepositoryManager.getInstalledExtensions(context)
                                    repositoryDialogOpen = true
                                    if (extensionRepositories.isNotEmpty() && extensionListings.isEmpty() && !repositoryRefreshing) {
                                        refreshExtensionCatalog()
                                    }
                                }
                            )
                            if (repositoryDialogOpen) {
                                val officialAdded = extensionRepositories.any {
                                    it.equals(ExtensionRepositoryManager.OFFICIAL_LNREADER_REPO_URL, ignoreCase = true)
                                }
                                ExtensionsManagerDialog(
                                    officialAdded = officialAdded,
                                    extensionRepositories = extensionRepositories,
                                    extensionListings = extensionListings,
                                    filteredExtensionListings = filteredExtensionListings,
                                    installedExtensions = installedExtensions,
                                    outdatedUpdatesById = outdatedUpdatesById,
                                    updatingAllExtensions = updatingAllExtensions,
                                    availableLanguages = availableLanguages,
                                    selectedLanguageFilter = selectedLanguageFilter,
                                    onSelectLanguageFilter = { selectedLanguageFilter = it },
                                    extensionSearchQuery = extensionSearchQuery,
                                    onExtensionSearchQueryChange = { extensionSearchQuery = it },
                                    repositoryUrlInput = repositoryUrlInput,
                                    onRepositoryUrlInputChange = { repositoryUrlInput = it },
                                    repositoryStatus = repositoryStatus,
                                    repositoryRefreshing = repositoryRefreshing,
                                    onAddOfficialRepo = {
                                        ExtensionRepositoryManager.addRepository(
                                            context,
                                            ExtensionRepositoryManager.OFFICIAL_LNREADER_REPO_URL,
                                        ).onSuccess { updated ->
                                            extensionRepositories = updated
                                            refreshExtensionCatalog()
                                        }.onFailure { error ->
                                            repositoryStatus = error.message ?: "Could not add official LNReader repo."
                                        }
                                    },
                                    onAddCustomRepo = {
                                        ExtensionRepositoryManager.addRepository(context, repositoryUrlInput)
                                            .onSuccess { updated ->
                                                extensionRepositories = updated
                                                repositoryUrlInput = ""
                                                refreshExtensionCatalog()
                                            }.onFailure { error ->
                                                repositoryStatus = error.message ?: "Could not add repository."
                                            }
                                    },
                                    onRemoveRepo = { repository ->
                                        extensionRepositories = ExtensionRepositoryManager.removeRepository(context, repository)
                                        extensionListings = extensionListings.filterNot { it.repositoryUrl == repository }
                                        repositoryStatus = "Repository removed."
                                    },
                                    onRefreshCatalog = { refreshExtensionCatalog() },
                                    onInstallExtension = { entry -> pendingExtensionInstall = entry },
                                    onUpdateAllExtensions = {
                                        if (outdatedUpdateListings.isNotEmpty()) {
                                            pendingExtensionUpdateAll = outdatedUpdateListings
                                        }
                                    },
                                    onOpenExtensionSettings = { installed -> openPluginSettings(installed) },
                                    onUninstallExtension = { installed ->
                                        val removedProvider = getInstalledExtensionProviderInfo(context)
                                            .firstOrNull { it.id == installed.id }
                                        val removed = ExtensionRepositoryManager.uninstall(context, installed.id)
                                        installedExtensions = ExtensionRepositoryManager.getInstalledExtensions(context)
                                        if (removed) {
                                            removedProvider?.let { provider ->
                                                settings.provider.searchProvidersList.set(
                                                    settings.provider.searchProvidersList.get() - provider.name
                                                )
                                            }
                                            APIRepository.providersActive = context.getApiSettings()
                                            com.lagradost.quicknovel.extensions.ExtensionProviderRegistry.notifyChanged()
                                            repositoryStatus = "${installed.name} uninstalled. Providers refreshed."
                                        } else {
                                            repositoryStatus = "Could not uninstall ${installed.name}."
                                        }
                                    },
                                    onDismiss = { repositoryDialogOpen = false },
                                )
                            }
                            if (pendingExtensionSettings != null) {
                                val settingsExtension = pendingExtensionSettings!!
                                AlertDialog(
                                    onDismissRequest = {
                                        if (!pluginSettingsSaving) pendingExtensionSettings = null
                                    },
                                    title = { Text("${settingsExtension.name} settings") },
                                    text = {
                                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                            when {
                                                pluginSettingsLoading -> Text("Loading plugin settings…")
                                                pluginSettings.isEmpty() -> Text(pluginSettingsStatus.ifBlank { "No settings are declared by this extension." })
                                                else -> LazyColumn(
                                                    modifier = Modifier.fillMaxWidth().height(360.dp),
                                                    verticalArrangement = Arrangement.spacedBy(12.dp)
                                                ) {
                                                    items(pluginSettings, key = { it.key }) { setting ->
                                                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                                            Text(setting.label, style = MaterialTheme.typography.titleSmall)
                                                            when (setting.type) {
                                                                "Switch" -> Row(
                                                                    modifier = Modifier.fillMaxWidth(),
                                                                    horizontalArrangement = Arrangement.SpaceBetween
                                                                ) {
                                                                    Text(if (setting.value == true) "Enabled" else "Disabled")
                                                                    Switch(
                                                                        checked = setting.value == true,
                                                                        onCheckedChange = { value -> updatePluginSetting(setting.key, value) }
                                                                    )
                                                                }
                                                                "Select" -> {
                                                                    if (setting.options.isEmpty()) {
                                                                        Text("No options are available for this setting.")
                                                                    } else {
                                                                        setting.options.forEach { option ->
                                                                            Row(
                                                                                modifier = Modifier.fillMaxWidth(),
                                                                                horizontalArrangement = Arrangement.Start
                                                                            ) {
                                                                                RadioButton(
                                                                                    selected = setting.value == option.value,
                                                                                    onClick = { updatePluginSetting(setting.key, option.value) }
                                                                                )
                                                                                Text(option.label, modifier = Modifier.padding(top = 12.dp))
                                                                            }
                                                                        }
                                                                    }
                                                                }
                                                                "CheckboxGroup" -> {
                                                                    val selected = (setting.value as? List<*>)
                                                                        ?.filterIsInstance<String>().orEmpty()
                                                                    if (setting.options.isEmpty()) {
                                                                        Text("No options are available for this setting.")
                                                                    } else {
                                                                        setting.options.forEach { option ->
                                                                            Row(
                                                                                modifier = Modifier.fillMaxWidth(),
                                                                                horizontalArrangement = Arrangement.Start
                                                                            ) {
                                                                                Checkbox(
                                                                                    checked = option.value in selected,
                                                                                    onCheckedChange = { checked ->
                                                                                        val updated = if (checked) {
                                                                                            (selected + option.value).distinct()
                                                                                        } else {
                                                                                            selected - option.value
                                                                                        }
                                                                                        updatePluginSetting(setting.key, updated)
                                                                                    }
                                                                                )
                                                                                Text(option.label, modifier = Modifier.padding(top = 12.dp))
                                                                            }
                                                                        }
                                                                    }
                                                                }
                                                                else -> OutlinedTextField(
                                                                    value = setting.value as? String ?: "",
                                                                    onValueChange = { value -> updatePluginSetting(setting.key, value) },
                                                                    label = { Text(setting.label) },
                                                                    singleLine = true,
                                                                    modifier = Modifier.fillMaxWidth()
                                                                )
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                            if (pluginSettingsStatus.isNotBlank() && pluginSettings.isNotEmpty()) {
                                                Text(pluginSettingsStatus, style = MaterialTheme.typography.bodySmall)
                                            }
                                        }
                                    },
                                    confirmButton = {
                                        TextButton(
                                            enabled = !pluginSettingsLoading && !pluginSettingsSaving && pluginSettings.isNotEmpty(),
                                            onClick = {
                                                pluginSettingsSaving = true
                                                pluginSettingsStatus = ""
                                                scope.launch {
                                                    val result = withContext(Dispatchers.IO) {
                                                        ExtensionSettingsManager.saveSettings(
                                                            context,
                                                            settingsExtension,
                                                            pluginSettings
                                                        )
                                                    }
                                                    result.onSuccess {
                                                        pendingExtensionSettings = null
                                                        pluginSettingsStatus = ""
                                                    }.onFailure { error ->
                                                        pluginSettingsStatus = error.message ?: "Could not save extension settings."
                                                    }
                                                    pluginSettingsSaving = false
                                                }
                                            }
                                        ) { Text(if (pluginSettingsSaving) "Saving…" else "Save") }
                                    },
                                    dismissButton = {
                                        TextButton(
                                            enabled = !pluginSettingsSaving,
                                            onClick = { pendingExtensionSettings = null }
                                        ) { Text("Cancel") }
                                    }
                                )
                            }
                            if (pendingExtensionInstall != null) {
                                val entry = pendingExtensionInstall!!
                                val isUpdate = installedExtensions.any { it.id == entry.id }
                                AlertDialog(
                                    onDismissRequest = { pendingExtensionInstall = null },
                                    title = { Text(if (isUpdate) "Update ${entry.name}?" else "Install ${entry.name}?") },
                                    text = {
                                        Text(
                                            "Extensions are third-party JavaScript. This compatibility runtime is partial and currently executes extension code inside QuickNovel's app process. Only install from a source you trust."
                                        )
                                    },
                                    confirmButton = {
                                        TextButton(onClick = {
                                            pendingExtensionInstall = null
                                            repositoryStatus = if (isUpdate) "Updating ${entry.name}…" else "Downloading ${entry.name}…"
                                            scope.launch {
                                                val result = withContext(Dispatchers.IO) {
                                                    com.lagradost.quicknovel.extensions.ExtensionRepositoryManager.install(context, entry)
                                                }
                                                result.onSuccess {
                                                    installedExtensions = com.lagradost.quicknovel.extensions.ExtensionRepositoryManager.getInstalledExtensions(context)
                                                    val extensionProviders = getInstalledExtensionProviderInfo(context)
                                                    settings.provider.searchProvidersList.set(
                                                        settings.provider.searchProvidersList.get() + extensionProviders.map { it.name }
                                                    )
                                                    settings.provider.searchLangList.set(
                                                        settings.provider.searchLangList.get() + extensionProviders.map { it.lang }
                                                    )
                                                    APIRepository.providersActive = context.getApiSettings()
                                                    com.lagradost.quicknovel.extensions.ExtensionProviderRegistry.notifyChanged()
                                                    repositoryStatus = "${entry.name} installed. Providers refreshed."
                                                }.onFailure { error ->
                                                    repositoryStatus = error.message ?: "Could not install ${entry.name}."
                                                }
                                            }
                                        }) { Text(if (isUpdate) "Update anyway" else "Install anyway") }
                                    },
                                    dismissButton = {
                                        TextButton(onClick = { pendingExtensionInstall = null }) { Text("Cancel") }
                                    }
                                )
                            }
                            if (pendingExtensionUpdateAll != null) {
                                val targets = pendingExtensionUpdateAll!!
                                AlertDialog(
                                    onDismissRequest = { pendingExtensionUpdateAll = null },
                                    title = { Text("Update ${targets.size} extension(s)?") },
                                    text = {
                                        Text(
                                            "Updates will download the latest extension bundles (${targets.joinToString { it.name }}). Extensions execute JavaScript inside QuickNovel's process."
                                        )
                                    },
                                    confirmButton = {
                                        TextButton(onClick = {
                                            pendingExtensionUpdateAll = null
                                            updateAllExtensions(targets)
                                        }) { Text("Update All") }
                                    },
                                    dismissButton = {
                                        TextButton(onClick = { pendingExtensionUpdateAll = null }) { Text("Cancel") }
                                    }
                                )
                            }
                        }
                    )
                )
        )

        val themeGroup = Preference.PreferenceGroup(
                title = stringResource(R.string.theme),
                preferenceItems = persistentListOf(
                    Preference.PreferenceItem.ListPreference(
                        icon = painterResource(R.drawable.palette_24px),
                        title = stringResource(R.string.theme),
                        preference = settings.ui.theme,
                        entries = stringArrayResource(R.array.themes_names_values).zip(
                            stringArrayResource(R.array.themes_names)
                        ).associate { it }.toPersistentMap().let { mapping ->
                            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) { // remove monet on android 11 and less
                                mapping.removing("Monet")
                            } else {
                                mapping
                            }
                        },
                        iconProvider = { k, _ ->
                            val theme = modeToTheme(perfToMode(k), CloudStreamPrimaryColor.NORMAL)
                            RoundColor(theme.background)
                        }
                    ),
                    Preference.PreferenceItem.ListPreference(
                        icon = painterResource(R.drawable.colors_24px),
                        title = stringResource(R.string.primary_color_settings),
                        preference = settings.ui.primaryColor,
                        entries = stringArrayResource(R.array.themes_overlay_names_values).zip(
                            stringArrayResource(R.array.themes_overlay_names)
                        ).associate { it }.toPersistentMap().let { mapping ->
                            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) { // remove monet on android 11 and less
                                mapping.removing("Monet").removing("Monet2")
                            } else {
                                mapping
                            }
                        },
                        iconProvider = { k, _ ->
                            val color = perfToColor(k)
                            RoundColor(color.color)
                        }
                    ),
                    Preference.PreferenceItem.ListPreference(
                        icon = painterResource(R.drawable.star_24px),
                        title = stringResource(R.string.rating_format),
                        preference = settings.ui.ratingFormat,
                        entries = stringArrayResource(R.array.RatingFormatData).zip(
                            stringArrayResource(R.array.RatingFormat)
                        ).associate { it }.toPersistentMap()
                    ),
                )
        )

        val presetsGroup = Preference.PreferenceGroup(
                title = "Appearance & Presets",
                preferenceItems = persistentListOf(
                    Preference.PreferenceItem.CustomPreference(
                        title = "Live Theme & Glass Preview",
                        content = {
                            val opacity by settings.ui.glassOpacity.collectAsState()
                            val border by settings.ui.glassBorderIntensity.collectAsState()
                            val radius by settings.ui.glassCornerRadius.collectAsState()
                            val glow by settings.ui.glassAccentGlow.collectAsState()
                            val compact by settings.ui.compactDensity.collectAsState()
                            val borderStyle by settings.ui.cardBorderStyle.collectAsState()
                            val fontScale by settings.ui.appFontScalePercent.collectAsState()
                            val perfMode by settings.ui.performanceMode.collectAsState()
                            val accentGradient by settings.ui.accentGradientEnabled.collectAsState()
                            val accentEndColor by settings.ui.accentGradientEndColor.collectAsState()
                            val hasWallpaper = settings.ui.wallpaperUri.collectAsState().value.isNotBlank()

                            val accentBrush = if (accentGradient) {
                                androidx.compose.ui.graphics.Brush.horizontalGradient(
                                    listOf(
                                        MaterialTheme.colorScheme.primary,
                                        Color(accentEndColor),
                                    )
                                )
                            } else {
                                androidx.compose.ui.graphics.SolidColor(MaterialTheme.colorScheme.primary)
                            }

                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 8.dp)
                                    .clip(RoundedCornerShape(radius.dp))
                                    .background(MaterialTheme.colorScheme.background.copy(alpha = if (hasWallpaper) 0.72f else 1f))
                                    .border(
                                        1.dp,
                                        MaterialTheme.colorScheme.outlineVariant,
                                        RoundedCornerShape(radius.dp)
                                    )
                                    .padding(if (compact) 10.dp else 14.dp),
                                verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 10.dp),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .liquidGlass(shape = GlassCardShape())
                                        .padding(if (compact) 10.dp else 14.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(3.dp),
                                    ) {
                                        Text(
                                            text = "Live Appearance Preview",
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onBackground,
                                        )
                                        Text(
                                            text = "${borderStyle.replaceFirstChar { it.uppercase() }} · ${radius}dp · ${opacity}% · Font ${fontScale}%${if (perfMode) " · Perf" else ""}${if (glow) " · Glow" else ""}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    Box(
                                        modifier = Modifier
                                            .padding(start = 10.dp)
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(brush = accentBrush)
                                            .padding(horizontal = 10.dp, vertical = 5.dp),
                                    ) {
                                        Text(
                                            text = if (accentGradient) "Gradient" else "Accent",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onPrimary,
                                            fontWeight = FontWeight.Bold,
                                        )
                                    }
                                }

                                LazyRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    val presets = listOf(
                                        "default_dark" to "Default Dark",
                                        "midnight_glass" to "Midnight Glass",
                                        "amoled_pure" to "AMOLED Pure",
                                        "warm_paper" to "Warm Paper",
                                    )
                                    items(presets, key = { it.first }) { (id, label) ->
                                        OutlinedButton(
                                            onClick = {
                                                settings.ui.applyAppearancePreset(id)
                                                showToast("Applied $label preset", Toast.LENGTH_SHORT)
                                            },
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                        ) {
                                            Text(label, style = MaterialTheme.typography.labelMedium)
                                        }
                                    }
                                }
                            }
                        }
                    ),
                    Preference.PreferenceItem.TextPreference(
                        icon = painterResource(R.drawable.restore_page_24px),
                        title = "Reset ALL appearance settings to defaults",
                        subtitle = "Restore theme, colors, glass, wallpaper & layout (keeps TTS & reader voice prefs)",
                        onClick = {
                            settings.ui.resetAppearanceToDefaults()
                            showToast("All appearance settings reset", Toast.LENGTH_SHORT)
                        }
                    ),
                )
        )

        val colorsGroup = Preference.PreferenceGroup(
                title = "Colors & Palettes",
                preferenceItems = persistentListOf(
                    Preference.PreferenceItem.SwitchPreference(
                        icon = painterResource(R.drawable.colors_24px),
                        title = "Use custom accent color",
                        subtitle = "Override the preset primary accent tint",
                        preference = settings.ui.customAccentEnabled,
                    ),
                    Preference.PreferenceItem.ColorPreference(
                        icon = painterResource(R.drawable.colors_24px),
                        title = "Custom accent color",
                        subtitle = "Tap to pick a custom accent color",
                        enabled = settings.ui.customAccentEnabled.collectAsState().value,
                        preference = settings.ui.customAccentColor,
                    ),
                    Preference.PreferenceItem.SwitchPreference(
                        icon = painterResource(R.drawable.colors_24px),
                        title = "Accent gradient highlights",
                        subtitle = "Blend primary accent with a secondary highlight color",
                        preference = settings.ui.accentGradientEnabled,
                    ),
                    Preference.PreferenceItem.ColorPreference(
                        icon = painterResource(R.drawable.colors_24px),
                        title = "Accent gradient end color",
                        subtitle = "Tap to pick the secondary gradient color",
                        enabled = settings.ui.accentGradientEnabled.collectAsState().value,
                        preference = settings.ui.accentGradientEndColor,
                    ),
                    Preference.PreferenceItem.SwitchPreference(
                        icon = painterResource(R.drawable.colors_24px),
                        title = "Custom navigation bar selection color",
                        subtitle = "Customize active tab highlight independently of accent",
                        preference = settings.ui.customNavSelectedEnabled,
                    ),
                    Preference.PreferenceItem.ColorPreference(
                        icon = painterResource(R.drawable.colors_24px),
                        title = "Navigation selection color",
                        subtitle = "Tap to pick active tab icon & pill indicator color",
                        enabled = settings.ui.customNavSelectedEnabled.collectAsState().value,
                        preference = settings.ui.customNavSelectedColor,
                    ),
                    Preference.PreferenceItem.SwitchPreference(
                        icon = painterResource(R.drawable.palette_24px),
                        title = "Use custom background color",
                        subtitle = "Override screen canvas background color",
                        preference = settings.ui.customBackgroundEnabled,
                    ),
                    Preference.PreferenceItem.ColorPreference(
                        icon = painterResource(R.drawable.palette_24px),
                        title = "Custom background color",
                        subtitle = "Tap to pick a custom background color",
                        enabled = settings.ui.customBackgroundEnabled.collectAsState().value,
                        preference = settings.ui.customBackgroundColor,
                    ),
                    Preference.PreferenceItem.SwitchPreference(
                        icon = painterResource(R.drawable.palette_24px),
                        title = "Use custom card & surface color",
                        subtitle = "Override card, sheet, and surface container fill",
                        preference = settings.ui.customSurfaceEnabled,
                    ),
                    Preference.PreferenceItem.ColorPreference(
                        icon = painterResource(R.drawable.palette_24px),
                        title = "Custom card & surface color",
                        subtitle = "Tap to pick a custom card surface color",
                        enabled = settings.ui.customSurfaceEnabled.collectAsState().value,
                        preference = settings.ui.customSurfaceColor,
                    ),
                    Preference.PreferenceItem.SwitchPreference(
                        icon = painterResource(R.drawable.article_24px),
                        title = "Use custom text color",
                        subtitle = "Override primary and muted body text colors",
                        preference = settings.ui.customTextEnabled,
                    ),
                    Preference.PreferenceItem.ColorPreference(
                        icon = painterResource(R.drawable.article_24px),
                        title = "Custom text color",
                        subtitle = "Tap to pick a custom text color",
                        enabled = settings.ui.customTextEnabled.collectAsState().value,
                        preference = settings.ui.customTextColor,
                    ),
                    Preference.PreferenceItem.SliderPreference(
                        icon = painterResource(R.drawable.palette_24px),
                        title = "Light theme anti-glare dim (%)",
                        subtitle = "Softens bright white surfaces in light themes",
                        valueRange = 0..25,
                        steps = 0,
                        preference = settings.ui.lightGlareDim,
                    ),
                    Preference.PreferenceItem.TextPreference(
                        icon = painterResource(R.drawable.restore_page_24px),
                        title = "Reset colors to defaults",
                        subtitle = "Clear custom accent, background, surface, text & nav color overrides",
                        onClick = {
                            settings.ui.resetColorsToDefaults()
                            showToast("Color overrides reset", Toast.LENGTH_SHORT)
                        }
                    ),
                )
        )

        val glassGroup = Preference.PreferenceGroup(
                title = "Liquid Glass & Visual Effects",
                preferenceItems = persistentListOf(
                    Preference.PreferenceItem.ListPreference(
                        icon = painterResource(R.drawable.palette_24px),
                        title = "Card border style",
                        preference = settings.ui.cardBorderStyle,
                        entries = persistentMapOf(
                            "none" to "None (Borderless)",
                            "subtle" to "Subtle Glass Edge",
                            "glow" to "Accent Edge Glow",
                            "gradient" to "Accent Gradient Stroke",
                            "neon" to "Crisp Neon Accent",
                        ),
                    ),
                    Preference.PreferenceItem.SliderPreference(
                        icon = painterResource(R.drawable.palette_24px),
                        title = "Liquid Glass opacity (%)",
                        subtitle = "Transparency of cards and floating containers",
                        valueRange = 40..98,
                        steps = 0,
                        preference = settings.ui.glassOpacity,
                    ),
                    Preference.PreferenceItem.SliderPreference(
                        icon = painterResource(R.drawable.palette_24px),
                        title = "Glass border intensity (%)",
                        subtitle = "Edge highlight visibility on glass surfaces",
                        valueRange = 0..40,
                        steps = 0,
                        preference = settings.ui.glassBorderIntensity,
                    ),
                    Preference.PreferenceItem.SliderPreference(
                        icon = painterResource(R.drawable.palette_24px),
                        title = "Card corner radius (dp)",
                        subtitle = "Roundness of glass cards and containers",
                        valueRange = 8..28,
                        steps = 0,
                        preference = settings.ui.glassCornerRadius,
                    ),
                    Preference.PreferenceItem.SwitchPreference(
                        icon = painterResource(R.drawable.colors_24px),
                        title = "Accent glass glow",
                        subtitle = "Add subtle accent sheen to glass edges",
                        preference = settings.ui.glassAccentGlow,
                    ),
                    Preference.PreferenceItem.SwitchPreference(
                        icon = painterResource(R.drawable.colors_24px),
                        title = "Cover aura glow",
                        subtitle = "Soft color aura extracted from novel covers in Library",
                        preference = settings.ui.coverAuraGlow,
                    ),
                    Preference.PreferenceItem.SwitchPreference(
                        icon = painterResource(R.drawable.mobile_arrow_down_24px),
                        title = "Performance mode (60fps)",
                        subtitle = "Simplify glass gradients, aura glows & grid animations for smoother scrolling",
                        preference = settings.ui.performanceMode,
                    ),
                    Preference.PreferenceItem.TextPreference(
                        icon = painterResource(R.drawable.restore_page_24px),
                        title = "Reset glass & effects to defaults",
                        subtitle = "Restore default Liquid Glass opacity, border style, radius & effects",
                        onClick = {
                            settings.ui.resetGlassToDefaults()
                            showToast("Glass & visual effects reset", Toast.LENGTH_SHORT)
                        }
                    ),
                )
        )

        val wallpaperGroup = Preference.PreferenceGroup(
                title = "Wallpaper & Backdrop",
                preferenceItems = persistentListOf(
                    Preference.PreferenceItem.TextPreference(
                        icon = painterResource(R.drawable.palette_24px),
                        title = "Select custom background wallpaper",
                        subtitle = if (settings.ui.wallpaperUri.collectAsState().value.isNotBlank()) {
                            "Custom wallpaper active — tap to replace"
                        } else {
                            "Pick an image to display behind Library, Search, History & Settings"
                        },
                        onClick = {
                            try {
                                wallpaperPicker.launch(arrayOf("image/*"))
                            } catch (t: Throwable) {
                                logError(t)
                                showToast(t.message ?: "Unable to open image picker")
                            }
                        }
                    ),
                    Preference.PreferenceItem.SliderPreference(
                        icon = painterResource(R.drawable.palette_24px),
                        title = "Background blur (Android 12+)",
                        subtitle = "Soften wallpaper behind glass surfaces",
                        valueRange = 0..25,
                        steps = 0,
                        preference = settings.ui.wallpaperBlur,
                    ),
                    Preference.PreferenceItem.SliderPreference(
                        icon = painterResource(R.drawable.palette_24px),
                        title = "Background dim (%)",
                        subtitle = "Darken wallpaper for easier card & text legibility",
                        valueRange = 0..90,
                        steps = 0,
                        preference = settings.ui.wallpaperDim,
                    ),
                    Preference.PreferenceItem.SliderPreference(
                        icon = painterResource(R.drawable.palette_24px),
                        title = "Background vignette (%)",
                        subtitle = "Radial edge shading around screen borders",
                        valueRange = 0..100,
                        steps = 0,
                        preference = settings.ui.wallpaperVignette,
                    ),
                    Preference.PreferenceItem.SliderPreference(
                        icon = painterResource(R.drawable.palette_24px),
                        title = "Film grain texture (%)",
                        subtitle = "Subtle tactile grain overlay over custom wallpaper",
                        valueRange = 0..60,
                        steps = 0,
                        preference = settings.ui.wallpaperGrain,
                    ),
                    Preference.PreferenceItem.TextPreference(
                        icon = painterResource(R.drawable.restore_page_24px),
                        title = "Clear wallpaper & reset backdrop",
                        subtitle = "Remove wallpaper image and reset blur/dim/vignette sliders",
                        onClick = {
                            settings.ui.resetWallpaperToDefaults()
                            showToast("Wallpaper backdrop cleared", Toast.LENGTH_SHORT)
                        }
                    ),
                )
        )

        val layoutGroup = Preference.PreferenceGroup(
                title = "Navigation & Layout",
                preferenceItems = persistentListOf(
                    Preference.PreferenceItem.SliderPreference(
                        icon = painterResource(R.drawable.article_24px),
                        title = "Floating navigation bar width (dp)",
                        subtitle = "420dp uses full screen width; smaller values center a compact pill dock",
                        valueRange = 240..420,
                        steps = 0,
                        preference = settings.ui.navbarWidthDp,
                    ),
                    Preference.PreferenceItem.SliderPreference(
                        icon = painterResource(R.drawable.article_24px),
                        title = "Interface font scale (%)",
                        subtitle = "Scale app UI typography independently of reader font size",
                        valueRange = 85..125,
                        steps = 0,
                        preference = settings.ui.appFontScalePercent,
                    ),
                    Preference.PreferenceItem.SwitchPreference(
                        icon = painterResource(R.drawable.article_24px),
                        title = "Compact layout density",
                        subtitle = "Tighten card padding and spacing",
                        preference = settings.ui.compactDensity,
                    ),
                    Preference.PreferenceItem.SwitchPreference(
                        icon = painterResource(R.drawable.article_24px),
                        title = "Tactile haptic response",
                        subtitle = "Subtle vibration feedback on library long-press & actions",
                        preference = settings.ui.tactileResponse,
                    ),
                    Preference.PreferenceItem.TextPreference(
                        icon = painterResource(R.drawable.restore_page_24px),
                        title = "Reset layout & navigation to defaults",
                        subtitle = "Restore default navbar width, font scale, density & haptics",
                        onClick = {
                            settings.ui.resetLayoutToDefaults()
                            showToast("Layout & navigation reset", Toast.LENGTH_SHORT)
                        }
                    ),
                )
        )

        val appSettingsGroup = Preference.PreferenceGroup(
                title = stringResource(R.string.app_settings),
                preferenceItems = persistentListOf(
                    Preference.PreferenceItem.TextPreference(
                        icon = painterResource(R.drawable.mobile_arrow_down_24px),
                        title = stringResource(R.string.check_for_update),
                        subtitle = BuildConfig.VERSION_NAME,
                        onClick = {
                            // Todo refactor
                            scope.launch {
                                withContext(Dispatchers.IO) {
                                    if (true != activity?.runAutoUpdate(false)) {
                                        showToast(R.string.no_update_found, Toast.LENGTH_SHORT)
                                    }
                                }
                            }
                        }
                    ),
                    Preference.PreferenceItem.SwitchPreference(
                        icon = painterResource(R.drawable.notifications_active_24px),
                        title = stringResource(R.string.show_app_updates),
                        subtitle = stringResource(R.string.show_app_updates_desc),
                        preference = settings.download.autoUpdate,
                    ),
                    Preference.PreferenceItem.SwitchPreference(
                        icon = painterResource(R.drawable.notifications_active_24px),
                        title = stringResource(R.string.dont_disturb_updates),
                        subtitle = stringResource(R.string.dont_disturb_updates_desc),
                        preference = settings.updates.dontDisturbUpdates,
                    ),
                    Preference.PreferenceItem.TextPreference(
                        icon = painterResource(R.drawable.save_as_24px),
                        title = stringResource(R.string.backup_settings),
                        subtitle = null,
                        onClick = {
                            scope.launch {
                                BackupUtils.createBackupFile(context, activity)
                                    .onFailure { error ->
                                        logError(error)
                                        if (error.message != null) {
                                            showToast(
                                                txt(
                                                    R.string.backup_failed_error_format,
                                                    error.message
                                                ),
                                                Toast.LENGTH_LONG
                                            )
                                        } else {
                                            showToast(
                                                R.string.backup_failed,
                                                Toast.LENGTH_LONG
                                            )
                                        }
                                    }
                                    .onSuccess { location ->
                                        showToast(
                                            txt(R.string.backup_success, location),
                                            Toast.LENGTH_LONG
                                        )
                                    }
                            }
                        }
                    ),
                    Preference.PreferenceItem.TextPreference(
                        icon = painterResource(R.drawable.restore_page_24px),
                        title = stringResource(R.string.restore_settings),
                        onClick = {
                            try {
                                restoreFileSelector.launch(
                                    arrayOf(
                                        "text/plain",
                                        "text/str",
                                        "text/x-unknown",
                                        "application/json",
                                        "unknown/unknown",
                                        "content/unknown",
                                    )
                                )
                            } catch (t: Throwable) {
                                logError(t)
                                showToast(t.message)
                            }
                        }
                    ),
                )
            )

        val readerGroup = Preference.PreferenceGroup(
                title = stringResource(R.string.reader_settings),
                preferenceItems = persistentListOf(
                    Preference.PreferenceItem.SwitchPreference(
                        icon = painterResource(R.drawable.ic_baseline_menu_book_24),
                        title = stringResource(R.string.external_reader),
                        subtitle = stringResource(R.string.external_reader_desc),
                        preference = settings.reader.externalReader,
                    ),
                    Preference.PreferenceItem.SwitchPreference(
                        icon = painterResource(R.drawable.article_24px),
                        title = stringResource(R.string.show_authors_notes),
                        preference = settings.reader.authorNotes,
                    ),
                    Preference.PreferenceItem.SwitchPreference(
                        icon = painterResource(R.drawable.article_24px),
                        title = "Reader cleaner mode",
                        subtitle = "Strip promo banners, ads, and stray navigation links from chapters",
                        preference = settings.reader.cleanerMode,
                    ),
                    Preference.PreferenceItem.ListPreference(
                        icon = painterResource(R.drawable.ic_baseline_volume_up_24),
                        title = stringResource(R.string.tts_scroll_mode),
                        subtitleProvider = { v, e ->
                            "${e[v].orEmpty()} · ${stringResource(R.string.tts_scroll_mode_desc)}"
                        },
                        preference = settings.reader.ttsScrollMode,
                        entries = persistentMapOf(
                            com.lagradost.quicknovel.TtsScrollMode.CLASSIC_TOP.prefValue to
                                stringResource(R.string.tts_scroll_classic_top),
                            com.lagradost.quicknovel.TtsScrollMode.STICKY_LOCK.prefValue to
                                stringResource(R.string.tts_scroll_sticky_lock),
                            com.lagradost.quicknovel.TtsScrollMode.MANUAL.prefValue to
                                stringResource(R.string.tts_scroll_manual),
                        ),
                        onValueChanged = { value ->
                            com.lagradost.quicknovel.BaseApplication.setKey(
                                com.lagradost.quicknovel.EPUB_TTS_SCROLL_MODE,
                                value,
                            )
                            com.lagradost.quicknovel.BaseApplication.setKey(
                                com.lagradost.quicknovel.EPUB_TTS_LOCK,
                                value != com.lagradost.quicknovel.TtsScrollMode.MANUAL.prefValue,
                            )
                            true
                        },
                    ),
                    Preference.PreferenceItem.ListPreference(
                        icon = painterResource(R.drawable.translate_24px),
                        title = stringResource(R.string.translation_engine_mode),
                        preference = settings.reader.translationEngineMode,
                        entries = persistentMapOf(
                            com.lagradost.quicknovel.util.translation.models.TranslationEngineMode.ORIGINAL.prefValue to
                                stringResource(R.string.translation_engine_original),
                            com.lagradost.quicknovel.util.translation.models.TranslationEngineMode.IMPROVED.prefValue to
                                stringResource(R.string.translation_engine_improved),
                        ),
                    ),
                    // Removed as the actual bloat filtering is shit and not very useful,
                    // but can increase the time too much
                    /*Preference.PreferenceItem.SwitchPreference(
                        icon = painterResource(R.drawable.ic_baseline_edit_24),
                        title = stringResource(R.string.remove_bloat),
                        subtitle = stringResource(R.string.remove_bloat_desc),
                        pref = store.getBoolean(
                            stringResource(R.string.remove_external_key),
                            true,
                        ),
                    ),*/
                )
            )

        val storageGroup = Preference.PreferenceGroup(
                title = "Storage Locations",
                preferenceItems = persistentListOf(
                    downloads,
                    backup,
                    logcat,
                )
            )

        val infoGroup = Preference.PreferenceGroup(
                title = stringResource(R.string.info),
                preferenceItems = persistentListOf(
                    Preference.PreferenceItem.CustomPreference(
                        title = stringResource(R.string.show_log_cat),
                        content = {
                            var showDialog by remember { mutableStateOf(false) }
                            TextPreferenceWidget(
                                title = stringResource(R.string.show_log_cat),
                                subtitle = null,
                                icon = painterResource(R.drawable.article_24px),
                                onPreferenceClick = {
                                    showDialog = true
                                },
                            )
                            if (showDialog) {
                                LogcatDialog {
                                    showDialog = false
                                }
                            }
                        }
                    ),
                    Preference.PreferenceItem.TextPreference(
                        icon = painterResource(R.drawable.ic_github_logo),
                        title = "Github",
                        subtitle = "https://github.com/LagradOst/QuickNovel",
                        onClick = {
                            openInBrowser("https://github.com/LagradOst/QuickNovel")
                        }
                    ),
                    Preference.PreferenceItem.TextPreference(
                        icon = painterResource(R.drawable.cs3_cloud),
                        title = "Anime and Movie app by the same devs",
                        subtitle = "https://github.com/recloudstream/cloudstream",
                        onClick = {
                            openInBrowser("https://github.com/recloudstream/cloudstream")
                        }
                    ),
                    Preference.PreferenceItem.TextPreference(
                        icon = painterResource(R.drawable.ic_baseline_discord_24),
                        title = "Join Discord",
                        subtitle = "https://discord.gg/5Hus6fM",
                        onClick = {
                            openInBrowser("https://discord.gg/5Hus6fM")
                        }
                    ),
                )
            )

        return mapOf(
            SettingCategory.Appearance to persistentListOf(
                themeGroup,
                presetsGroup,
                colorsGroup,
                glassGroup,
                wallpaperGroup,
                layoutGroup,
            ),
            SettingCategory.Reader to persistentListOf(readerGroup),
            SettingCategory.Sources to persistentListOf(sourcesGroup, extensionsGroup),
            SettingCategory.Storage to persistentListOf(storageGroup),
            SettingCategory.BackupAndUpdates to persistentListOf(languageGroup, appSettingsGroup),
            SettingCategory.Advanced to persistentListOf(infoGroup),
        )
    }
}

@Composable
private fun SettingCategoryCard(
    category: SettingCategory,
    itemCount: Int,
    onClick: () -> Unit,
) {
    val glassStyle = LocalGlassStyle.current
    val compact = glassStyle.compactDensity
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .liquidGlass(shape = GlassCardShape())
            .clickable(onClick = onClick),
        color = Color.Transparent,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = if (compact) 12.dp else 15.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(if (compact) 40.dp else 44.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f))
                    .border(
                        width = 1.dp,
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.28f),
                        shape = RoundedCornerShape(14.dp),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(category.iconRes),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp),
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text = category.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = category.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "$itemCount settings",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            Icon(
                painter = painterResource(R.drawable.arrow_back_24px),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .size(20.dp)
                    .graphicsLayer { rotationZ = 180f },
            )
        }
    }
}


@Composable
fun LogcatDialog(dismiss: () -> Unit) {

    val list = remember { mutableStateOf(persistentListOf<LogcatItem>()) }
    LaunchedEffect(dismiss) {
        try {
            // https://developer.android.com/studio/command-line/logcat
            val process = Runtime.getRuntime().exec("logcat --binary -d")
            val items = arrayListOf<LogcatItem>()
            LogcatBinaryParser(process.inputStream).use { parser ->
                while (true) {
                    val item = parser.parseItem() ?: break
                    items.add(item)
                }
            }

            list.value = items.toPersistentList()
        } catch (e: Exception) {
            logError(e) // kinda ironic
        }
    }

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val crashReport = remember { CrashLog.latestReport(context)?.readText().orEmpty() }
    AlertDialog(
        containerColor = MaterialTheme.colorScheme.background,
        onDismissRequest = dismiss,
        title = {
            Text(text = stringResource(R.string.log_cat))
        },
        text = {
            LazyColumn {
                if (crashReport.isNotBlank()) {
                    item {
                        Text(
                            text = "Saved crash report (copy this when reporting a reader crash):\\n\\n$crashReport",
                            color = MaterialTheme.colorScheme.onBackground,
                        )
                    }
                }
                items(items = list.value) { item ->
                    LogcatItem(item)
                }
            }
        },
        confirmButton = {
            WhiteButton(
                text = stringResource(R.string.save),
                onClick = {
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            try {
                                val date = SimpleDateFormat(
                                    "yyyy_MM_dd_HH_mm",
                                    Locale.getDefault()
                                ).format(
                                    Date(System.currentTimeMillis())
                                )

                                val file = FileHelper.logcat.createFile(context, "logcat_${date}")
                                    ?: throw ErrorLoadingException("Unable to create file")
                                val stream = file.openOutputStream(append = false)
                                    ?: throw ErrorLoadingException("Unable to create stream")

                                stream.bufferedWriter()
                                    .use { writer ->
                                        list.value.forEach {
                                            writer.write(it.toString())
                                            writer.write("\n\n")
                                        }
                                    }
                                dismiss()
                                showToast(
                                    txt(
                                        R.string.logcat_success,
                                        file.absolutePath ?: file.uri.toString()
                                    ),
                                    Toast.LENGTH_LONG
                                )
                            } catch (t: Throwable) {
                                logError(t)
                                showToast(t.message)
                            }
                        }
                    }
                }
            )
            if (crashReport.isNotBlank()) {
                WhiteButton(
                    text = "Copy crash report",
                    onClick = {
                        clipboardHelper(txt("QuickNovel crash report"), crashReport)
                    }
                )
            }
            WhiteButton(
                text = stringResource(R.string.copylog),
                onClick = {
                    clipboardHelper(
                        txt("Logcat"),
                        list.value.joinToString(separator = "\n\n") { it.toString() }
                    )
                }
            )
            WhiteButton(
                text = stringResource(R.string.clear),
                onClick = {
                    try {
                        Runtime.getRuntime().exec("logcat -c")
                    } catch (t: Throwable) {
                        logError(t)
                    }
                    dismiss()
                }
            )
        },
        dismissButton = {
            BlackButton(
                text = stringResource(R.string.close),
                onClick = dismiss,
            )
        },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    )
}


@Composable
fun LogcatItem(item: LogcatItem) {
    val color = when (item.level) {
        LogcatLevel.Fatal -> Color.Magenta
        LogcatLevel.Error -> Color.Red
        LogcatLevel.Warning -> Color.Yellow
        LogcatLevel.Info -> Color.White
        LogcatLevel.Debug -> Color.Green
        LogcatLevel.Verbose -> Color.Gray
        null -> Color.Transparent
    }

    Row(modifier = Modifier.fillMaxWidth()) {
        item.level?.identifier?.let { value ->
            Text(
                value,
                modifier = Modifier
                    .padding(2.dp)
                    .rounded()
                    .background(MaterialTheme.colorScheme.onBackground)
                    .padding(4.dp),
                color = MaterialTheme.colorScheme.surfaceVariant
            )
        }
        Text(
            item.date.toHumanReadable(),
            modifier = Modifier
                .padding(2.dp)
                .rounded()
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .padding(4.dp),
            color = MaterialTheme.colorScheme.onBackground
        )
        Text(
            item.tag,
            modifier = Modifier
                .padding(2.dp)
                .rounded()
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .padding(4.dp),
            color = MaterialTheme.colorScheme.onBackground
        )
    }
    Row(
        modifier = Modifier
            .height(IntrinsicSize.Min)
            .fillMaxWidth()
            .clickable(
                onClick = {
                    clipboardHelper(txt("Logcat"), item.toString())
                })
            .rounded()
            .padding(5.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .width(4.dp)
                .circle()
                .background(color)
        )
        Spacer(modifier = Modifier.width(5.dp))
        Text(
            item.message,
            color = MaterialTheme.colorScheme.onBackground,
            fontSize = 14.sp,
            lineHeight = 15.sp,
        )
    }
}

@Composable
fun RoundColor(color: Color) {
    Box(
        modifier = Modifier
            .padding(start = 15.dp)
            .size(20.dp)
            .border(
                width = 1.5.dp,
                shape = CircleShape,
                color = MaterialTheme.colorScheme.onBackground
            )
            .background(color, CircleShape)
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ExtensionsManagerDialog(
    officialAdded: Boolean,
    extensionRepositories: List<String>,
    extensionListings: List<com.lagradost.quicknovel.extensions.ExtensionListing>,
    filteredExtensionListings: List<com.lagradost.quicknovel.extensions.ExtensionListing>,
    installedExtensions: List<InstalledExtension>,
    outdatedUpdatesById: Map<String, com.lagradost.quicknovel.extensions.ExtensionListing>,
    updatingAllExtensions: Boolean,
    availableLanguages: List<String>,
    selectedLanguageFilter: String,
    onSelectLanguageFilter: (String) -> Unit,
    extensionSearchQuery: String,
    onExtensionSearchQueryChange: (String) -> Unit,
    repositoryUrlInput: String,
    onRepositoryUrlInputChange: (String) -> Unit,
    repositoryStatus: String,
    repositoryRefreshing: Boolean,
    onAddOfficialRepo: () -> Unit,
    onAddCustomRepo: () -> Unit,
    onRemoveRepo: (String) -> Unit,
    onRefreshCatalog: () -> Unit,
    onInstallExtension: (com.lagradost.quicknovel.extensions.ExtensionListing) -> Unit,
    onUpdateAllExtensions: () -> Unit,
    onOpenExtensionSettings: (InstalledExtension) -> Unit,
    onUninstallExtension: (InstalledExtension) -> Unit,
    onDismiss: () -> Unit,
) {
    var selectedTab by remember {
        mutableIntStateOf(
            when {
                extensionRepositories.isEmpty() -> 2
                installedExtensions.isNotEmpty() -> 1
                else -> 0
            }
        )
    }
    val outdatedCount = outdatedUpdatesById.size

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Scaffold(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
            topBar = {
                Column {
                    TopAppBar(
                        title = {
                            Text(
                                text = "Extensions",
                                fontWeight = FontWeight.SemiBold,
                            )
                        },
                        navigationIcon = {
                            IconButton(onClick = onDismiss) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_baseline_arrow_back_24),
                                    contentDescription = stringResource(R.string.close),
                                )
                            }
                        },
                        actions = {
                            IconButton(
                                onClick = onRefreshCatalog,
                                enabled = !repositoryRefreshing && !updatingAllExtensions && extensionRepositories.isNotEmpty(),
                            ) {
                                if (repositoryRefreshing || updatingAllExtensions) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(20.dp),
                                        strokeWidth = 2.dp,
                                    )
                                } else {
                                    Icon(
                                        painter = painterResource(R.drawable.refresh),
                                        contentDescription = "Refresh repositories",
                                    )
                                }
                            }
                        },
                    )
                    PrimaryTabRow(selectedTabIndex = selectedTab) {
                        Tab(
                            selected = selectedTab == 0,
                            onClick = { selectedTab = 0 },
                            text = {
                                Text(
                                    text = "Browse (${filteredExtensionListings.size})",
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                        )
                        Tab(
                            selected = selectedTab == 1,
                            onClick = { selectedTab = 1 },
                            text = {
                                Text(
                                    text = if (outdatedCount > 0) {
                                        "Installed (${installedExtensions.size} · ${outdatedCount}↑)"
                                    } else {
                                        "Installed (${installedExtensions.size})"
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                        )
                        Tab(
                            selected = selectedTab == 2,
                            onClick = { selectedTab = 2 },
                            text = {
                                Text(
                                    text = "Repos (${extensionRepositories.size})",
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                        )
                    }
                    if (repositoryRefreshing || updatingAllExtensions) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                    if (repositoryStatus.isNotBlank()) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = repositoryStatus,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            },
        ) { innerPadding ->
            when (selectedTab) {
                0 -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding),
                    ) {
                        if (outdatedCount > 0) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 6.dp)
                                    .liquidGlass(shape = RoundedCornerShape(16.dp))
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "Updates available ($outdatedCount)",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.weight(1f),
                                )
                                Button(
                                    onClick = onUpdateAllExtensions,
                                    enabled = !repositoryRefreshing && !updatingAllExtensions,
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                ) {
                                    Text(if (updatingAllExtensions) "Updating…" else "Update All ($outdatedCount)")
                                }
                            }
                        }
                        OutlinedTextField(
                            value = extensionSearchQuery,
                            onValueChange = onExtensionSearchQueryChange,
                            label = { Text("Search name, site, ID or language") },
                            leadingIcon = {
                                Icon(
                                    painter = painterResource(R.drawable.search_icon),
                                    contentDescription = null,
                                    modifier = Modifier.size(20.dp),
                                )
                            },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                        if (availableLanguages.size > 1) {
                            LazyRow(
                                modifier = Modifier.fillMaxWidth(),
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 2.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                items(availableLanguages) { language ->
                                    FilterChip(
                                        selected = selectedLanguageFilter == language,
                                        onClick = { onSelectLanguageFilter(language) },
                                        label = { Text(language) },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                        ),
                                    )
                                }
                            }
                        }
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            if (extensionRepositories.isEmpty()) {
                                item {
                                    Surface(
                                        shape = RoundedCornerShape(18.dp),
                                        color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.85f),
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(18.dp),
                                            verticalArrangement = Arrangement.spacedBy(10.dp),
                                        ) {
                                            Text(
                                                "No extension repositories configured",
                                                style = MaterialTheme.typography.titleMedium,
                                            )
                                            Text(
                                                "Add the official LNReader repository or a custom plugins.min.json URL to browse extensions.",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                            if (!officialAdded) {
                                                Button(
                                                    onClick = onAddOfficialRepo,
                                                    enabled = !repositoryRefreshing,
                                                    modifier = Modifier.fillMaxWidth(),
                                                ) {
                                                    Text("Add Official LNReader Repo (370+ sources)")
                                                }
                                            }
                                            OutlinedButton(
                                                onClick = { selectedTab = 2 },
                                                modifier = Modifier.fillMaxWidth(),
                                            ) {
                                                Text("Manage Repositories")
                                            }
                                        }
                                    }
                                }
                            }
                            items(filteredExtensionListings, key = { "${it.repositoryUrl}:${it.id}" }) { entry ->
                                val installed = installedExtensions.firstOrNull { it.id == entry.id }
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.82f),
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(14.dp),
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        com.lagradost.quicknovel.ui.common.ProviderIcon(
                                            iconId = R.drawable.extension_24px,
                                            iconUrl = entry.iconUrl,
                                            contentDescription = entry.name,
                                            containerSize = 40.dp,
                                            iconSize = 26.dp,
                                            cornerRadius = 11.dp,
                                        )
                                        Column(
                                            modifier = Modifier.weight(1f),
                                            verticalArrangement = Arrangement.spacedBy(3.dp),
                                        ) {
                                            Text(
                                                text = entry.name,
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.SemiBold,
                                            )
                                            Text(
                                                text = "${entry.language} · v${entry.version} · ${entry.site}",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        Button(
                                            onClick = { onInstallExtension(entry) },
                                            enabled = !repositoryRefreshing && !updatingAllExtensions,
                                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                                        ) {
                                            Text(
                                                text = when {
                                                    installed == null -> "Install"
                                                    installed.version != entry.version -> "Update"
                                                    else -> "Reinstall"
                                                },
                                                maxLines = 1,
                                                softWrap = false,
                                            )
                                        }
                                    }
                                }
                            }
                            if (filteredExtensionListings.isEmpty() && extensionListings.isNotEmpty()) {
                                item {
                                    Text(
                                        "No extensions match this filter.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(vertical = 12.dp),
                                    )
                                }
                            }
                        }
                    }
                }

                1 -> {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding),
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (outdatedCount > 0) {
                            item {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .liquidGlass(shape = RoundedCornerShape(16.dp))
                                        .padding(14.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .weight(1f)
                                            .padding(end = 10.dp),
                                        verticalArrangement = Arrangement.spacedBy(2.dp),
                                    ) {
                                        Text(
                                            text = "Updates available ($outdatedCount)",
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                        Text(
                                            text = "Newer LNReader plugin versions are ready.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    Button(
                                        onClick = onUpdateAllExtensions,
                                        enabled = !repositoryRefreshing && !updatingAllExtensions,
                                    ) {
                                        Text(if (updatingAllExtensions) "Updating…" else "Update All ($outdatedCount)")
                                    }
                                }
                            }
                        }
                        if (installedExtensions.isEmpty()) {
                            item {
                                Surface(
                                    shape = RoundedCornerShape(18.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.85f),
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Column(
                                        modifier = Modifier.padding(18.dp),
                                        verticalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        Text(
                                            "No extensions installed",
                                            style = MaterialTheme.typography.titleMedium,
                                        )
                                        Text(
                                            "Browse available repositories to install LNReader sources.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                        Button(onClick = { selectedTab = 0 }) {
                                            Text("Browse Extensions")
                                        }
                                    }
                                }
                            }
                        }
                        items(installedExtensions, key = { "installed:${it.id}" }) { installed ->
                            val updateEntry = outdatedUpdatesById[installed.id]
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.82f),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        com.lagradost.quicknovel.ui.common.ProviderIcon(
                                            iconId = R.drawable.extension_24px,
                                            iconUrl = com.lagradost.quicknovel.extensions.resolveExtensionIconUrl(installed),
                                            contentDescription = installed.name,
                                            containerSize = 40.dp,
                                            iconSize = 26.dp,
                                            cornerRadius = 11.dp,
                                        )
                                        Column(
                                            modifier = Modifier.weight(1f),
                                            verticalArrangement = Arrangement.spacedBy(2.dp),
                                        ) {
                                            Text(
                                                text = installed.name,
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.SemiBold,
                                            )
                                            Text(
                                                text = buildString {
                                                    append("${installed.language} · v${installed.version}")
                                                    if (updateEntry != null) {
                                                        append(" → v${updateEntry.version}")
                                                    }
                                                    append(" · ${installed.site}")
                                                },
                                                style = MaterialTheme.typography.bodySmall,
                                                color = if (updateEntry != null) {
                                                    MaterialTheme.colorScheme.primary
                                                } else {
                                                    MaterialTheme.colorScheme.onSurfaceVariant
                                                },
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.End,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        if (updateEntry != null) {
                                            Button(
                                                onClick = { onInstallExtension(updateEntry) },
                                                enabled = !repositoryRefreshing && !updatingAllExtensions,
                                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                                modifier = Modifier.padding(end = 8.dp),
                                            ) {
                                                Text("Update")
                                            }
                                        }
                                        if (installed.hasSettings) {
                                            OutlinedButton(
                                                onClick = { onOpenExtensionSettings(installed) },
                                                modifier = Modifier.padding(end = 8.dp),
                                            ) {
                                                Text("Settings")
                                            }
                                        }
                                        TextButton(onClick = { onUninstallExtension(installed) }) {
                                            Text("Uninstall")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                else -> {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding),
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        item {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.errorContainer,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = "Security: extension JavaScript runs inside the app process. Install only extensions from repositories you trust.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier.padding(12.dp),
                                )
                            }
                        }
                        if (!officialAdded) {
                            item {
                                Button(
                                    onClick = onAddOfficialRepo,
                                    enabled = !repositoryRefreshing,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text("Add Official LNReader Repo (370+ sources)")
                                }
                            }
                        }
                        item {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.85f),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Text(
                                        text = "Add repository",
                                        style = MaterialTheme.typography.titleSmall,
                                    )
                                    OutlinedTextField(
                                        value = repositoryUrlInput,
                                        onValueChange = onRepositoryUrlInputChange,
                                        label = { Text("Repository manifest URL (plugins.min.json)") },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Button(
                                            onClick = onAddCustomRepo,
                                            enabled = repositoryUrlInput.isNotBlank() && !repositoryRefreshing,
                                            modifier = Modifier.weight(1f),
                                        ) {
                                            Text("Add URL")
                                        }
                                        OutlinedButton(
                                            onClick = onRefreshCatalog,
                                            enabled = !repositoryRefreshing && extensionRepositories.isNotEmpty(),
                                            modifier = Modifier.weight(1f),
                                        ) {
                                            Text(if (repositoryRefreshing) "Refreshing…" else "Refresh")
                                        }
                                    }
                                }
                            }
                        }
                        items(extensionRepositories) { repository ->
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.82f),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = repository,
                                        modifier = Modifier
                                            .weight(1f)
                                            .padding(end = 8.dp),
                                        style = MaterialTheme.typography.bodySmall,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    IconButton(onClick = { onRemoveRepo(repository) }) {
                                        Icon(
                                            painter = painterResource(R.drawable.delete_24px),
                                            contentDescription = "Remove repository",
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@PreviewLightDark
@Composable
private fun SettingScreenPreview() {
    CloudStreamPreviewTheme {
        SettingScreen.Content()

    }
}