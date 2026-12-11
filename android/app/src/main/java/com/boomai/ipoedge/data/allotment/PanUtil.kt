package com.boomai.ipoedge.data.allotment

object PanUtil {
    /** CONTRACT rule 4: uppercase input only. */
    val PAN_REGEX = Regex("^[A-Z]{5}[0-9]{4}[A-Z]$")

    fun normalize(raw: String): String = raw.trim().uppercase()

    fun isValid(pan: String): Boolean = PAN_REGEX.matches(pan)

    /** ABCDE1234F -> ABCDE****F ; anything else -> "**********". */
    fun mask(pan: String): String =
        if (pan.length == 10) pan.substring(0, 5) + "****" + pan.substring(9) else "*".repeat(10)

    /** Remove any occurrence of [pan] (and its masked twin) from server-supplied text before surfacing it. */
    fun redact(text: String, pan: String): String =
        if (pan.isEmpty()) text else text.replace(pan, mask(pan), ignoreCase = true)
}
