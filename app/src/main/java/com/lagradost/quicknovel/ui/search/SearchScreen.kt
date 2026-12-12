package com.lagradost.quicknovel.ui.search

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.lagradost.cloudstream4.compose.MultiSelectDialog
import com.lagradost.cloudstream4.compose.Screen
import com.lagradost.cloudstream4.compose.liquidGlass
import com.lagradost.cloudstream4.compose.rounded
import com.lagradost.cloudstream4.rememberAppSettings
import com.lagradost.cloudstream4.state.ObserveEffect
import com.lagradost.cloudstream4.theme.CloudStreamPreviewTheme
import com.lagradost.quicknovel.CommonActivity
import com.lagradost.quicknovel.MainAPI
import com.lagradost.quicknovel.MainActivity.Companion.navigate
import com.lagradost.quicknovel.R
import com.lagradost.quicknovel.compose.BaseSearchBar
import com.lagradost.quicknovel.compose.isLandscape
import com.lagradost.quicknovel.mvvm.throwableToMessage
import com.lagradost.quicknovel.network.CloudflareChallengeManager
import com.lagradost.quicknovel.ui.common.SearchResponseAction
import com.lagradost.quicknovel.ui.common.SearchResponseItem
import com.lagradost.quicknovel.ui.mainpage.MainPageFragment
import com.lagradost.quicknovel.ui.mainpage.SearchResponseDialog
import com.lagradost.quicknovel.util.AppUtils.openInBrowser
import com.lagradost.quicknovel.util.SubtitleHelper
import com.lagradost.quicknovel.util.Apis.Companion.getApiSettings
import com.mihon.presentation.settings.collectAsState
import kotlinx.collections.immutable.ImmutableSet
import kotlinx.collections.immutable.toPersistentMap
import kotlinx.collections.immutable.toPersistentSet

object SearchScreen : Screen {
    @Composable
    override fun Content() {
        val viewModel = viewModel<HomeViewModel2>()
        val state by viewModel.state.collectAsStateWithLifecycle()

        val store = rememberAppSettings()
        val context = LocalContext.current
        val extensionRevision by com.lagradost.quicknovel.extensions.ExtensionProviderRegistry.revision
            .collectAsStateWithLifecycle()

        // Reconcile extension provider preferences only when extensions change.
        LaunchedEffect(extensionRevision) {
            context.getApiSettings()
            viewModel.onAction(HomeAction.RefreshApis)
        }

        val selectionState by store.provider.searchProvidersList.collectAsState()
        LaunchedEffect(selectionState) {
            viewModel.onAction(HomeAction.ConfigureApisNames(selectionState.toPersistentSet()))
        }

        val selectionLangState by store.provider.searchLangList.collectAsState()
        LaunchedEffect(selectionLangState) {
            viewModel.onAction(HomeAction.ConfigureApisLanguages(selectionLangState.toPersistentSet()))
        }

        ObserveEffect(viewModel.effect) { effect ->
            when (effect) {
                is HomeEffect.NavigateToMainPage -> {
                    CommonActivity.activity?.navigate(
                        R.id.global_to_navigation_mainpage,
                        MainPageFragment.newInstance(effect.api, effect.filter)
                    )
                }
            }
        }

        SearchScreen(state, viewModel::onAction)
    }
}

