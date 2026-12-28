package com.boomai.ipoedge.data.allotment

import com.boomai.ipoedge.data.allotment.RegistrarHttp.browser
import okhttp3.Request
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * MUFG Intime India (ex Link Intime), in.mpms.mufg.com. ASP.NET page methods returning {"d":"<NewDataSet>..."}.
 * Flow, exactly as the site's own page does it: generateToken -> SearchOnPan(token = AES(token)).
 * The page shows a captcha box, but its script has the captcha check commented out and never sends the text, so none is needed.
 * Confirmed live on 2026-12-28 (list, token and the "no record" answer; tools/diag/mufg.mjs). An /Investor/PublicIssues page
 * replaced this for a while in Dec 2026 and is gone again (404), so a failed list opens the registrar page instead of an error.
 */
internal class MufgClient : BaseClient(), WebFallbackOnListFailure {
    override val code = MufgParser.CODE
    override val verified = true

    private companion object {
        const val ORIGIN = "https://in.mpms.mufg.com"
        const val BASE = "$ORIGIN/Initial_Offer"
        const val PAGE = "$BASE/public-issues.html"
        const val KEY = "8080808080808080" // AES-128-CBC key == IV, literal in the site's own JS (encVal)

        fun encryptToken(token: String): String {
            val key = SecretKeySpec(KEY.toByteArray(Charsets.UTF_8), "AES")
            val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
            cipher.init(Cipher.ENCRYPT_MODE, key, IvParameterSpec(KEY.toByteArray(Charsets.UTF_8)))
            return Base64.getEncoder().encodeToString(cipher.doFinal(token.toByteArray(Charsets.UTF_8)))
        }
    }

    private fun post(method: String, json: String): Request =
        Request.Builder().url("$BASE/IPO.aspx/$method")
            .post(RegistrarHttp.jsonBody(json))
            .browser(origin = ORIGIN, referer = PAGE, ajax = true, accept = "application/json, text/javascript, */*; q=0.01")
            .build()

    override suspend fun listIssues(): List<RegistrarIssue> {
        var last: Exception? = null
        for (body in listOf("{}", "{\"MODE\":\"1\"}")) {
            try {
                val http = RegistrarHttp.execute(RegistrarHttp.base, post("GetDetails", body))
                if (http.code !in 200..299) { last = RegistrarException("MUFG list HTTP ${http.code}"); continue }
                val issues = MufgParser.parseIssues(http.body)
                if (issues.isNotEmpty()) return issues
            } catch (e: RegistrarException) {
                last = e
            }
        }
        throw (last as? RegistrarException ?: RegistrarException("MUFG issue list empty"))
    }

    override suspend fun doCheck(issue: RegistrarIssue, pan: String): AllotmentResult {
        if (issue.issueId.isBlank()) return needsCaptcha(pan, "MUFG's IPO list couldn't be loaded. You can check on their page instead.")
        val client = RegistrarHttp.session()
        // Warm the session: token issuance is cookie-bound.
        runCatching {
            RegistrarHttp.execute(client, Request.Builder().url(PAGE).browser(accept = "text/html,*/*").build(), retries = 0)
        }
        var lastResult: AllotmentResult? = null
        // Variant 1: AES-encrypted token (what the site's encVal() does). Variant 2: raw token (seen in one OSS client).
        for (encrypt in listOf(true, false)) {
            val tokHttp = RegistrarHttp.execute(client, post("generateToken", "{}"))
            statusGate(pan, tokHttp)?.let { return it }
            val rawToken = (MiniJson.obj(MiniJson.parseOrNull(tokHttp.body))?.let { MiniJson.str(MiniJson.get(it, "d")) }).orEmpty().trim()
            if (rawToken.isEmpty()) return Parse.error(code, pan, "MUFG token missing")
            val token = if (encrypt) encryptToken(rawToken) else rawToken
            val body = "{\"clientid\":${MiniJson.quote(issue.issueId)},\"PAN\":${MiniJson.quote(pan)}," +
                "\"IFSC\":\"\",\"CHKVAL\":\"1\",\"token\":${MiniJson.quote(token)}}"
            val http = RegistrarHttp.execute(client, post("SearchOnPan", body))
            statusGate(pan, http)?.let { return it }
            if (MufgParser.isTokenRejected(http.body)) {
                lastResult = MufgParser.parseSearch(pan, http.body)
                continue
            }
            return MufgParser.parseSearch(pan, http.body)
        }
        return lastResult ?: Parse.error(code, pan, "MUFG rejected the request")
    }

    override fun webFallback(issue: RegistrarIssue, pan: String) = WebFallback(
        PAGE,
        PrefillJs.build(
            PrefillJs.Spec(
                selectSelectors = listOf("#ddlCompany", "select[id*=ompany]", "select[name*=ompany]"),
                panSelectors = listOf("#txtStat", "#txtPAN", "input[id*=PAN i]", "input[name*=PAN i]"),
                panModeSelectors = listOf("input[type=radio][value='PAN']")
            ),
            issue, pan
        )
    )
}
