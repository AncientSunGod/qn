package com.lagradost.quicknovel.ui.download

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lagradost.cloudstream4.AppSettings
import com.lagradost.cloudstream4.state.ActionHandler
import com.lagradost.cloudstream4.state.DebounceQuery
import com.lagradost.cloudstream4.state.DefaultStateContainer
import com.lagradost.cloudstream4.state.StateContainer
import com.lagradost.quicknovel.BaseApplication.Companion.getKey
import com.lagradost.quicknovel.BaseApplication.Companion.getKeys
import com.lagradost.quicknovel.BaseApplication.Companion.removeKey
import com.lagradost.quicknovel.BaseApplication.Companion.setKey
import com.lagradost.quicknovel.BookDownloader2
import com.lagradost.quicknovel.BookDownloader2Helper.IMPORT_SOURCE_PDF
import com.lagradost.quicknovel.DOWNLOAD_SETTINGS
import com.lagradost.quicknovel.LIBRARY_CATEGORIES_ORDER
import com.lagradost.quicknovel.LIBRARY_CATEGORY_ASSIGNMENTS
import com.lagradost.quicknovel.LIBRARY_CUSTOM_CATEGORIES
import com.lagradost.quicknovel.RESULT_BOOKMARK
import com.lagradost.quicknovel.RESULT_BOOKMARK_STATE
import com.lagradost.quicknovel.downloader.BookAction
import com.lagradost.quicknovel.downloader.BookDownloadListPayload
import com.lagradost.quicknovel.downloader.BookDownloadPackage
import com.lagradost.quicknovel.downloader.BookDownloadPayload
import com.lagradost.quicknovel.downloader.BookDownloadStatus
import com.lagradost.quicknovel.downloader.BookDownloader
import com.lagradost.quicknovel.downloader.BookNotifications
import com.lagradost.quicknovel.downloader.BookReader
import com.lagradost.quicknovel.downloader.BookRefreshListPayload
import com.lagradost.quicknovel.downloader.BookState
import com.lagradost.quicknovel.downloader.BookState.setupMutex
import com.lagradost.quicknovel.downloader.BookStateChanged
import com.lagradost.quicknovel.ui.ReadType
import com.lagradost.quicknovel.ui.common.ImmutableSearchList
import com.lagradost.quicknovel.ui.common.ImmutableSearchResponse
import com.lagradost.quicknovel.ui.common.SearchResponseAction
import com.lagradost.quicknovel.ui.common.SearchResponseOperation
import com.lagradost.quicknovel.ui.common.SortingMethodType
import com.lagradost.quicknovel.ui.result.ResultViewModel2
import com.lagradost.quicknovel.util.ResultCached
import kotlinx.collections.immutable.PersistentList
import kotlinx.collections.immutable.PersistentMap
import kotlinx.collections.immutable.PersistentSet
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.persistentSetOf
import kotlinx.collections.immutable.toPersistentList
import kotlinx.collections.immutable.toPersistentMap
import kotlinx.collections.immutable.toPersistentSet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

const val LAST_ACCES_SORT = 7
const val REVERSE_LAST_ACCES_SORT = 8
const val CHAPTER_SORT = 11
const val REVERSE_CHAPTER_SORT = 12

@Immutable
data class DownloadPageState(
    val query: String = "",
    val categories: PersistentList<LibraryCategory> = LibraryCategoryDefaults.allSystemCategories.toPersistentList(),
    val categoryAssignments: PersistentMap<Int, PersistentSet<Int>> = persistentMapOf(),
    val pages: PersistentList<ImmutableSearchList> = persistentListOf(),
    val downloadSortingMethod: SortingMethodType = SortingMethodType.Default,
    val bookmarkSortingMethod: SortingMethodType = SortingMethodType.Default,
    val quickFilter: LibraryQuickFilter = LibraryQuickFilter.All,
    val sourceFilter: String? = null,
    val availableSources: PersistentList<String> = persistentListOf(),
    val selectionMode: Boolean = false,
    val selectedIds: PersistentSet<Int> = persistentSetOf(),
    val activePage: Int = 0,
    /** null -> not shown */
    val dialog: DownloadDialog? = null,
)