@Composable
fun SearchScreen(state: HomeViewModelState, action: (HomeAction) -> Unit) {
    ShowDialog(state.allApis, state.filterLanguages, state.isConfigureShow, action)
    BackHandler(state.isQueryOpen) {
        action(HomeAction.CloseQuery)
    }

    val scrollBehavior = TopAppBarDefaults.enterAlwaysScrollBehavior(snapAnimationSpec = null)
    val listState = rememberLazyGridState()
    var lastQuery by rememberSaveable { mutableStateOf("") }


    val searchAction = remember<(SearchResponseAction) -> Unit>(action) {
        { item ->
            action(HomeAction.ResultAction(item))
        }
    }
    val dismissAction = remember(action) {
        {
            action(HomeAction.CloseRow)
        }
    }

    if (state.openRow != null) {
        SearchResponseDialog(state.openRow, action = searchAction, dismiss = dismissAction)
    }

    val hasWallpaper = com.lagradost.cloudstream4.compose.LocalGlassStyle.current.hasWallpaper
    Scaffold(
        containerColor = if (hasWallpaper) androidx.compose.ui.graphics.Color.Transparent else MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground,
        topBar = {
            BaseSearchBar(
                content = {
                    Spacer(modifier = Modifier.height(5.dp))
                },
                onQueryChange = { _ ->
                },
                onSearch = { query ->
                    val trimmed = query.trim()
                    if (trimmed.isNotBlank()) {
                        lastQuery = trimmed
                        action(HomeAction.Search(trimmed))
                    }
                },
                trailingIcon = {
                    if (state.isLoading && state.isQueryOpen) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(24.dp),
                            color = MaterialTheme.colorScheme.onBackground
                        )
                    } else {
                        IconButton(onClick = { action(HomeAction.ConfigureApis) }) {
                            Icon(
                                painter = painterResource(R.drawable.ic_baseline_tune_24),
                                contentDescription = stringResource(R.string.search_providers),
                                tint = MaterialTheme.colorScheme.onBackground
                            )
                        }
                    }
                },
                scrollBehavior = scrollBehavior,
                leadingIcon = {
                    if (state.isQueryOpen) {
                        IconButton(onClick = {
                            action(HomeAction.CloseQuery)
                        }) {
                            Icon(
                                painter = painterResource(R.drawable.ic_baseline_arrow_back_24),
                                contentDescription = stringResource(R.string.back_to_search),
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    } else {
                        Icon(
                            painter = painterResource(R.drawable.search_icon),
                            contentDescription = stringResource(R.string.search),
                            modifier = Modifier.size(24.dp)
                        )
                    }
                },
            )
        }, modifier = Modifier
            .fillMaxSize()
            .nestedScroll(scrollBehavior.nestedScrollConnection)
    ) { innerPadding ->
        if (state.isQueryOpen) {
            if (!state.isLoading && state.searchRows.isEmpty()) {
                androidx.compose.foundation.layout.Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(
                            start = innerPadding.calculateStartPadding(LocalLayoutDirection.current),
                            end = innerPadding.calculateEndPadding(LocalLayoutDirection.current),
                            top = innerPadding.calculateTopPadding(),
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        modifier = Modifier
                            .padding(24.dp)
                            .liquidGlass(shape = RoundedCornerShape(22.dp))
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.search_icon),
                            contentDescription = null,
                            modifier = Modifier.size(44.dp),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            text = "No results found across selected sources.",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        // This fixes the double padding from the bottom nav bar
                        .padding(
                            start = innerPadding.calculateStartPadding(LocalLayoutDirection.current),
                            end = innerPadding.calculateEndPadding(LocalLayoutDirection.current),
                            top = innerPadding.calculateTopPadding()
                        ),
                    contentPadding = PaddingValues(bottom = 104.dp),
                ) {
                    items(state.searchRows, key = { item -> item.name }) { row ->
                        SearchRow(
                            row = row,
                            action = action,
                            onRetrySearch = {
                                if (lastQuery.isNotBlank()) {
                                    action(HomeAction.Search(lastQuery))
                                }
                            }
                        )
                    }
                }
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(if (isLandscape) 6 else 3),
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    // This fixes the double padding from the bottom nav bar
                    .padding(
                        start = innerPadding.calculateStartPadding(LocalLayoutDirection.current),
                        end = innerPadding.calculateEndPadding(LocalLayoutDirection.current),
                        top = innerPadding.calculateTopPadding()
                    ),
                contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 8.dp, bottom = 104.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(state.shownMainPageApis, key = { item -> item.name }) { api ->
                    MainAPIItem(api = api, action = action)
                }
            }
        }
    }
}

@Composable
fun ShowDialog(
    allApis: List<MainAPI>,
    filterLanguages: ImmutableSet<String>,
    isDialogShown: Boolean,
    action: (HomeAction) -> Unit
) {
    if (!isDialogShown) return

    val entries = remember(allApis, filterLanguages) {
        allApis.filter { api -> filterLanguages.contains(api.lang) }.associate {
            it.name to
                    if (filterLanguages.size > 1) {
                        "${SubtitleHelper.getFlagFromIso(it.lang) ?: "🌐"} ${it.name}"
                    } else {
                        it.name
                    }
        }.toPersistentMap()
    }
    val settings = rememberAppSettings()
    val apisSettings = settings.provider.searchProvidersList
    val keys = apisSettings.get().toPersistentSet()

    MultiSelectDialog(
        title = stringResource(R.string.search_providers),
        entries = entries,
        properties = DialogProperties(
            usePlatformDefaultWidth = true,
        ),
        confirmText = stringResource(R.string.ok),
        confirm = { selection: Set<String> ->
            apisSettings.set(selection)
            action(HomeAction.DismissConfigureApis)
        },
        dismissText = stringResource(R.string.cancel),
        dismiss = {
            action(HomeAction.DismissConfigureApis)
        },
        selectedKeys = keys,
    )
}

