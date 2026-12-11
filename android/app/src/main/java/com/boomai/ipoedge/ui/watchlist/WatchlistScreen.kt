package com.boomai.ipoedge.ui.watchlist

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.boomai.ipoedge.data.repo.IpoFlags
import com.boomai.ipoedge.ui.LocalAppContainer
import com.boomai.ipoedge.ui.components.EmptyView
import com.boomai.ipoedge.ui.components.IpoTile
import com.boomai.ipoedge.ui.components.LoadingView
import com.boomai.ipoedge.ui.vmFactory
import com.boomai.ipoedge.util.Fmt

@Composable
fun WatchlistScreen(onOpenIpo: (String) -> Unit) {
    val container = LocalAppContainer.current
    val vm: WatchlistViewModel = viewModel(factory = vmFactory { WatchlistViewModel(container.repository) })
    val state by vm.state.collectAsStateWithLifecycle()
    val today = Fmt.todayIst()

    Scaffold(containerColor = MaterialTheme.colorScheme.background) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 8.dp)) {
                Text("Watchlist", style = MaterialTheme.typography.headlineSmall)
                Text(
                    "You get alerts for starred IPOs: opening day, allotment and listing.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            when {
                state.loading -> LoadingView()
                state.items.isEmpty() -> EmptyView("Nothing starred", "Tap the star on an IPO's page to track it here.")
                else -> LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(state.items, key = { it.id }) { ipo ->
                        IpoTile(ipo, state.flags[ipo.id] ?: IpoFlags(), today, onClick = { onOpenIpo(ipo.id) })
                    }
                }
            }
        }
    }
}
