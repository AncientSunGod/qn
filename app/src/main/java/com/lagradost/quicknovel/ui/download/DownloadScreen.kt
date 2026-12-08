package com.lagradost.quicknovel.ui.download

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.lagradost.cloudstream4.compose.ActionDialog
import com.lagradost.cloudstream4.compose.GlassCardShape
import com.lagradost.cloudstream4.compose.LocalGlassStyle
import com.lagradost.cloudstream4.compose.PosterShape
import com.lagradost.cloudstream4.compose.Screen
import com.lagradost.cloudstream4.compose.SinglePairSelectDialog
import com.lagradost.cloudstream4.compose.liquidGlass
import com.lagradost.cloudstream4.rememberAppSettings
import com.lagradost.cloudstream4.theme.CloudStreamPreviewTheme
import com.lagradost.quicknovel.MainActivity
import com.lagradost.quicknovel.R
import com.lagradost.quicknovel.compose.BaseSearchBar
import com.lagradost.quicknovel.compose.IsScrolling
import com.lagradost.quicknovel.ui.ReadType
import com.lagradost.quicknovel.ui.common.HorizontalTextTab
import com.lagradost.quicknovel.ui.common.ImmutableSearchList
import com.lagradost.quicknovel.ui.common.ImmutableSearchResponse
import com.lagradost.quicknovel.ui.common.SearchList
import com.lagradost.quicknovel.ui.common.SearchResponseAction
import com.lagradost.quicknovel.ui.common.SearchResponseOperation
import com.lagradost.quicknovel.ui.common.SortingMethodPair
import com.lagradost.quicknovel.ui.common.SortingMethodType
import com.lagradost.quicknovel.ui.common.normalSortingMethods
import com.lagradost.quicknovel.ui.common.sortingMethods
import com.mihon.material.padding
import com.mihon.presentation.settings.collectAsState
import kotlinx.collections.immutable.PersistentList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toPersistentList
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.milliseconds

object DownloadScreen : Screen {
    @Composable
    override fun Content() {
        val settings = rememberAppSettings()
        val viewModel = viewModel<DownloadViewModel2> { DownloadViewModel2(settings) }
        val state by viewModel.state.collectAsStateWithLifecycle()
        DownloadScreen(state, viewModel::onAction)
    }
}

