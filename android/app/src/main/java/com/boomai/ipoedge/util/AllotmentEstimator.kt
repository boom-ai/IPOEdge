package com.boomai.ipoedge.util

import com.boomai.ipoedge.data.remote.LotRow
import com.boomai.ipoedge.data.remote.Subscription
import com.boomai.ipoedge.data.remote.SubscriptionCategory

/** A rough lottery-odds estimate. Never an official figure; the UI labels it "Estimate". */
data class AllotmentEstimate(
    val segment: String,
    val lotsAvailable: Double,
    val applications: Double,
    val chancePercent: Double,
)

/**
 * Chance of getting one allotment = lots available / applications (capped at 100 %).
 * Needs shares offered, application count and lot size; returns null (hidden in the UI) otherwise.
 * It assumes each applicant bids the minimum lots of the segment, so it is optimistic for bigger bids.
 */
object AllotmentEstimator {

    fun estimate(segment: String, cat: SubscriptionCategory?, lotSize: Int?, lotsPerApplication: Int): AllotmentEstimate? {
        if (cat == null || lotSize == null || lotSize <= 0 || lotsPerApplication <= 0) return null
        val offered = cat.sharesOffered ?: return null
        val apps = cat.applications ?: return null
        if (offered.isNaN() || apps.isNaN() || offered <= 0 || apps <= 0) return null
        val lots = Math.floor(offered / lotSize)
        if (lots <= 0) return null
        val chance = minOf(100.0, lots / (apps * lotsPerApplication) * 100.0)
        return AllotmentEstimate(segment, lots, apps, chance)
    }

    private fun cat(sub: Subscription?, name: String) = sub?.categories?.firstOrNull { it.category == name }

    /** Retail: one lot minimum. */
    fun retail(sub: Subscription?, lotSize: Int?, lots: List<LotRow>): AllotmentEstimate? {
        val per = lots.firstOrNull { it.category == "RETAIL" }?.minLots?.takeIf { it > 0 } ?: 1
        return estimate("Retail", cat(sub, "RETAIL"), lotSize, per)
    }

    /** sHNI: needs the S_HNI minimum lots from the lot table, otherwise hidden. */
    fun sHni(sub: Subscription?, lotSize: Int?, lots: List<LotRow>): AllotmentEstimate? {
        val per = lots.firstOrNull { it.category == "S_HNI" }?.minLots?.takeIf { it > 0 } ?: return null
        return estimate("sHNI", cat(sub, "SNII"), lotSize, per)
    }
}
