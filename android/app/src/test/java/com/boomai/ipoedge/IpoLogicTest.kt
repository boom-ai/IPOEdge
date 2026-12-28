package com.boomai.ipoedge

import com.boomai.ipoedge.data.remote.IpoStatus
import com.boomai.ipoedge.data.remote.IpoSummary
import com.boomai.ipoedge.data.remote.IpoType
import com.boomai.ipoedge.util.AlertKind
import com.boomai.ipoedge.util.AlertPlanner
import com.boomai.ipoedge.util.HomeTab
import com.boomai.ipoedge.util.IpoLogic
import com.boomai.ipoedge.util.ListingGain
import com.boomai.ipoedge.util.TypeFilter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class IpoLogicTest {
    private val today = LocalDate.of(2026, 12, 11)

    private fun ipo(
        status: IpoStatus,
        id: String = "x",
        name: String = "Acme Industries Limited",
        open: String? = null,
        close: String? = null,
        allot: String? = null,
        list: String? = null,
        type: IpoType = IpoType.MAINBOARD,
    ) = IpoSummary(
        id = id, name = name, status = status, type = type,
        openDate = open, closeDate = close, allotmentDate = allot, listingDate = list,
    )

    @Test fun keyDateLines() {
        assertEquals("Opens 14 Dec", IpoLogic.keyDateLine(ipo(IpoStatus.UPCOMING, open = "2026-12-14"), today))
        assertEquals("Closes 12 Dec", IpoLogic.keyDateLine(ipo(IpoStatus.OPEN, close = "2026-12-12"), today))
        assertEquals("Allotment 15 Dec", IpoLogic.keyDateLine(ipo(IpoStatus.CLOSED, allot = "2026-12-15", list = "2026-12-17"), today))
        assertEquals("Lists 17 Dec", IpoLogic.keyDateLine(ipo(IpoStatus.ALLOTTED, list = "2026-12-17"), today))
        assertEquals("Listed 5 Dec", IpoLogic.keyDateLine(ipo(IpoStatus.LISTED, list = "2026-12-05"), today))
    }

    @Test fun keyDateLineToday() {
        assertEquals("Closes today", IpoLogic.keyDateLine(ipo(IpoStatus.OPEN, close = "2026-12-11"), today))
        assertEquals("Lists today", IpoLogic.keyDateLine(ipo(IpoStatus.ALLOTTED, list = "2026-12-11"), today))
    }

    @Test fun keyDateLineFallbackAndNull() {
        // closing date unknown -> falls back to allotment
        assertEquals("Allotment 15 Dec", IpoLogic.keyDateLine(ipo(IpoStatus.OPEN, allot = "2026-12-15"), today))
        assertNull(IpoLogic.keyDateLine(ipo(IpoStatus.UPCOMING), today))
        assertNull(IpoLogic.keyDateLine(ipo(IpoStatus.UNKNOWN, open = "2026-12-14"), today))
    }

    @Test fun statusLabels() {
        assertEquals("Open", IpoLogic.statusLabel(IpoStatus.OPEN))
        assertEquals("Allotment due", IpoLogic.statusLabel(IpoStatus.ALLOTTED))
        assertEquals("Listed", IpoLogic.statusLabel(IpoStatus.LISTED))
    }

    @Test fun tabsAndFilters() {
        assertTrue(HomeTab.ALLOTMENT.matches(IpoStatus.CLOSED))
        assertTrue(HomeTab.ALLOTMENT.matches(IpoStatus.ALLOTTED))
        assertFalse(HomeTab.OPEN.matches(IpoStatus.CLOSED))
        assertTrue(HomeTab.LISTED.matches(IpoStatus.LISTED))
        assertTrue(TypeFilter.ALL.matches(IpoType.UNKNOWN))
        assertTrue(TypeFilter.SME.matches(IpoType.SME))
        assertFalse(TypeFilter.SME.matches(IpoType.MAINBOARD))
    }

    @Test fun search() {
        val a = ipo(IpoStatus.OPEN, name = "Acme Industries Limited")
        assertTrue(IpoLogic.matchesQuery(a, "acme"))
        assertTrue(IpoLogic.matchesQuery(a, "  "))
        assertFalse(IpoLogic.matchesQuery(a, "zeta"))
    }

    @Test fun sortOpenByCloseDate() {
        val list = listOf(
            ipo(IpoStatus.OPEN, id = "late", close = "2026-12-20"),
            ipo(IpoStatus.OPEN, id = "none"),
            ipo(IpoStatus.OPEN, id = "soon", close = "2026-12-12"),
        )
        assertEquals(listOf("soon", "late", "none"), IpoLogic.sortFor(HomeTab.OPEN, list).map { it.id })
    }

    @Test fun allotmentSummary() {
        assertEquals("2 of 5 allotted", IpoLogic.allotmentSummaryLine(2, 5, 5))
        assertEquals("1 allotted, 2 not confirmed yet", IpoLogic.allotmentSummaryLine(1, 3, 5))
        assertEquals("No result yet", IpoLogic.allotmentSummaryLine(0, 0, 1))
        assertTrue(IpoLogic.isAllotmentCandidate(IpoStatus.CLOSED))
        assertFalse(IpoLogic.isAllotmentCandidate(IpoStatus.LISTED))
    }

    @Test fun listingGain() {
        val r = ListingGain.compute(lots = 2, lotSize = 150, estPrice = 123.0, issuePrice = 100.0)
        assertNotNull(r)
        assertEquals(30_000.0, r!!.invested, 1e-9)
        assertEquals(6_900.0, r.gain, 1e-9)
        assertEquals(23.0, r.gainPercent!!, 1e-9)
        val loss = ListingGain.compute(1, 100, 90.0, 100.0)!!
        assertEquals(-1_000.0, loss.gain, 1e-9)
        assertNull(ListingGain.compute(null, 100, 90.0, 100.0))
        assertNull(ListingGain.compute(0, 100, 90.0, 100.0))
        assertNull(ListingGain.compute(1, null, 90.0, 100.0))
        assertNull(ListingGain.compute(1, 100, null, 100.0))
        assertNull(ListingGain.compute(1, 100, 90.0, null))
    }

    @Test fun alertsForTrackedOnly() {
        val opening = ipo(IpoStatus.OPEN, id = "a", name = "A Ltd", open = "2026-12-11", close = "2026-12-15")
        val untracked = ipo(IpoStatus.OPEN, id = "b", name = "B Ltd", open = "2026-12-11")
        val alerts = AlertPlanner.plan(emptyMap(), listOf(opening, untracked), setOf("a"), today, emptySet())
        assertEquals(1, alerts.size)
        assertEquals(AlertKind.OPENS_TODAY, alerts[0].kind)
        assertEquals("a", alerts[0].ipoId)
    }

    @Test fun allotmentAlertOnlyOnTransition() {
        val now = ipo(IpoStatus.ALLOTTED, id = "a", name = "A Ltd")
        val fired = AlertPlanner.plan(mapOf("a" to IpoStatus.CLOSED), listOf(now), setOf("a"), today, emptySet())
        assertEquals(listOf(AlertKind.ALLOTMENT_OUT), fired.map { it.kind })
        // already ALLOTTED before -> nothing; unknown before -> nothing
        assertTrue(AlertPlanner.plan(mapOf("a" to IpoStatus.ALLOTTED), listOf(now), setOf("a"), today, emptySet()).isEmpty())
        assertTrue(AlertPlanner.plan(emptyMap(), listOf(now), setOf("a"), today, emptySet()).isEmpty())
    }

    @Test fun listingDayAndDedupe() {
        val listing = ipo(IpoStatus.ALLOTTED, id = "a", name = "A Ltd", list = "2026-12-11")
        val first = AlertPlanner.plan(mapOf("a" to IpoStatus.ALLOTTED), listOf(listing), setOf("a"), today, emptySet())
        assertEquals(listOf(AlertKind.LISTING_DAY), first.map { it.kind })
        val again = AlertPlanner.plan(mapOf("a" to IpoStatus.ALLOTTED), listOf(listing), setOf("a"), today, first.map { it.key }.toSet())
        assertTrue(again.isEmpty())
    }
}