@Immutable
sealed class DownloadDialog {
    object SortDownloads : DownloadDialog()
    object SortBookmarks : DownloadDialog()
    data class DeleteItem(val item: ImmutableSearchResponse) : DownloadDialog()
    data class DeleteBookmark(val item: ImmutableSearchResponse) : DownloadDialog()
    object ManageCategories : DownloadDialog()
    data class AssignCategories(val novelIds: List<Int>) : DownloadDialog()
    data class BatchSetStatus(val novelIds: List<Int>) : DownloadDialog()
    data class BatchDeleteConfirm(val novelIds: List<Int>) : DownloadDialog()
}

@Immutable
sealed class DownloadPageAction {
    object Refresh : DownloadPageAction()
    data class Search(val query: String) : DownloadPageAction()
    data class ResultAction(val action: SearchResponseAction) : DownloadPageAction()
    object ShowSorting : DownloadPageAction()
    object DismissDialog : DownloadPageAction()
    data class SelectSortingMethod(
        val downloadSortingMethod: SortingMethodType? = null,
        val regularSortingMethod: SortingMethodType? = null
    ) : DownloadPageAction()

    data class SelectPage(val page: Int) : DownloadPageAction()
    object CycleDisplayMode : DownloadPageAction()
    data class SetQuickFilter(val filter: LibraryQuickFilter) : DownloadPageAction()
    data class SetSourceFilter(val apiName: String?) : DownloadPageAction()
    data class EnterSelectionMode(val initialId: Int? = null) : DownloadPageAction()
    object ExitSelectionMode : DownloadPageAction()
    data class ToggleSelectItem(val id: Int) : DownloadPageAction()
    object SelectAllOnCurrentPage : DownloadPageAction()
    object ShowManageCategories : DownloadPageAction()
    data class AddCategory(val name: String) : DownloadPageAction()
    data class RenameCategory(val id: Int, val name: String) : DownloadPageAction()
    data class DeleteCategory(val id: Int) : DownloadPageAction()
    data class MoveCategory(val id: Int, val delta: Int) : DownloadPageAction()
    data class ShowAssignCategories(val novelIds: List<Int>) : DownloadPageAction()
    data class SetCategoryAssignment(
        val novelIds: List<Int>,
        val categoryId: Int,
        val assigned: Boolean,
    ) : DownloadPageAction()

    data class ShowBatchSetStatus(val novelIds: List<Int>) : DownloadPageAction()
    data class BatchSetStatus(val novelIds: List<Int>, val readType: ReadType) : DownloadPageAction()
    data class BatchRefreshDownloads(val novelIds: List<Int>) : DownloadPageAction()
    data class AskBatchDelete(val novelIds: List<Int>) : DownloadPageAction()
    data class ConfirmBatchDelete(val novelIds: List<Int>) : DownloadPageAction()
}

