package com.boomai.ipoedge

import com.boomai.ipoedge.data.remote.HistoryIpo
import com.boomai.ipoedge.data.remote.IpoStatus
import com.boomai.ipoedge.data.remote.IpoSummary
import com.boomai.ipoedge.data.remote.LotRow
import com.boomai.ipoedge.data.remote.Subscription
import com.boomai.ipoedge.data.remote.SubscriptionCategory
import com.boomai.ipoedge.data.remote.SubscriptionDay
import com.boomai.ipoedge.util.AllotmentEstimator
import com.boomai.ipoedge.util.CalendarEventKind
import com.boomai.ipoedge.util.CalendarLogic
import com.boomai.ipoedge.util.HistoryLogic
import com.boomai.ipoedge.util.HistorySort
import com.boomai.ipoedge.util.HomeLogic
import com.boomai.ipoedge.util.HomeSort
import com.boomai.ipoedge.util.SubscriptionRows
import com.boomai.ipoedge.util.SummaryFilter
import com.boomai.ipoedge.util.UpiReminder
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZonedDateTime

class V2LogicTest {
    private val ist = ZoneId.of("Asia/Kolkata")
    private val today = LocalDate.of(2026, 12, 11)

    private fun h(id: String, gain: Double?, sub: Double? = null, size: Double? = null, date: String? = null) =
        HistoryIpo(id = id, name = id, listingGainPercent = gain, subscriptionTotal = sub, issueSizeCr = size, listingDate = date)

    // ---- history stats

    @Test fun historyStats() {
        val s = HistoryLogic.stats(listOf(h("a", 10.0), h("b", -20.0), h("c", 40.0), h("d", null), h("e", 0.0)))
        assertEquals(5, s.count)
        assertEquals(4, s.withGain)
        assertEquals(7.5, s.averageGain!!, 1e-9)
        assertEquals(5.0, s.medianGain!!, 1e-9) // sorted -20, 0, 10, 40
        assertEquals(50.0, s.positivePercent!!, 1e-9)
    }

    @Test fun historyStatsOddMedianAndEmpty() {
        assertEquals(10.0, HistoryLogic.stats(listOf(h("a", 1.0), h("b", 10.0), h("c", 99.0))).medianGain!!, 1e-9)
        val none = HistoryLogic.stats(listOf(h("a", null)))
        assertEquals(1, none.count)
        assertNull(none.averageGain)
        assertNull(none.medianGain)
        assertNull(none.positivePercent)
        assertNull(HistoryLogic.stats(emptyList()).averageGain)
    }

    @Test fun historySortPutsMissingLast() {
        val list = listOf(h("n", null, date = "2026-01-01"), h("lo", 5.0, date = "2026-03-01"), h("hi", 50.0, date = "2026-02-01"))
        assertEquals(listOf("hi", "lo", "n"), HistoryLogic.sort(list, HistorySort.LISTING_GAIN).map { it.id })
        assertEquals(listOf("lo", "hi", "n"), HistoryLogic.sort(list, HistorySort.DATE).map { it.id })
    }

