package com.lagradost.quicknovel.ui.mainpage

import android.os.Bundle
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.lagradost.cloudstream4.state.ActionHandler
import com.lagradost.cloudstream4.state.DefaultEffectContainer
import com.lagradost.cloudstream4.state.DefaultStateContainer
import com.lagradost.cloudstream4.state.EffectContainer
import com.lagradost.cloudstream4.state.SingleActiveQuery
import com.lagradost.cloudstream4.state.StateContainer
import com.lagradost.quicknovel.APIRepository
import com.lagradost.quicknovel.BookDownloader2
import com.lagradost.quicknovel.downloader.BookReader
import com.lagradost.quicknovel.ui.common.ImmutableSearchResponse
import com.lagradost.quicknovel.ui.common.SearchResponseAction
import com.lagradost.quicknovel.ui.common.SearchResponseOperation
import com.lagradost.quicknovel.ui.common.updateItem
import com.lagradost.quicknovel.util.Apis.Companion.getApiFromName
import com.lagradost.quicknovel.util.AppUtils.openInBrowser
import kotlinx.collections.immutable.PersistentList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toPersistentList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.util.concurrent.CancellationException
import java.util.concurrent.TimeoutException

@Immutable
data class MainPageState(
    val openQuery: Boolean = false,
    val filter: FilterState = FilterState(),
    val filterVisual: FilterQueryVisual = FilterQueryVisual(),
    val query: QueryState = QueryState(),
    val dialog: MainPageDialog? = null,
    val apiName: String,
    val siteUrl: String = "",
)

@Immutable
data class QueryState(
    val loading: Boolean = true,
    val query: String = "",
    val items: PersistentList<ImmutableSearchResponse> = persistentListOf(),
    val error: Throwable? = null,
)

@Immutable
data class FilterState(
    val loading: Boolean = true,
    val items: PersistentList<ImmutableSearchResponse> = persistentListOf(),
    val error: Throwable? = null,
    val url: String = "",
    val query: FilterQuery = FilterQuery(),
    val endReached: Boolean = false,
)

internal fun mergeMainPageItems(
    existing: PersistentList<ImmutableSearchResponse>,
    incoming: List<ImmutableSearchResponse>,
): Pair<PersistentList<ImmutableSearchResponse>, Boolean> {
    if (incoming.isEmpty()) return existing to true
    val seenUrls = HashSet<String>(existing.size + incoming.size)
    existing.forEach { seenUrls.add(it.url) }
    val uniqueIncoming = incoming.filter { seenUrls.add(it.url) }
    if (uniqueIncoming.isEmpty()) return existing to true
    return existing.addingAll(uniqueIncoming) to false
}

@Immutable
data class FilterQueryVisual(
    val category: String? = null,
    val orderBy: String? = null,
    val tag: String? = null,
)

@Immutable
data class FilterQuery(
    val page: Int = 0,
    val category: Int = 0,
    val orderBy: Int = 0,
    val tag: Int = 0,
)

enum class DialogType {
    Tags, Category, OrderBy
}

@Immutable
data class MainPageDialog(
    val selected: Int,
    val options: PersistentList<String>,
    val type: DialogType,
)

@Immutable
sealed class MainPageAction {
    data class ResultAction(val action: SearchResponseAction) : MainPageAction()

    data class Search(val data: String) : MainPageAction()
    object Expand : MainPageAction()
    object Refresh : MainPageAction()
    data class OpenInBrowser(val url: String) : MainPageAction()
    object Back : MainPageAction()
    object Dismiss : MainPageAction()
    data class OpenDialog(val type: DialogType) : MainPageAction()
    data class SelectDialog(val type: DialogType, val selected: Int) : MainPageAction()
}

@Immutable
sealed class MainPageEffect {
    data class ErrorLoading(val error: Throwable) : MainPageEffect()
}

