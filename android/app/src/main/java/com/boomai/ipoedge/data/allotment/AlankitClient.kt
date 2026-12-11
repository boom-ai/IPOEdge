package com.boomai.ipoedge.data.allotment

import com.boomai.ipoedge.data.allotment.RegistrarHttp.browser
import okhttp3.Request

/**
 * Alankit Assignments (ipo.alankit.com). Per a single open-source reference the page's "captcha" is an arithmetic
 * puzzle checked only in the browser and the search request has no captcha field. Unverified: any unreadable answer
 * degrades to the WebView.
 */
internal class AlankitClient : BaseClient() {
    override val code = AlankitParser.CODE
    override val verified = false

    private companion object {
        const val BASE = "https://ipo.alankit.com"
    }

    override suspend fun listIssues(): List<RegistrarIssue> {
        val http = RegistrarHttp.execute(
            RegistrarHttp.base,
            Request.Builder().url("$BASE/Query/companylist").browser(origin = BASE, referer = "$BASE/", ajax = true, accept = "application/json, text/javascript, */*; q=0.01").build()
        )
        if (http.code !in 200..299) throw RegistrarException("Alankit list HTTP ${http.code}")
        return AlankitParser.parseIssues(http.body).ifEmpty { throw RegistrarException("Alankit issue list empty") }
    }

    override suspend fun doCheck(issue: RegistrarIssue, pan: String): AllotmentResult {
        val body = "{\"CompCode\":${MiniJson.quote(issue.issueId)},\"SearchParam\":\"PANNO\",\"SearchValue\":${MiniJson.quote(pan)},\"ASBAType\":\"\"}"
        val http = RegistrarHttp.execute(
            RegistrarHttp.base,
            Request.Builder().url("$BASE/Query/GetQueryResult").post(RegistrarHttp.jsonBody(body))
                .browser(origin = BASE, referer = "$BASE/", ajax = true, accept = "application/json, text/javascript, */*; q=0.01").build()
        )
        statusGate(pan, http)?.let { return it }
        return AlankitParser.parse(pan, http.body)
    }

    override fun webFallback(issue: RegistrarIssue, pan: String) = WebFallback(
        "$BASE/",
        PrefillJs.build(
            PrefillJs.Spec(
                selectSelectors = listOf("select#drpComp"),
                panSelectors = listOf("input#txtPAN"),
                panModeSelectors = listOf("input[name='optrad'][value='PANNO']")
            ),
            issue, pan
        )
    )
}