@Composable
fun DownloadScreen(
    state: DownloadPageState,
    onAction: (DownloadPageAction) -> Unit
) {
    BackHandler(enabled = state.selectionMode) {
        onAction(DownloadPageAction.ExitSelectionMode)
    }

    LibraryDialogs(
        state = state,
        onAction = onAction,
    )

    val store = rememberAppSettings()
    val displayModeInt by store.downloads.displayMode.collectAsState()
    val displayMode = remember(displayModeInt) { LibraryDisplayMode.from(displayModeInt) }
    val isRow = displayMode == LibraryDisplayMode.List
    val compactGrid = displayMode == LibraryDisplayMode.CompactGrid

    val tabLabels = remember(state.categories, state.pages) {
        state.categories.mapIndexed { idx, cat ->
            val count = state.pages.getOrNull(idx)?.sorted?.size ?: 0
            "${cat.name} ($count)"
        }.toPersistentList()
    }

    val totalUniqueLibraryBooks = remember(state.pages) {
        state.pages.flatMap { it.data.keys }.distinct().size
    }

    var fabExpanded by remember { mutableStateOf(false) }
    val scrollBehavior = TopAppBarDefaults.enterAlwaysScrollBehavior(snapAnimationSpec = null)
    val hasWallpaper = LocalGlassStyle.current.hasWallpaper

    Scaffold(
        containerColor = if (hasWallpaper) Color.Transparent else MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground,
        floatingActionButton = {
            if (!state.selectionMode) {
                ExtendedFloatingActionButton(
                    modifier = Modifier
                        .navigationBarsPadding()
                        .padding(bottom = 136.dp),
                    shape = RoundedCornerShape(16.dp),
                    onClick = {
                        onAction(DownloadPageAction.ShowSorting)
                    },
                    elevation = FloatingActionButtonDefaults.elevation(
                        defaultElevation = 2.dp,
                        pressedElevation = 4.dp,
                        focusedElevation = 2.dp,
                        hoveredElevation = 3.dp
                    ),
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    text = {
                        Text(stringResource(R.string.filter_dialog_sort_by))
                    },
                    icon = {
                        Icon(
                            painter = painterResource(R.drawable.ic_sort_24dp),
                            contentDescription = stringResource(R.string.filter_dialog_sort_by)
                        )
                    },
                    expanded = fabExpanded
                )
            }
        },
        topBar = {
            BaseSearchBar(
                content = {
                    if (state.selectionMode) {
                        LibrarySelectionActionBar(
                            selectedCount = state.selectedIds.size,
                            selectedIds = state.selectedIds.toList(),
                            onAction = onAction,
                        )
                    } else {
                        LibraryHeaderControls(
                            totalUniqueBooks = totalUniqueLibraryBooks,
                            displayMode = displayMode,
                            quickFilter = state.quickFilter,
                            sourceFilter = state.sourceFilter,
                            availableSources = state.availableSources,
                            onAction = onAction,
                        )
                    }
                },
                onQueryChange = { query ->
                    onAction(DownloadPageAction.Search(query))
                },
                onSearch = { query ->
                    onAction(DownloadPageAction.Search(query))
                },
                scrollBehavior = scrollBehavior,
                leadingIcon = {
                    Icon(
                        painter = painterResource(R.drawable.search_icon),
                        contentDescription = stringResource(R.string.search),
                        modifier = Modifier.size(24.dp)
                    )
                },
                trailingIcon = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        var expanded by remember { mutableStateOf(false) }

                        IconButton(onClick = {
                            if (state.selectionMode) {
                                onAction(DownloadPageAction.ExitSelectionMode)
                            } else {
                                onAction(DownloadPageAction.EnterSelectionMode())
                            }
                        }) {
                            Icon(
                                painter = painterResource(
                                    if (state.selectionMode) R.drawable.close_24px
                                    else R.drawable.ic_baseline_check_24
                                ),
                                contentDescription = if (state.selectionMode) "Exit selection" else "Multi-select",
                                modifier = Modifier.size(22.dp),
                                tint = if (state.selectionMode) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onBackground,
                            )
                        }

                        IconButton(onClick = { expanded = true }) {
                            Icon(
                                painter = painterResource(R.drawable.ic_baseline_add_24),
                                contentDescription = stringResource(R.string.import_epub),
                                modifier = Modifier.size(24.dp),
                                tint = MaterialTheme.colorScheme.onBackground
                            )
                        }

                        DropdownMenu(
                            expanded = expanded,
                            onDismissRequest = { expanded = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.import_epub)) },
                                onClick = {
                                    expanded = false
                                    MainActivity.importEpub()
                                }
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.import_epubs)) },
                                onClick = {
                                    expanded = false
                                    MainActivity.importEpubs()
                                }
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.refresh)) },
                                onClick = {
                                    expanded = false
                                    onAction(DownloadPageAction.Refresh)
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Manage categories") },
                                onClick = {
                                    expanded = false
                                    onAction(DownloadPageAction.ShowManageCategories)
                                }
                            )
                        }

                        IconButton(onClick = {
                            onAction(DownloadPageAction.CycleDisplayMode)
                        }) {
                            Icon(
                                painter = painterResource(
                                    when (displayMode) {
                                        LibraryDisplayMode.List -> R.drawable.ic_baseline_list_24
                                        LibraryDisplayMode.Grid,
                                        LibraryDisplayMode.CompactGrid -> R.drawable.ic_baseline_grid_view_24
                                    }
                                ),
                                contentDescription = "Display mode: ${displayMode.label}",
                                modifier = Modifier.size(22.dp),
                                tint = if (displayMode == LibraryDisplayMode.CompactGrid) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onBackground
                                }
                            )
                        }
                    }
                },
                placeholder = stringResource(R.string.search_downloads)
            )
        },
        modifier = Modifier
            .fillMaxSize()
            .nestedScroll(scrollBehavior.nestedScrollConnection)
    ) { innerPadding ->
        if (state.pages.isEmpty() || state.categories.isEmpty()) return@Scaffold

        val pagerState = rememberPagerState(
            initialPage = state.activePage.coerceIn(0, (state.categories.size - 1).coerceAtLeast(0)),
            pageCount = { state.categories.size }
        )

        val currentPage = pagerState.currentPage.coerceIn(0, state.categories.lastIndex)
        LaunchedEffect(state.categories.size) {
            if (pagerState.currentPage >= state.categories.size && state.categories.isNotEmpty()) {
                pagerState.scrollToPage(state.categories.lastIndex)
            }
        }
        LaunchedEffect(currentPage) {
            onAction(DownloadPageAction.SelectPage(currentPage))
        }

        Box(modifier = Modifier.fillMaxSize()) {
            HorizontalPager(
                state = pagerState,
                key = { page -> state.categories.getOrNull(page)?.id ?: page },
                modifier = Modifier
                    .fillMaxSize()
                    .padding(
                        start = innerPadding.calculateStartPadding(LocalLayoutDirection.current),
                        end = innerPadding.calculateEndPadding(LocalLayoutDirection.current),
                        top = innerPadding.calculateTopPadding()
                    )
            ) { page ->
                val category = state.categories.getOrNull(page)
                DownloadRow(
                    isRow = isRow,
                    compactGrid = compactGrid,
                    index = page,
                    isDownloadsTab = category?.id == LibraryCategoryDefaults.DOWNLOADS_CATEGORY_ID,
                    categoryName = category?.name ?: "",
                    row = state.pages.getOrNull(page) ?: ImmutableSearchList(),
                    selectionMode = state.selectionMode,
                    selectedIds = state.selectedIds,
                    onAction = onAction,
                    scrollingChange = { isScrollingUp ->
                        fabExpanded = isScrollingUp
                    }
                )
            }

            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(bottom = 82.dp),
            ) {
                HorizontalTextTab(
                    pagerState = pagerState,
                    labels = tabLabels,
                    containerColor = Color.Transparent,
                )
            }
        }
    }
}

