package com.boomai.ipoedge.data.allotment

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Sample provenance: every HTML sample here is RECONSTRUCTED. The shapes are inferred from how open-source clients read the pages
 * (Qasid lib/html.js generic table reader, Skyline "No record found" copy and `resultsec` class, Purva `results-table`
 * and Django flash cookie, Integrated "Records Not Found" + "@@@@" separator, Alankit `[]`/JSON-array contract,
 * Cameo `drpCompany`). Real markup was not captured, which is why these registrars stay verified=false.
 */
class HtmlParsersTest {
    private val pan = "ABCDE1234F"

    private fun table(vararg cells: String) =
        "<table>" + cells.toList().chunked(2).joinToString("") { "<tr><td>${it[0]}</td><td>${it[1]}</td></tr>" } + "</table>"

    private fun headerTable(headers: List<String>, row: List<String>) =
        "<table><tr>" + headers.joinToString("") { "<th>$it</th>" } + "</tr><tr>" + row.joinToString("") { "<td>$it</td>" } + "</tr></table>"

    @Test fun verticalTableAllotted() {
        val html = table("Name", "RAHUL SHARMA", "Applied Shares", "150", "Allotted Shares", "150")
        val r = HtmlResultParser.parse("SKYLINE", pan, html)
        assertEquals(AllotmentState.ALLOTTED, r.state); assertEquals(150, r.sharesAllotted); assertEquals(150, r.sharesApplied)
        assertEquals("RAHUL SHARMA", r.applicantName)
    }

    @Test fun headerTableNotAllotted() {
        val html = headerTable(listOf("Name", "Application No", "Shares Applied", "Shares Allotted"), listOf("RAHUL", "99", "150", "0"))
        val r = HtmlResultParser.parse("PURVA", pan, html)
        assertEquals(AllotmentState.NOT_ALLOTTED, r.state); assertEquals(150, r.sharesApplied)
    }

    @Test fun nonAllottedWordingIsZero() {
        val html = table("Name", "X", "Allotted", "NON ALLOTTED")
        assertEquals(AllotmentState.NOT_ALLOTTED, HtmlResultParser.parse("PURVA", pan, html).state)
    }

    @Test fun blankAllottedIsErrorNotNegative() {
        val html = table("Name", "X", "Applied Shares", "150", "Allotted Shares", "")
        assertEquals(AllotmentState.ERROR, HtmlResultParser.parse("PURVA", pan, html).state)
    }

    @Test fun statusWordWithoutQuantityIsError() {
        val html = table("Name", "X", "Allotment Status", "Allotted")
        assertEquals(AllotmentState.ERROR, HtmlResultParser.parse("PURVA", pan, html).state)
    }

    @Test fun noRecordPage() {
        val html = "<div class='alert'>No record found. We could not find any application matching the details entered.</div>"
        assertEquals(AllotmentState.NOT_APPLIED, HtmlResultParser.parse("SKYLINE", pan, html).state)
    }

    @Test fun unknownPageIsError() {
        assertEquals(AllotmentState.ERROR, HtmlResultParser.parse("SKYLINE", pan, "<html><body>Welcome</body></html>").state)
        assertEquals(AllotmentState.ERROR, HtmlResultParser.parse("SKYLINE", pan, "").state)
    }

    @Test fun skylineExpiredSessionIsRetryableError() {
        val r = SkylineParser.parse(pan, "Your session has expired")
        assertEquals(AllotmentState.ERROR, r.state)
    }

    @Test fun skylineIssuesAndCsrf() {
        val html = """<form><select name="company"><option value="0">Select</option>
            <option value="31" >ACME INDUSTRIES LIMITED</option><option value="30" >OLD CO (Inactive)</option></select>
            <input type="hidden" name="csrf_token" value="tok123"></form>"""
        val issues = SkylineParser.parseIssues(html)
        assertEquals(listOf("31", "30"), issues.map { it.issueId })
        assertEquals("OLD CO", issues[1].issueName)
        assertEquals("tok123", SkylineParser.csrfToken(html))
    }

    @Test fun purvaIssuesCsrfAndFlash() {
        val html = """<input type="hidden" name="csrfmiddlewaretoken" value="abc"><select name="company_id">
            <option value="">---</option><option value="77">BETA LIMITED</option></select>"""
        assertEquals("77", PurvaParser.parseIssues(html).single().issueId)
        assertEquals("abc", PurvaParser.csrfToken(html))
        assertEquals(AllotmentState.NOT_APPLIED, PurvaParser.parseFlash(pan, "No record found").state)
        assertEquals(AllotmentState.ERROR, PurvaParser.parseFlash(pan, "").state)
        assertEquals(AllotmentState.ERROR, PurvaParser.parseFlash(pan, "Invalid CSRF").state)
    }

