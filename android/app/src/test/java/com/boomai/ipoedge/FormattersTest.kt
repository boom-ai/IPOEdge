package com.boomai.ipoedge

import com.boomai.ipoedge.util.Fmt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import java.time.LocalDate

class FormattersTest {

    @Test fun indianGrouping() {
        assertEquals("0", Fmt.groupIndian(0))
        assertEquals("999", Fmt.groupIndian(999))
        assertEquals("1,000", Fmt.groupIndian(1000))
        assertEquals("12,345", Fmt.groupIndian(12345))
        assertEquals("1,23,456", Fmt.groupIndian(123456))
        assertEquals("12,34,567", Fmt.groupIndian(1234567))
        assertEquals("1,23,45,678", Fmt.groupIndian(12345678))
        assertEquals("-1,23,456", Fmt.groupIndian(-123456))
    }

    @Test fun rupee() {
        assertEquals("₹1,23,456", Fmt.rupee(123456.0))
        assertEquals("₹100", Fmt.rupee(100.0))
        assertEquals("₹99.50", Fmt.rupee(99.5))
        assertEquals("₹0", Fmt.rupee(0.0))
        assertEquals("-₹5", Fmt.rupee(-5.0))
        assertEquals("—", Fmt.rupee(null))
        assertEquals("—", Fmt.rupee(Double.NaN))
    }

    @Test fun rupeeSigned() {
        assertEquals("+₹23", Fmt.rupeeSigned(23.0))
        assertEquals("-₹5", Fmt.rupeeSigned(-5.0))
        assertEquals("₹0", Fmt.rupeeSigned(0.0))
        assertEquals("—", Fmt.rupeeSigned(null))
    }

    @Test fun crore() {
        assertEquals("₹1,234.5 Cr", Fmt.crore(1234.5))
        assertEquals("₹500 Cr", Fmt.crore(500.0))
        assertEquals("₹12.34 Cr", Fmt.crore(12.34))
        assertEquals("—", Fmt.crore(null))
    }

    @Test fun percentAndTimes() {
        assertEquals("+23.5%", Fmt.percent(23.5, signed = true))
        assertEquals("-4.25%", Fmt.percent(-4.25, signed = true))
        assertEquals("0%", Fmt.percent(0.0, signed = true))
        assertEquals("23%", Fmt.percent(23.0))
        assertEquals("12.35x", Fmt.times(12.345))
        assertEquals("1.5x", Fmt.times(1.5))
        assertEquals("—", Fmt.times(null))
        assertEquals("—", Fmt.percent(null))
    }

    @Test fun compactForms() {
        assertEquals("₹95–100", Fmt.priceBandShort(95.0, 100.0))
        assertEquals("₹100", Fmt.priceBandShort(null, 100.0))
        assertEquals("4.93 L", Fmt.countCompact(492800.0))
        assertEquals("2.13 Cr", Fmt.countCompact(21315200.0))
        assertEquals("4,800", Fmt.countCompact(4800.0))
        assertEquals("—", Fmt.countCompact(null))
        assertEquals("6.0", Fmt.fixed1(6.0))
        assertEquals("1,234.6", Fmt.fixed1(1234.56))
        assertEquals("Oswal Cables", Fmt.shortName("Oswal Cables Limited"))
        assertEquals("Limited Editions", Fmt.shortName("Limited Editions Ltd."))
        assertEquals("Sep '26", Fmt.periodShort("30 Sep 2026"))
        assertEquals("FY26", Fmt.periodShort("FY26"))
        assertEquals("MUFG Intime", com.boomai.ipoedge.util.IpoLogic.registrarShort("MUFG Intime India Pvt.Ltd."))
        assertEquals("Bigshare Services", com.boomai.ipoedge.util.IpoLogic.registrarShort("Bigshare Services Pvt.Ltd."))
    }

    @Test fun priceBand() {
        assertEquals("₹95 – ₹100", Fmt.priceBand(95.0, 100.0))
        assertEquals("₹100", Fmt.priceBand(100.0, 100.0))
        assertEquals("₹100", Fmt.priceBand(null, 100.0))
        assertEquals("—", Fmt.priceBand(null, null))
    }

    @Test fun dates() {
        assertEquals("12 Dec", Fmt.dateShort("2026-12-12"))
        assertEquals("1 Jan", Fmt.dateShort("2027-01-01"))
        assertEquals("12 Dec 2026", Fmt.dateLong("2026-12-12"))
        assertEquals("—", Fmt.dateShort(null as String?))
        assertEquals("—", Fmt.dateShort("not a date"))
        assertEquals(LocalDate.of(2026, 12, 12), Fmt.parseDate("2026-12-12T00:00:00Z"))
        assertNull(Fmt.parseDate(""))
    }

    @Test fun istDateTime() {
        // 09:00Z = 14:30 IST
        assertEquals("11 Dec, 2:30 pm", Fmt.dateTimeIst(Instant.parse("2026-12-11T09:00:00Z")))
        // 18:35Z = 00:05 IST next day
        assertEquals("12 Dec, 12:05 am", Fmt.dateTimeIst(Instant.parse("2026-12-11T18:35:00Z")))
    }

    @Test fun relativeAgo() {
        val now = Instant.parse("2026-12-11T10:00:00Z")
        assertEquals("just now", Fmt.relativeAgo(now.minusSeconds(20), now))
        assertEquals("5 min ago", Fmt.relativeAgo(now.minusSeconds(300), now))
        assertEquals("3 h ago", Fmt.relativeAgo(now.minusSeconds(3 * 3600L), now))
        assertEquals("2 d ago", Fmt.relativeAgo(now.minusSeconds(2 * 86_400L), now))
        assertEquals("—", Fmt.relativeAgo(null, now))
    }
}
