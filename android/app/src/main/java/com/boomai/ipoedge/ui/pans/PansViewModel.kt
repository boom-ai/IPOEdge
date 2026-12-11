package com.boomai.ipoedge.ui.pans

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.boomai.ipoedge.data.pan.PanEntry
import com.boomai.ipoedge.data.pan.PanVault
import com.boomai.ipoedge.data.pan.VaultStatus
import com.boomai.ipoedge.util.PanFormErrors
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

data class PansUiState(
    val pans: List<PanEntry> = emptyList(),
    val status: VaultStatus = VaultStatus.LOADING,
)

class PansViewModel(private val vault: PanVault) : ViewModel() {
    val state: StateFlow<PansUiState> = combine(vault.entries, vault.status) { pans, status ->
        PansUiState(pans, status)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PansUiState())

    /** @return validation errors, or null when saved. [editingId] null means add. */
    fun save(editingId: String?, nickname: String, pan: String): PanFormErrors? =
        if (editingId == null) vault.add(nickname, pan) else vault.update(editingId, nickname, pan)

    fun delete(id: String) = vault.delete(id)
}
