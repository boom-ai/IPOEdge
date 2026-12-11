package com.boomai.ipoedge.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.boomai.ipoedge.data.remote.IpoSummary
import com.boomai.ipoedge.data.remote.toUserMessage
import com.boomai.ipoedge.data.repo.IpoFlags
import com.boomai.ipoedge.data.repo.IpoRepository
import com.boomai.ipoedge.util.HomeTab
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
)

class HomeViewModel(private val repo: IpoRepository) : ViewModel() {

    private data class Filters(val tab: HomeTab = HomeTab.OPEN, val type: TypeFilter = TypeFilter.ALL, val query: String = "")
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
        val items = IpoLogic.sortFor(f.tab, scoped.filter { f.tab.matches(it.status) })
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
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HomeUiState())

    init {
        refresh()
    }

    fun selectTab(tab: HomeTab) = filters.update { it.copy(tab = tab) }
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
}
