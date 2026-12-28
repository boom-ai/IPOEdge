package com.boomai.ipoedge

import com.boomai.ipoedge.data.remote.DataMirror
import com.boomai.ipoedge.data.remote.HistoryIpo
import com.boomai.ipoedge.data.remote.IpoApi
import com.boomai.ipoedge.data.remote.IpoStatus
import com.boomai.ipoedge.data.remote.IpoSummary
import com.boomai.ipoedge.data.remote.IpoType
import com.boomai.ipoedge.util.GmpLogic
import com.boomai.ipoedge.util.GmpSort
import com.boomai.ipoedge.util.TypeFilter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GmpAndDataTest {
    private fun ipo(id: String, gmp: Double?, pct: Double?, lot: Int?, status: IpoStatus = IpoStatus.OPEN) =
        IpoSummary(id = id, name = id, type = IpoType.MAINBOARD, status = status, gmp = gmp, gmpPercent = pct, lotSize = lot)

    @Test
    fun profitNeedsBothValues() {
        assertEquals(1500.0, GmpLogic.profitPerLot(ipo("a", 15.0, 10.0, 100))!!, 0.0)
        assertNull(GmpLogic.profitPerLot(ipo("a", null, null, 100)))
        assertNull(GmpLogic.profitPerLot(ipo("a", 15.0, 10.0, null)))
    }

    @Test
    fun rowsHideListedAndPutUnquotedLast() {
        val list = listOf(ipo("none", null, null, 10), ipo("low", 5.0, 5.0, 1000), ipo("high", 20.0, 40.0, 10), ipo("old", 9.0, 90.0, 1, IpoStatus.LISTED))
        assertEquals(listOf("high", "low", "none"), GmpLogic.rows(list, TypeFilter.ALL, GmpSort.PERCENT).map { it.id })
        assertEquals(listOf("low", "high", "none"), GmpLogic.rows(list, TypeFilter.ALL, GmpSort.PROFIT).map { it.id })
        assertTrue(GmpLogic.rows(list, TypeFilter.SME, GmpSort.PERCENT).isEmpty())
    }

    @Test
    fun quoteRangeOnlyWhenSitesDisagree() {
        assertEquals("₹45 to ₹50", GmpLogic.quoteRange(ipo("a", 45.0, 55.0, 1).copy(gmpLow = 45.0, gmpHigh = 50.0)))
        assertNull(GmpLogic.quoteRange(ipo("a", 45.0, 55.0, 1).copy(gmpLow = 45.0, gmpHigh = 45.0)))
        assertNull(GmpLogic.quoteRange(ipo("a", null, null, 1)))
    }

    @Test
    fun blockPagesAreNotData() {
        assertFalse(IpoApi.looksLikeJson("<html>blocked</html>"))
        assertTrue(IpoApi.looksLikeJson("  {\"ipos\":[]}"))
        assertEquals("https://x/v1/ipos.json?ref=data", DataMirror("https://x/", "?ref=data").url("v1/ipos.json"))
    }

    @Test
    fun historyFilter() {
        val h = listOf(HistoryIpo("a", "Acme Steel", IpoType.SME, symbol = "ACME"), HistoryIpo("b", "Beta", IpoType.MAINBOARD))
        assertEquals(listOf("a"), IpoApi.filterHistory(h, "SME", null).map { it.id })
        assertEquals(listOf("a"), IpoApi.filterHistory(h, null, " steel ").map { it.id })
        assertEquals(2, IpoApi.filterHistory(h, null, "").size)
    }
}
