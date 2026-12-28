package com.boomai.ipoedge.ui.subscription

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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.boomai.ipoedge.data.remote.IpoStatus
import com.boomai.ipoedge.data.remote.IpoSummary
import com.boomai.ipoedge.data.remote.Subscription
import com.boomai.ipoedge.ui.LocalAppContainer
import com.boomai.ipoedge.ui.components.ErrorView
import com.boomai.ipoedge.ui.components.InlineNotice
import com.boomai.ipoedge.ui.components.LoadingView
import com.boomai.ipoedge.ui.components.SectionCard
import com.boomai.ipoedge.ui.components.StatBlock
import com.boomai.ipoedge.ui.detail.DataTable
import com.boomai.ipoedge.ui.detail.DetailViewModel
import com.boomai.ipoedge.ui.vmFactory
import com.boomai.ipoedge.util.AllotmentEstimate
import com.boomai.ipoedge.util.AllotmentEstimator
import com.boomai.ipoedge.util.Fmt
import com.boomai.ipoedge.util.SubscriptionRows
import kotlinx.coroutines.delay

const val AUTO_REFRESH_MS = 5 * 60 * 1000L

private fun sourceLabel(src: String?): String? = when (src) {
    "NSE" -> "NSE"
    "BSE" -> "BSE"
    "COMBINED" -> "NSE + BSE combined"
    "AGGREGATOR" -> "Chittorgarh"
    else -> null
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SubscriptionScreen(ipoId: String, onBack: () -> Unit) {
    val container = LocalAppContainer.current
    val vm: DetailViewModel = viewModel(
        key = "sub/$ipoId",
        factory = vmFactory { DetailViewModel(container.repository, ipoId, container.upiReminders) },
    )
    val state by vm.state.collectAsStateWithLifecycle()
    val summary = state.summary
    val isOpen = summary?.status == IpoStatus.OPEN

    // Auto-refresh every 5 minutes, only while this screen is visible (STARTED) and the IPO is open.
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(isOpen, lifecycleOwner) {
        if (!isOpen) return@LaunchedEffect
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                delay(AUTO_REFRESH_MS)
                vm.refresh()
            }
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("Subscription", style = MaterialTheme.typography.titleMedium) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") } },
                actions = { IconButton(onClick = vm::refresh) { Icon(Icons.Filled.Refresh, contentDescription = "Refresh") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            when {
                state.loadingCache -> LoadingView()
                summary == null && state.refreshing -> LoadingView("Loading…")
                summary == null -> ErrorView(state.error ?: "This IPO isn't available offline.", onRetry = vm::refresh)
                else -> PullToRefreshBox(isRefreshing = state.refreshing, onRefresh = vm::refresh, modifier = Modifier.fillMaxSize()) {
                    val sub = state.extras?.subscription
                    LazyColumn(
                        Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        item("head") { Header(summary, sub, isOpen) }
                        if (state.error != null) item("notice") { InlineNotice("${state.error}. Showing saved data.") }
                        item("table") { CategoryTable(summary, sub) }
                        val lotSize = summary.lotSize
                        val lots = state.extras?.lots.orEmpty()
                        val retail = AllotmentEstimator.retail(sub, lotSize, lots)
                        val shni = AllotmentEstimator.sHni(sub, lotSize, lots)
                        if (retail != null || shni != null) {
                            item("estimate") { EstimatorCard(listOfNotNull(retail, shni)) }
                        }
                        item("chart") {
                            SectionCard("Day-wise subscription", trailing = "times") {
                                DayWiseChart(sub?.byDay.orEmpty())
                            }
                        }
                        val days = sub?.byDay.orEmpty()
                        val series = SubscriptionRows.activeSeries(days)
                        if (days.isNotEmpty() && series.isNotEmpty()) {
                            item("daytable") {
                                SectionCard("Day by day", trailing = "times") {
                                    // One row per category so every category fits, whatever the number of categories.
                                    val shown = days.takeLast(4)
                                    DataTable(
                                        headers = listOf("Category") + shown.map { Fmt.dateShort(it.date) },
                                        rows = series.map { s -> listOf(s.label) + shown.map { Fmt.times(s.pick(it)) } },
                                        boldLastRow = series.last().label == "Total",
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Header(summary: IpoSummary, sub: Subscription?, isOpen: Boolean) {
    val updated = Fmt.parseInstant(sub?.updatedAt ?: summary.subscriptionUpdatedAt)
    Column {
        Text(Fmt.shortName(summary.name), style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(2.dp))
        Text(
            "Updated ${Fmt.timeIst(updated)}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        sourceLabel(sub?.source)?.let {
            Text("Source: $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (isOpen) {
            Text(
                "Auto-refreshes every 5 minutes while this screen is open",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun CategoryTable(summary: IpoSummary, sub: Subscription?) {
    val rows = SubscriptionRows.rows(sub, summary.subscriptionTotal)
    SectionCard("By category") {
        if (rows.isEmpty()) {
            Text("Category-wise subscription is not published yet.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            return@SectionCard
        }
        val totalLast = rows.last().key == "TOTAL"
        DataTable(
            headers = listOf("Category", "Times", "Offered", "Bid for"),
            rows = rows.map { listOf(it.label, Fmt.times(it.data.times), Fmt.countCompact(it.data.sharesOffered), Fmt.countCompact(it.data.sharesBid)) },
            weights = listOf(1.6f, 1f, 1f, 1f),
            boldLastRow = totalLast,
        )
        Spacer(Modifier.height(8.dp))
        Text("Offered and bid are in shares. L = lakh, Cr = crore.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val more = rows.filter { it.data.applications != null || it.data.amountCr != null }
        if (more.isNotEmpty()) {
            val hasApps = more.any { it.data.applications != null }
            val hasAmount = more.any { it.data.amountCr != null }
            Spacer(Modifier.height(12.dp))
            DataTable(
                headers = listOfNotNull("Category", "Applications".takeIf { hasApps }, "Amount (₹ Cr)".takeIf { hasAmount }),
                rows = more.map {
                    listOfNotNull(
                        it.label,
                        Fmt.count(it.data.applications).takeIf { _ -> hasApps },
                        Fmt.number(it.data.amountCr, 2, padDecimals = true).takeIf { _ -> hasAmount },
                    )
                },
                boldLastRow = more.last().key == "TOTAL",
            )
        }
    }
}

@Composable
private fun EstimatorCard(estimates: List<AllotmentEstimate>) {
    SectionCard("Allotment chance", trailing = "Estimate") {
        estimates.forEachIndexed { i, e ->
            if (i > 0) Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatBlock("${e.segment} - chance (estimate)", Fmt.percent(e.chancePercent, decimals = if (e.chancePercent < 10) 1 else 0), Modifier.weight(1.4f))
                StatBlock("Lots available", Fmt.count(e.lotsAvailable), Modifier.weight(1f))
                StatBlock("Applications", Fmt.count(e.applications), Modifier.weight(1f))
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            "Estimate only: lots available divided by applications, assuming every applicant bids the minimum lots. Allotment is a lottery; this is not a guarantee.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

