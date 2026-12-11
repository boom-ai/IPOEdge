package com.boomai.ipoedge.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.boomai.ipoedge.data.remote.IpoSummary
import com.boomai.ipoedge.data.remote.toUserMessage
import com.boomai.ipoedge.data.repo.IpoFlags
import com.boomai.ipoedge.data.repo.IpoRepository
import com.boomai.ipoedge.util.Fmt
import com.boomai.ipoedge.util.HomeLogic
import com.boomai.ipoedge.util.HomeSort
import com.boomai.ipoedge.util.HomeTab
import com.boomai.ipoedge.util.SummaryFilter
import com.boomai.ipoedge.util.IpoLogic
import com.boomai.ipoedge.util.TypeFilter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Instant

data class HomeUiState(
    val tab: HomeTab = HomeTab.OPEN,
    val type: TypeFilter = TypeFilter.ALL,
    val query: String = "",
    val items: List<IpoSummary> = emptyList(),
    val tabCounts: Map<HomeTab, Int> = emptyMap(),
    val flags: Map<String, IpoFlags> = emptyMap(),
    /** True until the first cache read finished. */
    val loadingCache: Boolean = true,
    val hasAnyData: Boolean = false,
    val refreshing: Boolean = false,
    val error: String? = null,
    val lastUpdated: Instant? = null,
    val sort: HomeSort = HomeSort.DEFAULT,
    val summaryFilter: SummaryFilter? = null,
    val summaryCounts: Map<SummaryFilter, Int> = emptyMap(),
    /** IPO ids picked for comparison, in pick order (max [MAX_COMPARE]). */
    val compareIds: List<String> = emptyList(),
)

class HomeViewModel(private val repo: IpoRepository) : ViewModel() {

    private data class Filters(
        val tab: HomeTab = HomeTab.OPEN,
        val type: TypeFilter = TypeFilter.ALL,
        val query: String = "",
        val sort: HomeSort = HomeSort.DEFAULT,
        val summary: SummaryFilter? = null,
        val compare: List<String> = emptyList(),
    )
    private data class Refresh(val running: Boolean = false, val error: String? = null)

    private val filters = MutableStateFlow(Filters())
    private val refreshState = MutableStateFlow(Refresh())

    val state: StateFlow<HomeUiState> = combine(
        repo.ipos,
        repo.flags,
        repo.lastUpdated,
        filters,
        refreshState,
    ) { ipos, flags, updated, f, r ->
        val scoped = ipos.filter { f.type.matches(it.type) && IpoLogic.matchesQuery(it, f.query) }
        val counts = HomeTab.entries.associateWith { tab -> scoped.count { tab.matches(it.status) } }
        val today = Fmt.todayIst()
        val base = if (f.summary != null) {
            IpoLogic.sortFor(HomeTab.OPEN, scoped.filter { f.summary.matches(it, today) })
        } else {
            IpoLogic.sortFor(f.tab, scoped.filter { f.tab.matches(it.status) })
        }
        val items = HomeLogic.sort(base, f.sort, today)
        HomeUiState(
            tab = f.tab,
            type = f.type,
            query = f.query,
            items = items,
            tabCounts = counts,
            flags = flags,
            loadingCache = false,
            hasAnyData = ipos.isNotEmpty(),
            refreshing = r.running,
            error = r.error,
            lastUpdated = updated,
            sort = f.sort,
            summaryFilter = f.summary,
            summaryCounts = HomeLogic.summaryCounts(scoped, today),
            compareIds = f.compare.filter { id -> ipos.any { it.id == id } },
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HomeUiState())

    init {
        refresh()
    }

    fun selectTab(tab: HomeTab) = filters.update { it.copy(tab = tab, summary = null) }
    fun setSort(sort: HomeSort) = filters.update { it.copy(sort = sort) }
    fun toggleSummary(f: SummaryFilter) = filters.update { it.copy(summary = if (it.summary == f) null else f) }
    fun toggleCompare(id: String) = filters.update {
        val c = it.compare
        it.copy(compare = if (id in c) c - id else if (c.size < MAX_COMPARE) c + id else c)
    }
    fun clearCompare() = filters.update { it.copy(compare = emptyList()) }
    fun selectType(type: TypeFilter) = filters.update { it.copy(type = type) }
    fun setQuery(q: String) = filters.update { it.copy(query = q) }

    fun refresh() {
        if (refreshState.value.running) return
        refreshState.value = Refresh(running = true)
        viewModelScope.launch {
            val result = repo.refresh()
            refreshState.value = Refresh(running = false, error = result.exceptionOrNull()?.toUserMessage())
        }
    }

    companion object {
        const val MAX_COMPARE = 3
    }
}
