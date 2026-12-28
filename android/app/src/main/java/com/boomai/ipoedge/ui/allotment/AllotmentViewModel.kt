package com.boomai.ipoedge.ui.allotment

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.boomai.ipoedge.data.allotment.AllotmentEngine
import com.boomai.ipoedge.data.allotment.AllotmentResult
import com.boomai.ipoedge.data.allotment.AllotmentState
import com.boomai.ipoedge.data.allotment.SavedResults
import com.boomai.ipoedge.util.Fmt
import com.boomai.ipoedge.data.pan.PanEntry
import com.boomai.ipoedge.data.pan.PanVault
import com.boomai.ipoedge.data.pan.VaultStatus
import com.boomai.ipoedge.data.remote.IpoSummary
import com.boomai.ipoedge.data.repo.IpoRepository
import com.boomai.ipoedge.util.HomeTab
import com.boomai.ipoedge.util.IpoLogic
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface RowState {
    data object Loading : RowState
    data class Done(val result: AllotmentResult) : RowState
}

data class CaptchaSession(val title: String, val url: String, val prefillJs: String) {
    /** prefillJs embeds the PAN: never let it reach logs or crash text. */
    override fun toString(): String = "CaptchaSession(title=$title, url=$url)"
}

data class AllotmentUiState(
    val ipos: List<IpoSummary> = emptyList(),
    val selected: IpoSummary? = null,
    val pans: List<PanEntry> = emptyList(),
    val vaultStatus: VaultStatus = VaultStatus.LOADING,
    val rows: Map<String, RowState> = emptyMap(),
    val running: Boolean = false,
    val captcha: CaptchaSession? = null,
    val message: String? = null,
    val loadingCache: Boolean = true,
) {
    val allottedCount: Int get() = rows.values.count { it is RowState.Done && it.result.state == AllotmentState.ALLOTTED }
    /** PANs with a real answer from the registrar. */
    val confirmedCount: Int get() = rows.values.count {
        it is RowState.Done && it.result.state in setOf(AllotmentState.ALLOTTED, AllotmentState.NOT_ALLOTTED, AllotmentState.NOT_APPLIED)
    }
    /** At least one PAN has no answer because the registrar does not show this IPO. */
    val notOnRegistrar: Boolean get() = rows.values.any { it is RowState.Done && it.result.state == AllotmentState.NOT_YET_PUBLISHED }
    val hasResults: Boolean get() = rows.values.any { it is RowState.Done }
}

