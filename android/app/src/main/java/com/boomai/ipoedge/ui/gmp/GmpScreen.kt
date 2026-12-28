package com.boomai.ipoedge.ui.gmp

import androidx.compose.material3.FilterChipDefaults
import com.boomai.ipoedge.ui.components.SortMenu
import com.boomai.ipoedge.ui.components.ScreenHeader
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.boomai.ipoedge.data.remote.IpoSummary
import com.boomai.ipoedge.data.remote.toUserMessage
import com.boomai.ipoedge.ui.LocalAppContainer
import com.boomai.ipoedge.ui.components.EmptyView
import com.boomai.ipoedge.ui.components.InlineNotice
import com.boomai.ipoedge.ui.components.LogoImage
import com.boomai.ipoedge.ui.components.StatBlock
import com.boomai.ipoedge.ui.components.StatusChip
import com.boomai.ipoedge.ui.components.TypeChip
import com.boomai.ipoedge.ui.components.signColor
import com.boomai.ipoedge.util.Fmt
import com.boomai.ipoedge.util.GmpLogic
import com.boomai.ipoedge.util.GmpSort
import com.boomai.ipoedge.util.IpoLogic
import com.boomai.ipoedge.util.TypeFilter
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GmpScreen(onOpenIpo: (String) -> Unit, onBack: () -> Unit) {
    val repo = LocalAppContainer.current.repository
    val ipos by repo.ipos.collectAsStateWithLifecycle(initialValue = emptyList())
    var type by rememberSaveable { mutableStateOf(TypeFilter.ALL) }
    var sort by rememberSaveable { mutableStateOf(GmpSort.PERCENT) }
    var refreshing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val rows = remember(ipos, type, sort) { GmpLogic.rows(ipos, type, sort) }

    Scaffold(containerColor = MaterialTheme.colorScheme.background) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            ScreenHeader("GMP", "Grey market premium. Unofficial, can change quickly.", onBack) {
                SortMenu(GmpSort.entries, sort, { it.label }) { sort = it }
            }
            Row(
                Modifier
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val chipColors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                    selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                )
                TypeFilter.entries.forEach { t ->
                    FilterChip(selected = type == t, onClick = { type = t }, label = { Text(t.label) }, colors = chipColors)
                }
            }
            error?.let { InlineNotice("$it. Pull down to try again.") }
            PullToRefreshBox(
                isRefreshing = refreshing,
                onRefresh = {
                    scope.launch {
                        refreshing = true
                        error = repo.refresh().exceptionOrNull()?.toUserMessage()
                        refreshing = false
                    }
                },
                modifier = Modifier.weight(1f).fillMaxWidth(),
            ) {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (rows.isEmpty()) {
                        item("empty") { EmptyView("No IPOs to show", "Pull down to refresh.", modifier = Modifier.fillParentMaxSize()) }
                    }
                    items(rows, key = { it.id }) { ipo -> GmpRow(ipo) { onOpenIpo(ipo.id) } }
                }
            }
        }
    }
}

@Composable
private fun GmpRow(ipo: IpoSummary, onClick: () -> Unit) {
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
                    Text(Fmt.shortName(ipo.name), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(4.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        TypeChip(IpoLogic.typeLabel(ipo.type))
                        StatusChip(ipo.status)
                    }
                }
                Spacer(Modifier.size(8.dp))
                Column(horizontalAlignment = Alignment.End) {
                    Text(Fmt.rupeeSigned(ipo.gmp), style = MaterialTheme.typography.titleMedium, color = signColor(ipo.gmp), maxLines = 1)
                    Text(
                        Fmt.percent(ipo.gmpPercent, signed = true, decimals = 1),
                        style = MaterialTheme.typography.labelMedium,
                        color = signColor(ipo.gmpPercent),
                        maxLines = 1,
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatBlock("Issue price", Fmt.rupee(ipo.priceBandHigh), Modifier.weight(1f))
                StatBlock("Est. listing", Fmt.rupee(ipo.estListingPrice), Modifier.weight(1f))
                val profit = GmpLogic.profitPerLot(ipo)
                StatBlock("Est. profit/lot", Fmt.rupeeSigned(profit), Modifier.weight(1.2f), signColor(profit))
            }
            val points = ipo.gmpTrend.mapNotNull { it.gmp }
            val change = ipo.gmpChange
            val notes = listOfNotNull(
                GmpLogic.quoteRange(ipo)?.let { "Sites quote $it" },
                Fmt.parseInstant(ipo.gmpUpdatedAt)?.let { "as of ${Fmt.dateTimeIst(it)}" },
            )
            if (notes.isNotEmpty() || change != null) {
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        if (change != null) {
                            Text(
                                if (change == 0.0) "No change since the previous day" else "${Fmt.rupeeSigned(change)} since the previous day",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (change == 0.0) MaterialTheme.colorScheme.onSurfaceVariant else signColor(change),
                            )
                        }
                        if (notes.isNotEmpty()) {
                            Text(
                                notes.joinToString(" · ").replaceFirstChar { it.uppercase() },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (points.size >= 2) Sparkline(points, MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}

@Composable
private fun Sparkline(points: List<Double>, color: Color) {
    Canvas(Modifier.width(72.dp).height(22.dp)) {
        val min = points.min()
        val span = (points.max() - min).takeIf { it > 0 }
        val inset = 2.dp.toPx()
        val h = size.height - inset * 2
        fun at(i: Int) = Offset(
            x = size.width * i / (points.size - 1),
            y = if (span == null) size.height / 2 else inset + h - (((points[i] - min) / span).toFloat() * h),
        )
        val path = Path().apply {
            moveTo(at(0).x, at(0).y)
            for (i in 1 until points.size) lineTo(at(i).x, at(i).y)
        }
        drawPath(path, color, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round))
    }
}
