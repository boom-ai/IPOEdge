package com.boomai.ipoedge.data.allotment

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Sample provenance:
 *  - REAL-SHAPE: field names (company_name, pan, application_no, dpid_client_id, name, shares_applied, shares_alloted [sic])
 *    and 404-on-no-record from IPO_Desk maashitla.ts header ("verified against api.maashitla.com/openapi.json").
 *  - RECONSTRUCTED: all values.
 */
class MaashitlaParserTest {
    private val pan = "ABCDE1234F"
    private fun ok(applied: Any, allotted: Any) =
        "{\"company_name\":\"ACME\",\"pan\":\"ABCDE1234F\",\"application_no\":\"55\",\"dpid_client_id\":\"x\",\"name\":\"RAHUL\",\"shares_applied\":$applied,\"shares_alloted\":$allotted}"

    @Test fun allotted() {
        val r = MaashitlaParser.parse(pan, ok(150, 150))
        assertEquals(AllotmentState.ALLOTTED, r.state); assertEquals(150, r.sharesAllotted); assertEquals("RAHUL", r.applicantName)
    }

    @Test fun notAllotted() = assertEquals(AllotmentState.NOT_ALLOTTED, MaashitlaParser.parse(pan, ok(150, 0)).state)

    @Test fun stringQuantities() = assertEquals(AllotmentState.ALLOTTED, MaashitlaParser.parse(pan, ok("\"150\"", "\"150\"")).state)

    @Test fun http404IsNotApplied() = assertEquals(AllotmentState.NOT_APPLIED, MaashitlaParser.parse(pan, "{\"detail\":\"Not found\"}", 404).state)

    @Test fun http500IsError() = assertEquals(AllotmentState.ERROR, MaashitlaParser.parse(pan, "", 500).state)

    @Test fun missingQuantityIsError() {
        assertEquals(AllotmentState.ERROR, MaashitlaParser.parse(pan, "{\"name\":\"RAHUL\",\"shares_applied\":10}").state)
        assertEquals(AllotmentState.ERROR, MaashitlaParser.parse(pan, "{}").state)
        assertEquals(AllotmentState.ERROR, MaashitlaParser.parse(pan, "not json").state)
    }

    @Test fun issueListAcceptsArrayOrWrapped() {
        val a = MaashitlaParser.parseIssues("[{\"company_id\":\"uuid-1\",\"company_name\":\"ACME LTD\"}]")
        assertEquals("uuid-1", a.single().issueId)
        val b = MaashitlaParser.parseIssues("{\"companies\":[{\"company_slug\":\"acme\",\"company_name\":\"ACME LTD\"}]}")
        assertEquals("acme", b.single().issueId)
    }
}
