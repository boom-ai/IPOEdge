package com.boomai.ipoedge.ui.home

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ExperimentalMaterial3Api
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
import com.boomai.ipoedge.util.HomeTab
import com.boomai.ipoedge.util.TypeFilter

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(onOpenIpo: (String) -> Unit) {
    val container = LocalAppContainer.current
    val vm: HomeViewModel = viewModel(factory = vmFactory { HomeViewModel(container.repository) })
    val state by vm.state.collectAsStateWithLifecycle()
    val now by rememberNow()
    val today = Fmt.todayIst()

    Scaffold(containerColor = MaterialTheme.colorScheme.background) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp)) {
                Text("IPOs", style = MaterialTheme.typography.headlineSmall)
                val updated = state.lastUpdated
                Text(
                    text = if (updated != null) "Updated ${Fmt.relativeAgo(updated, now)}" else if (state.refreshing) "Updating…" else "Not updated yet",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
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
                        selected = tab == state.tab,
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
                        title = "No ${state.tab.label.lowercase()} IPOs",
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
                                onClick = { onOpenIpo(ipo.id) },
                            )
                        }
                    }
                }
            }
        }
    }
}
