package com.boomai.ipoedge.util

import com.boomai.ipoedge.data.remote.IpoSummary
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth

enum class CalendarEventKind(val label: String) {
    OPEN("Opens"), CLOSE("Closes"), ALLOTMENT("Allotment"), LISTING("Listing"),
}

data class CalendarEvent(val ipoId: String, val ipoName: String, val kind: CalendarEventKind, val date: LocalDate)

object CalendarLogic {

    /** One event per known date; unknown dates produce nothing. */
    fun events(ipos: List<IpoSummary>): List<CalendarEvent> {
        val out = ArrayList<CalendarEvent>()
        for (i in ipos) {
            fun add(iso: String?, kind: CalendarEventKind) {
                Fmt.parseDate(iso)?.let { out.add(CalendarEvent(i.id, i.name, kind, it)) }
            }
            add(i.openDate, CalendarEventKind.OPEN)
            add(i.closeDate, CalendarEventKind.CLOSE)
            add(i.allotmentDate, CalendarEventKind.ALLOTMENT)
            add(i.listingDate, CalendarEventKind.LISTING)
        }
        return out
    }

    fun byDate(events: List<CalendarEvent>): Map<LocalDate, List<CalendarEvent>> =
        events.groupBy { it.date }.mapValues { (_, v) -> v.sortedWith(compareBy({ it.kind.ordinal }, { it.ipoName })) }

    /** Monday-first grid: leading/trailing nulls pad to whole weeks. */
    fun monthCells(month: YearMonth): List<LocalDate?> {
        val first = month.atDay(1)
        val lead = (first.dayOfWeek.value - DayOfWeek.MONDAY.value + 7) % 7
        val cells = ArrayList<LocalDate?>()
        repeat(lead) { cells.add(null) }
        for (d in 1..month.lengthOfMonth()) cells.add(month.atDay(d))
        while (cells.size % 7 != 0) cells.add(null)
        return cells
    }
}
