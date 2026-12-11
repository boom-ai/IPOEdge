package com.boomai.ipoedge.ui.detail

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.boomai.ipoedge.data.remote.IpoExtras
import com.boomai.ipoedge.data.remote.IpoStatus
import com.boomai.ipoedge.data.remote.IpoSummary
import com.boomai.ipoedge.ui.LocalAppContainer
import com.boomai.ipoedge.ui.components.CircleDot
import com.boomai.ipoedge.ui.components.ErrorView
import com.boomai.ipoedge.ui.components.InlineNotice
import com.boomai.ipoedge.ui.components.KeyValueRow
import com.boomai.ipoedge.ui.components.LoadingView
import com.boomai.ipoedge.ui.components.LogoImage
import com.boomai.ipoedge.ui.components.SectionCard
import com.boomai.ipoedge.ui.components.SmallChip
import com.boomai.ipoedge.ui.components.SoftDivider
import com.boomai.ipoedge.ui.components.StatBlock
import com.boomai.ipoedge.ui.components.StatusChip
import com.boomai.ipoedge.ui.components.TypeChip
import com.boomai.ipoedge.ui.components.gmpText
import com.boomai.ipoedge.ui.components.rememberNow
import com.boomai.ipoedge.ui.components.signColor
import com.boomai.ipoedge.ui.share.ShareCardDialog
import com.boomai.ipoedge.ui.theme.extra
import com.boomai.ipoedge.ui.vmFactory
import com.boomai.ipoedge.util.Fmt
import com.boomai.ipoedge.util.IpoLogic
import com.boomai.ipoedge.util.ListingGain
import java.time.LocalDate

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DetailScreen(
    ipoId: String,
    onBack: () -> Unit,
    onCheckAllotment: (String) -> Unit,
    onOpenSubscription: (String) -> Unit = {},
) {
    val container = LocalAppContainer.current
    val vm: DetailViewModel = viewModel(
        key = "detail/$ipoId",
        factory = vmFactory { DetailViewModel(container.repository, ipoId, container.upiReminders) },
    )
    val state by vm.state.collectAsStateWithLifecycle()
    val now by rememberNow()
    val context = LocalContext.current
    val summary = state.summary
    val today = Fmt.todayIst()
    var showShare by remember { mutableStateOf(false) }
    if (showShare && summary != null) {
        ShareCardDialog(
            ipo = summary,
            onShareText = { showShare = false; shareIpo(context, summary, state.extras) },
            onDismiss = { showShare = false },
        )
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text(summary?.name ?: "IPO", maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                },
                actions = {
                    if (summary != null) {
                        IconButton(onClick = vm::toggleWatch) {
                            Icon(
                                if (state.flags.watched) Icons.Filled.Star else Icons.Filled.StarBorder,
                                contentDescription = if (state.flags.watched) "Remove from watchlist" else "Add to watchlist",
                                tint = if (state.flags.watched) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        IconButton(onClick = { showShare = true }) {
                            Icon(Icons.Filled.Share, contentDescription = "Share")
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
        bottomBar = {
            if (summary != null) {
                Surface(color = MaterialTheme.colorScheme.background, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
                    Button(
                        onClick = { onCheckAllotment(summary.id) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp)
                            .height(48.dp),
                        shape = MaterialTheme.shapes.medium,
                    ) { Text("Check allotment") }
                }
            }
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            when {
                state.loadingCache -> LoadingView()
                summary == null && state.refreshing -> LoadingView("Loading…")
                summary == null -> ErrorView(state.error ?: "This IPO isn't available offline.", onRetry = vm::refresh)
                else -> PullToRefreshBox(
                    isRefreshing = state.refreshing,
                    onRefresh = vm::refresh,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    LazyColumn(
                        Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        item("header") {
                            HeaderCard(
                                summary = summary,
                                extras = state.extras,
                                applied = state.flags.applied,
                                onToggleApplied = vm::toggleApplied,
                            )
                        }
                        val extras = state.extras
                        if (extras == null) {
                            item("pending") {
                                SectionCard("Details") {
                                    Text(
                                        text = if (state.refreshing) "Loading full details…" else (state.error?.let { "$it. Pull down to retry." } ?: "Full details not available yet."),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            item("timeline") { TimelineCard(summary, today) }
                            item("calc") { CalculatorCard(summary) }
                        } else {
                            if (state.error != null) item("notice") { InlineNotice("${state.error}. Showing saved data.") }
                            item("overview") { OverviewCard(summary, extras) }
                            item("timeline") { TimelineCard(summary, today) }
                            item("lots") { LotsCard(summary, extras) }
                            item("subscription") { SubscriptionCard(summary, extras, onOpenFull = { onOpenSubscription(summary.id) }) }
                            item("gmp") { GmpCard(summary, extras) }
                            item("financials") { FinancialsCard(extras) }
                            item("kpis") { KpiCard(extras) }
                            item("anchor") { AnchorCard(extras) }
                            item("people") { PeopleCard(extras) }
                            item("docs") { DocumentsCard(extras) }
                            item("calc") { CalculatorCard(summary) }
                            item("sources") { SourcesCard(extras) }
                        }
                        item("footer") {
                            Text(
                                text = buildString {
                                    state.fetchedAt?.let { append("Details updated ${Fmt.relativeAgo(it, now)}. ") }
                                    append("GMP is unofficial grey-market data and may be wrong. This is not investment advice.")
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 4.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- header

@Composable
private fun HeaderCard(summary: IpoSummary, extras: IpoExtras?, applied: Boolean, onToggleApplied: () -> Unit) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                LogoImage(summary.logoUrl, summary.name, 56.dp)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(summary.name, style = MaterialTheme.typography.titleMedium)
                    val sub = listOfNotNull(summary.symbol, summary.exchanges.takeIf { it.isNotEmpty() }?.joinToString(", ") { it.replace('_', ' ') })
                    if (sub.isNotEmpty()) {
                        Text(sub.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        TypeChip(IpoLogic.typeLabel(summary.type))
                        StatusChip(summary.status)
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatBlock("Price band", Fmt.priceBand(summary.priceBandLow, summary.priceBandHigh), Modifier.weight(1.4f))
                StatBlock("Lot size", Fmt.count(summary.lotSize), Modifier.weight(1f))
                StatBlock("Issue size", Fmt.crore(summary.issueSizeCr), Modifier.weight(1.2f))
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (summary.status == IpoStatus.LISTED) {
                    StatBlock("Listed at", Fmt.rupee(summary.listingPrice), Modifier.weight(1.4f))
                    StatBlock("Current", Fmt.rupee(summary.currentPrice), Modifier.weight(1f))
                    StatBlock("Gain", Fmt.percent(summary.listingGainPercent, signed = true), Modifier.weight(1.2f), signColor(summary.listingGainPercent))
                } else {
                    StatBlock("GMP", gmpText(summary.gmp, summary.gmpPercent), Modifier.weight(1.4f), signColor(summary.gmp))
                    StatBlock("Est. listing", Fmt.rupee(summary.estListingPrice), Modifier.weight(1f))
                    StatBlock("Subscribed", Fmt.times(summary.subscriptionTotal), Modifier.weight(1.2f))
                }
            }
            val minInvest = extras?.lots?.firstOrNull { it.category == "RETAIL" }?.amount
            if (minInvest != null) {
                Spacer(Modifier.height(12.dp))
                Text(
                    "Minimum retail investment ${Fmt.rupee(minInvest)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(14.dp))
            FilterChip(
                selected = applied,
                onClick = onToggleApplied,
                label = { Text(if (applied) "I applied" else "Mark as applied") },
                leadingIcon = if (applied) {
                    { Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(FilterChipDefaults.IconSize)) }
                } else null,
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                    selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                ),
            )
        }
    }
}

// ---------------------------------------------------------------- overview

@Composable
private fun OverviewCard(summary: IpoSummary, extras: IpoExtras) {
    SectionCard("Overview") {
        var expanded by remember { mutableStateOf(false) }
        val about = extras.about
        if (!about.isNullOrBlank()) {
            Text(
                about,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = if (expanded) Int.MAX_VALUE else 4,
                overflow = TextOverflow.Ellipsis,
            )
            if (about.length > 200) {
                TextButton(onClick = { expanded = !expanded }) { Text(if (expanded) "Show less" else "Read more") }
            }
            Spacer(Modifier.height(8.dp))
        }
        KeyValueRow("Issue size", Fmt.crore(summary.issueSizeCr))
        KeyValueRow("Fresh issue", Fmt.crore(extras.freshIssueCr))
        KeyValueRow("Offer for sale", Fmt.crore(extras.ofsCr))
        KeyValueRow("Face value", Fmt.rupee(extras.faceValue))
        KeyValueRow("Market cap (post issue)", Fmt.crore(extras.marketCapCr))
        KeyValueRow("Registrar", summary.registrar?.name ?: Fmt.DASH)
        if (extras.reservation.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            SoftDivider()
            Spacer(Modifier.height(8.dp))
            Text("Reservation", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            extras.reservation.forEach { KeyValueRow(it.category ?: Fmt.DASH, Fmt.percent(it.percent, decimals = 1)) }
        }
    }
}

// ---------------------------------------------------------------- timeline

internal data class TimelineEvent(val label: String, val iso: String?)

internal fun timelineEvents(s: IpoSummary): List<TimelineEvent> = listOf(
    TimelineEvent("Opens", s.openDate),
    TimelineEvent("Closes", s.closeDate),
    TimelineEvent("Allotment", s.allotmentDate),
    TimelineEvent("Refunds", s.refundDate),
    TimelineEvent("Shares credited", s.creditDate),
    TimelineEvent("Listing", s.listingDate),
)

@Composable
private fun TimelineCard(summary: IpoSummary, today: LocalDate) {
    SectionCard("Timeline") {
        val events = timelineEvents(summary)
        events.forEachIndexed { i, e ->
            val date = Fmt.parseDate(e.iso)
            val done = date != null && !date.isAfter(today)
            val last = i == events.lastIndex
            val accent = MaterialTheme.colorScheme.primary
            Row(Modifier.height(IntrinsicSize.Min)) {
                Column(Modifier.width(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    CircleDot(
                        color = if (date == null) MaterialTheme.colorScheme.outline else accent,
                        size = 12.dp,
                        filled = done,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                    if (!last) {
                        Box(
                            Modifier
                                .width(2.dp)
                                .weight(1f)
                                .background(if (done) accent else MaterialTheme.colorScheme.outlineVariant),
                        )
                    }
                }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(start = 8.dp, bottom = if (last) 0.dp else 14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(e.label, style = MaterialTheme.typography.bodyMedium, color = if (done) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(Fmt.dateLong(e.iso), style = MaterialTheme.typography.bodyMedium, color = if (done) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

// ---------------------------------------------------------------- lots

private fun categoryLabel(raw: String?): String = when (raw) {
    "RETAIL" -> "Retail"
    "S_HNI" -> "S-HNI"
    "B_HNI" -> "B-HNI"
    null -> Fmt.DASH
    else -> raw
}

@Composable
private fun LotsCard(summary: IpoSummary, extras: IpoExtras) {
    SectionCard("Lot size") {
        if (extras.lots.isEmpty()) {
            Text("Lot details not published yet.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            DataTable(
                headers = listOf("Category", "Lots", "Shares", "Amount"),
                rows = extras.lots.map { l ->
                    val lots = when {
                        l.minLots == null && l.maxLots == null -> Fmt.DASH
                        l.minLots != null && l.maxLots != null && l.minLots != l.maxLots -> "${l.minLots}–${l.maxLots}"
                        else -> (l.minLots ?: l.maxLots).toString()
                    }
                    listOf(categoryLabel(l.category), lots, Fmt.count(l.shares), Fmt.rupee(l.amount))
                },
                firstColWidth = 84.dp,
                colWidth = 84.dp,
            )
        }
    }
}

// ---------------------------------------------------------------- subscription

@Composable
private fun SubscriptionCard(summary: IpoSummary, extras: IpoExtras, onOpenFull: () -> Unit) {
    val sub = extras.subscription
    val updated = Fmt.parseInstant(sub?.updatedAt ?: summary.subscriptionUpdatedAt)
    SectionCard("Subscription", trailing = updated?.let { "as of ${Fmt.dateTimeIst(it)}" }) {
        val total = sub?.total ?: summary.subscriptionTotal
        TextButton(onClick = onOpenFull) { Text("Full subscription breakdown") }
        val cats = sub?.categories.orEmpty()
        val qibExAnchor = cats.any { it.category == "QIB_EX_ANCHOR" } && cats.none { it.category == "QIB" }
        val categories = listOf(
            (if (qibExAnchor) "QIB (ex-anchor)" else "QIB") to sub?.qib,
            "NII (HNI)" to sub?.nii,
            "bNII (above ₹10L)" to sub?.bnii,
            "sNII (₹2–10L)" to sub?.snii,
            "Retail" to sub?.retail,
            "Employee" to sub?.employee,
            "Shareholder" to sub?.shareholder,
            "Policyholder" to sub?.policyholder,
        ).filter { it.second != null }
        if (total == null && categories.isEmpty()) {
            Text("Subscription data is not available yet.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            return@SectionCard
        }
        DataTable(
            headers = listOf("Category", "Subscribed"),
            rows = categories.map { listOf(it.first, Fmt.times(it.second)) } + listOf(listOf("Total", Fmt.times(total))),
            firstColWidth = 180.dp,
            colWidth = 100.dp,
            boldLastRow = true,
        )
        if (sub?.applications != null) {
            Spacer(Modifier.height(8.dp))
            KeyValueRow("Applications", Fmt.count(sub.applications))
        }
        val days = sub?.byDay.orEmpty()
        if (days.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            Text("Day-wise", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(4.dp))
            DataTable(
                headers = listOf("Date", "QIB", "NII", "Retail", "Total"),
                rows = days.map { listOf(Fmt.dateShort(it.date), Fmt.times(it.qib), Fmt.times(it.nii), Fmt.times(it.retail), Fmt.times(it.total)) },
                firstColWidth = 64.dp,
                colWidth = 72.dp,
            )
        }
    }
}

// ---------------------------------------------------------------- GMP

@Composable
private fun GmpCard(summary: IpoSummary, extras: IpoExtras) {
    val updated = Fmt.parseInstant(summary.gmpUpdatedAt)
    SectionCard("Grey market premium", trailing = updated?.let { "as of ${Fmt.dateTimeIst(it)}" }) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatBlock("GMP", gmpText(summary.gmp, summary.gmpPercent), Modifier.weight(1.4f), signColor(summary.gmp))
            StatBlock("Est. listing", Fmt.rupee(summary.estListingPrice), Modifier.weight(1f))
        }
        Spacer(Modifier.height(12.dp))
        GmpTrendChart(extras.gmpHistory)
    }
}

// ---------------------------------------------------------------- financials / KPIs

@Composable
private fun FinancialsCard(extras: IpoExtras) {
    val lossColor = MaterialTheme.extra.loss
    SectionCard("Financials", trailing = "₹ crore") {
        if (extras.financials.isEmpty()) {
            Text("Financials not available.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            DataTable(
                headers = listOf("Period", "Revenue", "PAT", "Assets", "Net worth", "Borrowing"),
                rows = extras.financials.map {
                    listOf(
                        it.period ?: Fmt.DASH,
                        Fmt.croreBare(it.revenueCr),
                        Fmt.croreBare(it.patCr),
                        Fmt.croreBare(it.assetsCr),
                        Fmt.croreBare(it.netWorthCr),
                        Fmt.croreBare(it.borrowingCr),
                    )
                },
                firstColWidth = 84.dp,
                colWidth = 88.dp,
                cellColors = { r, c ->
                    val v = if (c == 2) extras.financials.getOrNull(r)?.patCr else null
                    if (v != null && v < 0) lossColor else null
                },
            )
        }
    }
}

@Composable
private fun KpiCard(extras: IpoExtras) {
    val k = extras.kpis
    SectionCard("Key metrics") {
        if (k == null) {
            Text("Key metrics not available.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatBlock("ROE", Fmt.percent(k.roePercent, decimals = 1), Modifier.weight(1f))
                StatBlock("ROCE", Fmt.percent(k.rocePercent, decimals = 1), Modifier.weight(1f))
                StatBlock("PAT margin", Fmt.percent(k.patMarginPercent, decimals = 1), Modifier.weight(1f))
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatBlock("Debt / equity", Fmt.plainRatio(k.debtToEquity), Modifier.weight(1f))
                StatBlock("P/E (post issue)", Fmt.plainRatio(k.pePost), Modifier.weight(1f))
                Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun AnchorCard(extras: IpoExtras) {
    val a = extras.anchor
    SectionCard("Anchor investors") {
        if (a == null) {
            Text("No anchor book reported.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            KeyValueRow("Anchor date", Fmt.dateLong(a.date))
            KeyValueRow("Amount raised", Fmt.crore(a.amountCr))
        }
    }
}

@Composable
private fun PeopleCard(extras: IpoExtras) {
    SectionCard("Issue details") {
        BulletBlock("Lead managers", extras.leadManagers)
        BulletBlock("Promoters", extras.promoters)
        BulletBlock("Objects of the issue", extras.objectsOfIssue)
    }
}

@Composable
private fun BulletBlock(title: String, items: List<String>) {
    Text(title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(Modifier.height(4.dp))
    if (items.isEmpty()) {
        Text(Fmt.DASH, style = MaterialTheme.typography.bodyMedium)
    } else {
        items.forEach {
            Row(Modifier.padding(vertical = 2.dp)) {
                Text("•", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(14.dp))
                Text(it, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
    Spacer(Modifier.height(12.dp))
}

// ---------------------------------------------------------------- documents

fun openInCustomTab(context: Context, url: String) {
    val uri = runCatching { Uri.parse(url.trim()) }.getOrNull() ?: return
    if (uri.scheme != "https" && uri.scheme != "http") return
    try {
        CustomTabsIntent.Builder().setShowTitle(true).build().launchUrl(context, uri)
    } catch (e: ActivityNotFoundException) {
        // No browser installed; nothing sensible to do.
    }
}

@Composable
private fun DocumentsCard(extras: IpoExtras) {
    val context = LocalContext.current
    val docs = listOfNotNull(
        extras.rhpUrl?.takeIf { it.isNotBlank() }?.let { "Red Herring Prospectus (RHP)" to it },
        extras.drhpUrl?.takeIf { it.isNotBlank() }?.let { "Draft Red Herring Prospectus (DRHP)" to it },
        extras.website?.takeIf { it.isNotBlank() }?.let { "Company website" to it },
    )
    SectionCard("Documents") {
        if (docs.isEmpty()) {
            Text("No documents linked yet.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            docs.forEachIndexed { i, (label, url) ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { openInCustomTab(context, url) }
                        .padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (i != docs.lastIndex) SoftDivider()
            }
        }
    }
}

@Composable
private fun SourcesCard(extras: IpoExtras) {
    if (extras.sources.isEmpty()) return
    SectionCard("Data sources") {
        extras.sources.forEach { s ->
            val fetched = Fmt.parseInstant(s.fetchedAt)
            KeyValueRow(
                s.field ?: Fmt.DASH,
                listOfNotNull(s.source, fetched?.let { Fmt.dateTimeIst(it) }).joinToString(" · ").ifEmpty { Fmt.DASH },
            )
        }
    }
}

// ---------------------------------------------------------------- calculator

@Composable
private fun CalculatorCard(summary: IpoSummary) {
    SectionCard("Listing gain calculator") {
        var lotsText by remember { mutableStateOf("1") }
        var priceText by remember(summary.id, summary.estListingPrice) {
            mutableStateOf(summary.estListingPrice?.let { plainNumber(it) }.orEmpty())
        }
        val lots = lotsText.toIntOrNull()
        val est = priceText.toDoubleOrNull()
        val result = ListingGain.compute(lots, summary.lotSize, est, summary.priceBandHigh)

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(
                value = lotsText,
                onValueChange = { v -> lotsText = v.filter { it.isDigit() }.take(4) },
                label = { Text("Lots") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
                value = priceText,
                onValueChange = { v -> priceText = v.filter { it.isDigit() || it == '.' }.take(10) },
                label = { Text("Est. listing price (₹)") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.weight(1.4f),
            )
        }
        Spacer(Modifier.height(12.dp))
        KeyValueRow("Issue price (upper band)", Fmt.rupee(summary.priceBandHigh))
        KeyValueRow("Lot size", Fmt.count(summary.lotSize))
        KeyValueRow("Quantity", if (lots != null && summary.lotSize != null) Fmt.count(lots * summary.lotSize) else Fmt.DASH)
        KeyValueRow("Investment", Fmt.rupee(result?.invested))
        KeyValueRow("Est. gain / loss", Fmt.rupeeSigned(result?.gain), signColor(result?.gain))
        KeyValueRow("Est. return", Fmt.percent(result?.gainPercent, signed = true), signColor(result?.gainPercent))
        Spacer(Modifier.height(4.dp))
        Text(
            "Gain = lots × lot size × (est. listing price − issue price). Estimate only.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun plainNumber(v: Double): String = if (v % 1.0 == 0.0) v.toLong().toString() else v.toString()

// ---------------------------------------------------------------- share

private fun shareIpo(context: Context, s: IpoSummary, extras: IpoExtras?) {
    val lines = ArrayList<String>()
    lines.add("${s.name} IPO")
    if (s.priceBandHigh != null) lines.add("Price band: ${Fmt.priceBand(s.priceBandLow, s.priceBandHigh)}")
    if (s.lotSize != null) lines.add("Lot size: ${Fmt.count(s.lotSize)}")
    if (s.openDate != null && s.closeDate != null) lines.add("Open: ${Fmt.dateShort(s.openDate)} – ${Fmt.dateShort(s.closeDate)}")
    if (s.allotmentDate != null) lines.add("Allotment: ${Fmt.dateShort(s.allotmentDate)}")
    if (s.listingDate != null) lines.add("Listing: ${Fmt.dateShort(s.listingDate)}")
    if (s.gmp != null) lines.add("GMP (unofficial): ${gmpText(s.gmp, s.gmpPercent)}")
    if (s.subscriptionTotal != null) lines.add("Subscription: ${Fmt.times(s.subscriptionTotal)}")
    extras?.website?.takeIf { it.isNotBlank() }?.let { lines.add(it) }
    lines.add("Shared from IPOEdge")
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, "${s.name} IPO")
        putExtra(Intent.EXTRA_TEXT, lines.joinToString("\n"))
    }
    context.startActivity(Intent.createChooser(send, "Share IPO"))
}