@Composable
fun MainAPIItem(
    api: MainAPI,
    modifier: Modifier = Modifier,
    action: (HomeAction) -> Unit,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(108.dp)
            .liquidGlass(shape = RoundedCornerShape(18.dp))
            .clickable(onClick = {
                action(HomeAction.Open(api))
            }),
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 8.dp, vertical = 10.dp),
        ) {
            com.lagradost.quicknovel.ui.common.ProviderIcon(
                iconId = api.iconId,
                iconUrl = api.iconUrl,
                iconBackgroundId = api.iconBackgroundId,
                contentDescription = api.name,
                containerSize = 42.dp,
                iconSize = 30.dp,
                cornerRadius = 12.dp,
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = api.name,
                color = MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.bodySmall,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@PreviewLightDark
@Composable
private fun SettingsScreenPreview() {
    CloudStreamPreviewTheme {
        SearchScreen(state = HomeViewModelState(), action = {})
    }
}

@Composable
private fun SearchRow(
    row: SearchRow,
    action: (HomeAction) -> Unit,
    onRetrySearch: () -> Unit,
) {
    val context = LocalContext.current
    val searchAction = remember<(SearchResponseAction) -> Unit>(action) {
        { item ->
            action(HomeAction.ResultAction(item))
        }
    }
    val cfChallenge = remember(row.error) {
        row.error?.let { CloudflareChallengeManager.findCloudflareChallenge(it) }
    }

    Column {
        Row(
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp)
                .clickable(onClick = {
                    action(HomeAction.OpenRow(row))
                })
                .padding(horizontal = 12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f),
            ) {
                Text(
                    row.name,
                    color = MaterialTheme.colorScheme.onBackground,
                    fontSize = 19.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val badgeBg = if (row.error != null) {
                    MaterialTheme.colorScheme.errorContainer
                } else {
                    MaterialTheme.colorScheme.primaryContainer
                }
                val badgeFg = if (row.error != null) {
                    MaterialTheme.colorScheme.onErrorContainer
                } else {
                    MaterialTheme.colorScheme.onPrimaryContainer
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(badgeBg)
                        .padding(horizontal = 7.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = if (row.error != null) "!" else row.items.size.toString(),
                        style = MaterialTheme.typography.labelSmall,
                        color = badgeFg,
                    )
                }
            }
            Icon(
                painter = painterResource(R.drawable.ic_baseline_arrow_forward_24),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (row.error != null) {
            val cfTitleText = if (cfChallenge != null) {
                stringResource(R.string.cloudflare_verification_required, row.name)
            } else {
                null
            }
            val errorText = cfTitleText ?: remember(row.error) {
                throwableToMessage(row.error)
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp)
                    .liquidGlass(shape = RoundedCornerShape(14.dp))
                    .clickable { action(HomeAction.OpenRow(row)) }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                Text(
                    text = errorText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (cfChallenge != null) {
                    Button(
                        onClick = {
                            CloudflareChallengeManager.launchVerification(
                                context,
                                cfChallenge.url,
                            ) { verified ->
                                if (verified) {
                                    onRetrySearch()
                                }
                            }
                        },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                        ),
                    ) {
                        Text(
                            text = stringResource(R.string.open_verification),
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                } else if (row.siteUrl.isNotBlank()) {
                    androidx.compose.material3.FilledTonalButton(
                        onClick = { openInBrowser(row.siteUrl) },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.open_site),
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
            }
        } else if (row.items.isNotEmpty()) {
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                contentPadding = PaddingValues(horizontal = 10.dp)
            ) {
                items(items = row.items, key = { item -> item.randomUuid }) { response ->
                    SearchResponseItem(
                        response = response,
                        action = searchAction,
                        modifier = Modifier.width(120.dp)
                    )
                }
            }
        }
    }
}
