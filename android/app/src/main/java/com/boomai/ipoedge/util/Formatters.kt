package com.boomai.ipoedge.util

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeParseException

/**
 * Display formatting helpers. Every function maps null / non-finite input to [Fmt.DASH]
 * so the UI never shows a made-up number. Locale independent on purpose.
 */
object Fmt {
    const val DASH = "—"
    const val RUPEE = "₹"

    val IST: ZoneId = ZoneId.of("Asia/Kolkata")

    private val MONTHS = arrayOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

    private fun Double?.isUsable(): Boolean = this != null && !this.isNaN() && !this.isInfinite()

    /** 1234567 -> "12,34,567" (Indian digit grouping). Handles negatives. */
    fun groupIndian(n: Long): String {
        val negative = n < 0
        val digits = if (n == Long.MIN_VALUE) "9223372036854775808" else Math.abs(n).toString()
        val grouped = if (digits.length <= 3) {
            digits
        } else {
            val head = digits.substring(0, digits.length - 3)
            val tail = digits.substring(digits.length - 3)
            val sb = StringBuilder()
            var i = head.length
            val parts = ArrayList<String>()
            while (i > 0) {
                val start = maxOf(0, i - 2)
                parts.add(head.substring(start, i))
                i = start
            }
            parts.reverse()
            sb.append(parts.joinToString(","))
            sb.append(",").append(tail)
            sb.toString()
        }
        return if (negative) "-$grouped" else grouped
    }

    /**
     * Number with Indian grouping. [decimals] is the maximum number of fraction digits;
     * when [padDecimals] is true a non-integer value is always shown with exactly [decimals] digits,
     * otherwise trailing zeros are trimmed.
     */
    fun number(v: Double?, decimals: Int = 2, padDecimals: Boolean = false): String {
        if (!v.isUsable()) return DASH
        val value = v!!
        var scale = 1L
        repeat(decimals) { scale *= 10 }
        val scaled = Math.round(Math.abs(value) * scale)
        val intPart = scaled / scale
        val frac = scaled % scale
        val sb = StringBuilder(groupIndian(intPart))
        if (decimals > 0 && frac != 0L) {
            var f = frac.toString().padStart(decimals, '0')
            if (!padDecimals) f = f.trimEnd('0')
            if (f.isNotEmpty()) sb.append('.').append(f)
        }
        val negative = value < 0 && scaled != 0L
        return if (negative) "-$sb" else sb.toString()
    }

    /** ₹ with Indian grouping: 123456 -> "₹1,23,456"; 99.5 -> "₹99.50". */
    fun rupee(v: Double?): String {
        if (!v.isUsable()) return DASH
        val body = number(v, 2, padDecimals = true)
        return if (body.startsWith("-")) "-$RUPEE${body.substring(1)}" else "$RUPEE$body"
    }

    /** Always signed: +₹23, -₹5, ₹0. */
    fun rupeeSigned(v: Double?): String {
        if (!v.isUsable()) return DASH
        val r = rupee(v)
        return when {
            r.startsWith("-") -> r
            v!! > 0 && r != "${RUPEE}0" -> "+$r"
            else -> r
        }
    }

    /** Crores: 1234.5 -> "₹1,234.5 Cr". */
    fun crore(v: Double?): String {
        if (!v.isUsable()) return DASH
        val body = number(v, 2)
        return if (body.startsWith("-")) "-$RUPEE${body.substring(1)} Cr" else "$RUPEE$body Cr"
    }

    /** Plain crore figure for tables (no symbol): "1,234.5". */
    fun croreBare(v: Double?): String = number(v, 2)

    fun percent(v: Double?, signed: Boolean = false, decimals: Int = 2): String {
        if (!v.isUsable()) return DASH
        val body = number(v, decimals)
        val plus = signed && v!! > 0 && body != "0"
        return (if (plus) "+" else "") + body + "%"
    }

    /** Subscription in times: 12.345 -> "12.35x". */
    fun times(v: Double?): String {
        if (!v.isUsable()) return DASH
        return number(v, 2) + "x"
    }

    fun plainRatio(v: Double?): String = number(v, 2)

    fun count(n: Int?): String = if (n == null) DASH else groupIndian(n.toLong())

    fun count(v: Double?): String {
        if (!v.isUsable()) return DASH
        return groupIndian(Math.round(v!!))
    }

    /** Price band "₹95 – ₹100"; collapses to a single price when both ends are equal. */
    fun priceBand(low: Double?, high: Double?): String {
        if (!low.isUsable() && !high.isUsable()) return DASH
        if (!low.isUsable()) return rupee(high)
        if (!high.isUsable()) return rupee(low)
        return if (low == high) rupee(high) else "${rupee(low)} – ${rupee(high)}"
    }

