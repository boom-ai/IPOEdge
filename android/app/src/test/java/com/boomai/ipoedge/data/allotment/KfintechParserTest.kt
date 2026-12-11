package com.boomai.ipoedge.data.allotment

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Sample provenance:
 *  - REAL-SHAPE: record field names (Company, Name, Appln_No, App_Shares, All_Shares, Pan_No, DP_CLID, Consumer) and the
 *    {"error":"Record Not Found"} reply are documented in open-source clients (nirantara-ipo/server/src/registrars/kfintech.ts,
 *    Qasid lib/registrars/kfin.js, Axewatch IpoAllotmentService.kt). Values below are invented.
 *  - REAL-FIXTURE: the "NO RECORD FOUND" sentinel row is copied from IPO_Desk's adapters.test.ts.
 *  - RECONSTRUCTED: the bundle excerpt (the real bundle is minified; we only know it holds a JSON array of {clientId,name}).
 */
class KfintechParserTest {
    private val pan = "ABCDE1234F"

    private fun body(vararg rows: String) = "{\"data\":[${rows.joinToString(",")}]}"
    private fun row(company: String, applied: String, allotted: String) =
        "{\"Company\":\"$company\",\"Name\":\"RAHUL SHARMA\",\"Appln_No\":\"11223344\",\"App_Shares\":\"$applied\"," +
            "\"All_Shares\":\"$allotted\",\"Pan_No\":\"ABCDE1234F\",\"DP_CLID\":\"1208160000000000\",\"Consumer\":\"RETAIL\"}"

    @Test fun allotted() {
        val r = KfintechParser.parse(pan, body(row("ACME LTD", "150", "150")))
        assertEquals(AllotmentState.ALLOTTED, r.state)
        assertEquals(150, r.sharesApplied); assertEquals(150, r.sharesAllotted)
        assertEquals("RAHUL SHARMA", r.applicantName); assertEquals("RETAIL", r.category)
        assertEquals("KFINTECH", r.registrar)
    }

    @Test fun notAllottedIsExplicitZero() {
        val r = KfintechParser.parse(pan, body(row("ACME LTD", "150", "0")))
        assertEquals(AllotmentState.NOT_ALLOTTED, r.state)
        assertEquals(0, r.sharesAllotted)
    }

    @Test fun multipleApplicationsAreSummed() {
        val r = KfintechParser.parse(pan, body(row("ACME LTD", "150", "0"), row("ACME LTD", "300", "150")))
        assertEquals(AllotmentState.ALLOTTED, r.state)
        assertEquals(450, r.sharesApplied); assertEquals(150, r.sharesAllotted)
    }

    @Test fun errorRecordNotFound() {
        assertEquals(AllotmentState.NOT_APPLIED, KfintechParser.parse(pan, "{\"error\":\"Record Not Found\"}").state)
        assertEquals(AllotmentState.NOT_APPLIED, KfintechParser.parse(pan, "{\"error\":\"Bad Reqeust\"}", httpStatus = 400).state)
    }

    @Test fun emptyDataIsNotApplied() {
        assertEquals(AllotmentState.NOT_APPLIED, KfintechParser.parse(pan, "{\"data\":[]}").state)
    }

    @Test fun sentinelRowIsNotApplied() {
        val b = "{\"data\":[{\"Name\":\"NO RECORD FOUND\",\"Pan_No\":\"\",\"App_Shares\":\"\",\"All_Shares\":\"\"}]}"
        assertEquals(AllotmentState.NOT_APPLIED, KfintechParser.parse(pan, b).state)
    }

    @Test fun otherCompaniesAreFilteredWhenResponseSpansSeveral() {
        val b = body(row("OTHER CORP LIMITED", "100", "100"), row("ACME LTD", "150", "0"))
        val r = KfintechParser.parse(pan, b, issueName = "Acme Limited")
        assertEquals(AllotmentState.NOT_ALLOTTED, r.state)
        assertEquals(150, r.sharesApplied)
    }

    @Test fun noneOfSeveralCompaniesMatchesIsNotApplied() {
        val b = body(row("OTHER CORP LIMITED", "100", "100"), row("THIRD CO", "50", "50"))
        assertEquals(AllotmentState.NOT_APPLIED, KfintechParser.parse(pan, b, issueName = "Acme Limited").state)
    }

