package com.boomai.ipoedge.util

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime

/** UPI mandate deadline reminder timing (all IST). */
object UpiReminder {
    val REMIND_AT: LocalTime = LocalTime.of(15, 0)
    val DEADLINE: LocalTime = LocalTime.of(17, 0)

    /**
     * When to fire for an IPO closing on [closeDate]: 3 PM IST on the close day. If it is already past 3 PM but before
     * 5 PM on that day, fire right away. Null when the date is unknown or the deadline has passed.
     */
    fun fireAt(closeDate: String?, now: ZonedDateTime): Instant? {
        val day: LocalDate = Fmt.parseDate(closeDate) ?: return null
        val nowIst = now.withZoneSameInstant(Fmt.IST)
        val target = ZonedDateTime.of(day, REMIND_AT, Fmt.IST)
        val deadline = ZonedDateTime.of(day, DEADLINE, Fmt.IST)
        return when {
            !nowIst.isBefore(deadline) -> null
            nowIst.isBefore(target) -> target.toInstant()
            else -> nowIst.toInstant()
        }
    }

    fun delayMillis(fireAt: Instant, now: Instant): Long = maxOf(0L, fireAt.toEpochMilli() - now.toEpochMilli())

    fun workName(ipoId: String) = "upi_mandate_$ipoId"
}