class DownloadViewModel2(
    val appSettings: AppSettings
) : ViewModel(), ActionHandler<DownloadPageAction>,
    StateContainer<DownloadPageState> by DefaultStateContainer(DownloadPageState()) {
    companion object {
        val readList = persistentListOf(
            ReadType.READING,
            ReadType.ON_HOLD,
            ReadType.PLAN_TO_READ,
            ReadType.COMPLETED,
            ReadType.DROPPED,
        )
    }

    private val searchPipe = DebounceQuery()
    private val stateMutex = kotlinx.coroutines.sync.Mutex()
    private var downloadsMap: Map<Int, ImmutableSearchResponse> = emptyMap()
    private var bookmarkMaps: MutableMap<Int, MutableMap<Int, ImmutableSearchResponse>> = hashMapOf()
    private var categoryAssignmentsMap: Map<Int, Set<Int>> = emptyMap()

    override fun onAction(action: DownloadPageAction) {
        when (action) {
            is DownloadPageAction.Refresh -> {
                viewModelScope.launch {
                    val page = state.value.activePage
                    if (page == 0) {
                        refreshDownloads()
                    } else {
                        refreshPage(page)
                    }
                }
            }

            is DownloadPageAction.Search -> {
                viewModelScope.launch {
                    searchPipe.emit(action.query)
                }
            }

            is DownloadPageAction.ResultAction -> {
                resultAction(action.action)
            }

            DownloadPageAction.ShowSorting -> {
                updateState {
                    copy(
                        dialog = if (activePage == 0) {
                            DownloadDialog.SortDownloads
                        } else {
                            DownloadDialog.SortBookmarks
                        }
                    )
                }
            }

            is DownloadPageAction.SelectPage -> {
                val bounded = action.page.coerceIn(0, (state.value.categories.size - 1).coerceAtLeast(0))
                appSettings.downloads.currentPage.set(bounded)
                updateState {
                    copy(activePage = bounded)
                }
            }

            DownloadPageAction.DismissDialog -> {
                updateState {
                    copy(dialog = null)
                }
            }

            is DownloadPageAction.SelectSortingMethod -> {
                viewModelScope.launch {
                    val newBookmarkSortingMethod =
                        action.regularSortingMethod ?: state.value.bookmarkSortingMethod
                    val newDownloadSortingMethod =
                        action.downloadSortingMethod ?: state.value.downloadSortingMethod

                    appSettings.downloads.downloadSortingMethod.set(newDownloadSortingMethod)
                    appSettings.downloads.bookmarkSortingMethod.set(newBookmarkSortingMethod)

                    updateState {
                        copy(
                            downloadSortingMethod = newDownloadSortingMethod,
                            bookmarkSortingMethod = newBookmarkSortingMethod,
                        )
                    }
                    rebuildPagesLocked()
                }
            }

            DownloadPageAction.CycleDisplayMode -> {
                val current = LibraryDisplayMode.from(appSettings.downloads.displayMode.get())
                val next = current.next()
                appSettings.downloads.displayMode.set(next.id)
                appSettings.downloads.isRow.set(next == LibraryDisplayMode.List)
            }

            is DownloadPageAction.SetQuickFilter -> {
                appSettings.downloads.quickFilter.set(action.filter.id)
                viewModelScope.launch {
                    updateState { copy(quickFilter = action.filter) }
                    rebuildPagesLocked()
                }
            }

            is DownloadPageAction.SetSourceFilter -> {
                viewModelScope.launch {
                    updateState { copy(sourceFilter = action.apiName) }
                    rebuildPagesLocked()
                }
            }

            is DownloadPageAction.EnterSelectionMode -> {
                updateState {
                    val updated = if (action.initialId != null) {
                        (selectedIds + action.initialId).toPersistentSet()
                    } else {
                        selectedIds
                    }
                    copy(selectionMode = true, selectedIds = updated)
                }
            }

            DownloadPageAction.ExitSelectionMode -> {
                updateState {
                    copy(selectionMode = false, selectedIds = persistentSetOf())
                }
            }

            is DownloadPageAction.ToggleSelectItem -> {
                updateState {
                    val next = if (action.id in selectedIds) {
                        selectedIds - action.id
                    } else {
                        selectedIds + action.id
                    }
                    copy(
                        selectedIds = next.toPersistentSet(),
                        selectionMode = next.isNotEmpty() || selectionMode,
                    )
                }
            }

            DownloadPageAction.SelectAllOnCurrentPage -> {
                updateState {
                    val visibleIds = pages.getOrNull(activePage)?.sorted.orEmpty()
                    val currentSelected = selectedIds
                    val allSelected = visibleIds.isNotEmpty() && visibleIds.all { it in currentSelected }
                    val next = if (allSelected) {
                        currentSelected - visibleIds.toSet()
                    } else {
                        currentSelected + visibleIds
                    }
                    copy(selectionMode = true, selectedIds = next.toPersistentSet())
                }
            }

            DownloadPageAction.ShowManageCategories -> {
                updateState { copy(dialog = DownloadDialog.ManageCategories) }
            }

            is DownloadPageAction.AddCategory -> {
                viewModelScope.launch {
                    val updated = LibraryCategoryStoreHelper.addCategory(state.value.categories, action.name)
                    if (updated != state.value.categories) {
                        saveCategoriesAndRebuild(updated, categoryAssignmentsMap)
                    }
                }
            }

            is DownloadPageAction.RenameCategory -> {
                viewModelScope.launch {
                    val updated = LibraryCategoryStoreHelper.renameCategory(
                        state.value.categories,
                        action.id,
                        action.name,
                    )
                    saveCategoriesAndRebuild(updated, categoryAssignmentsMap)
                }
            }

            is DownloadPageAction.DeleteCategory -> {
                viewModelScope.launch {
                    val (updatedCats, updatedAssignments) = LibraryCategoryStoreHelper.deleteCategory(
                        state.value.categories,
                        categoryAssignmentsMap,
                        action.id,
                    )
                    saveCategoriesAndRebuild(updatedCats, updatedAssignments)
                }
            }

            is DownloadPageAction.MoveCategory -> {
                viewModelScope.launch {
                    val updated = LibraryCategoryStoreHelper.moveCategory(
                        state.value.categories,
                        action.id,
                        action.delta,
                    )
                    saveCategoriesAndRebuild(updated, categoryAssignmentsMap)
                }
            }

            is DownloadPageAction.ShowAssignCategories -> {
                if (action.novelIds.isNotEmpty()) {
                    updateState { copy(dialog = DownloadDialog.AssignCategories(action.novelIds)) }
                }
            }

            is DownloadPageAction.SetCategoryAssignment -> {
                viewModelScope.launch {
                    val updatedAssignments = LibraryCategoryStoreHelper.setNovelCategoryMembership(
                        categoryAssignmentsMap,
                        action.novelIds,
                        action.categoryId,
                        action.assigned,
                    )
                    saveCategoriesAndRebuild(state.value.categories, updatedAssignments)
                }
            }

            is DownloadPageAction.ShowBatchSetStatus -> {
                if (action.novelIds.isNotEmpty()) {
                    updateState { copy(dialog = DownloadDialog.BatchSetStatus(action.novelIds)) }
                }
            }

            is DownloadPageAction.BatchSetStatus -> {
                viewModelScope.launch {
                    withContext(Dispatchers.IO) {
                        val lookup = buildAllItemsLookup()
                        for (id in action.novelIds) {
                            val response = lookup[id] ?: continue
                            ResultViewModel2.setBookmark(id, response, action.readType)
                        }
                    }
                    updateState {
                        copy(dialog = null, selectionMode = false, selectedIds = persistentSetOf())
                    }
                }
            }

            is DownloadPageAction.BatchRefreshDownloads -> {
                viewModelScope.launch(Dispatchers.Default) {
                    val payloads = action.novelIds.mapNotNull { id ->
                        val card = downloadsMap[id] ?: return@mapNotNull null
                        if (card.isImported || card.apiName == IMPORT_SOURCE_PDF) return@mapNotNull null
                        val downloadState = card.downloadState ?: return@mapNotNull null
                        if (downloadState.downloadStatus == BookDownloadStatus.Downloading) return@mapNotNull null
                        BookDownloadPayload(
                            response = card,
                            bookPackage = BookDownloadPackage.AfterOffset(downloadState.downloadOffset),
                        )
                    }.toPersistentList()
                    if (payloads.isNotEmpty()) {
                        BookDownloader.downloadList(BookDownloadListPayload(payloads))
                    }
                    updateState {
                        copy(selectionMode = false, selectedIds = persistentSetOf())
                    }
                }
            }

            is DownloadPageAction.AskBatchDelete -> {
                if (action.novelIds.isNotEmpty()) {
                    updateState { copy(dialog = DownloadDialog.BatchDeleteConfirm(action.novelIds)) }
                }
            }

            is DownloadPageAction.ConfirmBatchDelete -> {
                viewModelScope.launch {
                    val page = state.value.activePage
                    val currentCategory = state.value.categories.getOrNull(page)
                    withContext(Dispatchers.IO) {
                        for (id in action.novelIds) {
                            when {
                                currentCategory?.id == LibraryCategoryDefaults.DOWNLOADS_CATEGORY_ID -> {
                                    BookDownloader.delete(id)
                                }
                                currentCategory != null && !currentCategory.isSystem -> {
                                    categoryAssignmentsMap = LibraryCategoryStoreHelper.setNovelCategoryMembership(
                                        categoryAssignmentsMap,
                                        listOf(id),
                                        currentCategory.id,
                                        false,
                                    )
                                }
                                else -> {
                                    removeKey(RESULT_BOOKMARK, id.toString())
                                    removeKey(RESULT_BOOKMARK_STATE, id.toString())
                                    BookDownloader2.bookmarkChanged(id)
                                }
                            }
                        }
                        if (currentCategory != null && !currentCategory.isSystem) {
                            setKey(
                                DOWNLOAD_SETTINGS,
                                LIBRARY_CATEGORY_ASSIGNMENTS,
                                LibraryCategoryStoreHelper.serializeAssignments(categoryAssignmentsMap),
                            )
                        }
                    }
                    if (currentCategory != null && !currentCategory.isSystem) {
                        rebuildPagesLocked()
                    }
                    updateState {
                        copy(dialog = null, selectionMode = false, selectedIds = persistentSetOf())
                    }
                }
            }
        }
    }

    private suspend fun saveCategoriesAndRebuild(
        categories: List<LibraryCategory>,
        assignments: Map<Int, Set<Int>>,
    ) {
        withContext(Dispatchers.IO) {
            setKey(
                DOWNLOAD_SETTINGS,
                LIBRARY_CUSTOM_CATEGORIES,
                LibraryCategoryStoreHelper.serializeCustomCategories(categories),
            )
            setKey(
                DOWNLOAD_SETTINGS,
                LIBRARY_CATEGORIES_ORDER,
                LibraryCategoryStoreHelper.serializeOrder(categories),
            )
            setKey(
                DOWNLOAD_SETTINGS,
                LIBRARY_CATEGORY_ASSIGNMENTS,
                LibraryCategoryStoreHelper.serializeAssignments(assignments),
            )
        }
        stateMutex.withLock {
            categoryAssignmentsMap = assignments
        }
        val persistentAssignments = assignments.mapValues { it.value.toPersistentSet() }.toPersistentMap()
        updateState {
            val clampedPage = activePage.coerceIn(0, (categories.size - 1).coerceAtLeast(0))
            copy(
                categories = categories.toPersistentList(),
                categoryAssignments = persistentAssignments,
                activePage = clampedPage,
            )
        }
        rebuildPagesLocked()
    }

    private fun buildAllItemsLookup(): Map<Int, ImmutableSearchResponse> {
        val merged = LinkedHashMap<Int, ImmutableSearchResponse>(downloadsMap.size + 64)
        for (bm in bookmarkMaps.values) {
            merged.putAll(bm)
        }
        // Prefer download map item when present so download progress state stays attached.
        merged.putAll(downloadsMap)
        return merged
    }

    private suspend fun rebuildPagesLocked() = withContext(Dispatchers.Default) {
        stateMutex.withLock {
            val current = state.value
            val allLookup = buildAllItemsLookup()
            val sources = allLookup.values
                .map { it.apiName }
                .filter { it.isNotBlank() }
                .distinct()
                .sorted()
                .toPersistentList()

            val builtPages = current.categories.mapIndexed { index, category ->
                val rawMap: Map<Int, ImmutableSearchResponse> = when {
                    category.id == LibraryCategoryDefaults.DOWNLOADS_CATEGORY_ID -> downloadsMap
                    category.isSystem -> bookmarkMaps[category.id].orEmpty()
                    else -> {
                        val ids = categoryAssignmentsMap[category.id].orEmpty()
                        buildMap {
                            for (id in ids) {
                                allLookup[id]?.let { put(id, it) }
                            }
                        }
                    }
                }
                val filteredValues = LibraryCategoryStoreHelper.applyQuickAndSourceFilters(
                    items = rawMap.values.toList(),
                    quickFilter = current.quickFilter,
                    sourceFilter = current.sourceFilter,
                )
                val filteredMap = filteredValues
                    .mapNotNull { resp -> resp.id?.let { it to resp } }
                    .toMap()
                    .toPersistentMap()

                ImmutableSearchList.new(
                    filteredMap,
                    current.query,
                    if (index == 0) current.downloadSortingMethod else current.bookmarkSortingMethod,
                )
            }.toPersistentList()

            val nextSource = current.sourceFilter?.takeIf { it in sources }
            updateState {
                copy(
                    pages = builtPages,
                    availableSources = sources,
                    sourceFilter = nextSource,
                )
            }
        }
    }

    private fun onRefreshingChanged(item: BookDownloader2.RefreshQuery) = viewModelScope.launch {
        updateState {
            if (item.page !in pages.indices) return@updateState this
            copy(
                pages = pages.toMutableList().apply {
                    set(item.page, get(item.page).update(item.id) { copy(generating = item.refreshing) })
                }.toPersistentList()
            )
        }
    }

    private fun onBookmarkChanged(id: Int) = viewModelScope.launch {
        val result = withContext(Dispatchers.IO) { getKey<ResultCached>(RESULT_BOOKMARK, id.toString()) }
        val bookmarkState = withContext(Dispatchers.IO) { getKey<Int>(RESULT_BOOKMARK_STATE, id.toString()) }

        stateMutex.withLock {
            for (map in bookmarkMaps.values) {
                map.remove(id)
            }
            if (result != null && bookmarkState != null) {
                val readType = ReadType.fromSpinner(bookmarkState)
                if (readType != ReadType.NONE) {
                    bookmarkMaps.getOrPut(readType.prefValue) { hashMapOf() }[id] =
                        ImmutableSearchResponse.from(result)
                }
            }
        }
        rebuildPagesLocked()
    }

    private fun readEpub(response: ImmutableSearchResponse) = viewModelScope.launch {
        val id = response.id ?: return@launch
        try {
            BookReader.readEpub(response, generating = {
                updateGeneratingFlag(id, true)
            })
        } finally {
            updateGeneratingFlag(id, false)
        }
    }

    private fun streamEpub(response: ImmutableSearchResponse) = viewModelScope.launch {
        val id = response.id ?: return@launch
        try {
            BookReader.streamRead(response, generating = {
                updateGeneratingFlag(id, true)
            })
        } finally {
            updateGeneratingFlag(id, false)
        }
    }

    private fun updateGeneratingFlag(id: Int, generating: Boolean) {
        updateState {
            if (pages.isEmpty()) return@updateState this
            val firstPage = pages[0]
            if (!firstPage.data.containsKey(id)) return@updateState this
            copy(
                pages = pages.toMutableList().apply {
                    set(0, firstPage.update(id) { copy(generating = generating) })
                }.toPersistentList()
            )
        }
    }

    private fun resultAction(action: SearchResponseAction) {
        when (action.operation) {
            SearchResponseOperation.Read -> readEpub(action.response)
            SearchResponseOperation.Open, SearchResponseOperation.NoOp -> action.doAction()
            SearchResponseOperation.Stream -> streamEpub(action.response)
            SearchResponseOperation.AskDelete -> {
                if (action.response.downloadState != null) {
                    updateState { copy(dialog = DownloadDialog.DeleteItem(action.response)) }
                } else {
                    updateState { copy(dialog = DownloadDialog.DeleteBookmark(action.response)) }
                }
            }

            SearchResponseOperation.Delete -> {
                val id = action.response.id ?: return
                if (action.response.downloadState != null) {
                    viewModelScope.launch { BookDownloader.delete(id) }
                } else {
                    removeKey(RESULT_BOOKMARK, id.toString())
                    removeKey(RESULT_BOOKMARK_STATE, id.toString())
                    onBookmarkChanged(id)
                }
            }

            SearchResponseOperation.Metadata -> action.doAction()
            SearchResponseOperation.Download -> {
                BookDownloader.download(
                    response = action.response,
                    bookPackage = BookDownloadPackage.AfterOffset(
                        offset = action.response.downloadState?.downloadOffset ?: 0
                    )
                )
            }

            SearchResponseOperation.Pause -> {
                val id = action.response.id ?: return
                BookNotifications.notify(id, BookAction.Pause)
            }

            SearchResponseOperation.Resume -> {
                val id = action.response.id ?: return
                BookNotifications.notify(id, BookAction.Resume)
            }

            SearchResponseOperation.Stop -> {
                val id = action.response.id ?: return
                BookNotifications.notify(id, BookAction.Stop)
            }
        }
    }

    fun refreshPage(page: Int) {
        val pageData = state.value.pages.getOrNull(page) ?: return
        BookDownloader.refreshBookmarks(
            data = BookRefreshListPayload(
                responses = pageData.sorted.mapNotNull { pageData.data[it] }.toPersistentList(),
                page = page,
            )
        )
    }

    suspend fun refreshDownloads() = withContext(Dispatchers.Default) {
        val progressState = state.value
        val downloadPage = progressState.pages.getOrNull(0) ?: return@withContext

        val values = downloadPage.sorted.mapNotNull { index -> downloadPage.data[index] }.filter { card ->
            val notImported = !card.isImported && card.apiName != IMPORT_SOURCE_PDF
            val downloadState = card.downloadState ?: return@filter false
            val canDownload = (card.downloadPercentage ?: return@filter false) > 0.9f
            val notDownloading = downloadState.downloadStatus != BookDownloadStatus.Downloading
            notImported && canDownload && notDownloading
        }

        BookDownloader.downloadList(
            payload = BookDownloadListPayload(
                payloads = values.map { response ->
                    BookDownloadPayload(
                        response = response,
                        bookPackage = BookDownloadPackage.AfterOffset(
                            response.downloadState?.downloadOffset ?: 0
                        )
                    )
                }.toPersistentList()
            ),
        )
    }

    init {
        viewModelScope.launch {
            searchPipe.launch { newQuery ->
                updateState { copy(query = newQuery) }
                rebuildPagesLocked()
            }
        }
        viewModelScope.launch {
            loadAll()
        }
        BookState.onRemoved += this::onDownloadRemoved
        BookState.onStatusChanged += this::onDownloadAdded

        BookDownloader2.bookmarkChanged += this::onBookmarkChanged
        BookDownloader2.refreshingChanged += this::onRefreshingChanged
        BookDownloader2.chapterReadChanged += this::onChapterChanged
        BookDownloader2.openChanged += this::onOpen
    }

    override fun onCleared() {
        BookState.onRemoved -= this::onDownloadRemoved
        BookState.onStatusChanged -= this::onDownloadAdded

        BookDownloader2.bookmarkChanged -= this::onBookmarkChanged
        BookDownloader2.refreshingChanged -= this::onRefreshingChanged
        BookDownloader2.chapterReadChanged -= this::onChapterChanged
        BookDownloader2.openChanged -= this::onOpen
    }

    fun onOpen(id: Int) {
        viewModelScope.launch {
            stateMutex.withLock {
                downloadsMap[id]?.let { existing ->
                    downloadsMap = downloadsMap.toMutableMap().apply {
                        put(
                            id,
                            existing.copy(
                                lastChaptersRead = ImmutableSearchResponse.lastChaptersRead(existing.name, id),
                                timeOfPageOpened = ImmutableSearchResponse.timeOfPageOpened(id),
                                epubSize = ImmutableSearchResponse.epubSize(id),
                            )
                        )
                    }
                }
                for (bm in bookmarkMaps.values) {
                    bm[id]?.let { existing ->
                        bm[id] = existing.copy(
                            lastChaptersRead = ImmutableSearchResponse.lastChaptersRead(existing.name, id),
                            timeOfPageOpened = ImmutableSearchResponse.timeOfPageOpened(id),
                            epubSize = ImmutableSearchResponse.epubSize(id),
                        )
                    }
                }
            }
            rebuildPagesLocked()
        }
    }

    fun onChapterChanged(name: String) {
        viewModelScope.launch {
            var changed = false
            stateMutex.withLock {
                downloadsMap.filter { it.value.name == name }.takeIf { it.isNotEmpty() }?.let { matches ->
                    val mutable = downloadsMap.toMutableMap()
                    for ((id, item) in matches) {
                        mutable[id] = item.copy(
                            lastChaptersRead = ImmutableSearchResponse.lastChaptersRead(name, id),
                            chaptersRead = ImmutableSearchResponse.chaptersRead(id),
                            timeOfPageOpened = ImmutableSearchResponse.timeOfPageOpened(id),
                            epubSize = ImmutableSearchResponse.epubSize(id),
                        )
                    }
                    downloadsMap = mutable
                    changed = true
                }
                for (bm in bookmarkMaps.values) {
                    for ((id, item) in bm.filter { it.value.name == name }) {
                        bm[id] = item.copy(
                            lastChaptersRead = ImmutableSearchResponse.lastChaptersRead(name, id),
                            chaptersRead = ImmutableSearchResponse.chaptersRead(id),
                            timeOfPageOpened = ImmutableSearchResponse.timeOfPageOpened(id),
                            epubSize = ImmutableSearchResponse.epubSize(id),
                        )
                        changed = true
                    }
                }
            }
            if (changed) rebuildPagesLocked()
        }
    }

    fun onDownloadAdded(item: BookStateChanged) = viewModelScope.launch {
        stateMutex.withLock {
            val prev = downloadsMap[item.id]
            val updated = if (prev != null) {
                item.response.copy(
                    timeOfPageOpened = prev.timeOfPageOpened,
                    randomUuid = prev.randomUuid,
                    loadData = null,
                )
            } else {
                item.response.copy(loadData = null)
            }
            downloadsMap = downloadsMap.toMutableMap().apply { put(item.id, updated) }
        }
        rebuildPagesLocked()
    }

    fun onDownloadRemoved(id: Int) = viewModelScope.launch {
        stateMutex.withLock {
            downloadsMap = downloadsMap.toMutableMap().apply { remove(id) }
        }
        rebuildPagesLocked()
    }

    suspend fun loadAll() = withContext(Dispatchers.Default) {
        val downloadSortingMethod = appSettings.downloads.downloadSortingMethod.get()
        val regularSortingMethod = appSettings.downloads.bookmarkSortingMethod.get()
        val quickFilter = LibraryQuickFilter.from(appSettings.downloads.quickFilter.get())
        val savedCategories = LibraryCategoryStoreHelper.mergeAndOrderCategories(
            customJson = getKey<String>(DOWNLOAD_SETTINGS, LIBRARY_CUSTOM_CATEGORIES, "[]"),
            orderJson = getKey<String>(DOWNLOAD_SETTINGS, LIBRARY_CATEGORIES_ORDER, "[]"),
        )
        val savedAssignments = LibraryCategoryStoreHelper.deserializeAssignments(
            getKey<String>(DOWNLOAD_SETTINGS, LIBRARY_CATEGORY_ASSIGNMENTS, "{}")
        )
        val page = appSettings.downloads.currentPage.get()
            .coerceIn(0, (savedCategories.size - 1).coerceAtLeast(0))

        val loadedBookmarks: MutableMap<Int, MutableMap<Int, ImmutableSearchResponse>> = hashMapOf(
            ReadType.PLAN_TO_READ.prefValue to hashMapOf(),
            ReadType.DROPPED.prefValue to hashMapOf(),
            ReadType.COMPLETED.prefValue to hashMapOf(),
            ReadType.ON_HOLD.prefValue to hashMapOf(),
            ReadType.READING.prefValue to hashMapOf(),
        )
        val keys = getKeys(RESULT_BOOKMARK_STATE)
        for (key in keys ?: emptyList()) {
            runCatching {
                val type = getKey<Int>(key) ?: return@runCatching
                val id = key.replaceFirst(RESULT_BOOKMARK_STATE, RESULT_BOOKMARK)
                val cached = getKey<ResultCached>(id) ?: return@runCatching
                loadedBookmarks[type]?.put(cached.id, ImmutableSearchResponse.from(cached))
            }
        }

        val loadedDownloads = setupMutex.withLock {
            BookState.currentStatusMap.entries.associate { it.key to it.value.response }
        }

        stateMutex.withLock {
            downloadsMap = loadedDownloads
            bookmarkMaps = loadedBookmarks
            categoryAssignmentsMap = savedAssignments
        }

        val persistentAssignments = savedAssignments.mapValues { it.value.toPersistentSet() }.toPersistentMap()
        updateState {
            copy(
                query = "",
                categories = savedCategories.toPersistentList(),
                categoryAssignments = persistentAssignments,
                bookmarkSortingMethod = regularSortingMethod,
                downloadSortingMethod = downloadSortingMethod,
                quickFilter = quickFilter,
                activePage = page,
            )
        }
        rebuildPagesLocked()
    }
}