class MainPageViewModel2(
    val api: APIRepository,
    initQuery: FilterQuery,
) : ViewModel(), StateContainer<MainPageState> by DefaultStateContainer(
    MainPageState(
        filter = FilterState(query = initQuery), apiName = api.name, siteUrl = api.mainUrl
    )
), EffectContainer<MainPageEffect> by DefaultEffectContainer(), ActionHandler<MainPageAction> {
    companion object {
        fun provideFactory(bundle: Bundle) = viewModelFactory {
            initializer {
                val mainCategory = bundle.getInt("mainCategory", 0)
                val orderBy = bundle.getInt("orderBy", 0)
                val tag = bundle.getInt("tag", 0)
                val apiName = bundle.getString("apiName")!!
                MainPageViewModel2(
                    getApiFromName(apiName),
                    FilterQuery(page = 0, category = mainCategory, tag = tag, orderBy = orderBy)
                )
            }
        }
    }

    private val expandMutex = Mutex()
    private var expandJob: Job? = null

    init {
        expandJob = viewModelScope.launch {
            expand()
        }
    }

    suspend fun refresh() = withContext(Dispatchers.IO) {
        // Reset pagination and stale results before requesting page one again.
        updateState {
            copy(
                filter = filter.copy(
                    query = filter.query.copy(page = 0),
                    items = persistentListOf(),
                    loading = false,
                    error = null,
                    url = "",
                    endReached = false,
                )
            )
        }
        expand()
    }

    suspend fun expand() = withContext(Dispatchers.IO) {
        val currentFilter = state.value.filter
        if (currentFilter.endReached) return@withContext
        val from = currentFilter.query
        val fromList = currentFilter.items

        var lockAcquired = false
        try {
            expandMutex.lock()
            lockAcquired = true
            if (from != state.value.filter.query || state.value.filter.endReached) return@withContext

            val mainCategory = api.mainCategories.getOrNull(from.category)
            val tag = api.tags.getOrNull(from.tag)
            val orderBy = api.orderBys.getOrNull(from.orderBy)
            updateState {
                copy(
                    filterVisual = FilterQueryVisual(
                        category = mainCategory?.first, tag = tag?.first, orderBy = orderBy?.first
                    ), filter = filter.copy(
                        loading = true,
                    )
                )
            }

            val nextPage = from.page + 1
            val pageResult = try {
                withTimeout(45_000L) {
                    api.loadMainPageResult(
                        page = nextPage,
                        mainCategory = mainCategory?.second,
                        tag = tag?.second,
                        orderBy = orderBy?.second
                    )
                }
            } catch (_: TimeoutCancellationException) {
                Result.failure(TimeoutException("${api.name} timed out"))
            }
            pageResult.onFailure { error ->
                if (error is CancellationException) {
                    return@withContext
                }
                updateState {
                    copy(filter = filter.copy(loading = false, error = error))
                }
                postEffect {
                    MainPageEffect.ErrorLoading(error = error)
                }
            }.onSuccess { response ->
                val (newList, endReached) = mergeMainPageItems(fromList, response.list)
                updateState {
                    // Outdated query, drop it
                    if (this.filter.query != from) {
                        return@updateState copy(filter = filter.copy(loading = false))
                    }
                    copy(
                        filter = filter.copy(
                            loading = false,
                            error = null,
                            items = newList,
                            query = from.copy(page = nextPage),
                            url = response.url.ifBlank { filter.url },
                            endReached = endReached,
                        )
                    )
                }
            }
        } finally {
            // A coroutine cancelled while waiting for the mutex never acquired it.
            // Do not unlock another request's mutex or clear that request's loading UI.
            if (lockAcquired) {
                try {
                    withContext(NonCancellable) {
                        updateState {
                            if (filter.query == from) {
                                copy(filter = filter.copy(loading = false))
                            } else {
                                this
                            }
                        }
                    }
                } finally {
                    // Always release the mutex, even if state cleanup fails.
                    expandMutex.unlock()
                }
            }
        }
    }

    val searchQuery = SingleActiveQuery(Dispatchers.IO)
    suspend fun search(queryText: String) = searchQuery.launch {
        updateState {
            copy(openQuery = true, query = query.copy(loading = true, items = persistentListOf()))
        }
        api.searchResult(queryText).onFailure { error ->
            if (error is CancellationException) {
                return@launch
            }
            updateState {
                copy(query = query.copy(loading = false, error = error))
            }
            postEffect {
                MainPageEffect.ErrorLoading(error)
            }
        }.onSuccess { response ->
            updateState {
                copy(
                    query = query.copy(
                        items = response.toPersistentList(),
                        loading = false,
                        error = null,
                        query = queryText,
                    )
                )
            }
        }
    }

    override fun onAction(action: MainPageAction) {
        when (action) {
            is MainPageAction.ResultAction -> {
                resultAction(action.action)
            }

            is MainPageAction.Search -> {
                viewModelScope.launch {
                    search(action.data)
                }
            }

            is MainPageAction.Expand -> {
                if (state.value.filter.loading || state.value.filter.endReached || expandJob?.isActive == true) return
                expandJob = viewModelScope.launch {
                    expand()
                }
            }

            MainPageAction.Refresh -> {
                expandJob?.cancel()
                expandJob = viewModelScope.launch {
                    refresh()
                }
            }

            is MainPageAction.OpenInBrowser -> {
                openInBrowser(action.url)
            }

            is MainPageAction.Back -> {
                updateState { copy(openQuery = false) }
            }

            is MainPageAction.OpenDialog -> {
                val names = when (action.type) {
                    DialogType.Category -> api.mainCategories
                    DialogType.Tags -> api.tags
                    DialogType.OrderBy -> api.orderBys
                }.map { it.first }
                updateState {
                    copy(
                        dialog = MainPageDialog(
                            selected = when (action.type) {
                                DialogType.Category -> filter.query.category
                                DialogType.Tags -> filter.query.tag
                                DialogType.OrderBy -> filter.query.orderBy
                            }, options = names.toPersistentList(), type = action.type
                        )
                    )
                }
            }

            is MainPageAction.SelectDialog -> {
                updateState {
                    copy(
                        filter = filter.copy(
                            query = filter.query.copy(
                                tag = if (action.type == DialogType.Tags) action.selected else filter.query.tag,
                                category = if (action.type == DialogType.Category) action.selected else filter.query.category,
                                orderBy = if (action.type == DialogType.OrderBy) action.selected else filter.query.orderBy,
                                page = 0,
                            ), items = persistentListOf(), error = null, url = "", endReached = false
                        ), dialog = null
                    )
                }
                expandJob?.cancel()
                expandJob = viewModelScope.launch {
                    expand()
                }
            }

            MainPageAction.Dismiss -> {
                updateState {
                    copy(dialog = null)
                }
            }
        }
    }

    private fun resultAction(action: SearchResponseAction) {
        when (action.operation) {
            SearchResponseOperation.Stream -> {
                viewModelScope.launch {
                    BookReader.streamRead(action.response, generating = {
                        updateState {
                            copy(query = query.copy(items = query.items.updateItem(action.response) {
                                copy(generating = true)
                            }), filter = filter.copy(items = filter.items.updateItem(action.response) {
                                copy(generating = true)
                            }))
                        }
                    })

                    updateState {
                        copy(query = query.copy(items = query.items.updateItem(action.response) {
                            copy(generating = false)
                        }), filter = filter.copy(items = filter.items.updateItem(action.response) {
                            copy(generating = false)
                        }))
                    }
                }
            }

            else -> {
                action.doAction()
            }
        }
    }
}