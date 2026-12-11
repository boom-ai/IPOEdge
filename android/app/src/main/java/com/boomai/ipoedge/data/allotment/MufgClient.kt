package com.boomai.ipoedge.data.allotment

import com.boomai.ipoedge.data.allotment.RegistrarHttp.browser
import okhttp3.Request
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * MUFG Intime India (ex Link Intime). The old `Initial_Offer/IPO.aspx` page-methods are gone (they answer 401 since
 * Dec 2026). Current site is an ASP.NET MVC form (see docs/REGISTRARS.md):
 *  - list: GET /Investor/PublicIssues, server-rendered `<select id=ddlCompany name=ClientId>`;
 *  - check: POST the same URL (ajax) with `ClientId, DemartType=PanCard, DemartNumber="", enCValue=base64(AES-128-CBC(PAN))`
 *    (key = iv = the literal in the site's own /Scripts/PublicIssues.js) -> JSON array. No captcha field exists.
 * The list page has been unreliable from the probe runner (origin 504 on in.mpms.mufg.com, empty select on webnew.*),
 * so a failed/empty list falls back to the registrar page instead of an error ([WebFallbackOnListFailure]).
 */
internal class MufgClient : BaseClient(), WebFallbackOnListFailure {
    override val code = MufgParser.CODE
    override val verified = false

    private companion object {
        val HOSTS = listOf("https://in.mpms.mufg.com", "https://webnew.in.mpms.mufg.com")
        const val PATH = "/Investor/PublicIssues"
        const val PAGE = "https://in.mpms.mufg.com$PATH"
        const val KEY = "mufg!ntime!456#\$" // AES-128-CBC key == IV, literal in /Scripts/PublicIssues.js

        fun encrypt(value: String): String {
            val key = SecretKeySpec(KEY.toByteArray(Charsets.UTF_8), "AES")
            val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
            cipher.init(Cipher.ENCRYPT_MODE, key, IvParameterSpec(KEY.toByteArray(Charsets.UTF_8)))
            return Base64.getEncoder().encodeToString(cipher.doFinal(value.toByteArray(Charsets.UTF_8)))
        }
    }

    @Volatile private var host: String = HOSTS[0]

    override suspend fun listIssues(): List<RegistrarIssue> {
        var last: RegistrarException? = null
        for (h in HOSTS) {
            try {
                val http = RegistrarHttp.execute(
                    RegistrarHttp.base,
                    Request.Builder().url("$h$PATH").browser(accept = "text/html,application/xhtml+xml,*/*;q=0.8").build(),
                    retries = 0
                )
                if (http.code !in 200..299) { last = RegistrarException("MUFG list HTTP ${http.code}"); continue }
                val issues = MufgParser.parseIssues(http.body)
                if (issues.isNotEmpty()) { host = h; return issues }
                last = RegistrarException("MUFG issue list empty")
            } catch (e: RegistrarException) {
                last = e
            }
        }
        throw last ?: RegistrarException("MUFG issue list unavailable")
    }

    override suspend fun doCheck(issue: RegistrarIssue, pan: String): AllotmentResult {
        if (issue.issueId.isBlank()) return needsCaptcha(pan, "MUFG's IPO list couldn't be loaded; complete the check on the registrar page")
        val h = host
        val http = RegistrarHttp.execute(
            RegistrarHttp.base,
            Request.Builder().url("$h$PATH").post(
                RegistrarHttp.form(
                    "ClientId" to issue.issueId, "DemartType" to "PanCard", "DemartNumber" to "",
                    "enCValue" to encrypt(pan), "IFSCCode" to "", "enCIValue" to ""
                )
            ).browser(origin = h, referer = "$h$PATH", ajax = true, accept = "*/*").build()
        )
        statusGate(pan, http)?.let { return it }
        return MufgParser.parseSearch(pan, http.body)
    }

    override fun webFallback(issue: RegistrarIssue, pan: String) = WebFallback(
        PAGE,
        PrefillJs.build(
            PrefillJs.Spec(
                selectSelectors = listOf("#ddlCompany", "select[name=ClientId]"),
                panSelectors = listOf("#demartNumber", "input[name=DemartNumber]"),
                panModeSelectors = listOf("#DemartType1")
            ),
            issue, pan
        )
    )
}
