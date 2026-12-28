package com.boomai.ipoedge.data.allotment

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Sample provenance:
 *  - REAL-FIXTURE: `<NewDataSet />` and the `<msg>Record Not Found</msg>` row come from IPO_Desk adapters.test.ts;
 *    the `<Table><SHARES><ALLOT><PEMNDG><NAME1>` row shape is from Axewatch IpoAllotmentServiceTest.kt.
 *  - RECONSTRUCTED: issue-list XML (tags company_id / companyname are documented, values invented) and the
 *    `<Table1><Msg>` error-channel row (documented by Qasid mufg.js, text invented).
 */
class MufgParserTest {
    private val pan = "ABCDE1234F"
    private fun wrap(xml: String) = "{\"d\":${MiniJson.quote(xml)}}"
    private fun row(shares: String, allot: String, appNo: String = "11223344", name: String = "RAHUL SHARMA") =
        "<Table><SHARES>$shares</SHARES><ALLOT>$allot</ALLOT><PEMNDG>$appNo</PEMNDG><NAME1>$name</NAME1></Table>"

    @Test fun allotted() {
        val r = MufgParser.parseSearch(pan, wrap("<NewDataSet>${row("150", "150")}</NewDataSet>"))
        assertEquals(AllotmentState.ALLOTTED, r.state)
        assertEquals(150, r.sharesApplied); assertEquals(150, r.sharesAllotted)
        assertEquals("RAHUL SHARMA", r.applicantName); assertEquals("MUFG", r.registrar)
    }

    @Test fun notAllotted() {
        val r = MufgParser.parseSearch(pan, wrap("<NewDataSet>${row("150", "0")}</NewDataSet>"))
        assertEquals(AllotmentState.NOT_ALLOTTED, r.state)
    }

    @Test fun unparsableAllotIsErrorNotZero() {
        // An unreadable quantity must never be coerced to 0 ("not allotted").
        val r = MufgParser.parseSearch(pan, wrap("<NewDataSet>${row("100", "1,2x0")}</NewDataSet>"))
        assertEquals(AllotmentState.ERROR, r.state)
    }

    @Test fun twoApplicationsAreSummed() {
        val r = MufgParser.parseSearch(pan, wrap("<NewDataSet>${row("300", "0", "1")}${row("150", "150", "2")}</NewDataSet>"))
        assertEquals(AllotmentState.ALLOTTED, r.state)
        assertEquals(450, r.sharesApplied); assertEquals(150, r.sharesAllotted)
    }

    @Test fun emptyDatasetIsNotApplied() {
        assertEquals(AllotmentState.NOT_APPLIED, MufgParser.parseSearch(pan, wrap("<NewDataSet />")).state)
        assertEquals(AllotmentState.NOT_APPLIED, MufgParser.parseSearch(pan, wrap("<NewDataSet></NewDataSet>")).state)
    }

    /** REAL: live answers of in.mpms.mufg.com on 2026-12-28 (list; and a check with a PAN that cannot exist). */
    @Test fun liveAnswers() {
        val list = "{\"d\":\"\\u003cNewDataSet\\u003e\\r\\n  \\u003cTable\\u003e\\r\\n    \\u003ccompany_id\\u003e11991\\u003c/company_id\\u003e\\r\\n    \\u003ccompanyname\\u003eAnjali Labtech Limited - IPO\\u003c/companyname\\u003e\\r\\n  \\u003c/Table\\u003e\\r\\n\\u003c/NewDataSet\\u003e\"}"
        val issues = MufgParser.parseIssues(list)
        assertEquals(listOf("11991"), issues.map { it.issueId })
        assertTrue(IssueMatcher.isMatch("Anjali Labtech", issues[0].issueName))
        assertFalse(IssueMatcher.isMatch("Sagar Defence Engineering", issues[0].issueName))
        assertEquals(AllotmentState.NOT_APPLIED, MufgParser.parseSearch(pan, "{\"d\":\"\\u003cNewDataSet /\\u003e\"}").state)
    }

    @Test fun recordNotFoundMessageRow() {
        val x = "<NewDataSet><Table><company_id>123</company_id><msg>Record Not Found</msg></Table></NewDataSet>"
        assertEquals(AllotmentState.NOT_APPLIED, MufgParser.parseSearch(pan, wrap(x)).state)
    }

    @Test fun tokenErrorChannelIsErrorAndDetected() {
        val x = "<NewDataSet><Table1><Msg>Invalid token</Msg></Table1></NewDataSet>"
        assertTrue(MufgParser.isTokenRejected(wrap(x)))
        assertEquals(AllotmentState.ERROR, MufgParser.parseSearch(pan, wrap(x)).state)
        assertFalse(MufgParser.isTokenRejected(wrap("<NewDataSet />")))
    }

    @Test fun missingAllotFieldIsError() {
        val x = "<NewDataSet><Table><SHARES>10</SHARES><PEMNDG>1</PEMNDG></Table></NewDataSet>"
        assertEquals(AllotmentState.ERROR, MufgParser.parseSearch(pan, wrap(x)).state)
    }

    @Test fun unknownRowShapeIsError() {
        val x = "<NewDataSet><Table><FOO>1</FOO></Table></NewDataSet>"
        assertEquals(AllotmentState.ERROR, MufgParser.parseSearch(pan, wrap(x)).state)
    }

    @Test fun garbageIsError() {
        assertEquals(AllotmentState.ERROR, MufgParser.parseSearch(pan, "<html>502</html>").state)
        assertEquals(AllotmentState.ERROR, MufgParser.parseSearch(pan, "{\"d\":\"\"}").state)
        assertEquals(AllotmentState.ERROR, MufgParser.parseSearch(pan, "{\"d\":\"hello\"}").state)
    }

    @Test fun issueList() {
        val x = "<NewDataSet><Table><company_id>1001</company_id><companyname>MANIKA PLASTECH LIMITED - IPO</companyname></Table>" +
            "<Table><company_id>1002</company_id><companyname>R &amp; B LTD</companyname></Table></NewDataSet>"
        val issues = MufgParser.parseIssues(wrap(x))
        assertEquals(2, issues.size)
        assertEquals("1001", issues[0].issueId)
        assertEquals("R & B LTD", issues[1].issueName)
        assertTrue(IssueMatcher.isMatch("Manika Plastech Limited", issues[0].issueName))
    }
}
