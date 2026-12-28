package com.boomai.ipoedge.util

import com.boomai.ipoedge.data.remote.IpoStatus
import com.boomai.ipoedge.data.remote.IpoSummary
import java.time.LocalDate

enum class AlertKind { OPENS_TODAY, ALLOTMENT_OUT, LISTING_DAY, UPI_MANDATE }

data class IpoAlert(val ipoId: String, val kind: AlertKind, val title: String, val body: String) {
    /** De-dup key: one alert per (kind, IPO), ever. */
    val key: String get() = "${kind.name}:$ipoId"
}

/** Pure decision logic for background notifications (unit tested). */
object AlertPlanner {
    fun plan(
        previousStatus: Map<String, IpoStatus>,
        current: List<IpoSummary>,
        trackedIds: Set<String>,
        today: LocalDate,
        alreadySent: Set<String>,
    ): List<IpoAlert> {
        val out = ArrayList<IpoAlert>()
        for (ipo in current) {
            if (ipo.id !in trackedIds) continue

            val open = Fmt.parseDate(ipo.openDate)
            if (open == today && (ipo.status == IpoStatus.OPEN || ipo.status == IpoStatus.UPCOMING)) {
                val parts = listOfNotNull(
                    ipo.priceBandHigh?.let { "Price band ${Fmt.priceBand(ipo.priceBandLow, ipo.priceBandHigh)}" },
                    ipo.closeDate?.let { "Closes ${Fmt.dateShort(it)}" },
                )
                out.add(IpoAlert(ipo.id, AlertKind.OPENS_TODAY, "${ipo.name} opens today", parts.joinToString(" · ").ifEmpty { "Subscription opens today" }))
            }

            val prev = previousStatus[ipo.id]
            if (ipo.status == IpoStatus.ALLOTTED && prev != null && prev != IpoStatus.ALLOTTED && prev != IpoStatus.LISTED) {
                out.add(IpoAlert(ipo.id, AlertKind.ALLOTMENT_OUT, "${ipo.name} allotment is due", "Results usually appear by evening. Open IPOEdge to check your PANs."))
            }

            if (Fmt.parseDate(ipo.listingDate) == today) {
                val body = ipo.estListingPrice?.let { "Estimated listing ${Fmt.rupee(it)} (unofficial GMP)" } ?: "Lists on the exchange today"
                out.add(IpoAlert(ipo.id, AlertKind.LISTING_DAY, "${ipo.name} lists today", body))
            }
        }
        return out.filter { it.key !in alreadySent }
    }
}
