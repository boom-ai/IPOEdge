package com.boomai.ipoedge.util

import com.boomai.ipoedge.data.remote.Subscription
import com.boomai.ipoedge.data.remote.SubscriptionCategory
import com.boomai.ipoedge.data.remote.SubscriptionDay

data class CategoryRow(val key: String, val label: String, val data: SubscriptionCategory)

object SubscriptionRows {
    /** Display order of the category table. */
    val ORDER: List<Pair<String, String>> = listOf(
        "QIB" to "QIB",
        "QIB_EX_ANCHOR" to "QIB (ex-anchor)",
        "NII" to "NII (HNI)",
        "BNII" to "bNII (> ₹10L)",
        "SNII" to "sNII (₹2–10L)",
        "RETAIL" to "Retail",
        "EMPLOYEE" to "Employee",
        "SHAREHOLDER" to "Shareholder",
        "POLICYHOLDER" to "Policyholder",
        "ANCHOR" to "Anchor",
        "TOTAL" to "Total",
    )

    private fun hasData(c: SubscriptionCategory) =
        c.times != null || c.sharesOffered != null || c.sharesBid != null || c.applications != null || c.amountCr != null

    private fun scalar(sub: Subscription, key: String): Double? = when (key) {
        "QIB" -> sub.qib
        "NII" -> sub.nii
        "BNII" -> sub.bnii
        "SNII" -> sub.snii
        "RETAIL" -> sub.retail
        "EMPLOYEE" -> sub.employee
        "SHAREHOLDER" -> sub.shareholder
        "POLICYHOLDER" -> sub.policyholder
        "TOTAL" -> sub.total
        else -> null
    }

    /**
     * Rows for the category table. Uses `categories[]` when the Worker sent it, otherwise falls back to the
     * scalar "times" fields. Rows with no data at all are dropped (never shown as 0).
     */
    fun rows(sub: Subscription?, summaryTotal: Double? = null): List<CategoryRow> {
        if (sub == null) return emptyList()
        val byKey = sub.categories.filter { it.category != null }.associateBy { it.category!! }
        val out = ArrayList<CategoryRow>()
        for ((key, label) in ORDER) {
            var c = byKey[key]
            // The scalar `qib` follows the exchange convention (non-anchor portion). When the Worker labels that
            // row QIB_EX_ANCHOR, it must not be repeated as a plain "QIB" row.
            val scalarOk = !(key == "QIB" && c == null && byKey.containsKey("QIB_EX_ANCHOR"))
            val times = c?.times ?: (if (scalarOk) scalar(sub, key) else null) ?: if (key == "TOTAL") summaryTotal else null
            c = (c ?: SubscriptionCategory(category = key)).let { if (it.times == null && times != null) it.copy(times = times) else it }
            if (hasData(c)) out.add(CategoryRow(key, label, c))
        }
        return out
    }

    /** Day-wise columns that have at least one value, so empty series are not drawn. */
    data class Series(val label: String, val pick: (SubscriptionDay) -> Double?)

    val DAY_SERIES: List<Series> = listOf(
        Series("QIB") { it.qib },
        Series("NII") { it.nii },
        Series("bNII") { it.bnii },
        Series("sNII") { it.snii },
        Series("Retail") { it.retail },
        Series("Employee") { it.employee },
        Series("Shareholder") { it.shareholder },
        Series("Total") { it.total },
    )

    fun activeSeries(days: List<SubscriptionDay>): List<Series> =
        DAY_SERIES.filter { s -> days.any { s.pick(it) != null } }
}
