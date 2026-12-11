package com.boomai.ipoedge.util

import com.boomai.ipoedge.data.remote.HistoryIpo
import java.time.LocalDate

enum class HistorySort(val label: String) {
    DATE("Listing date"),
    LISTING_GAIN("Listing gain"),
    SUBSCRIPTION("Subscription"),
    SIZE("Issue size"),
}

/** Header stats over a history list. Only IPOs with a known listing gain count towards avg / median / positive share. */
data class HistoryStats(
    val count: Int,
    val withGain: Int,
    val averageGain: Double?,
    val medianGain: Double?,
    val positivePercent: Double?,
)

object HistoryLogic {

    fun stats(list: List<HistoryIpo>): HistoryStats {
        val gains = list.mapNotNull { it.listingGainPercent }.filter { !it.isNaN() && !it.isInfinite() }
        if (gains.isEmpty()) return HistoryStats(list.size, 0, null, null, null)
        val sorted = gains.sorted()
        val n = sorted.size
        val median = if (n % 2 == 1) sorted[n / 2] else (sorted[n / 2 - 1] + sorted[n / 2]) / 2.0
        val positive = gains.count { it > 0 }
        return HistoryStats(
            count = list.size,
            withGain = n,
            averageGain = gains.sum() / n,
            medianGain = median,
            positivePercent = positive * 100.0 / n,
        )
    }

    /** Descending by the chosen key; IPOs lacking the key go last. */
    fun sort(list: List<HistoryIpo>, sort: HistorySort): List<HistoryIpo> {
        val past = LocalDate.of(1970, 1, 1)
        return when (sort) {
            HistorySort.DATE -> list.sortedByDescending { Fmt.parseDate(it.listingDate) ?: Fmt.parseDate(it.closeDate) ?: past }
            HistorySort.LISTING_GAIN -> nullsLast(list) { it.listingGainPercent }
            HistorySort.SUBSCRIPTION -> nullsLast(list) { it.subscriptionTotal }
            HistorySort.SIZE -> nullsLast(list) { it.issueSizeCr }
        }
    }

    private fun nullsLast(list: List<HistoryIpo>, key: (HistoryIpo) -> Double?): List<HistoryIpo> {
        val (have, missing) = list.partition { key(it) != null }
        return have.sortedByDescending { key(it) } + missing
    }
}
