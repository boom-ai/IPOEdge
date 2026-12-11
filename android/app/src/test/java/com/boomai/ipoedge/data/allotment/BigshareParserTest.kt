package com.boomai.ipoedge.data.allotment

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Sample provenance:
 *  - REAL-FIXTURE: the "Please Enter Valid PAN / Application No / DP Client ID" sentinel and the NOTFOUND shape come from
 *    IPO_Desk adapters.test.ts; field names/Status vocabulary (OK|NOTFOUND|CAPTCHA|RATELIMIT|WARMING, Records[]) from
 *    nirantara-ipo bigshare.ts and Qasid bigshare.js.
 *  - RECONSTRUCTED: dropdown HTML (shape documented: inline <option value=ID> in select#ddlCompany, retired ones commented out)
 *    and all names/quantities.
 */
class BigshareParserTest {
    private val pan = "ABCDE1234F"
    private fun d(inner: String) = "{\"d\":{$inner}}"

    @Test fun allotted() {
        val r = BigshareParser.parse(pan, d("\"Status\":\"OK\",\"APPLICATION_NO\":\"778899\",\"DPID\":\"IN30000011112222\",\"Name\":\"RAHUL SHARMA\",\"APPLIED\":\"150\",\"ALLOTED\":\"150\""))
        assertEquals(AllotmentState.ALLOTTED, r.state)
        assertEquals(150, r.sharesAllotted); assertEquals(150, r.sharesApplied)
        assertEquals("BIGSHARE", r.registrar)
    }

    @Test fun notAllottedWithNonAllottedText() {
        val r = BigshareParser.parse(pan, d("\"Status\":\"OK\",\"APPLICATION_NO\":\"1\",\"DPID\":\"IN3000\",\"Name\":\"X\",\"APPLIED\":\"150\",\"ALLOTED\":\"NON ALLOTTED\""))
        assertEquals(AllotmentState.NOT_ALLOTTED, r.state)
        assertEquals(0, r.sharesAllotted)
    }

    @Test fun recordsArrayIsAggregated() {
        val r = BigshareParser.parse(pan, d("\"Status\":\"OK\",\"MatchCount\":2,\"Records\":[" +
            "{\"APPLICATION_NO\":\"1\",\"DPID\":\"A\",\"Name\":\"X\",\"APPLIED\":\"100\",\"ALLOTED\":\"0\"}," +
            "{\"APPLICATION_NO\":\"2\",\"DPID\":\"B\",\"Name\":\"X\",\"APPLIED\":\"100\",\"ALLOTED\":\"100\"}]"))
        assertEquals(AllotmentState.ALLOTTED, r.state)
        assertEquals(200, r.sharesApplied); assertEquals(100, r.sharesAllotted)
    }

    @Test fun notFoundStatus() {
        assertEquals(AllotmentState.NOT_APPLIED, BigshareParser.parse(pan, d("\"Status\":\"NOTFOUND\",\"APPLICATION_NO\":\"\",\"DPID\":\"\",\"Name\":\"\",\"APPLIED\":\"\",\"ALLOTED\":\"\"")).state)
    }

    @Test fun allFieldsEmptyIsNotApplied() {
        assertEquals(AllotmentState.NOT_APPLIED, BigshareParser.parse(pan, d("\"APPLICATION_NO\":\"\",\"DPID\":\"\",\"Name\":\"\",\"APPLIED\":\"\",\"ALLOTED\":\"\"")).state)
    }

    @Test fun captchaStatusNeedsCaptcha() {
        assertEquals(AllotmentState.NEEDS_CAPTCHA, BigshareParser.parse(pan, d("\"Status\":\"CAPTCHA\",\"Message\":\"Invalid captcha code\"")).state)
    }

    @Test fun warmingIsNotYetPublished() {
        assertEquals(AllotmentState.NOT_YET_PUBLISHED, BigshareParser.parse(pan, d("\"Status\":\"WARMING\"")).state)
    }

    @Test fun rateLimitIsRetryableError() {
        val r = BigshareParser.parse(pan, d("\"Status\":\"RATELIMIT\""))
        assertEquals(AllotmentState.ERROR, r.state)
        assertTrue(r.message!!.contains("retry", ignoreCase = true))
    }

    @Test fun validationSentinelIsErrorNotNegative() {
        val r = BigshareParser.parse(pan, d("\"APPLICATION_NO\":\"\",\"DPID\":\"Please Enter Valid PAN / Application No / DP Client ID\",\"Name\":\"\",\"APPLIED\":\"\",\"ALLOTED\":\"\""))
        assertEquals(AllotmentState.ERROR, r.state)
    }

    @Test fun missingAllotedWithRecordIsError() {
        assertEquals(AllotmentState.ERROR, BigshareParser.parse(pan, d("\"Status\":\"OK\",\"DPID\":\"IN3000\",\"Name\":\"X\",\"APPLIED\":\"150\",\"ALLOTED\":\"\"")).state)
    }

    @Test fun schemaShiftIsError() {
        assertEquals(AllotmentState.ERROR, BigshareParser.parse(pan, d("\"Foo\":\"bar\"")).state)
        assertEquals(AllotmentState.ERROR, BigshareParser.parse(pan, "<html>Server busy</html>").state)
        assertEquals(AllotmentState.ERROR, BigshareParser.parse(pan, "{\"d\":null}").state)
    }

    @Test fun issueListSkipsCommentedAndPlaceholder() {
        val html = """
            <select id="ddlCompany" name="ddlCompany">
              <option value="">--Select Company--</option>
              <option value="0">Select</option>
              <option value="1201">ACME INDUSTRIES LIMITED</option>
              <!-- <option value="1100">RETIRED LIMITED</option> -->
              <option value="1202">BETA &amp; GAMMA LTD</option>
            </select>
        """.trimIndent()
        val issues = BigshareParser.parseIssues(html)
        assertEquals(listOf("1201", "1202"), issues.map { it.issueId })
        assertEquals("BETA & GAMMA LTD", issues[1].issueName)
    }

    @Test fun realPageWithMostOptionsCommentedOut() {
        // REAL-FIXTURE: https://ipo.bigshareonline.com/ipo_status.html captured by tools/probe in CI (2026-12-11):
        // three live options, then one big HTML comment containing all retired ones.
        val html = """
            <select id="ddlCompany">
                <option>--Select Company--</option>
                <option value="612">CLOUD INTERIORS LIMITED</option>
                <option value="9056">MONOMARK ENGINEERING (INDIA) LIMITED</option>
                <option value="9055">MATANGI RUBBER LIMITED</option>
                <!--<option value="610">ANTALA INDUSTRIES LIMITED</option>
                <option value="9054">M K SONS FINE JEWELS LIMITED</option>
                <option value="9047">LUMINO INDUSTRIES LIMITED</option>	-->
            </select>
        """.trimIndent()
        assertEquals(listOf("612", "9056", "9055"), BigshareParser.parseIssues(html).map { it.issueId })
    }
}