    @Test fun djangoFlashCookieDecoding() {
        // uncompressed: base64url(payload):timestamp:sig
        val payload = "[[\"__json_message\",0,25,\"No record found\"]]"
        val b64 = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(payload.toByteArray())
        assertEquals(payload, DjangoMessages.decode("$b64:1abc:sig"))
        // compressed: leading "." + zlib
        val deflater = java.util.zip.Deflater(); deflater.setInput(payload.toByteArray()); deflater.finish()
        val buf = ByteArray(256); val n = deflater.deflate(buf)
        val z = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(buf.copyOf(n))
        assertEquals(payload, DjangoMessages.decode(".$z:1abc:sig"))
        assertEquals("", DjangoMessages.decode("!!!"))
    }

    @Test fun integratedParsing() {
        assertEquals(AllotmentState.NOT_APPLIED, IntegratedParser.parse(pan, "Records Not Found").state)
        val ok = "ignored@@@@" + table("Name", "RAHUL", "Applied", "150", "Allotted", "150")
        assertEquals(AllotmentState.ALLOTTED, IntegratedParser.parse(pan, ok).state)
        assertEquals(AllotmentState.ERROR, IntegratedParser.parse(pan, "Some server error").state)
        val issues = IntegratedParser.parseIssues("<option value='0'>--Select--</option><option value='ABC1'>ACME LIMITED</option><!-- <option value='X'>OLD</option> -->")
        assertEquals("ABC1", issues.single().issueId)
    }

    @Test fun cameoIssueList() {
        val html = """<select id="drpCompany"><option value="0">--- Select ---</option><option value="C1">ACME LIMITED</option></select>"""
        assertEquals("C1", CameoParser.parseIssues(html).single().issueId)
    }

    @Test fun alankitParsing() {
        assertEquals(AllotmentState.NOT_APPLIED, AlankitParser.parse(pan, "[]").state)
        val ok = "[{\"CLID\":\"1\",\"PANNO\":\"ABCDE1234F\",\"APPLNO\":\"5\",\"NAME\":\"RAHUL\",\"APPLIED\":\"150\",\"ALLOTED\":\"0\"}]"
        val r = AlankitParser.parse(pan, ok)
        assertEquals(AllotmentState.NOT_ALLOTTED, r.state); assertEquals(150, r.sharesApplied)
        assertEquals(AllotmentState.ERROR, AlankitParser.parse(pan, "{\"x\":1}").state)
        assertEquals(AllotmentState.ERROR, AlankitParser.parse(pan, "[{\"NAME\":\"X\"}]").state)
        val issues = AlankitParser.parseIssues("[{\"CompCode\":\"11\",\"CompName\":\"ACME LIMITED\"},{\"CompCode\":\"0\",\"CompName\":\"PLEASE SELECT COMPANY\"}]")
        assertEquals("11", issues[0].issueId)
        assertTrue(issues.size == 1 || issues.none { it.issueName.startsWith("PLEASE") })
    }

    @Test fun htmlUtilQuantity() {
        assertEquals(1200, HtmlUtil.quantity("1,200"))
        assertEquals(0, HtmlUtil.quantity("NIL"))
        assertNull(HtmlUtil.quantity("abc"))
        assertNull(HtmlUtil.quantity(null))
        assertNull(HtmlUtil.quantity(""))
    }

    @Test fun purvaRealEmptyFormIsStillAForm() {
        // REAL-FIXTURE: https://www.purvashare.com/investor-service/ipo-query as served to the CI runner on 2026-12-11 (no active issues).
        val html = """
            <form method='POST' id='ipo-query' action="/investor-service/ipo-query" class="query-form">
              <input type="hidden" name="csrfmiddlewaretoken" value="aXq1RSzmcwrcQd1TRqokhxGuLVKGtUovvbjnWNOOwyuIO15xw9Nc60D4FoIIvUhA">
              <select name="company_id" id="company_id" required>
                <option value="" selected disabled>Choose a company...</option>
              </select>
              <input class="form-input" type="text" name="applicationNumber" value="" maxlength='30' />
              <input class="form-input" type="text" name="panNumber" value="" maxlength='10' />
            </form>
        """.trimIndent()
        assertTrue(PurvaParser.isQueryForm(html))
        assertTrue(PurvaParser.parseIssues(html).isEmpty())
        assertFalse(PurvaParser.isQueryForm("<html><title>403 Forbidden</title></html>"))
    }
}
