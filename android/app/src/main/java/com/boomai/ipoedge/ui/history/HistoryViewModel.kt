package com.boomai.ipoedge.ui.history

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.boomai.ipoedge.data.remote.HistoryIpo
import com.boomai.ipoedge.data.remote.toUserMessage
import com.boomai.ipoedge.data.repo.IpoRepository
import com.boomai.ipoedge.util.Fmt
import com.boomai.ipoedge.util.HistoryLogic
import com.boomai.ipoedge.util.HistorySort
import com.boomai.ipoedge.util.HistoryStats
import com.boomai.ipoedge.util.TypeFilter
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class HistoryUiState(
    /** Null = all years. */
    val year: Int? = null,
    val years: List<Int> = emptyList(),
    val type: TypeFilter = TypeFilter.ALL,
    val query: String = "",
    val sort: HistorySort = HistorySort.DATE,
    val items: List<HistoryIpo> = emptyList(),
    val stats: HistoryStats = HistoryStats(0, 0, null, null, null),
    val loading: Boolean = true,
    val error: String? = null,
    val loadedOnce: Boolean = false,
)

class HistoryViewModel(private val repo: IpoRepository) : ViewModel() {

    private val _state = MutableStateFlow(HistoryUiState(year = Fmt.todayIst().year))
    val state: StateFlow<HistoryUiState> = _state

    private var raw: List<HistoryIpo> = emptyList()
    private var job: Job? = null

    init {
        load(debounceMs = 0)
    }

    fun selectYear(year: Int?) {
        _state.update { it.copy(year = year) }
        load(0)
    }

    fun selectType(type: TypeFilter) {
        _state.update { it.copy(type = type) }
        load(0)
    }

    fun setQuery(q: String) {
        _state.update { it.copy(query = q) }
        load(400)
    }

    fun setSort(sort: HistorySort) {
        _state.update { it.copy(sort = sort) }
        publish()
    }

    fun retry() = load(0)

    private fun publish() {
        _state.update {
            val sorted = HistoryLogic.sort(raw, it.sort)
            it.copy(items = sorted, stats = HistoryLogic.stats(sorted))
        }
    }

    private fun load(debounceMs: Long) {
        job?.cancel()
        job = viewModelScope.launch {
            if (debounceMs > 0) delay(debounceMs)
            _state.update { it.copy(loading = true, error = null) }
            val s = _state.value
            val typeParam = when (s.type) {
                TypeFilter.ALL -> null
                TypeFilter.MAINBOARD -> "MAINBOARD"
                TypeFilter.SME -> "SME"
            }
            val result = repo.history(s.year, typeParam, s.query)
            result.onSuccess { resp ->
                raw = resp.ipos
                _state.update { it.copy(years = resp.years.sortedDescending().ifEmpty { it.years }, loading = false, error = null, loadedOnce = true) }
                publish()
            }.onFailure { e ->
                _state.update { it.copy(loading = false, error = e.toUserMessage()) }
            }
        }
    }
}