    @Test fun missingAllottedIsErrorNeverNotAllotted() {
        val b = "{\"data\":[{\"Name\":\"X\",\"App_Shares\":\"10\"}]}"
        assertEquals(AllotmentState.ERROR, KfintechParser.parse(pan, b).state)
        val blank = "{\"data\":[{\"Name\":\"X\",\"App_Shares\":\"10\",\"All_Shares\":\"\"}]}"
        assertEquals(AllotmentState.ERROR, KfintechParser.parse(pan, blank).state)
    }

    @Test fun garbageIsError() {
        assertEquals(AllotmentState.ERROR, KfintechParser.parse(pan, "<html>Access Denied</html>").state)
        assertEquals(AllotmentState.ERROR, KfintechParser.parse(pan, "").state)
        assertEquals(AllotmentState.ERROR, KfintechParser.parse(pan, "{\"error\":\"Internal failure\"}").state)
        assertEquals(AllotmentState.ERROR, KfintechParser.parse(pan, "{\"foo\":1}").state)
    }

    @Test fun numericJsonValuesWork() {
        val b = "{\"data\":[{\"Name\":\"X\",\"App_Shares\":150,\"All_Shares\":150}]}"
        assertEquals(AllotmentState.ALLOTTED, KfintechParser.parse(pan, b).state)
    }

    @Test fun bundleIssueListIsExtracted() {
        val js = "var a=1;n.exports=JSON.parse('[{\"clientId\":\"4821\",\"name\":\"ACME INDUSTRIES LIMITED\"}," +
            "{\"clientId\":\"4822\",\"name\":\"BETA [SME] LTD\"}]');var b=[1,2,3];"
        val issues = KfintechParser.parseIssuesFromBundle(js)
        assertEquals(2, issues.size)
        assertEquals("4821", issues[0].issueId)
        assertEquals("BETA [SME] LTD", issues[1].issueName)
        assertEquals("KFINTECH", issues[0].registrarCode)
    }

    @Test fun bundleWithEscapedQuotes() {
        val js = "x=JSON.parse('[{\\\"clientId\\\":\\\"9\\\",\\\"name\\\":\\\"ZED LTD\\\"}]')"
        assertEquals("ZED LTD", KfintechParser.parseIssuesFromBundle(js).single().issueName)
    }

    @Test fun bundlePathFromIndex() {
        val html = "<script defer=\"defer\" src=\"/static/js/main.1a2b3c4d.js\"></script>"
        assertEquals("/static/js/main.1a2b3c4d.js", KfintechParser.findBundlePath(html))
        assertNull(KfintechParser.findBundlePath("<html></html>"))
        assertTrue(KfintechParser.parseIssuesFromBundle("nothing here").isEmpty())
    }

    @Test fun realBundleLiteralInsideSingleQuotedJsonParse() {
        // REAL-FIXTURE: excerpt of https://ipostatus.kfintech.com/static/js/main.0a2196b1.js captured by tools/probe in CI (2026-12-11).
        val js = "...Misdirected Request\"};function nf(e){var t=tf[e.toString()];if(!t)throw new Error(\"x\");return t}" +
            "const rf=JSON.parse('[{\"clientId\":\"98290530980\",\"name\":\"GUJARAT VICTORY FORGINGS LIMITED\"}," +
            "{\"clientId\":\"21093073920\",\"name\":\"INTEGRIS MEDTECH LIMITED\"},{\"clientId\":\"27626396940\",\"name\":\"MUTHOOT MERCANTILE LIMITED NOVEMBER 2026\"}," +
            "{\"clientId\":\"18068835070\",\"name\":\"MAHANADI COALFIELDS LIMITED\"}]');const x=1"
        val issues = KfintechParser.parseIssuesFromBundle(js)
        assertEquals(4, issues.size)
        assertEquals("98290530980", issues[0].issueId)
        assertEquals("MAHANADI COALFIELDS LIMITED", issues[3].issueName)
    }

    @Test fun htmlInPlaceOfBundleYieldsNothing() {
        // REAL-FIXTURE shape: CloudFront served index.html (HTTP 200) for the JS path from some edges.
        assertTrue(KfintechParser.parseIssuesFromBundle("<!doctype html><html><body><div id=\"root\"></div></body></html>").isEmpty())
    }
}
