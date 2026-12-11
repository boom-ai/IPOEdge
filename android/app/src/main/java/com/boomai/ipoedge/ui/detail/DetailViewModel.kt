package com.boomai.ipoedge.ui.detail

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.boomai.ipoedge.data.remote.IpoExtras
import com.boomai.ipoedge.data.remote.IpoSummary
import com.boomai.ipoedge.data.remote.toUserMessage
import com.boomai.ipoedge.data.repo.IpoFlags
import com.boomai.ipoedge.data.repo.IpoRepository
import com.boomai.ipoedge.work.UpiReminderScheduler
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Instant

data class DetailUiState(
    val summary: IpoSummary? = null,
    val extras: IpoExtras? = null,
    val fetchedAt: Instant? = null,
    val flags: IpoFlags = IpoFlags(),
    val loadingCache: Boolean = true,
    val refreshing: Boolean = false,
    val error: String? = null,
)

class DetailViewModel(
    private val repo: IpoRepository,
    private val ipoId: String,
    private val reminders: UpiReminderScheduler? = null,
) : ViewModel() {

    private data class Refresh(val running: Boolean = false, val error: String? = null)

    private val refreshState = MutableStateFlow(Refresh())

    val state: StateFlow<DetailUiState> = combine(
        repo.observeSummary(ipoId),
        repo.observeDetail(ipoId),
        repo.observeFlags(ipoId),
        refreshState,
    ) { listSummary, cached, flags, r ->
        DetailUiState(
            summary = listSummary ?: cached?.detail?.summary,
            extras = cached?.detail?.extras,
            fetchedAt = cached?.fetchedAt,
            flags = flags,
            loadingCache = false,
            refreshing = r.running,
            error = r.error,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DetailUiState())

    init {
        refresh()
    }

    fun refresh() {
        if (refreshState.value.running) return
        refreshState.value = Refresh(running = true)
        viewModelScope.launch {
            val result = repo.refreshDetail(ipoId)
            refreshState.value = Refresh(running = false, error = result.exceptionOrNull()?.toUserMessage())
        }
    }

    fun toggleWatch() {
        viewModelScope.launch { repo.toggleWatch(ipoId) }
    }

    fun toggleApplied() {
        viewModelScope.launch {
            val applied = repo.toggleApplied(ipoId)
            if (applied) {
                val s = state.value.summary
                if (s != null) reminders?.schedule(s.id, s.name, s.closeDate)
            } else {
                reminders?.cancel(ipoId)
            }
        }
    }
}
