package com.boomai.ipoedge.data.allotment

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PanUtilTest {
    @Test fun validPans() {
        assertTrue(PanUtil.isValid("ABCDE1234F"))
        assertTrue(PanUtil.isValid("AAAPL1234C"))
    }

    @Test fun invalidPans() {
        listOf("abcde1234f", "ABCDE12345", "ABCD1234FG", "ABCDE1234", "ABCDE1234FF", "", " ABCDE1234F", "ABCDE1234F\n", "ABCDE-1234F")
            .forEach { assertFalse("should be invalid: '$it'", PanUtil.isValid(it)) }
    }

    @Test fun normalizeUppercasesAndTrims() {
        assertEquals("ABCDE1234F", PanUtil.normalize("  abcde1234f "))
        assertTrue(PanUtil.isValid(PanUtil.normalize(" abcde1234f ")))
    }

    @Test fun maskKeepsFirstFiveAndLast() {
        assertEquals("ABCDE****F", PanUtil.mask("ABCDE1234F"))
        assertEquals("**********", PanUtil.mask("bad"))
    }

    @Test fun redactRemovesPanFromServerText() {
        assertEquals("No record for ABCDE****F", PanUtil.redact("No record for ABCDE1234F", "ABCDE1234F"))
    }

    @Test fun resultToStringNeverLeaksPan() {
        val r = AllotmentResult("ABCDE1234F", AllotmentState.ALLOTTED, registrar = "KFINTECH")
        assertFalse(r.toString().contains("ABCDE1234F"))
        assertFalse(WebFallback("https://x", "var PAN='ABCDE1234F'").toString().contains("ABCDE1234F"))
    }

    @Test fun parserMessagesAreRedacted() {
        val r = Parse.error("X", "ABCDE1234F", "bad PAN ABCDE1234F")
        assertFalse(r.message!!.contains("ABCDE1234F"))
    }
}
