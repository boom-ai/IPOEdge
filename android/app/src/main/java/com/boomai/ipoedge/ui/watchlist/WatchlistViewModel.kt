package com.boomai.ipoedge.ui.watchlist

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.boomai.ipoedge.data.remote.IpoStatus
import com.boomai.ipoedge.data.remote.IpoSummary
import com.boomai.ipoedge.data.repo.IpoFlags
import com.boomai.ipoedge.data.repo.IpoRepository
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

data class WatchlistUiState(
    val items: List<IpoSummary> = emptyList(),
    val flags: Map<String, IpoFlags> = emptyMap(),
    val loading: Boolean = true,
)

class WatchlistViewModel(repo: IpoRepository) : ViewModel() {
    private fun order(s: IpoStatus): Int = when (s) {
        IpoStatus.OPEN -> 0
        IpoStatus.UPCOMING -> 1
        IpoStatus.CLOSED -> 2
        IpoStatus.ALLOTTED -> 3
        IpoStatus.LISTED -> 4
        IpoStatus.UNKNOWN -> 5
    }

    val state: StateFlow<WatchlistUiState> = combine(repo.ipos, repo.flags) { ipos, flags ->
        WatchlistUiState(
            items = ipos.filter { flags[it.id]?.watched == true }.sortedBy { order(it.status) },
            flags = flags,
            loading = false,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), WatchlistUiState())
}
