package com.boomai.ipoedge.ui.compare

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.boomai.ipoedge.data.remote.IpoSummary
import com.boomai.ipoedge.ui.LocalAppContainer
import com.boomai.ipoedge.ui.components.EmptyView
import com.boomai.ipoedge.ui.components.LogoImage
import com.boomai.ipoedge.ui.components.SoftDivider
import com.boomai.ipoedge.ui.components.gmpText
import com.boomai.ipoedge.ui.components.signColor
import com.boomai.ipoedge.util.Fmt
import com.boomai.ipoedge.util.HomeLogic
import com.boomai.ipoedge.util.IpoLogic

private class CompareRow(val label: String, val color: (@Composable (IpoSummary) -> Color)? = null, val value: (IpoSummary) -> String)

private val ROWS = listOf(
    CompareRow("Type") { IpoLogic.typeLabel(it.type) },
    CompareRow("Status") { IpoLogic.statusLabel(it.status) },
    CompareRow("Price band") { Fmt.priceBandShort(it.priceBandLow, it.priceBandHigh) },
    CompareRow("Lot size") { Fmt.count(it.lotSize) },
    CompareRow("Issue size") { Fmt.crore(it.issueSizeCr) },
    CompareRow("GMP", { signColor(it.gmp) }) { gmpText(it.gmp, it.gmpPercent) },
    CompareRow("Est. listing") { Fmt.rupee(it.estListingPrice) },
    CompareRow("Subscription") { Fmt.times(it.subscriptionTotal) },
    CompareRow("Opens") { Fmt.dateShort(it.openDate) },
    CompareRow("Closes") { Fmt.dateShort(it.closeDate) },
    CompareRow("Allotment") { Fmt.dateShort(it.allotmentDate) },
    CompareRow("Listing") { Fmt.dateShort(it.listingDate) },
    CompareRow("Listing open") { Fmt.rupee(it.listingPrice) },
    CompareRow("Listing gain", { signColor(it.listingGainPercent) }) { Fmt.percent(it.listingGainPercent, signed = true) },
    CompareRow("Current price") { Fmt.rupee(it.currentPrice) },
    CompareRow("Current gain", { signColor(HomeLogic.currentGainPercent(it)) }) { Fmt.percent(HomeLogic.currentGainPercent(it), signed = true) },
    CompareRow("Registrar") { IpoLogic.registrarShort(it.registrar?.name) },
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CompareScreen(ids: List<String>, onBack: () -> Unit) {
    val container = LocalAppContainer.current
    val all by container.repository.ipos.collectAsStateWithLifecycle(initialValue = emptyList())
    val picked = ids.mapNotNull { id -> all.firstOrNull { it.id == id } }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("Compare", style = MaterialTheme.typography.titleMedium) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
    ) { padding ->
        if (picked.size < 2) {
            Column(Modifier.padding(padding).fillMaxSize()) { EmptyView("Pick at least two IPOs", "Long-press IPO tiles on the home screen to select up to three.") }
            return@Scaffold
        }
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                Spacer(Modifier.weight(0.9f))
                picked.forEach { ipo ->
                    Column(Modifier.weight(1f).padding(horizontal = 2.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        LogoImage(ipo.logoUrl, ipo.name, 40.dp)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            Fmt.shortName(ipo.name),
                            style = MaterialTheme.typography.labelMedium,
                            textAlign = TextAlign.Center,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Surface(
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
                    ROWS.forEachIndexed { i, row ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                row.label,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(0.9f),
                            )
                            picked.forEach { ipo ->
                                Text(
                                    row.value(ipo),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = row.color?.invoke(ipo) ?: MaterialTheme.colorScheme.onSurface,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.weight(1f).padding(horizontal = 2.dp),
                                )
                            }
                        }
                        if (i != ROWS.lastIndex) SoftDivider()
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            Text(
                "GMP is unofficial grey-market data. Dashes mean the value is not published yet.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(24.dp))
        }
    }
}
