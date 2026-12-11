package com.boomai.ipoedge.data.allotment

import com.boomai.ipoedge.data.allotment.RegistrarHttp.browser
import okhttp3.Request

/** Skyline Financial Services: PHP form; choosing the company yields a session-bound CSRF token used by the search. */
internal class SkylineClient : BaseClient() {
    override val code = SkylineParser.CODE
    override val verified = false

    private companion object {
        const val BASE = "https://www.skylinerta.com"
        const val LIST_PAGE = "$BASE/ipo.php"
        const val FORM = "$BASE/display_application.php"
    }

    override suspend fun listIssues(): List<RegistrarIssue> {
        val http = RegistrarHttp.execute(RegistrarHttp.base, Request.Builder().url(LIST_PAGE).browser(accept = "text/html,*/*").build())
        if (http.code !in 200..299) throw RegistrarException("Skyline list HTTP ${http.code}")
        return SkylineParser.parseIssues(http.body).ifEmpty { throw RegistrarException("Skyline issue list empty") }
    }

    override suspend fun doCheck(issue: RegistrarIssue, pan: String): AllotmentResult {
        val client = RegistrarHttp.session()
        val landing = RegistrarHttp.execute(client, Request.Builder().url(LIST_PAGE).browser(accept = "text/html,*/*").build())
        statusGate(pan, landing)?.let { return it }

        val step1 = RegistrarHttp.execute(
            client,
            Request.Builder().url(FORM).post(RegistrarHttp.form("company" to issue.issueId))
                .browser(origin = BASE, referer = FORM, accept = "text/html,*/*").build()
        )
        statusGate(pan, step1)?.let { return it }
        val token = SkylineParser.csrfToken(step1.body) ?: return Parse.error(code, pan, "Skyline session could not be started")

        val res = RegistrarHttp.execute(
            client,
            Request.Builder().url(FORM).post(
                RegistrarHttp.form(
                    "client_id" to "", "application_no" to "", "pan" to pan,
                    "csrf_token" to token, "company" to issue.issueId, "action" to "search"
                )
            ).browser(origin = BASE, referer = FORM, accept = "text/html,*/*").build()
        )
        statusGate(pan, res)?.let { return it }
        return SkylineParser.parse(pan, res.body)
    }

    override fun webFallback(issue: RegistrarIssue, pan: String) = WebFallback(
        LIST_PAGE,
        PrefillJs.build(
            PrefillJs.Spec(selectSelectors = listOf("select[name=company]"), panSelectors = listOf("input[name=pan]", "input[id*=pan i]")),
            issue, pan
        )
    )
}
