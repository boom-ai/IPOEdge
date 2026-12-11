package com.boomai.ipoedge.data.allotment

import com.boomai.ipoedge.data.allotment.RegistrarHttp.browser
import okhttp3.Request

/**
 * Bigshare Services. Three identical mirrors (ipo, ipo1, ipo2). Dropdown is server-rendered HTML; lookup is
 * POST Data.aspx/FetchIpodetails with an empty captcha token (the server answers Status "CAPTCHA" if it ever
 * enforces one, which we map to NEEDS_CAPTCHA). A fresh allotment can reach one mirror before the others, so a
 * "not found" is only reported after every reachable mirror has said so.
 */
internal class BigshareClient : BaseClient(), WebFallbackOnListFailure {
    override val code = BigshareParser.CODE
    override val verified = false

    private companion object {
        val MIRRORS = listOf("https://ipo.bigshareonline.com", "https://ipo1.bigshareonline.com", "https://ipo2.bigshareonline.com")
    }

    override suspend fun listIssues(): List<RegistrarIssue> {
        val merged = LinkedHashMap<String, RegistrarIssue>()
        var lastError: RegistrarException? = null
        var anyOk = false
        for (m in MIRRORS) {
            try {
                val http = RegistrarHttp.execute(
                    RegistrarHttp.base,
                    Request.Builder().url("$m/ipo_status.html").browser(accept = "text/html,*/*").build(),
                    retries = 1
                )
                if (http.code !in 200..299) { lastError = RegistrarException("Bigshare list HTTP ${http.code}"); continue }
                anyOk = true
                BigshareParser.parseIssues(http.body).forEach { merged.putIfAbsent(it.issueId, it) }
                if (merged.isNotEmpty()) break // mirrors are copies; one good list is enough
            } catch (e: RegistrarException) {
                lastError = e
            }
        }
        if (merged.isEmpty()) throw lastError ?: RegistrarException(if (anyOk) "Bigshare issue list empty" else "Bigshare unreachable")
        return merged.values.toList()
    }

    private suspend fun queryMirror(mirror: String, issue: RegistrarIssue, pan: String): AllotmentResult? {
        val body = "{\"Applicationno\":\"\",\"Company\":${MiniJson.quote(issue.issueId)},\"SelectionType\":\"PN\"," +
            "\"PanNo\":${MiniJson.quote(pan)},\"txtcsdl\":\"\",\"txtDPID\":\"\",\"txtClId\":\"\",\"ddlType\":\"0\"," +
            "\"lang\":\"en\",\"CaptchaToken\":\"\",\"CaptchaAnswer\":\"\",\"ResultToken\":\"\"}"
        val req = Request.Builder().url("$mirror/Data.aspx/FetchIpodetails")
            .post(RegistrarHttp.jsonBody(body))
            .browser(origin = mirror, referer = "$mirror/ipo_status.html", ajax = true, accept = "application/json, text/javascript, */*; q=0.01")
            .build()
        return try {
            val http = RegistrarHttp.execute(RegistrarHttp.base, req, retries = 1)
            statusGate(pan, http) ?: BigshareParser.parse(pan, http.body)
        } catch (e: RegistrarException) {
            null // mirror unreachable
        }
    }

    override suspend fun doCheck(issue: RegistrarIssue, pan: String): AllotmentResult {
        if (issue.issueId.isBlank()) return needsCaptcha(pan, "Bigshare's IPO list couldn't be loaded; complete the check on the registrar page")
        val answers = ArrayList<AllotmentResult>()
        var unreachable = 0
        for (m in MIRRORS) {
            val r = queryMirror(m, issue, pan)
            if (r == null) { unreachable++; continue }
            when (r.state) {
                AllotmentState.ALLOTTED, AllotmentState.NOT_ALLOTTED, AllotmentState.NEEDS_CAPTCHA -> return r
                else -> answers.add(r)
            }
        }
        if (answers.isEmpty()) return Parse.error(code, pan, "All Bigshare servers unreachable, retry later")
        answers.firstOrNull { it.state == AllotmentState.NOT_YET_PUBLISHED }?.let { return it }
        if (answers.all { it.state == AllotmentState.NOT_APPLIED }) {
            return if (unreachable > 0) answers[0].copy(message = "No record on ${answers.size} of ${MIRRORS.size} Bigshare servers")
            else answers[0]
        }
        return answers.first { it.state == AllotmentState.ERROR }
    }

    override fun webFallback(issue: RegistrarIssue, pan: String) = WebFallback(
        "${MIRRORS[0]}/ipo_status.html",
        PrefillJs.build(
            PrefillJs.Spec(
                selectSelectors = listOf("#ddlCompany"),
                panSelectors = listOf("#txtPanNo", "input[id*=Pan i]", "input[name*=Pan i]"),
                modeSelectSelector = "select[id*=Selection i], select[id*=Type i]",
                modeOptionHint = "pan"
            ),
            issue, pan
        )
    )
}
