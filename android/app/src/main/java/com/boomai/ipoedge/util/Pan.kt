package com.boomai.ipoedge.util

/** PAN rules from the contract. Nothing in here ever logs or throws with a PAN in the message. */
object Pan {
    val REGEX = Regex("^[A-Z]{5}[0-9]{4}[A-Z]$")
    private val EMBEDDED = Regex("[A-Za-z]{5}[0-9]{4}[A-Za-z]")

    const val LENGTH = 10

    /** Trim + uppercase; the form state and stored value are always normalized. */
    fun normalize(input: String): String = input.trim().uppercase()

    fun isValid(input: String): Boolean = REGEX.matches(normalize(input))

    /** ABCDE1234F -> ABCDE****F. Anything not exactly 10 chars is fully masked. */
    fun mask(pan: String): String {
        val p = pan.trim()
        if (p.length != LENGTH) return "*".repeat(LENGTH)
        return p.substring(0, 5) + "****" + p.substring(9)
    }

    /** Replaces any PAN-looking token inside free text (e.g. a registrar message) with its masked form. */
    fun scrub(text: String): String = EMBEDDED.replace(text) { mask(it.value.uppercase()) }

    /** Error text for the PAN field, or null when valid. */
    fun fieldError(input: String): String? {
        val p = normalize(input)
        return when {
            p.isEmpty() -> "Enter a PAN"
            p.length != LENGTH -> "PAN must be 10 characters"
            !REGEX.matches(p) -> "Format: 5 letters, 4 digits, 1 letter"
            else -> null
        }
    }
}

data class PanFormErrors(val nickname: String? = null, val pan: String? = null) {
    val hasErrors: Boolean get() = nickname != null || pan != null
}

object PanValidation {
    /**
     * @param existing (id, normalized pan) pairs of saved entries
     * @param editingId id being edited, excluded from the duplicate check
     */
    fun validate(
        nickname: String,
        panInput: String,
        existing: List<Pair<String, String>>,
        editingId: String? = null,
    ): PanFormErrors {
        val nickErr = if (nickname.isBlank()) "Enter a nickname" else if (nickname.trim().length > 30) "Max 30 characters" else null
        var panErr = Pan.fieldError(panInput)
        if (panErr == null) {
            val p = Pan.normalize(panInput)
            if (existing.any { (id, pan) -> id != editingId && pan == p }) panErr = "This PAN is already saved"
        }
        return PanFormErrors(nickErr, panErr)
    }
}
