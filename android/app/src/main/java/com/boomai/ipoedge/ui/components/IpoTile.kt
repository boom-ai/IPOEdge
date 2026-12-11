package com.boomai.ipoedge.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.boomai.ipoedge.data.remote.IpoStatus
import com.boomai.ipoedge.data.remote.IpoSummary
import com.boomai.ipoedge.data.repo.IpoFlags
import com.boomai.ipoedge.ui.theme.extra
import com.boomai.ipoedge.util.Fmt
import com.boomai.ipoedge.util.HomeLogic
import com.boomai.ipoedge.util.IpoLogic
import java.time.LocalDate

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun IpoTile(
    ipo: IpoSummary,
    flags: IpoFlags,
    today: LocalDate,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    /** True when the tile is picked for comparison. */
    selected: Boolean = false,
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        border = if (selected) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                LogoImage(ipo.logoUrl, ipo.name, 44.dp)
                Spacer(Modifier.size(12.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            ipo.name,
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (flags.watched) {
                            Spacer(Modifier.size(6.dp))
                            Icon(
                                Icons.Filled.Star,
                                contentDescription = "Watching",
                                tint = MaterialTheme.extra.caution,
                                modifier = Modifier.size(14.dp),
                            )
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        TypeChip(IpoLogic.typeLabel(ipo.type))
                        StatusChip(ipo.status)
                        if (flags.applied) {
                            SmallChip("Applied", MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer)
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatBlock("Price band", Fmt.priceBand(ipo.priceBandLow, ipo.priceBandHigh), Modifier.weight(1.3f))
                if (ipo.status == IpoStatus.LISTED) {
                    StatBlock("Listing open", Fmt.rupee(ipo.listingPrice), Modifier.weight(1f))
                    StatBlock("Current", Fmt.rupee(ipo.currentPrice), Modifier.weight(1f))
                } else {
                    StatBlock(
                        "GMP",
                        gmpText(ipo.gmp, ipo.gmpPercent),
                        Modifier.weight(1.3f),
                        signColor(ipo.gmp),
                    )
                    StatBlock("Est. listing", Fmt.rupee(ipo.estListingPrice), Modifier.weight(1f))
                }
            }

            Spacer(Modifier.height(10.dp))

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
                if (ipo.status == IpoStatus.LISTED) {
                    StatBlock("Listing gain", Fmt.percent(ipo.listingGainPercent, signed = true), Modifier.weight(1.3f), signColor(ipo.listingGainPercent))
                    val cg = HomeLogic.currentGainPercent(ipo)
                    StatBlock("Current gain", Fmt.percent(cg, signed = true), Modifier.weight(1f), signColor(cg))
                } else {
                    StatBlock("Subscription", Fmt.times(ipo.subscriptionTotal), Modifier.weight(1.3f))
                    StatBlock("Lot size", Fmt.count(ipo.lotSize), Modifier.weight(1f))
                }
                val line = IpoLogic.keyDateLine(ipo, today)
                Text(
                    text = line ?: Fmt.DASH,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.End,
                )
            }
        }
    }
}

/** "+₹23 (23.0%)" - each half falls back to a dash independently. */
fun gmpText(gmp: Double?, percent: Double?): String {
    if (gmp == null && percent == null) return Fmt.DASH
    val rupee = Fmt.rupeeSigned(gmp)
    val pct = if (percent == null) "" else " (${Fmt.percent(percent, signed = true, decimals = 1)})"
    return rupee + pct
}
