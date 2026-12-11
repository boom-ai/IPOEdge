package com.boomai.ipoedge

import com.boomai.ipoedge.util.Pan
import com.boomai.ipoedge.util.PanValidation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PanTest {

    @Test fun validPans() {
        assertTrue(Pan.isValid("ABCDE1234F"))
        assertTrue(Pan.isValid("  abcde1234f "))
    }

    @Test fun invalidPans() {
        assertFalse(Pan.isValid(""))
        assertFalse(Pan.isValid("ABCDE12345"))
        assertFalse(Pan.isValid("ABCD1234EF"))
        assertFalse(Pan.isValid("ABCDE1234"))
        assertFalse(Pan.isValid("ABCDE1234FG"))
        assertFalse(Pan.isValid("ABCDE-234F"))
    }

    @Test fun masking() {
        assertEquals("ABCDE****F", Pan.mask("ABCDE1234F"))
        assertEquals("**********", Pan.mask("SHORT"))
    }

    @Test fun scrubRemovesPansFromFreeText() {
        assertEquals("No record for ABCDE****F at registrar", Pan.scrub("No record for ABCDE1234F at registrar"))
        assertEquals("nothing to hide", Pan.scrub("nothing to hide"))
    }

    @Test fun fieldErrors() {
        assertNotNull(Pan.fieldError(""))
        assertNotNull(Pan.fieldError("ABC"))
        assertNotNull(Pan.fieldError("ABCDE12345"))
        assertNull(Pan.fieldError("abcde1234f"))
    }

    @Test fun formValidation() {
        val existing = listOf("1" to "ABCDE1234F")
        assertTrue(PanValidation.validate("", "ABCDE1234F", emptyList()).nickname != null)
        assertTrue(PanValidation.validate("Self", "BAD", emptyList()).pan != null)
        assertFalse(PanValidation.validate("Self", "FGHIJ5678K", existing).hasErrors)
        // duplicate
        assertEquals("This PAN is already saved", PanValidation.validate("Mom", "abcde1234f", existing).pan)
        // editing the same entry is not a duplicate of itself
        assertFalse(PanValidation.validate("Self", "ABCDE1234F", existing, editingId = "1").hasErrors)
    }
}
