package com.boomai.ipoedge.data.allotment

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MiniJsonAndJsTest {
    @Test fun parsesNestedStructures() {
        val v = MiniJson.obj(MiniJson.parseOrNull("""{"a":[1,2.5,"x\nA",true,null],"b":{"c":"d"}}"""))!!
        val a = MiniJson.arr(v["a"])!!
        assertEquals(1L, a[0]); assertEquals(2.5, a[1]); assertEquals("x\nA", a[2]); assertEquals(true, a[3]); assertNull(a[4])
        assertEquals("d", MiniJson.str(MiniJson.get(MiniJson.obj(v["b"])!!, "C")))
    }

    @Test fun rejectsInvalid() {
        assertNull(MiniJson.parseOrNull("{\"a\":"))
        assertNull(MiniJson.parseOrNull("<html>"))
        assertNull(MiniJson.parseOrNull("{} trailing"))
        assertFalse(MiniJson.isValid(""))
        assertTrue(MiniJson.isValid("[]"))
    }

    @Test fun quoteRoundTrips() {
        val s = "a\"b\\c\nd\u0001"
        assertEquals(s, MiniJson.parseOrNull(MiniJson.quote(s)))
    }

    @Test fun jsStringEscapesScriptBreakers() {
        val js = PrefillJs.jsString("</script>\"'\\\n")
        assertFalse(js.contains("</script>"))
        assertTrue(js.startsWith("\"") && js.endsWith("\""))
    }

    @Test fun prefillNeverTouchesCaptchaOrSubmits() {
        val js = PrefillJs.build(PrefillJs.Spec(), RegistrarIssue("X", "5", "ACME \"Q\" LTD"), "ABCDE1234F")
        assertFalse(js.contains("captcha", ignoreCase = true))
        assertFalse(js.contains(".submit("))
        assertTrue(js.contains("ABCDE1234F"))
        assertTrue(js.contains("ACME \\\"Q\\\" LTD"))
    }
}
