package com.boomai.ipoedge.util

import com.boomai.ipoedge.data.remote.IpoStatus
import com.boomai.ipoedge.data.remote.IpoSummary
import java.time.LocalDate

/** Home summary strip chips; tapping one filters the list. */
enum class SummaryFilter(val label: String) {
    OPEN_NOW("Open now"),
    CLOSING_TODAY("Closing today"),
    ALLOTMENT_TODAY("Allotment today"),
    LISTING_TODAY("Listing today");

    fun matches(ipo: IpoSummary, today: LocalDate): Boolean = when (this) {
        OPEN_NOW -> ipo.status == IpoStatus.OPEN
        CLOSING_TODAY -> ipo.status == IpoStatus.OPEN && Fmt.parseDate(ipo.closeDate) == today
        ALLOTMENT_TODAY -> Fmt.parseDate(ipo.allotmentDate) == today
        LISTING_TODAY -> Fmt.parseDate(ipo.listingDate) == today
    }
}

enum class HomeSort(val label: String) {
    DEFAULT("Default"),
    GMP_PERCENT("GMP %"),
    SUBSCRIPTION("Subscription"),
    CLOSING_SOON("Closing soon"),
    ISSUE_SIZE("Issue size"),
}

object HomeLogic {

    fun summaryCounts(ipos: List<IpoSummary>, today: LocalDate): Map<SummaryFilter, Int> =
        SummaryFilter.entries.associateWith { f -> ipos.count { f.matches(it, today) } }

    /** [DEFAULT] keeps the incoming order. Missing values always sort last. */
    fun sort(list: List<IpoSummary>, sort: HomeSort, today: LocalDate): List<IpoSummary> = when (sort) {
        HomeSort.DEFAULT -> list
        HomeSort.GMP_PERCENT -> descNullsLast(list) { it.gmpPercent }
        HomeSort.SUBSCRIPTION -> descNullsLast(list) { it.subscriptionTotal }
        HomeSort.ISSUE_SIZE -> descNullsLast(list) { it.issueSizeCr }
        HomeSort.CLOSING_SOON -> {
            // Upcoming close dates first (nearest first), then already-passed ones, then unknown.
            fun bucket(i: IpoSummary): Int {
                val d = Fmt.parseDate(i.closeDate) ?: return 2
                return if (d.isBefore(today)) 1 else 0
            }
            list.sortedWith(
                compareBy<IpoSummary> { bucket(it) }
                    .thenBy { Fmt.parseDate(it.closeDate)?.toEpochDay() ?: 0L },
            )
        }
    }

    private fun descNullsLast(list: List<IpoSummary>, key: (IpoSummary) -> Double?): List<IpoSummary> {
        val (have, missing) = list.partition { key(it)?.let { v -> !v.isNaN() } == true }
        return have.sortedByDescending { key(it) } + missing
    }

    /** Gain of the current price over the issue price (price band high), null when either is unknown. */
    fun currentGainPercent(ipo: IpoSummary): Double? {
        val cur = ipo.currentPrice ?: return null
        val issue = ipo.priceBandHigh ?: return null
        if (issue <= 0 || cur.isNaN()) return null
        return (cur - issue) / issue * 100.0
    }
}
