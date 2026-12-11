package com.boomai.ipoedge.data.allotment

import kotlinx.coroutines.CancellationException

/**
 * Shared behaviour for all registrar clients:
 *  - validates the PAN, never throws, never logs;
 *  - maps 401/403 to NEEDS_CAPTCHA (server demands a browser/captcha), 429/5xx to retryable ERROR;
 *  - while [verified] is false (endpoint not yet confirmed by tools/probe), any unreadable response degrades to
 *    NEEDS_CAPTCHA so the UI opens the registrar page in the WebView. Transport failures stay ERROR.
 */
internal abstract class BaseClient : RegistrarClient {
    /** Flip to true only after tools/probe confirms the endpoint from an Indian-reachable runner. */
    protected abstract val verified: Boolean

    protected abstract suspend fun doCheck(issue: RegistrarIssue, pan: String): AllotmentResult

    final override suspend fun check(issue: RegistrarIssue, pan: String): AllotmentResult {
        if (!PanUtil.isValid(pan)) return Parse.error(code, pan, "Invalid PAN format")
        return try {
            val r = doCheck(issue, pan)
            when {
                !verified && r.state == AllotmentState.ERROR && !isRetryable(r.message) -> r.copy(
                    state = AllotmentState.NEEDS_CAPTCHA,
                    message = "Couldn't read ${code} automatically (${r.message ?: "unknown"}). Complete the check on the registrar page."
                )
                // Lead rule: until the probe confirms the endpoint, a "no record" answer could be a changed/broken
                // endpoint rather than a real "not applied". Never show it as final; send the user to the registrar page.
                !verified && r.state == AllotmentState.NOT_APPLIED -> r.copy(
                    state = AllotmentState.NEEDS_CAPTCHA,
                    message = "$code returned no record, but this endpoint isn't verified yet. Confirm on the registrar page."
                )
                else -> r
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: RegistrarException) {
            Parse.error(code, pan, e.message ?: "Network error")
        } catch (e: Exception) {
            Parse.error(code, pan, "Unexpected ${e.javaClass.simpleName}")
        }
    }

    private fun isRetryable(message: String?) = message?.contains("retry", ignoreCase = true) == true

    /** Common HTTP status gate. Returns a result if the status alone decides the outcome, else null. */
    protected fun statusGate(pan: String, http: HttpResult): AllotmentResult? = when {
        http.code == 401 || http.code == 403 ->
            Parse.result(code, pan, AllotmentState.NEEDS_CAPTCHA, message = "$code refused the request (HTTP ${http.code}); use the registrar page")
        http.code == 429 -> Parse.error(code, pan, "$code is rate-limiting requests, retry shortly")
        http.code >= 500 -> Parse.error(code, pan, "$code is unavailable (HTTP ${http.code}), retry later")
        else -> null
    }

    protected fun needsCaptcha(pan: String, why: String = "This registrar requires a captcha") =
        Parse.result(code, pan, AllotmentState.NEEDS_CAPTCHA, message = why)
}

/** Marker: no usable issue dropdown can be fetched; the engine builds a synthetic issue from the IPO name. */
internal interface SynthesizesIssue
