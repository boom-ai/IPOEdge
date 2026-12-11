package com.boomai.ipoedge.data.allotment

import com.boomai.ipoedge.data.allotment.RegistrarHttp.browser
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.net.URLDecoder
import java.util.Base64
import java.util.zip.Inflater

/** Purva Sharegistry: Django form with CSRF. "No record" comes back as a 302 carrying a flash-message cookie. */
internal class PurvaClient : BaseClient(), WebFallbackOnListFailure {
    override val code = PurvaParser.CODE
    override val verified = false

    private companion object {
        const val PAGE = "https://www.purvashare.com/investor-service/ipo-query"
        const val ORIGIN = "https://www.purvashare.com"
    }

    override suspend fun listIssues(): List<RegistrarIssue> {
        val http = RegistrarHttp.execute(RegistrarHttp.base, Request.Builder().url(PAGE).browser(accept = "text/html,*/*").build())
        if (http.code !in 200..299) throw RegistrarException("Purva list HTTP ${http.code}")
        // An empty <select> is legitimate (Purva lists only active issues); an unrecognisable page is not.
        if (!PurvaParser.isQueryForm(http.body)) throw RegistrarException("Purva query form not found")
        return PurvaParser.parseIssues(http.body)
    }

    override suspend fun doCheck(issue: RegistrarIssue, pan: String): AllotmentResult {
        if (issue.issueId.isBlank()) return needsCaptcha(pan, "Purva's IPO list couldn't be loaded; complete the check on the registrar page")
        val client = RegistrarHttp.session(followRedirects = false)
        val page = RegistrarHttp.execute(client, Request.Builder().url(PAGE).browser(accept = "text/html,*/*").build())
        statusGate(pan, page)?.let { return it }
        val token = PurvaParser.csrfToken(page.body) ?: return Parse.error(code, pan, "Purva session could not be started")

        val res = RegistrarHttp.execute(
            client,
            Request.Builder().url(PAGE).post(
                RegistrarHttp.form("csrfmiddlewaretoken" to token, "company_id" to issue.issueId, "applicationNumber" to "", "panNumber" to pan)
            ).browser(origin = ORIGIN, referer = PAGE, accept = "text/html,*/*").build()
        )
        if (res.code in 300..399) {
            val cookie = res.headers.values("Set-Cookie").firstOrNull { it.startsWith("messages=") }
            val flash = cookie?.substringBefore(';')?.removePrefix("messages=")?.let { DjangoMessages.decode(it) }.orEmpty()
            return PurvaParser.parseFlash(pan, flash)
        }
        statusGate(pan, res)?.let { return it }
        if (res.code >= 400) return Parse.error(code, pan, "Purva HTTP ${res.code}")
        return PurvaParser.parse(pan, res.body)
    }

    override fun webFallback(issue: RegistrarIssue, pan: String) = WebFallback(
        PAGE,
        PrefillJs.build(
            PrefillJs.Spec(selectSelectors = listOf("select[name=company_id]"), panSelectors = listOf("input[name=panNumber]")),
            issue, pan
        )
    )
}

/** Django's signed `messages` cookie: optional leading "." = zlib-compressed, base64url payload before the first ":". */
internal object DjangoMessages {
    fun decode(cookieValue: String): String = try {
        var v = URLDecoder.decode(cookieValue, "UTF-8").trim('"')
        val compressed = v.startsWith(".")
        if (compressed) v = v.substring(1)
        val payload = v.substringBefore(':')
        val padded = payload + "=".repeat((4 - payload.length % 4) % 4)
        val bytes = Base64.getUrlDecoder().decode(padded)
        if (compressed) {
            val inf = Inflater()
            inf.setInput(bytes)
            val out = ByteArrayOutputStream()
            val buf = ByteArray(1024)
            while (!inf.finished()) {
                val n = inf.inflate(buf)
                if (n == 0 && (inf.needsInput() || inf.needsDictionary())) break
                out.write(buf, 0, n)
            }
            inf.end()
            out.toString("UTF-8")
        } else String(bytes, Charsets.UTF_8)
    } catch (e: Exception) {
        ""
    }
}