    @Test fun historyJsonIgnoresUnknownAndNulls() {
        val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }
        val r = json.decodeFromString(
            com.boomai.ipoedge.data.remote.HistoryResponse.serializer(),
            """{"updatedAt":null,"years":[2026,2025],"future":1,"ipos":[{"id":"x","name":"X","type":"SME","issuePrice":null,"extra":true}]}""",
        )
        assertEquals(listOf(2026, 2025), r.years)
        assertEquals("x", r.ipos[0].id)
        assertNull(r.ipos[0].issuePrice)
    }

    @Test fun subscriptionJsonV2() {
        val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }
        val sub = json.decodeFromString(
            Subscription.serializer(),
            """{"total":3.5,"policyholder":null,"source":"COMBINED","categories":[{"category":"RETAIL","times":2.0,"sharesOffered":1000,"applications":null,"zzz":1}],
               "byDay":[{"date":"2026-12-10","total":1.0,"bnii":0.5,"snii":null}]}""",
        )
        assertEquals("COMBINED", sub.source)
        assertEquals(1000.0, sub.categories[0].sharesOffered!!, 0.0)
        assertEquals(0.5, sub.byDay[0].bnii!!, 0.0)
    }

    // ---- estimator

    private fun sub(offered: Double?, apps: Double?, key: String = "RETAIL") =
        Subscription(categories = listOf(SubscriptionCategory(category = key, sharesOffered = offered, applications = apps)))

    @Test fun retailEstimate() {
        // 1,00,000 shares / lot 100 = 1000 lots, 4000 applications => 25 %
        val e = AllotmentEstimator.retail(sub(100_000.0, 4000.0), 100, emptyList())
        assertNotNull(e)
        assertEquals(1000.0, e!!.lotsAvailable, 0.0)
        assertEquals(25.0, e.chancePercent, 1e-9)
    }

    @Test fun estimateCapsAt100AndHidesWithoutData() {
        assertEquals(100.0, AllotmentEstimator.retail(sub(100_000.0, 10.0), 100, emptyList())!!.chancePercent, 0.0)
        assertNull(AllotmentEstimator.retail(sub(null, 4000.0), 100, emptyList()))
        assertNull(AllotmentEstimator.retail(sub(100_000.0, null), 100, emptyList()))
        assertNull(AllotmentEstimator.retail(sub(100_000.0, 0.0), 100, emptyList()))
        assertNull(AllotmentEstimator.retail(sub(100_000.0, 4000.0), null, emptyList()))
        assertNull(AllotmentEstimator.retail(null, 100, emptyList()))
    }

    @Test fun sHniNeedsMinLots() {
        val s = sub(200_000.0, 1000.0, key = "SNII")
        assertNull(AllotmentEstimator.sHni(s, 100, emptyList()))
        val lots = listOf(LotRow(category = "S_HNI", minLots = 14, maxLots = 66))
        // 2000 lots / (1000 apps * 14) = 14.28...%
        assertEquals(2000.0 / 14000.0 * 100, AllotmentEstimator.sHni(s, 100, lots)!!.chancePercent, 1e-9)
    }

    // ---- subscription rows

    @Test fun nullRowsAreHiddenNotZero() {
        val s = Subscription(
            total = 5.0, qib = 10.0, retail = null,
            categories = listOf(
                SubscriptionCategory(category = "NII", times = 3.0, sharesOffered = 100.0),
                SubscriptionCategory(category = "EMPLOYEE"), // all null -> hidden
            ),
        )
        val keys = SubscriptionRows.rows(s).map { it.key }
        assertEquals(listOf("QIB", "NII", "TOTAL"), keys)
        assertTrue(SubscriptionRows.rows(null).isEmpty())
    }

    @Test fun qibExAnchorIsNotDuplicatedAsPlainQib() {
        val s = Subscription(
            total = 5.0, qib = 10.0,
            categories = listOf(SubscriptionCategory(category = "QIB_EX_ANCHOR", times = 10.0)),
        )
        assertEquals(listOf("QIB_EX_ANCHOR", "TOTAL"), SubscriptionRows.rows(s).map { it.key })
    }

    @Test fun totalFallsBackToSummaryOnly() {
        val keys = SubscriptionRows.rows(Subscription(), summaryTotal = 2.0).map { it.key }
        assertEquals(listOf("TOTAL"), keys)
        assertTrue(SubscriptionRows.rows(Subscription(), summaryTotal = null).isEmpty())
    }

    @Test fun activeSeriesSkipsEmpty() {
        val days = listOf(SubscriptionDay(date = "d1", qib = 1.0, total = 2.0), SubscriptionDay(date = "d2", qib = null, total = 3.0))
        assertEquals(listOf("QIB", "Total"), SubscriptionRows.activeSeries(days).map { it.label })
    }

    // ---- calendar

    private fun ipo(id: String, open: String? = null, close: String? = null, allot: String? = null, list: String? = null) =
        IpoSummary(id = id, name = id, status = IpoStatus.OPEN, openDate = open, closeDate = close, allotmentDate = allot, listingDate = list)

    @Test fun calendarEventsAndGrouping() {
        val ev = CalendarLogic.events(listOf(ipo("a", open = "2026-12-11", close = "2026-12-15"), ipo("b", close = "2026-12-15", list = "bad")))
        assertEquals(3, ev.size)
        val by = CalendarLogic.byDate(ev)
        assertEquals(listOf("a", "b"), by[LocalDate.of(2026, 12, 15)]!!.map { it.ipoId })
        assertEquals(CalendarEventKind.OPEN, by[LocalDate.of(2026, 12, 11)]!![0].kind)
    }

    @Test fun monthCellsMondayFirst() {
        // 1 Dec 2026 is a Tuesday: one leading blank; 31 days; padded to 35 cells.
        val cells = CalendarLogic.monthCells(YearMonth.of(2026, 12))
        assertEquals(35, cells.size)
        assertNull(cells[0])
        assertEquals(LocalDate.of(2026, 12, 1), cells[1])
        assertEquals(LocalDate.of(2026, 12, 31), cells[31])
        assertEquals(0, cells.size % 7)
        // February 2027 starts on Monday and has 28 days: exactly 4 rows.
        assertEquals(28, CalendarLogic.monthCells(YearMonth.of(2027, 2)).size)
    }

    // ---- home summary + sort

    @Test fun summaryCounts() {
        val list = listOf(
            ipo("open1", open = "2026-12-09", close = "2026-12-11"),
            ipo("open2", close = "2026-12-12"),
            ipo("allot", allot = "2026-12-11").copy(status = IpoStatus.CLOSED),
            ipo("list", list = "2026-12-11").copy(status = IpoStatus.ALLOTTED),
        )
        val c = HomeLogic.summaryCounts(list, today)
        assertEquals(2, c[SummaryFilter.OPEN_NOW]) // open1, open2 (allot/list are not OPEN)
        assertEquals(1, c[SummaryFilter.CLOSING_TODAY])
        assertEquals(1, c[SummaryFilter.ALLOTMENT_TODAY])
        assertEquals(1, c[SummaryFilter.LISTING_TODAY])
    }

    @Test fun homeSorts() {
        val a = ipo("a", close = "2026-12-20").copy(gmpPercent = 5.0, subscriptionTotal = 1.0, issueSizeCr = 300.0)
        val b = ipo("b", close = "2026-12-12").copy(gmpPercent = 30.0, subscriptionTotal = null, issueSizeCr = 100.0)
        val c = ipo("c", close = "2026-12-01").copy(gmpPercent = null, subscriptionTotal = 9.0, issueSizeCr = null)
        val l = listOf(a, b, c)
        assertEquals(listOf("b", "a", "c"), HomeLogic.sort(l, HomeSort.GMP_PERCENT, today).map { it.id })
        assertEquals(listOf("c", "a", "b"), HomeLogic.sort(l, HomeSort.SUBSCRIPTION, today).map { it.id })
        assertEquals(listOf("a", "b", "c"), HomeLogic.sort(l, HomeSort.ISSUE_SIZE, today).map { it.id })
        assertEquals(listOf("b", "a", "c"), HomeLogic.sort(l, HomeSort.CLOSING_SOON, today).map { it.id })
        assertEquals(l, HomeLogic.sort(l, HomeSort.DEFAULT, today))
    }

    @Test fun currentGain() {
        val i = ipo("x").copy(priceBandHigh = 100.0, currentPrice = 125.0)
        assertEquals(25.0, HomeLogic.currentGainPercent(i)!!, 1e-9)
        assertNull(HomeLogic.currentGainPercent(i.copy(currentPrice = null)))
        assertNull(HomeLogic.currentGainPercent(i.copy(priceBandHigh = null)))
    }

    // ---- UPI reminder timing

    @Test fun upiReminderTiming() {
        val before = ZonedDateTime.of(2026, 12, 10, 9, 0, 0, 0, ist)
        val at3 = UpiReminder.fireAt("2026-12-11", before)!!
        assertEquals(ZonedDateTime.of(2026, 12, 11, 15, 0, 0, 0, ist).toInstant(), at3)

        val afterThree = ZonedDateTime.of(2026, 12, 11, 15, 30, 0, 0, ist)
        assertEquals(afterThree.toInstant(), UpiReminder.fireAt("2026-12-11", afterThree))

        assertNull(UpiReminder.fireAt("2026-12-11", ZonedDateTime.of(2026, 12, 11, 17, 0, 0, 0, ist)))
        assertNull(UpiReminder.fireAt("2026-12-11", ZonedDateTime.of(2026, 12, 12, 9, 0, 0, 0, ist)))
        assertNull(UpiReminder.fireAt(null, before))
        assertEquals(0L, UpiReminder.delayMillis(at3, at3.plusSeconds(5)))
        assertEquals(1000L, UpiReminder.delayMillis(at3.plusSeconds(1), at3))
    }
}