    /** Tighter band for tiles: "₹95–100". */
    fun priceBandShort(low: Double?, high: Double?): String =
        if (low.isUsable() && high.isUsable() && low != high) "${rupee(low)}–${number(high, 2, padDecimals = true)}" else priceBand(low, high)

    /** Large counts for narrow tables: 95,000 / 4.93 L / 2.13 Cr. */
    fun countCompact(v: Double?): String = when {
        !v.isUsable() -> DASH
        Math.abs(v!!) >= 1e7 -> "${number(v / 1e7, 2, padDecimals = true)} Cr"
        Math.abs(v) >= 1e5 -> "${number(v / 1e5, 2, padDecimals = true)} L"
        else -> count(v)
    }

    /** Exactly one decimal, for columns of figures: 6.0 -> "6.0". */
    fun fixed1(v: Double?): String {
        if (!v.isUsable()) return DASH
        val body = number(v, 1, padDecimals = true)
        return if ('.' in body) body else "$body.0"
    }

    /** Company name without the legal suffix, for tight spaces: "Oswal Cables Limited" -> "Oswal Cables". */
    fun shortName(name: String): String =
        name.trim().replace(Regex("\\s+(private\\s+)?(limited|ltd\\.?)$", RegexOption.IGNORE_CASE), "").ifEmpty { name }

    /** "30 Sep 2026" -> "Sep '26"; anything else is returned unchanged. */
    fun periodShort(period: String?): String {
        val m = Regex("(?:\\d{1,2}\\s+)?([A-Za-z]{3})[a-z]*\\s+\\d{2}(\\d{2})").matchEntire(period?.trim().orEmpty()) ?: return period?.ifBlank { null } ?: DASH
        return "${m.groupValues[1]} '${m.groupValues[2]}"
    }

    // ---------------------------------------------------------------- dates

    /** Parses "yyyy-MM-dd" (also tolerates a longer ISO string by using the first 10 chars). */
    fun parseDate(iso: String?): LocalDate? {
        if (iso.isNullOrBlank()) return null
        val s = iso.trim()
        return try {
            LocalDate.parse(if (s.length > 10) s.substring(0, 10) else s)
        } catch (e: DateTimeParseException) {
            null
        }
    }

    fun parseInstant(iso: String?): Instant? {
        if (iso.isNullOrBlank()) return null
        return try {
            Instant.parse(iso.trim())
        } catch (e: DateTimeParseException) {
            null
        }
    }

    fun todayIst(): LocalDate = LocalDate.now(IST)

    /** "2026-12-12" -> "12 Dec". */
    fun dateShort(date: LocalDate?): String =
        if (date == null) DASH else "${date.dayOfMonth} ${MONTHS[date.monthValue - 1]}"

    fun dateShort(iso: String?): String = dateShort(parseDate(iso))

    /** "2026-12-12" -> "12 Dec 2026". */
    fun dateLong(iso: String?): String {
        val d = parseDate(iso) ?: return DASH
        return "${d.dayOfMonth} ${MONTHS[d.monthValue - 1]} ${d.year}"
    }

    /** Instant -> "12 Dec, 2:30 pm" in IST. */
    fun dateTimeIst(instant: Instant?): String {
        if (instant == null) return DASH
        val z = instant.atZone(IST)
        val h24 = z.hour
        val h12 = when (h24 % 12) {
            0 -> 12
            else -> h24 % 12
        }
        val ampm = if (h24 < 12) "am" else "pm"
        val min = z.minute.toString().padStart(2, '0')
        return "${z.dayOfMonth} ${MONTHS[z.monthValue - 1]}, $h12:$min $ampm"
    }

    /** "14:32 IST" (24 h). */
    fun timeIst(instant: Instant?): String {
        if (instant == null) return DASH
        val z = instant.atZone(IST)
        return "${z.hour.toString().padStart(2, '0')}:${z.minute.toString().padStart(2, '0')} IST"
    }

    /** "just now", "5 min ago", "3 h ago", "2 d ago". */
    fun relativeAgo(then: Instant?, now: Instant): String {
        if (then == null) return DASH
        val secs = now.epochSecond - then.epochSecond
        return when {
            secs < 60 -> "just now"
            secs < 3600 -> "${secs / 60} min ago"
            secs < 86_400 -> "${secs / 3600} h ago"
            else -> "${secs / 86_400} d ago"
        }
    }
}
