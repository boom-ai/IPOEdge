package com.boomai.ipoedge.ui.allotment

import com.boomai.ipoedge.ui.components.InlineAction
import com.boomai.ipoedge.ui.components.ScreenHeader
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.boomai.ipoedge.data.allotment.AllotmentResult
import com.boomai.ipoedge.data.allotment.AllotmentState
import com.boomai.ipoedge.data.pan.PanEntry
import com.boomai.ipoedge.data.pan.VaultStatus
import com.boomai.ipoedge.data.remote.IpoSummary
import com.boomai.ipoedge.ui.LocalAppContainer
import com.boomai.ipoedge.ui.components.EmptyView
import com.boomai.ipoedge.ui.components.LoadingView
import com.boomai.ipoedge.ui.components.LogoImage
import com.boomai.ipoedge.ui.components.StatusChip
import com.boomai.ipoedge.ui.theme.extra
import com.boomai.ipoedge.ui.vmFactory
import com.boomai.ipoedge.util.Fmt
import com.boomai.ipoedge.util.IpoLogic
import com.boomai.ipoedge.util.Pan

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AllotmentScreen(initialIpoId: String?, onAddPan: () -> Unit, onBack: () -> Unit) {
    val container = LocalAppContainer.current
    val vm: AllotmentViewModel = viewModel(factory = vmFactory { AllotmentViewModel(container.repository, container.panVault, container.savedResults) })
    val state by vm.state.collectAsStateWithLifecycle()
    var pickerOpen by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(initialIpoId) { vm.preselect(initialIpoId) }
    LaunchedEffect(state.message) {
        val m = state.message
        if (m != null) {
            snackbar.showSnackbar(m)
            vm.dismissMessage()
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            ScreenHeader("Allotment", "Checked straight with the registrar", onBack)

            when {
                state.loadingCache -> LoadingView()
                state.ipos.isEmpty() -> EmptyView("No IPOs yet", "Open the IPOs tab and pull to refresh first.")
                else -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    item("picker") { IpoPickerCard(state.selected) { pickerOpen = true } }

                    when {
                        state.vaultStatus == VaultStatus.UNAVAILABLE -> item("vault") {
                            NoticeCard("Secure storage isn't available on this device, so saved PANs can't be read.")
                        }
                        state.pans.isEmpty() -> item("nopan") {
                            Surface(
                                shape = MaterialTheme.shapes.large,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                color = MaterialTheme.colorScheme.surface,
                            ) {
                                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                                    Text("No PANs saved", style = MaterialTheme.typography.titleSmall)
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        "Add the PANs you applied with. They stay encrypted on this device.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Spacer(Modifier.height(12.dp))
                                    OutlinedButton(onClick = onAddPan) { Text("Add a PAN") }
                                }
                            }
                        }
                        else -> {
                            item("check") {
                                Button(
                                    onClick = vm::checkAll,
                                    enabled = state.selected != null && !state.running,
                                    modifier = Modifier.fillMaxWidth().height(48.dp),
                                    shape = MaterialTheme.shapes.medium,
                                ) {
                                    if (state.running) {
                                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                                        Spacer(Modifier.width(10.dp))
                                        Text("Checking…")
                                    } else {
                                        Text("Check all PANs")
                                    }
                                }
                            }
                            val offSite = state.selected?.takeIf { state.notOnRegistrar && !state.running }?.let { IpoLogic.notOnRegistrar(it, Fmt.todayIst()) }
                            if (offSite != null) {
                                item("offsite") {
                                    Column(Modifier.padding(top = 4.dp)) {
                                        Text(offSite.first, style = MaterialTheme.typography.titleSmall)
                                        Spacer(Modifier.height(2.dp))
                                        Text(offSite.second, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                            if (state.hasResults && (offSite == null || state.confirmedCount > 0)) {
                                item("summary") {
                                    Text(
                                        IpoLogic.allotmentSummaryLine(state.allottedCount, state.confirmedCount, state.pans.size),
                                        style = MaterialTheme.typography.titleSmall,
                                        color = if (state.allottedCount > 0) MaterialTheme.extra.gain else MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.padding(top = 4.dp),
                                    )
                                }
                            }
                            items(state.pans, key = { it.id }) { entry ->
                                PanResultRow(
                                    entry = entry,
                                    row = state.rows[entry.id],
                                    onRetry = { vm.retry(entry) },
                                    onCaptcha = { vm.openCaptcha(entry) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (pickerOpen) {
        IpoPickerSheet(
            ipos = state.ipos,
            selectedId = state.selected?.id,
            onPick = {
                vm.select(it.id)
                pickerOpen = false
            },
            onDismiss = { pickerOpen = false },
        )
    }

    state.captcha?.let { CaptchaSheet(it, onClose = vm::closeCaptcha) }
}

@Composable
private fun NoticeCard(text: String) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.extra.cautionContainer,
        contentColor = MaterialTheme.extra.caution,
    ) {
        Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.fillMaxWidth().padding(16.dp))
    }
}

@Composable
private fun IpoPickerCard(selected: IpoSummary?, onClick: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            if (selected != null) {
                LogoImage(selected.logoUrl, selected.name, 40.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(Fmt.shortName(selected.name), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(4.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatusChip(selected.status)
                        Text(
                            IpoLogic.registrarShort(selected.registrar?.name),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            } else {
                Text("No IPO in allotment stage. Tap to choose one.", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            }
            Spacer(Modifier.width(8.dp))
            Text("Change", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun IpoPickerSheet(
    ipos: List<IpoSummary>,
    selectedId: String?,
    onPick: (IpoSummary) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var allotmentOnly by remember { mutableStateOf(true) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val list = ipos
        .filter { !allotmentOnly || IpoLogic.isAllotmentCandidate(it.status) }
        .filter { IpoLogic.matchesQuery(it, query) }
        .sortedByDescending { Fmt.parseDate(it.allotmentDate) ?: Fmt.parseDate(it.closeDate) ?: java.time.LocalDate.of(1970, 1, 1) }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState, containerColor = MaterialTheme.colorScheme.surface) {
        Column(Modifier.padding(horizontal = 16.dp).navigationBarsPadding()) {
            Text("Choose IPO", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("Search IPOs") },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                trailingIcon = {
                    if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Filled.Close, contentDescription = "Clear") }
                },
                singleLine = true,
                shape = MaterialTheme.shapes.medium,
            )
            Spacer(Modifier.height(8.dp))
            FilterChip(
                selected = allotmentOnly,
                onClick = { allotmentOnly = !allotmentOnly },
                label = { Text("Closed / allotment due only") },
            )
            Spacer(Modifier.height(4.dp))
            if (list.isEmpty()) {
                Text(
                    "No matching IPOs.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 24.dp),
                )
            } else {
                LazyColumn(Modifier.height(420.dp)) {
                    items(list, key = { it.id }) { ipo ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable { onPick(ipo) }
                                .padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            LogoImage(ipo.logoUrl, ipo.name, 36.dp)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    Fmt.shortName(ipo.name),
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    color = if (ipo.id == selectedId) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                )
                                IpoLogic.keyDateLine(ipo, Fmt.todayIst())?.let {
                                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            StatusChip(ipo.status)
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

// ---------------------------------------------------------------- rows

private fun statusText(r: AllotmentResult): String = when (r.state) {
    AllotmentState.ALLOTTED ->
        if (r.sharesAllotted != null) "Allotted ${Fmt.count(r.sharesAllotted)} shares" else "Allotted"
    AllotmentState.NOT_ALLOTTED -> "Not allotted"
    AllotmentState.NOT_APPLIED -> "No application found"
    AllotmentState.NOT_YET_PUBLISHED -> "No result"
    AllotmentState.NEEDS_CAPTCHA -> "Check on site"
    AllotmentState.ERROR -> "Error"
}

@Composable
private fun statusColor(state: AllotmentState): Color = when (state) {
    AllotmentState.ALLOTTED -> MaterialTheme.extra.gain
    AllotmentState.NOT_ALLOTTED -> MaterialTheme.extra.loss
    AllotmentState.ERROR -> MaterialTheme.extra.caution
    else -> MaterialTheme.colorScheme.onSurface
}

/** Rate-limit / timeout errors are retryable, so the WebView fallback is not offered for them. */
private fun isTransientError(message: String?): Boolean {
    val m = message?.lowercase() ?: return false
    return "rate-limit" in m || "rate limit" in m || "timed out" in m || "timeout" in m
}

@Composable
private fun PanResultRow(entry: PanEntry, row: RowState?, onRetry: () -> Unit, onCaptcha: () -> Unit) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(entry.nickname, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(Pan.mask(entry.pan), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                when (row) {
                    null -> Text(Fmt.DASH, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    RowState.Loading -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    is RowState.Done -> Text(
                        statusText(row.result),
                        style = MaterialTheme.typography.titleSmall,
                        color = statusColor(row.result.state),
                    )
                }
            }
            if (row is RowState.Done) {
                val r = row.result
                val details = listOfNotNull(
                    r.sharesApplied?.let { "Applied for ${Fmt.count(it)} shares" },
                    r.category?.takeIf { it.isNotBlank() },
                    // The reason for NOT_YET_PUBLISHED is the same for every PAN and is shown once above the list.
                    r.message?.takeIf { it.isNotBlank() && r.state != AllotmentState.NOT_APPLIED && r.state != AllotmentState.NOT_YET_PUBLISHED }?.let { Pan.scrub(it) },
                )
                if (details.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    Text(details.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                val webFallback = r.state == AllotmentState.NEEDS_CAPTCHA ||
                    (r.state == AllotmentState.ERROR && !isTransientError(r.message))
                if (webFallback) {
                    Spacer(Modifier.height(8.dp))
                    Button(onClick = onCaptcha, shape = MaterialTheme.shapes.medium) { Text("Open registrar page") }
                }
                if (r.state == AllotmentState.ERROR) {
                    InlineAction("Check again", onRetry)
                }
            }
        }
    }
}
