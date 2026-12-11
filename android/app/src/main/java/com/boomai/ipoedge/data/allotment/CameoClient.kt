package com.boomai.ipoedge.data.allotment

import com.boomai.ipoedge.data.allotment.RegistrarHttp.browser
import okhttp3.Request

/**
 * Cameo Corporate Services. ASP.NET WebForms page with a server-verified image captcha (session bound), so the
 * lookup is never attempted natively: check() returns NEEDS_CAPTCHA and the WebView prefills company + PAN.
 * The issue dropdown (a public GET) is read natively for matching.
 */
internal class CameoClient : BaseClient() {
    override val code = CameoParser.CODE
    override val verified = false

    companion object {
        const val PAGE = "https://ipostatus1.cameoindia.com/"
    }

    override suspend fun listIssues(): List<RegistrarIssue> {
        val http = RegistrarHttp.execute(RegistrarHttp.base, Request.Builder().url(PAGE).browser(accept = "text/html,*/*").build())
        if (http.code !in 200..299) throw RegistrarException("Cameo list HTTP ${http.code}")
        return CameoParser.parseIssues(http.body).ifEmpty { throw RegistrarException("Cameo issue list empty") }
    }

    override suspend fun doCheck(issue: RegistrarIssue, pan: String) = needsCaptcha(pan, "Cameo requires a captcha")

    override fun webFallback(issue: RegistrarIssue, pan: String) = WebFallback(
        PAGE,
        PrefillJs.build(
            PrefillJs.Spec(
                selectSelectors = listOf("#drpCompany"),
                panSelectors = listOf("#txtfolio"),
                modeSelectSelector = "#ddlUserTypes",
                modeOptionHint = "PAN"
            ),
            issue, pan
        )
    )
}