@Composable
private fun LibraryHeaderControls(
    totalUniqueBooks: Int,
    displayMode: LibraryDisplayMode,
    quickFilter: LibraryQuickFilter,
    sourceFilter: String?,
    availableSources: PersistentList<String>,
    onAction: (DownloadPageAction) -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = stringResource(R.string.library_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.primaryContainer)
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = "${stringResource(R.string.library_books_count_format, totalUniqueBooks)} · ${displayMode.label}",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (availableSources.isNotEmpty()) {
                    var sourceMenuOpen by remember { mutableStateOf(false) }
                    Box {
                        TextButton(
                            onClick = { sourceMenuOpen = true },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        ) {
                            Text(
                                text = sourceFilter ?: "All sources",
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        DropdownMenu(
                            expanded = sourceMenuOpen,
                            onDismissRequest = { sourceMenuOpen = false },
                        ) {
                            DropdownMenuItem(
                                text = { Text("All sources") },
                                onClick = {
                                    sourceMenuOpen = false
                                    onAction(DownloadPageAction.SetSourceFilter(null))
                                }
                            )
                            availableSources.forEach { api ->
                                DropdownMenuItem(
                                    text = { Text(api) },
                                    onClick = {
                                        sourceMenuOpen = false
                                        onAction(DownloadPageAction.SetSourceFilter(api))
                                    }
                                )
                            }
                        }
                    }
                }
                IconButton(
                    onClick = { onAction(DownloadPageAction.ShowManageCategories) },
                    modifier = Modifier.size(32.dp),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.folder_24px),
                        contentDescription = "Manage categories",
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(
                    onClick = { onAction(DownloadPageAction.ShowSorting) },
                    modifier = Modifier.size(32.dp),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_sort_24dp),
                        contentDescription = stringResource(R.string.filter_dialog_sort_by),
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        LazyRow(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(LibraryQuickFilter.entries, key = { it.id }) { filter ->
                val selected = quickFilter == filter
                FilterChip(
                    selected = selected,
                    onClick = { onAction(DownloadPageAction.SetQuickFilter(filter)) },
                    label = { Text(filter.label, style = MaterialTheme.typography.labelSmall) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    ),
                )
            }
        }
    }
}

@Composable
private fun LibrarySelectionActionBar(
    selectedCount: Int,
    selectedIds: List<Int>,
    onAction: (DownloadPageAction) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "$selectedCount selected",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { onAction(DownloadPageAction.SelectAllOnCurrentPage) }) {
                    Text("Select All", style = MaterialTheme.typography.labelMedium)
                }
                IconButton(
                    onClick = { onAction(DownloadPageAction.ShowAssignCategories(selectedIds)) },
                    enabled = selectedIds.isNotEmpty(),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.folder_24px),
                        contentDescription = "Assign categories",
                    )
                }
                IconButton(
                    onClick = { onAction(DownloadPageAction.ShowBatchSetStatus(selectedIds)) },
                    enabled = selectedIds.isNotEmpty(),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_baseline_bookmark_24),
                        contentDescription = "Set reading status",
                    )
                }
                IconButton(
                    onClick = { onAction(DownloadPageAction.BatchRefreshDownloads(selectedIds)) },
                    enabled = selectedIds.isNotEmpty(),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.refresh),
                        contentDescription = "Refresh selected downloads",
                    )
                }
                IconButton(
                    onClick = { onAction(DownloadPageAction.AskBatchDelete(selectedIds)) },
                    enabled = selectedIds.isNotEmpty(),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.delete_24px),
                        contentDescription = "Delete selected",
                        tint = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
    }
}

