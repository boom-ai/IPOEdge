package com.boomai.ipoedge.data.allotment

import com.boomai.ipoedge.data.allotment.RegistrarHttp.browser
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request

/**
 * Maashitla Securities. Public JSON API documented in its OpenAPI spec (api.maashitla.com/openapi.json):
 * the PAN travels in a query parameter (OkHttp never logs it; we attach no logging interceptor).
 */
internal class MaashitlaClient : BaseClient() {
    override val code = MaashitlaParser.CODE
    override val verified = false

    private companion object {
        const val API = "https://api.maashitla.com/api/public-issue"
        const val SITE = "https://www.maashitla.com"
        const val PAGE = "$SITE/allotment-status/public-issues"
    }

    override suspend fun listIssues(): List<RegistrarIssue> {
        val http = RegistrarHttp.execute(
            RegistrarHttp.base,
            Request.Builder().url("$API/companies").browser(origin = SITE, referer = "$SITE/", accept = "application/json").build()
        )
        if (http.code !in 200..299) throw RegistrarException("Maashitla list HTTP ${http.code}")
        return MaashitlaParser.parseIssues(http.body)
    }

    override suspend fun doCheck(issue: RegistrarIssue, pan: String): AllotmentResult {
        val url = "$API/search".toHttpUrl().newBuilder()
            .addQueryParameter("company_name", issue.issueName)
            .addQueryParameter("pan", pan)
            .build()
        val http = RegistrarHttp.execute(
            RegistrarHttp.base,
            Request.Builder().url(url).browser(origin = SITE, referer = "$SITE/", accept = "application/json").build()
        )
        statusGate(pan, http)?.let { return it }
        return MaashitlaParser.parse(pan, http.body, http.code)
    }

    override fun webFallback(issue: RegistrarIssue, pan: String) = WebFallback(
        PAGE,
        PrefillJs.build(PrefillJs.Spec(selectSelectors = listOf("select"), panSelectors = listOf("input[name*=pan i]", "input[placeholder*=PAN i]")), issue, pan)
    )
}
