package com.boomai.ipoedge.data.allotment

import com.boomai.ipoedge.data.allotment.RegistrarHttp.browser
import okhttp3.Request

/**
 * Integrated Registry Management Services. The issue list is fetched natively. The PAN lookup endpoint is known from a
 * single open-source client and its page has a captcha whose server-side enforcement is NOT confirmed, so until
 * tools/probe proves the endpoint answers without one, every check returns
 * NEEDS_CAPTCHA with a prefilled WebView. We never send a made-up captcha value.
 */
internal class IntegratedClient : BaseClient() {
    override val code = IntegratedParser.CODE
    override val verified = false

    private companion object {
        const val BASE = "https://ipostatus.integratedregistry.in"
    }

    override suspend fun listIssues(): List<RegistrarIssue> {
        val http = RegistrarHttp.execute(
            RegistrarHttp.base,
            Request.Builder().url("$BASE/RegistrarsToAjax.aspx")
                .post(RegistrarHttp.form("Req" to "1", "Comp" to "IPO"))
                .browser(origin = BASE, referer = "$BASE/", ajax = true, accept = "*/*").build()
        )
        if (http.code !in 200..299) throw RegistrarException("Integrated list HTTP ${http.code}")
        return IntegratedParser.parseIssues(http.body).ifEmpty { throw RegistrarException("Integrated issue list empty") }
    }

    override suspend fun doCheck(issue: RegistrarIssue, pan: String) =
        needsCaptcha(pan, "Integrated Registry check is completed on its page")

    override fun webFallback(issue: RegistrarIssue, pan: String) = WebFallback(
        "$BASE/",
        PrefillJs.build(PrefillJs.Spec(selectSelectors = listOf("select"), panSelectors = listOf("input[id*=PAN i]", "input[name*=PAN i]"),
            panModeSelectors = listOf("input[type=radio][value='3']", "input[type=radio][id*=PAN i]")), issue, pan)
    )
}
