package com.boomai.ipoedge.data.allotment

import com.boomai.ipoedge.data.allotment.RegistrarHttp.browser
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request

/**
 * KFin Technologies. React SPA at ipostatus.kfintech.com talking to an API Gateway lambda; PAN goes in the
 * `reqparam` header and the issue in `client_id` (see docs/REGISTRARS.md). No captcha token is part of the request.
 */
internal class KfintechClient : BaseClient(), WebFallbackOnListFailure {
    override val code = KfintechParser.CODE
    override val verified = false

    private companion object {
        const val SITE = "https://ipostatus.kfintech.com/"
        const val API = "https://0uz601ms56.execute-api.ap-south-1.amazonaws.com/prod/api/query?type=pan"
    }

    /** GET [url]; the site's CloudFront occasionally answers a missing/stale object with index.html (HTTP 200), so retry with a cache-buster. */
    private suspend fun getText(url: String, referer: String?, accept: String, mustContain: String?): String {
        var last: HttpResult? = null
        for (attempt in 0..2) {
            val u = if (attempt == 0) url else "$url${if (url.contains('?')) '&' else '?'}cb=${System.currentTimeMillis()}$attempt"
            val http = RegistrarHttp.execute(RegistrarHttp.base, Request.Builder().url(u).browser(referer = referer, accept = accept).header("Cache-Control", "no-cache").build())
            last = http
            if (http.code in 200..299 && (mustContain == null || http.body.contains(mustContain))) return http.body
        }
        throw RegistrarException("KFintech ${if (last!!.code in 200..299) "returned an unexpected page" else "HTTP ${last.code}"}")
    }

    override suspend fun listIssues(): List<RegistrarIssue> {
        val index = getText(SITE, null, "text/html,*/*", "<script")
        val path = KfintechParser.findBundlePath(index) ?: throw RegistrarException("KFintech bundle not found")
        val bundleUrl = SITE.toHttpUrl().resolve(path) ?: throw RegistrarException("KFintech bundle URL invalid")
        val bundle = getText(bundleUrl.toString(), SITE, "*/*", "clientId")
        return KfintechParser.parseIssuesFromBundle(bundle).ifEmpty { throw RegistrarException("KFintech issue list not found") }
    }

    override suspend fun doCheck(issue: RegistrarIssue, pan: String): AllotmentResult {
        if (issue.issueId.isBlank()) return needsCaptcha(pan, "KFintech's IPO list couldn't be loaded; complete the check on the registrar page")
        val req = Request.Builder().url(API).get()
            .browser(origin = "https://ipostatus.kfintech.com", referer = SITE, accept = "application/json, text/plain, */*")
            .header("reqparam", pan)
            .header("client_id", issue.issueId)
            .build()
        val http = RegistrarHttp.execute(RegistrarHttp.base, req)
        statusGate(pan, http)?.let { return it }
        return KfintechParser.parse(pan, http.body, issue.issueName, http.code)
    }

    override fun webFallback(issue: RegistrarIssue, pan: String) = WebFallback(
        SITE,
        PrefillJs.build(
            PrefillJs.Spec(selectSelectors = listOf("select", "[role=combobox]"), panSelectors = listOf("input[name*=pan i]", "input[placeholder*=PAN i]")),
            issue, pan
        )
    )
}
