package com.boomai.ipoedge.util

import com.boomai.ipoedge.data.remote.IpoStatus
import com.boomai.ipoedge.data.remote.IpoSummary

enum class GmpSort(val label: String) {
    PERCENT("GMP %"),
    PROFIT("Profit per lot"),
    LISTING("Listing soon"),
}

object GmpLogic {
    /** Not listed yet: the grey market only prices IPOs before they list. */
    fun isLive(ipo: IpoSummary): Boolean = ipo.status != IpoStatus.LISTED && ipo.status != IpoStatus.UNKNOWN

    /** GMP x lot size: the gain on one lot if it lists exactly at issue price + GMP. */
    fun profitPerLot(ipo: IpoSummary): Double? {
        val gmp = ipo.gmp ?: return null
        val lot = ipo.lotSize ?: return null
        return if (lot > 0) gmp * lot else null
    }

    /** "₹45 to ₹50" when the GMP sites disagree, otherwise null. */
    fun quoteRange(ipo: IpoSummary): String? {
        val low = ipo.gmpLow ?: return null
        val high = ipo.gmpHigh ?: return null
        return if (low < high) "${Fmt.rupee(low)} to ${Fmt.rupee(high)}" else null
    }

    /** Live IPOs, with every IPO that has no quoted GMP after the ones that do. */
    fun rows(ipos: List<IpoSummary>, type: TypeFilter, sort: GmpSort): List<IpoSummary> {
        val (quoted, unquoted) = ipos.filter { isLive(it) && type.matches(it.type) }.partition { it.gmp != null }
        val sorted = when (sort) {
            GmpSort.PERCENT -> quoted.sortedByDescending { it.gmpPercent ?: Double.NEGATIVE_INFINITY }
            GmpSort.PROFIT -> quoted.sortedByDescending { profitPerLot(it) ?: Double.NEGATIVE_INFINITY }
            GmpSort.LISTING -> quoted.sortedBy { Fmt.parseDate(it.listingDate)?.toEpochDay() ?: Long.MAX_VALUE }
        }
        return sorted + unquoted.sortedBy { it.openDate ?: "9999" }
    }
}
