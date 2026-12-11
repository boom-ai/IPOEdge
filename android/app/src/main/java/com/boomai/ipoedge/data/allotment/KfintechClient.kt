package com.boomai.ipoedge.data.allotment

import com.boomai.ipoedge.data.allotment.RegistrarHttp.browser
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request

/**
 * KFin Technologies. React SPA at ipostatus.kfintech.com talking to an API Gateway lambda; PAN goes in the
 * `reqparam` header and the issue in `client_id` (see docs/REGISTRARS.md). No captcha token is part of the request.
 */
internal class KfintechClient : BaseClient() {
    override val code = KfintechParser.CODE
    override val verified = false

    private companion object {
        const val SITE = "https://ipostatus.kfintech.com/"
        const val API = "https://0uz601ms56.execute-api.ap-south-1.amazonaws.com/prod/api/query?type=pan"
    }

    override suspend fun listIssues(): List<RegistrarIssue> {
        val index = RegistrarHttp.execute(
            RegistrarHttp.base,
            Request.Builder().url(SITE).browser(referer = SITE, accept = "text/html,*/*").build()
        )
        if (index.code !in 200..299) throw RegistrarException("KFintech index HTTP ${index.code}")
        val path = KfintechParser.findBundlePath(index.body) ?: throw RegistrarException("KFintech bundle not found")
        val bundleUrl = SITE.toHttpUrl().resolve(path) ?: throw RegistrarException("KFintech bundle URL invalid")
        val bundle = RegistrarHttp.execute(
            RegistrarHttp.base,
            Request.Builder().url(bundleUrl).browser(referer = SITE).build()
        )
        if (bundle.code !in 200..299) throw RegistrarException("KFintech bundle HTTP ${bundle.code}")
        return KfintechParser.parseIssuesFromBundle(bundle.body).ifEmpty { throw RegistrarException("KFintech issue list not found") }
    }

    override suspend fun doCheck(issue: RegistrarIssue, pan: String): AllotmentResult {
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