class AllotmentViewModel(
    repo: IpoRepository,
    private val vault: PanVault,
    private val saved: SavedResults,
) : ViewModel() {

    private data class Local(
        val selectedId: String? = null,
        val rows: Map<String, RowState> = emptyMap(),
        val running: Boolean = false,
        val captcha: CaptchaSession? = null,
        val message: String? = null,
    )

    private val local = MutableStateFlow(Local())

    val state: StateFlow<AllotmentUiState> = combine(
        repo.ipos,
        vault.entries,
        vault.status,
        local,
    ) { ipos, pans, vaultStatus, l ->
        val selected = ipos.firstOrNull { it.id == l.selectedId } ?: defaultIpo(ipos)
        AllotmentUiState(
            ipos = ipos,
            selected = selected,
            pans = pans,
            vaultStatus = vaultStatus,
            rows = withSaved(selected, pans, l.rows),
            running = l.running,
            captcha = l.captcha,
            message = l.message,
            loadingCache = false,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AllotmentUiState())

    /** A stored final answer fills a row that has no live one, e.g. after the registrar removed the IPO. */
    private fun withSaved(ipo: IpoSummary?, pans: List<PanEntry>, rows: Map<String, RowState>): Map<String, RowState> {
        if (ipo == null) return rows
        val out = rows.toMutableMap()
        for (p in pans) {
            val live = rows[p.id]
            if (live == RowState.Loading || (live as? RowState.Done)?.result?.state in FINAL) continue
            saved.get(ipo.id, p.id, p.pan)?.let { out[p.id] = RowState.Done(it) }
        }
        return out
    }

    private fun save(ipo: IpoSummary, entry: PanEntry, result: AllotmentResult) =
        saved.put(ipo.id, entry.id, result, Fmt.dateShort(Fmt.todayIst()))

    private fun defaultIpo(ipos: List<IpoSummary>): IpoSummary? {
        val candidates = ipos.filter { IpoLogic.isAllotmentCandidate(it.status) }
        return IpoLogic.sortFor(HomeTab.ALLOTMENT, candidates).firstOrNull()
    }

    /** Used when arriving from the detail screen's "Check allotment" button. */
    fun preselect(ipoId: String?) {
        if (ipoId == null || local.value.selectedId == ipoId) return
        select(ipoId)
    }

    fun select(ipoId: String) {
        local.update { it.copy(selectedId = ipoId, rows = emptyMap(), message = null) }
    }

    fun dismissMessage() = local.update { it.copy(message = null) }

    fun checkAll() {
        val s = state.value
        val ipo = s.selected ?: return
        if (s.pans.isEmpty() || local.value.running) return
        local.update { it.copy(running = true, rows = s.pans.associate { p -> p.id to RowState.Loading }, message = null) }
        viewModelScope.launch {
            val results = runCheck(ipo, s.pans.map { it.pan })
            s.pans.forEach { p -> results[p.pan]?.let { save(ipo, p, it) } }
            local.update { cur ->
                cur.copy(
                    running = false,
                    rows = s.pans.associate { p -> p.id to RowState.Done(results[p.pan] ?: failure(p.pan, ipo, "No result returned")) },
                )
            }
        }
    }

    fun retry(entry: PanEntry) {
        val ipo = state.value.selected ?: return
        local.update { it.copy(rows = it.rows + (entry.id to RowState.Loading)) }
        viewModelScope.launch {
            val r = runCheck(ipo, listOf(entry.pan))[entry.pan] ?: failure(entry.pan, ipo, "No result returned")
            save(ipo, entry, r)
            local.update { it.copy(rows = it.rows + (entry.id to RowState.Done(r))) }
        }
    }

    private suspend fun runCheck(ipo: IpoSummary, pans: List<String>): Map<String, AllotmentResult> {
        val results: List<AllotmentResult> = try {
            AllotmentEngine.checkAll(ipo.name, ipo.registrar?.code, pans)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emptyList()
        }
        return results.associateBy { it.pan.trim().uppercase() }
    }

    private fun failure(pan: String, ipo: IpoSummary, message: String) = AllotmentResult(
        pan = pan,
        state = AllotmentState.ERROR,
        message = message,
        registrar = ipo.registrar?.code ?: "",
    )

    // ------------------------------------------------------------ captcha fallback

    fun openCaptcha(entry: PanEntry) {
        val ipo = state.value.selected ?: return
        val result = (local.value.rows[entry.id] as? RowState.Done)?.result
        // Null / unknown code is fine: the engine then searches every registrar's issue list.
        val code = result?.registrar?.takeIf { it.isNotBlank() && it != "UNKNOWN" } ?: ipo.registrar?.code
        viewModelScope.launch {
            val fallback = try {
                AllotmentEngine.webFallback(ipo.name, code, entry.pan)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            if (fallback == null) {
                local.update { it.copy(message = "Couldn't find this IPO on the registrar's page. Try again later.") }
            } else {
                local.update { it.copy(captcha = CaptchaSession(title = ipo.name, url = fallback.url, prefillJs = fallback.prefillJs)) }
            }
        }
    }

    fun closeCaptcha() = local.update { it.copy(captcha = null) }

    private companion object {
        val FINAL = setOf(AllotmentState.ALLOTTED, AllotmentState.NOT_ALLOTTED, AllotmentState.NOT_APPLIED)
    }
}
