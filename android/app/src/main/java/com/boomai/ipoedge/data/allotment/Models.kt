package com.boomai.ipoedge.data.allotment

/** Outcome of one (PAN, IPO) allotment lookup. Mirrors CONTRACT.md. */
enum class AllotmentState { ALLOTTED, NOT_ALLOTTED, NOT_APPLIED, NOT_YET_PUBLISHED, NEEDS_CAPTCHA, ERROR }

data class AllotmentResult(
    val pan: String,
    val state: AllotmentState,
    val sharesApplied: Int? = null,
    val sharesAllotted: Int? = null,
    val applicantName: String? = null,
    val category: String? = null,
    val refundAmount: Double? = null,
    val message: String? = null,
    val registrar: String
) {
    /** PAN-free rendering so an accidental log/crash string never leaks a PAN. */
    override fun toString(): String =
        "AllotmentResult(pan=${PanUtil.mask(pan)}, state=$state, applied=$sharesApplied, " +
            "allotted=$sharesAllotted, registrar=$registrar)"
}

/** One entry of a registrar's own issue dropdown. */
data class RegistrarIssue(val registrarCode: String, val issueId: String, val issueName: String)

/** Registrar page URL plus JS that selects the IPO and fills the PAN; the user only types the captcha. */
data class WebFallback(val url: String, val prefillJs: String) {
    /** The JS embeds the PAN, so never print it. */
    override fun toString(): String = "WebFallback(url=$url)"
}

interface RegistrarClient {
    /** RegistrarCode string, e.g. "KFINTECH". */
    val code: String

    /** The registrar's own dropdown list. Throws [RegistrarException] on failure. */
    suspend fun listIssues(): List<RegistrarIssue>

    /** Never throws (except coroutine cancellation); failures become ERROR / NEEDS_CAPTCHA results. */
    suspend fun check(issue: RegistrarIssue, pan: String): AllotmentResult

    fun webFallback(issue: RegistrarIssue, pan: String): WebFallback?
}

/** Typed failure for network / structural problems (never carries a PAN). */
class RegistrarException(message: String, cause: Throwable? = null) : Exception(message, cause)
