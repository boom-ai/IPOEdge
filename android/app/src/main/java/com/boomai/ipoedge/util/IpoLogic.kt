package com.boomai.ipoedge.util

import com.boomai.ipoedge.data.remote.IpoStatus
import com.boomai.ipoedge.data.remote.IpoSummary
import com.boomai.ipoedge.data.remote.IpoType
import java.time.LocalDate

enum class HomeTab(val label: String) {
    OPEN("Open"),
    UPCOMING("Upcoming"),
    ALLOTMENT("Allotment"),
    LISTED("Listed");

    fun matches(status: IpoStatus): Boolean = when (this) {
        OPEN -> status == IpoStatus.OPEN
        UPCOMING -> status == IpoStatus.UPCOMING
        ALLOTMENT -> status == IpoStatus.CLOSED || status == IpoStatus.ALLOTTED
        LISTED -> status == IpoStatus.LISTED
    }
}

enum class TypeFilter(val label: String) {
    ALL("All"), MAINBOARD("Mainboard"), SME("SME");

    fun matches(type: IpoType): Boolean = when (this) {
        ALL -> true
        MAINBOARD -> type == IpoType.MAINBOARD
        SME -> type == IpoType.SME
    }
}

object IpoLogic {

    fun statusLabel(status: IpoStatus): String = when (status) {
        IpoStatus.UPCOMING -> "Upcoming"
        IpoStatus.OPEN -> "Open"
        IpoStatus.CLOSED -> "Closed"
        IpoStatus.ALLOTTED -> "Allotment due"
        IpoStatus.LISTED -> "Listed"
        IpoStatus.UNKNOWN -> "—"
    }

    fun typeLabel(type: IpoType): String = when (type) {
        IpoType.MAINBOARD -> "Mainboard"
        IpoType.SME -> "SME"
        IpoType.UNKNOWN -> "—"
    }

    /**
     * The single most relevant upcoming date for a tile, e.g. "Closes 12 Dec", "Allotment 15 Dec", "Lists 17 Dec".
     * Returns null when the needed date is unknown (never invents one).
     */
    fun keyDateLine(ipo: IpoSummary, today: LocalDate): String? {
        data class Cand(val label: String, val todayLabel: String, val iso: String?)

        val candidates: List<Cand> = when (ipo.status) {
            IpoStatus.UPCOMING -> listOf(Cand("Opens", "Opens today", ipo.openDate))
            IpoStatus.OPEN -> listOf(
                Cand("Closes", "Closes today", ipo.closeDate),
                Cand("Allotment", "Allotment today", ipo.allotmentDate),
            )
            IpoStatus.CLOSED -> listOf(
                Cand("Allotment", "Allotment today", ipo.allotmentDate),
                Cand("Lists", "Lists today", ipo.listingDate),
            )
            IpoStatus.ALLOTTED -> listOf(Cand("Lists", "Lists today", ipo.listingDate))
            IpoStatus.LISTED -> listOf(Cand("Listed", "Listed today", ipo.listingDate))
            IpoStatus.UNKNOWN -> emptyList()
        }
        for (c in candidates) {
            val d = Fmt.parseDate(c.iso) ?: continue
            return if (d == today) c.todayLabel else "${c.label} ${Fmt.dateShort(d)}"
        }
        return null
    }

    /** [keyDateLine] as label + value for a tile column: "Closes" / "30 Dec". */
    fun keyDate(ipo: IpoSummary, today: LocalDate): Pair<String, String> {
        val line = keyDateLine(ipo, today) ?: return "Date" to Fmt.DASH
        val parts = line.split(" ", limit = 2)
        return parts[0] to parts.getOrElse(1) { "" }.replaceFirstChar { it.uppercase() }
    }

    /** Why a registrar does not show an IPO: not out yet, or already taken down after listing. */
    fun notOnRegistrar(ipo: IpoSummary, today: LocalDate): Pair<String, String> {
        val who = registrarShort(ipo.registrar?.name).takeIf { it != Fmt.DASH } ?: "The registrar"
        val listed = ipo.status == IpoStatus.LISTED || Fmt.parseDate(ipo.listingDate)?.let { !it.isAfter(today) } == true
        return if (listed) {
            "No longer available" to "$who has taken this IPO off its site, which registrars do soon after listing. If you were allotted, the shares are in your demat account."
        } else {
            "Not published yet" to "$who hasn't put this IPO on its site yet. Results usually appear by the evening of the allotment date."
        }
    }

    /** Short registrar name: "MUFG Intime India Pvt.Ltd." -> "MUFG Intime". */
    fun registrarShort(name: String?): String {
        if (name.isNullOrBlank()) return Fmt.DASH
        val cut = name.replace(Regex("\\s*(India\\s*)?(Private|Pvt)\\.?\\s*(Limited|Ltd)\\.?\\s*$", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s+(Limited|Ltd\\.?)\\s*$", RegexOption.IGNORE_CASE), "").trim()
        return cut.ifEmpty { name }
    }

    fun matchesQuery(ipo: IpoSummary, query: String): Boolean {
        val q = query.trim()
        if (q.isEmpty()) return true
        return ipo.name.contains(q, ignoreCase = true) || (ipo.symbol?.contains(q, ignoreCase = true) == true)
    }

    private fun dateKey(iso: String?): LocalDate? = Fmt.parseDate(iso)

    /** Tab specific ordering: soonest-closing first for Open, soonest-opening for Upcoming, most recent first otherwise. */
    fun sortFor(tab: HomeTab, list: List<IpoSummary>): List<IpoSummary> {
        val far = LocalDate.of(9999, 12, 31)
        val past = LocalDate.of(1970, 1, 1)
        return when (tab) {
            HomeTab.OPEN -> list.sortedBy { dateKey(it.closeDate) ?: far }
            HomeTab.UPCOMING -> list.sortedBy { dateKey(it.openDate) ?: far }
            HomeTab.ALLOTMENT -> list.sortedByDescending { dateKey(it.allotmentDate) ?: dateKey(it.closeDate) ?: past }
            HomeTab.LISTED -> list.sortedByDescending { dateKey(it.listingDate) ?: past }
        }
    }

    /** IPOs the allotment picker offers by default. */
    fun isAllotmentCandidate(status: IpoStatus): Boolean = status == IpoStatus.ALLOTTED || status == IpoStatus.CLOSED

    /** [confirmed]: PANs for which the registrar gave a real answer. Unanswered ones are never counted as "not allotted". */
    fun allotmentSummaryLine(allotted: Int, confirmed: Int, total: Int): String = when {
        confirmed == 0 -> "No result yet"
        confirmed < total -> "$allotted allotted, ${total - confirmed} not confirmed yet"
        else -> "$allotted of $total allotted"
    }
}

/** Listing-gain calculator: lots x lotSize x (estimated listing price - issue price). */
object ListingGain {
    data class Result(val invested: Double, val gain: Double, val gainPercent: Double?)

    fun compute(lots: Int?, lotSize: Int?, estPrice: Double?, issuePrice: Double?): Result? {
        if (lots == null || lots <= 0 || lotSize == null || lotSize <= 0) return null
        if (estPrice == null || issuePrice == null) return null
        if (estPrice.isNaN() || issuePrice.isNaN()) return null
        val qty = lots.toDouble() * lotSize.toDouble()
        val invested = qty * issuePrice
        val gain = qty * (estPrice - issuePrice)
        val pct = if (issuePrice > 0) (estPrice - issuePrice) / issuePrice * 100.0 else null
        return Result(invested, gain, pct)
    }
}
