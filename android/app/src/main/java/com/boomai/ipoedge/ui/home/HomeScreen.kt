package com.boomai.ipoedge.ui.home

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.boomai.ipoedge.ui.LocalAppContainer
import com.boomai.ipoedge.ui.components.EmptyView
import com.boomai.ipoedge.ui.components.ErrorView
import com.boomai.ipoedge.ui.components.InlineNotice
import com.boomai.ipoedge.ui.components.IpoTile
import com.boomai.ipoedge.ui.components.LoadingView
import com.boomai.ipoedge.ui.components.rememberNow
import com.boomai.ipoedge.ui.vmFactory
import com.boomai.ipoedge.data.repo.IpoFlags
import com.boomai.ipoedge.util.Fmt
import com.boomai.ipoedge.util.HomeSort
import com.boomai.ipoedge.util.HomeTab
import com.boomai.ipoedge.util.SummaryFilter
import com.boomai.ipoedge.util.TypeFilter

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    onOpenIpo: (String) -> Unit,
    onOpenWatchlist: () -> Unit,
    onOpenCalendar: () -> Unit,
    onCompare: (List<String>) -> Unit,
) {
    val container = LocalAppContainer.current
    val vm: HomeViewModel = viewModel(factory = vmFactory { HomeViewModel(container.repository) })
    val state by vm.state.collectAsStateWithLifecycle()
    val now by rememberNow()
    val today = Fmt.todayIst()

    Scaffold(containerColor = MaterialTheme.colorScheme.background) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("IPOs", style = MaterialTheme.typography.headlineSmall)
                    val updated = state.lastUpdated
                    Text(
                        text = if (updated != null) "Updated ${Fmt.relativeAgo(updated, now)}" else if (state.refreshing) "Updating…" else "Not updated yet",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                var sortMenu by remember { mutableStateOf(false) }
                Box {
                    IconButton(onClick = { sortMenu = true }) {
                        Icon(
                            Icons.AutoMirrored.Filled.Sort,
                            contentDescription = "Sort",
                            tint = if (state.sort != HomeSort.DEFAULT) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    DropdownMenu(expanded = sortMenu, onDismissRequest = { sortMenu = false }) {
                        HomeSort.entries.forEach { opt ->
                            DropdownMenuItem(
                                text = { Text(opt.label) },
                                leadingIcon = { if (opt == state.sort) Icon(Icons.Filled.Check, contentDescription = "Selected") },
                                onClick = { vm.setSort(opt); sortMenu = false },
                            )
                        }
                    }
                }
                IconButton(onClick = onOpenCalendar) {
                    Icon(Icons.Filled.CalendarMonth, contentDescription = "Calendar", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(onClick = onOpenWatchlist) {
                    Icon(Icons.Filled.StarBorder, contentDescription = "Watchlist", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            if (state.hasAnyData) {
                Row(
                    Modifier
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SummaryFilter.entries.forEach { f ->
                        val n = state.summaryCounts[f] ?: 0
                        FilterChip(
                            selected = state.summaryFilter == f,
                            onClick = { vm.toggleSummary(f) },
                            label = { Text("${f.label} $n", maxLines = 1) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            ),
                        )
                    }
                }
            }

            OutlinedTextField(
                value = state.query,
                onValueChange = vm::setQuery,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                placeholder = { Text("Search IPOs") },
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

            TabRow(
                selectedTabIndex = HomeTab.entries.indexOf(state.tab),
                containerColor = MaterialTheme.colorScheme.background,
            ) {
                HomeTab.entries.forEach { tab ->
                    val count = state.tabCounts[tab] ?: 0
                    Tab(
                        selected = tab == state.tab && state.summaryFilter == null,
                        onClick = { vm.selectTab(tab) },
                        text = { Text(if (state.hasAnyData) "${tab.label} $count" else tab.label, maxLines = 1) },
                    )
                }
            }

            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TypeFilter.entries.forEach { t ->
                    FilterChip(
                        selected = state.type == t,
                        onClick = { vm.selectType(t) },
                        label = { Text(t.label) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        ),
                    )
                }
            }

            if (state.error != null && state.hasAnyData) {
                InlineNotice("${state.error}. Showing saved data.")
            }

            PullToRefreshBox(
                isRefreshing = state.refreshing && state.hasAnyData,
                onRefresh = vm::refresh,
                modifier = Modifier.weight(1f).fillMaxWidth(),
            ) {
                when {
                    state.loadingCache -> LoadingView()
                    !state.hasAnyData && state.refreshing -> LoadingView("Loading IPOs…")
                    !state.hasAnyData && state.error != null -> ErrorView(state.error!!, onRetry = vm::refresh)
                    state.items.isEmpty() -> EmptyView(
                        title = state.summaryFilter?.let { "Nothing in \"${it.label}\"" } ?: "No ${state.tab.label.lowercase()} IPOs",
                        message = if (state.query.isNotBlank() || state.type != TypeFilter.ALL) "Try clearing the search or filter." else "Pull down to refresh.",
                    )
                    else -> LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        items(state.items, key = { it.id }) { ipo ->
                            IpoTile(
                                ipo = ipo,
                                flags = state.flags[ipo.id] ?: IpoFlags(),
                                today = today,
                                onClick = { if (state.compareIds.isNotEmpty()) vm.toggleCompare(ipo.id) else onOpenIpo(ipo.id) },
                                onLongClick = { vm.toggleCompare(ipo.id) },
                                selected = ipo.id in state.compareIds,
                            )
                        }
                    }
                }
            }

            if (state.compareIds.isNotEmpty()) {
                Surface(color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth()) {
                    Row(
                        Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            "${state.compareIds.size} selected (long-press to add, up to 3)",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = vm::clearCompare) { Text("Clear") }
                        Button(
                            onClick = { onCompare(state.compareIds); vm.clearCompare() },
                            enabled = state.compareIds.size >= 2,
                        ) { Text("Compare") }
                    }
                }
            }
        }
    }
}