@Composable
fun LibraryDialogs(
    state: DownloadPageState,
    onAction: (DownloadPageAction) -> Unit,
) {
    when (val dialog = state.dialog) {
        is DownloadDialog.DeleteBookmark -> {
            ActionDialog(
                title = stringResource(R.string.remove),
                text = stringResource(
                    R.string.remove_from_bookmarks_format,
                    dialog.item.name
                ),
                confirmText = stringResource(R.string.remove),
                dismissText = stringResource(R.string.cancel),
                dismiss = { onAction(DownloadPageAction.DismissDialog) },
                confirm = {
                    onAction(DownloadPageAction.DismissDialog)
                    onAction(
                        DownloadPageAction.ResultAction(
                            SearchResponseAction(dialog.item, SearchResponseOperation.Delete)
                        )
                    )
                }
            )
        }

        is DownloadDialog.DeleteItem -> {
            ActionDialog(
                title = stringResource(R.string.delete),
                text = stringResource(
                    R.string.permanently_delete_format,
                    dialog.item.name
                ),
                confirmText = stringResource(R.string.delete),
                dismissText = stringResource(R.string.cancel),
                dismiss = { onAction(DownloadPageAction.DismissDialog) },
                confirm = {
                    onAction(DownloadPageAction.DismissDialog)
                    onAction(
                        DownloadPageAction.ResultAction(
                            SearchResponseAction(dialog.item, SearchResponseOperation.Delete)
                        )
                    )
                }
            )
        }

        DownloadDialog.SortBookmarks -> {
            SortDialog(
                items = normalSortingMethods,
                sortingMethod = state.bookmarkSortingMethod,
                dismiss = { onAction(DownloadPageAction.DismissDialog) },
                select = { key ->
                    onAction(DownloadPageAction.DismissDialog)
                    onAction(DownloadPageAction.SelectSortingMethod(regularSortingMethod = key))
                }
            )
        }

        DownloadDialog.SortDownloads -> {
            SortDialog(
                items = sortingMethods,
                sortingMethod = state.downloadSortingMethod,
                dismiss = { onAction(DownloadPageAction.DismissDialog) },
                select = { key ->
                    onAction(DownloadPageAction.DismissDialog)
                    onAction(DownloadPageAction.SelectSortingMethod(downloadSortingMethod = key))
                }
            )
        }

        DownloadDialog.ManageCategories -> {
            ManageCategoriesDialog(
                categories = state.categories,
                onAdd = { name -> onAction(DownloadPageAction.AddCategory(name)) },
                onRename = { id, name -> onAction(DownloadPageAction.RenameCategory(id, name)) },
                onDelete = { id -> onAction(DownloadPageAction.DeleteCategory(id)) },
                onMove = { id, delta -> onAction(DownloadPageAction.MoveCategory(id, delta)) },
                onDismiss = { onAction(DownloadPageAction.DismissDialog) },
            )
        }

        is DownloadDialog.AssignCategories -> {
            AssignCategoriesDialog(
                novelIds = dialog.novelIds,
                categories = state.categories.filter { !it.isSystem },
                assignments = state.categoryAssignments,
                onToggle = { categoryId, assigned ->
                    onAction(
                        DownloadPageAction.SetCategoryAssignment(
                            novelIds = dialog.novelIds,
                            categoryId = categoryId,
                            assigned = assigned,
                        )
                    )
                },
                onAddCategory = { name -> onAction(DownloadPageAction.AddCategory(name)) },
                onDismiss = { onAction(DownloadPageAction.DismissDialog) },
            )
        }

        is DownloadDialog.BatchSetStatus -> {
            BatchSetStatusDialog(
                count = dialog.novelIds.size,
                onSelect = { readType ->
                    onAction(DownloadPageAction.BatchSetStatus(dialog.novelIds, readType))
                },
                onDismiss = { onAction(DownloadPageAction.DismissDialog) },
            )
        }

        is DownloadDialog.BatchDeleteConfirm -> {
            val activeCategory = state.categories.getOrNull(state.activePage)
            val actionLabel = when {
                activeCategory?.id == LibraryCategoryDefaults.DOWNLOADS_CATEGORY_ID ->
                    "Permanently delete ${dialog.novelIds.size} selected downloaded book(s)?"
                activeCategory != null && !activeCategory.isSystem ->
                    "Remove ${dialog.novelIds.size} selected book(s) from '${activeCategory.name}'?"
                else ->
                    "Remove ${dialog.novelIds.size} selected book(s) from bookmarks?"
            }
            ActionDialog(
                title = stringResource(R.string.delete),
                text = actionLabel,
                confirmText = stringResource(R.string.delete),
                dismissText = stringResource(R.string.cancel),
                dismiss = { onAction(DownloadPageAction.DismissDialog) },
                confirm = { onAction(DownloadPageAction.ConfirmBatchDelete(dialog.novelIds)) },
            )
        }

        null -> Unit
    }
}

