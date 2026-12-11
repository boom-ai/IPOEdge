package com.boomai.ipoedge.data.allotment

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Sample provenance:
 *  - REAL-FIXTURE: the empty `ddlCompany` form markup and the field names PEMNDG/NAME1/SHARES/offer_price/ALLOT/AMTADJ come from
 *    the live page https://webnew.in.mpms.mufg.com/Investor/PublicIssues captured by tools/probe in CI (2026-12-11), including the
 *    inline JS that renders the JSON array response.
 *  - RECONSTRUCTED: option values/names and the response rows (values invented). No live check response has been parsed in CI.
 */
class MufgParserTest {
    private val pan = "ABCDE1234F"
    private fun row(shares: String, allot: String, appNo: String = "11223344", name: String = "RAHUL SHARMA") =
        "{\"PEMNDG\":\"$appNo\",\"NAME1\":\"$name\",\"SHARES\":\"$shares\",\"offer_price\":\"100\",\"ALLOT\":\"$allot\",\"AMTADJ\":\"0\"}"
    private fun arr(vararg rows: String) = rows.joinToString(",", "[", "]")

    @Test fun allotted() {
        val r = MufgParser.parseSearch(pan, arr(row("150", "150")))
        assertEquals(AllotmentState.ALLOTTED, r.state)
        assertEquals(150, r.sharesApplied); assertEquals(150, r.sharesAllotted)
        assertEquals("RAHUL SHARMA", r.applicantName); assertEquals("MUFG", r.registrar)
    }

    @Test fun numericFieldsAreAccepted() {
        val r = MufgParser.parseSearch(pan, "[{\"PEMNDG\":1,\"NAME1\":\"A\",\"SHARES\":100,\"ALLOT\":0}]")
        assertEquals(AllotmentState.NOT_ALLOTTED, r.state)
    }

    @Test fun appliedButNotAllotted() {
        val r = MufgParser.parseSearch(pan, arr(row("150", "0")))
        assertEquals(AllotmentState.NOT_ALLOTTED, r.state)
        assertEquals(0, r.sharesAllotted)
    }

    @Test fun unreadableQuantityIsErrorNeverNegative() {
        assertEquals(AllotmentState.ERROR, MufgParser.parseSearch(pan, arr(row("100", "1,2x0"))).state)
    }

    @Test fun multipleApplicationsAreSummed() {
        val r = MufgParser.parseSearch(pan, arr(row("300", "0", "1"), row("150", "150", "2")))
        assertEquals(AllotmentState.ALLOTTED, r.state)
        assertEquals(450, r.sharesApplied); assertEquals(150, r.sharesAllotted)
    }

    @Test fun emptyArrayIsNoRecord() {
        assertEquals(AllotmentState.NOT_APPLIED, MufgParser.parseSearch(pan, "[]").state)
    }

    @Test fun garbageIsErrorNotNegative() {
        for (body in listOf("<html>502</html>", "", "{}", "{\"d\":\"x\"}", "[1,2]", "[{\"foo\":\"bar\"}]", "null")) {
            assertEquals("body=$body", AllotmentState.ERROR, MufgParser.parseSearch(pan, body).state)
        }
    }

    @Test fun missingAllotWithSharesIsError() {
        assertEquals(AllotmentState.ERROR, MufgParser.parseSearch(pan, "[{\"SHARES\":\"100\"}]").state)
    }

    @Test fun issueListFromServerRenderedSelect() {
        val html = """
            <form action="/Investor/PublicIssues" id="secureForm" method="post"><select class="form-control" id="ddlCompany" name="ClientId"><option value="">--- Select Company ---</option>
            <option value="1001">MANIKA PLASTECH LIMITED - IPO</option>
            <option value="1002">R &amp; B LTD</option>
            </select>
        """.trimIndent()
        val issues = MufgParser.parseIssues(html)
        assertEquals(listOf("1001", "1002"), issues.map { it.issueId })
        assertEquals("R & B LTD", issues[1].issueName)
        assertTrue(IssueMatcher.isMatch("Manika Plastech Limited", issues[0].issueName))
    }

    @Test fun realEmptySelectYieldsNoIssues() {
        // REAL-FIXTURE: what the live page served to the CI runner on 2026-12-11.
        val html = "<select class=\"form-control p-2 px-3 select-client-search\" data-val=\"true\" id=\"ddlCompany\" name=\"ClientId\">" +
            "<option value=\"\">--- Select Company ---</option>\n</select>"
        assertTrue(MufgParser.parseIssues(html).isEmpty())
    }
}
