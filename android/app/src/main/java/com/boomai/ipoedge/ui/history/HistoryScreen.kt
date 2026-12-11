package com.boomai.ipoedge.ui.history

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.boomai.ipoedge.data.remote.HistoryIpo
import com.boomai.ipoedge.ui.LocalAppContainer
import com.boomai.ipoedge.ui.components.EmptyView
import com.boomai.ipoedge.ui.components.ErrorView
import com.boomai.ipoedge.ui.components.LoadingView
import com.boomai.ipoedge.ui.components.LogoImage
import com.boomai.ipoedge.ui.components.StatBlock
import com.boomai.ipoedge.ui.components.TypeChip
import com.boomai.ipoedge.ui.components.signColor
import com.boomai.ipoedge.ui.vmFactory
import com.boomai.ipoedge.util.Fmt
import com.boomai.ipoedge.util.HistorySort
import com.boomai.ipoedge.util.HistoryStats
import com.boomai.ipoedge.util.IpoLogic
import com.boomai.ipoedge.util.TypeFilter

@Composable
fun HistoryScreen(onOpenIpo: (String) -> Unit) {
    val container = LocalAppContainer.current
    val vm: HistoryViewModel = viewModel(factory = vmFactory { HistoryViewModel(container.repository) })
    val state by vm.state.collectAsStateWithLifecycle()

    Scaffold(containerColor = MaterialTheme.colorScheme.background) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp)) {
                Text("History", style = MaterialTheme.typography.headlineSmall)
                Text(
                    "Past IPOs and how they listed",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            OutlinedTextField(
                value = state.query,
                onValueChange = vm::setQuery,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                placeholder = { Text("Search past IPOs") },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                trailingIcon = {
                    if (state.query.isNotEmpty()) {
                        IconButton(onClick = { vm.setQuery("") }) { Icon(Icons.Filled.Close, contentDescription = "Clear search") }
                    }
                },
                singleLine = true,
                shape = MaterialTheme.shapes.medium,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                colors = OutlinedTextFieldDefaults.colors(
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                    unfocusedBorderColor = MaterialTheme.colorScheme.surfaceVariant,
                ),
            )

            val chipColors = FilterChipDefaults.filterChipColors(
                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
            )

            Row(
                Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(selected = state.year == null, onClick = { vm.selectYear(null) }, label = { Text("All years") }, colors = chipColors)
                // Show the selected year even if the server has not listed it yet.
                val years = (state.years + listOfNotNull(state.year)).distinct().sortedDescending()
                years.forEach { y ->
                    FilterChip(selected = state.year == y, onClick = { vm.selectYear(y) }, label = { Text(y.toString()) }, colors = chipColors)
                }
            }

            Row(
                Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TypeFilter.entries.forEach { t ->
                    FilterChip(selected = state.type == t, onClick = { vm.selectType(t) }, label = { Text(t.label) }, colors = chipColors)
                }
                Spacer(Modifier.size(8.dp))
                Text("Sort", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                HistorySort.entries.forEach { s ->
                    FilterChip(selected = state.sort == s, onClick = { vm.setSort(s) }, label = { Text(s.label) }, colors = chipColors)
                }
            }

            Box(Modifier.weight(1f).fillMaxWidth()) {
                when {
                    state.loading && state.items.isEmpty() -> LoadingView("Loading history…")
                    state.error != null && state.items.isEmpty() -> ErrorView(state.error!!, onRetry = vm::retry)
                    state.items.isEmpty() -> EmptyView(
                        "No IPOs found",
                        if (state.query.isNotBlank()) "Try a different search." else "History for this selection has not been collected yet.",
                    )
                    else -> LazyColumn(
                        Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        item("stats") { StatsHeader(state.stats) }
                        items(state.items, key = { it.id }) { ipo -> HistoryRow(ipo, onClick = { onOpenIpo(ipo.id) }) }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatsHeader(stats: HistoryStats) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatBlock("IPOs", stats.count.toString(), Modifier.weight(1f))
                StatBlock("Avg listing gain", Fmt.percent(stats.averageGain, signed = true, decimals = 1), Modifier.weight(1.3f), signColor(stats.averageGain))
                StatBlock("Median", Fmt.percent(stats.medianGain, signed = true, decimals = 1), Modifier.weight(1f), signColor(stats.medianGain))
                StatBlock("Positive", Fmt.percent(stats.positivePercent, decimals = 0), Modifier.weight(1f))
            }
            if (stats.withGain < stats.count) {
                Spacer(Modifier.height(6.dp))
                Text(
                    "Gain stats use the ${stats.withGain} IPOs with a known listing price.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun HistoryRow(ipo: HistoryIpo, onClick: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                LogoImage(ipo.logoUrl, ipo.name, 40.dp)
                Spacer(Modifier.size(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(ipo.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        TypeChip(IpoLogic.typeLabel(ipo.type))
                        Text(
                            "Listed ${Fmt.dateLong(ipo.listingDate)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        Fmt.percent(ipo.listingGainPercent, signed = true, decimals = 1),
                        style = MaterialTheme.typography.titleMedium,
                        color = signColor(ipo.listingGainPercent),
                    )
                    Text("listing gain", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatBlock("Issue price", Fmt.rupee(ipo.issuePrice), Modifier.weight(1f))
                StatBlock("Subscription", Fmt.times(ipo.subscriptionTotal), Modifier.weight(1f))
                StatBlock("Current gain", Fmt.percent(ipo.currentGainPercent, signed = true, decimals = 1), Modifier.weight(1f), signColor(ipo.currentGainPercent))
            }
        }
    }
}