@Composable
private fun ManageCategoriesDialog(
    categories: List<LibraryCategory>,
    onAdd: (String) -> Unit,
    onRename: (Int, String) -> Unit,
    onDelete: (Int) -> Unit,
    onMove: (Int, Int) -> Unit,
    onDismiss: () -> Unit,
) {
    var newName by remember { mutableStateOf("") }
    var editingId by remember { mutableStateOf<Int?>(null) }
    var editingName by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Manage Library Categories") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = newName,
                        onValueChange = { newName = it },
                        label = { Text("New folder name") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    Button(
                        enabled = newName.isNotBlank() &&
                            categories.count { !it.isSystem } < LibraryCategoryDefaults.MAX_CUSTOM_CATEGORIES,
                        onClick = {
                            onAdd(newName)
                            newName = ""
                        }
                    ) {
                        Text("Add")
                    }
                }

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(320.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    itemsIndexed(categories, key = { _, cat -> cat.id }) { index, cat ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            if (editingId == cat.id) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    OutlinedTextField(
                                        value = editingName,
                                        onValueChange = { editingName = it },
                                        singleLine = true,
                                        modifier = Modifier.weight(1f),
                                    )
                                    TextButton(onClick = {
                                        onRename(cat.id, editingName)
                                        editingId = null
                                    }) { Text("Save") }
                                }
                            } else {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = cat.name,
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                        Text(
                                            text = if (cat.isSystem) "Built-in" else "Custom folder",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    if (index > 0) {
                                        IconButton(
                                            enabled = index > 1,
                                            onClick = { onMove(cat.id, -1) },
                                            modifier = Modifier.size(32.dp),
                                        ) {
                                            Icon(
                                                painter = painterResource(R.drawable.ic_baseline_arrow_upward_24),
                                                contentDescription = "Move up",
                                                modifier = Modifier.size(16.dp),
                                            )
                                        }
                                        IconButton(
                                            enabled = index < categories.lastIndex,
                                            onClick = { onMove(cat.id, 1) },
                                            modifier = Modifier.size(32.dp),
                                        ) {
                                            Icon(
                                                painter = painterResource(R.drawable.ic_baseline_arrow_downward_24),
                                                contentDescription = "Move down",
                                                modifier = Modifier.size(16.dp),
                                            )
                                        }
                                    }
                                    if (!cat.isSystem) {
                                        IconButton(
                                            onClick = {
                                                editingId = cat.id
                                                editingName = cat.name
                                            },
                                            modifier = Modifier.size(32.dp),
                                        ) {
                                            Icon(
                                                painter = painterResource(R.drawable.ic_baseline_edit_24),
                                                contentDescription = "Rename",
                                                modifier = Modifier.size(16.dp),
                                            )
                                        }
                                        IconButton(
                                            onClick = { onDelete(cat.id) },
                                            modifier = Modifier.size(32.dp),
                                        ) {
                                            Icon(
                                                painter = painterResource(R.drawable.delete_24px),
                                                contentDescription = "Delete category",
                                                tint = MaterialTheme.colorScheme.error,
                                                modifier = Modifier.size(16.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Done") }
        },
    )
}

@Composable
private fun AssignCategoriesDialog(
    novelIds: List<Int>,
    categories: List<LibraryCategory>,
    assignments: Map<Int, Set<Int>>,
    onToggle: (categoryId: Int, assigned: Boolean) -> Unit,
    onAddCategory: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var quickNewName by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Assign Folders (${novelIds.size})") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = quickNewName,
                        onValueChange = { quickNewName = it },
                        label = { Text("Create folder") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    Button(
                        enabled = quickNewName.isNotBlank(),
                        onClick = {
                            onAddCategory(quickNewName)
                            quickNewName = ""
                        }
                    ) { Text("Add") }
                }
                if (categories.isEmpty()) {
                    Text(
                        text = "No custom folders yet. Create one above to organize your novels.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    LazyColumn(modifier = Modifier.height(220.dp)) {
                        items(categories, key = { it.id }) { cat ->
                            val assignedSet = assignments[cat.id].orEmpty()
                            val allAssigned = novelIds.isNotEmpty() && novelIds.all { it in assignedSet }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onToggle(cat.id, !allAssigned) }
                                    .padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(
                                    checked = allAssigned,
                                    onCheckedChange = { checked -> onToggle(cat.id, checked) },
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(cat.name, style = MaterialTheme.typography.bodyLarge)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Done") }
        },
    )
}

@Composable
private fun BatchSetStatusDialog(
    count: Int,
    onSelect: (ReadType) -> Unit,
    onDismiss: () -> Unit,
) {
    val options = listOf(
        ReadType.READING to R.string.type_reading,
        ReadType.ON_HOLD to R.string.type_on_hold,
        ReadType.PLAN_TO_READ to R.string.type_plan_to_read,
        ReadType.COMPLETED to R.string.type_completed,
        ReadType.DROPPED to R.string.type_dropped,
        ReadType.NONE to R.string.remove,
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Set Reading Status ($count)") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                options.forEach { (readType, labelRes) ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelect(readType) },
                    ) {
                        Text(
                            text = stringResource(labelRes),
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}

@Composable
fun SortDialog(
    items: PersistentList<SortingMethodPair>,
    sortingMethod: SortingMethodType,
    dismiss: () -> Unit,
    select: (SortingMethodType) -> Unit,
) {
    SinglePairSelectDialog(
        entries = items.associate { (it.id to it.inverse) to stringResource(it.name) },
        selectedKey = sortingMethod,
        title = stringResource(R.string.filter_dialog_sort_by),
        confirmText = stringResource(R.string.sort_apply),
        dismissText = stringResource(R.string.sort_cancel),
        dismiss = dismiss,
        confirm = select
    )
}

@Composable
fun DownloadRow(
    isRow: Boolean,
    compactGrid: Boolean,
    index: Int,
    isDownloadsTab: Boolean,
    categoryName: String,
    row: ImmutableSearchList?,
    selectionMode: Boolean,
    selectedIds: Set<Int>,
    onAction: (DownloadPageAction) -> Unit,
    scrollingChange: (Boolean) -> Unit
) {
    if (row == null) return

    val searchAction = remember<(SearchResponseAction) -> Unit>(onAction) {
        { item ->
            onAction(DownloadPageAction.ResultAction(item))
        }
    }
    val onToggleSelect = remember<(ImmutableSearchResponse) -> Unit>(onAction) {
        { item ->
            item.id?.let { onAction(DownloadPageAction.ToggleSelectItem(it)) }
        }
    }
    val onLongPressSelect = remember<(ImmutableSearchResponse) -> Unit>(onAction) {
        { item ->
            item.id?.let { onAction(DownloadPageAction.EnterSelectionMode(it)) }
        }
    }
    var refreshing by remember { mutableStateOf(false) }
    val lazyGridState: LazyGridState = rememberLazyGridState()
    lazyGridState.IsScrolling(up = {
        scrollingChange(true)
    }, down = {
        scrollingChange(false)
    })

    val scope = rememberCoroutineScope()
    PullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = {
            refreshing = true
            onAction(DownloadPageAction.Refresh)
            scope.launch {
                delay(200.milliseconds)
                refreshing = false
            }
        },
        modifier = Modifier.fillMaxSize()
    ) {
        if (row.sorted.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier
                        .liquidGlass(shape = RoundedCornerShape(22.dp))
                        .padding(horizontal = 32.dp, vertical = 28.dp),
                ) {
                    Icon(
                        painter = painterResource(
                            if (isDownloadsTab) R.drawable.ic_baseline_menu_book_24
                            else R.drawable.ic_baseline_bookmark_24
                        ),
                        contentDescription = null,
                        modifier = Modifier.size(44.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = if (isDownloadsTab) {
                            stringResource(R.string.downloads_empty_title)
                        } else {
                            "No books in $categoryName"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        textAlign = TextAlign.Center,
                    )
                    if (isDownloadsTab) {
                        Text(
                            text = stringResource(R.string.downloads_empty_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                        Button(
                            onClick = { MainActivity.importEpub() },
                            shape = RoundedCornerShape(14.dp),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_baseline_add_24),
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.size(6.dp))
                            Text(stringResource(R.string.import_epub))
                        }
                    }
                }
            }
        } else {
            SearchList(
                isRow = isRow,
                compactGrid = compactGrid,
                state = row,
                searchAction = searchAction,
                modifier = Modifier,
                lazyGridState = lazyGridState,
                selectionMode = selectionMode,
                selectedIds = selectedIds,
                onToggleSelect = onToggleSelect,
                onLongPressSelect = onLongPressSelect,
                bottomContentPadding = 160.dp,
                footer = if (isDownloadsTab) {
                    if (isRow) ::RowFooter else ::BoxFooter
                } else {
                    null
                }
            )
        }
    }
}

@Composable
fun RowFooter() {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
        modifier = Modifier
            .fillMaxWidth()
            .height(100.dp)
            .liquidGlass(shape = GlassCardShape())
            .clickable(
                onClick = {
                    MainActivity.importEpub()
                },
            )
    ) {
        Icon(
            modifier = Modifier.size(30.dp),
            painter = painterResource(R.drawable.ic_baseline_add_24),
            contentDescription = stringResource(R.string.import_epub),
            tint = MaterialTheme.colorScheme.primary
        )

        Text(
            modifier = Modifier.padding(start = 12.dp),
            text = stringResource(R.string.import_epub),
            color = MaterialTheme.colorScheme.onBackground,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            lineHeight = 16.sp,
            maxLines = 2,
            textAlign = TextAlign.Center,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun BoxFooter() {
    val interactionSource = remember { MutableInteractionSource() }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .combinedClickable(interactionSource = interactionSource, indication = null, onClick = {
                MainActivity.importEpub()
            })
            .clip(PosterShape())
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(0.68f)
                .liquidGlass(shape = PosterShape())
                .indication(interactionSource = interactionSource, indication = ripple()),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                modifier = Modifier.size(40.dp),
                painter = painterResource(R.drawable.ic_baseline_add_24),
                contentDescription = stringResource(R.string.import_epub),
                tint = MaterialTheme.colorScheme.primary
            )
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(45.dp)
                .padding(horizontal = MaterialTheme.padding.extraSmall),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = stringResource(R.string.import_epub),
                color = MaterialTheme.colorScheme.onBackground,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                textAlign = TextAlign.Center,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
@PreviewLightDark
fun DownloadScreenPreview() {
    CloudStreamPreviewTheme {
        DownloadScreen(state = DownloadPageState(), onAction = {})
    }
}
