package com.boomai.ipoedge.data.allotment

import com.boomai.ipoedge.data.remote.IpoStatus
import com.boomai.ipoedge.data.remote.IpoSummary
import com.boomai.ipoedge.data.remote.RegistrarRef
import com.boomai.ipoedge.util.IpoLogic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class SavedResultsTest {
    private val pan = "ABCDE1234F"

    @Test fun finalAnswersRoundTripWithoutThePan() {
        val raw = SavedResults.encode(AllotmentResult(pan, AllotmentState.ALLOTTED, sharesApplied = 70, sharesAllotted = 35, registrar = "MUFG"), "28 Dec")!!
        assertFalse(raw.contains(pan))
        val r = SavedResults.decode(raw, pan)!!
        assertEquals(AllotmentState.ALLOTTED, r.state); assertEquals(35, r.sharesAllotted); assertEquals("Checked on 28 Dec", r.message)
    }

    @Test fun unfinishedAnswersAreNeverStored() {
        for (s in AllotmentState.entries - setOf(AllotmentState.ALLOTTED, AllotmentState.NOT_ALLOTTED)) {
            assertNull(SavedResults.encode(AllotmentResult(pan, s, registrar = "MUFG"), "28 Dec"))
        }
        assertNull(SavedResults.decode("garbage", pan))
    }

    @Test fun editedPanDoesNotInheritResults() {
        assertFalse(SavedResults.key("ipo", "id", pan).contains(pan))
        assertNotEquals(SavedResults.key("ipo", "id", pan), SavedResults.key("ipo", "id", "ABCDE1234G"))
    }

    @Test fun removedAfterListingIsNotCalledUnpublished() {
        val today = LocalDate.of(2026, 12, 28)
        val ipo = IpoSummary(id = "l", name = "Lalbaba", status = IpoStatus.LISTED, listingDate = "2026-12-17", registrar = RegistrarRef("MUFG", "MUFG Intime India Pvt.Ltd."))
        assertEquals("No longer available", IpoLogic.notOnRegistrar(ipo, today).first)
        assertEquals("Not published yet", IpoLogic.notOnRegistrar(ipo.copy(status = IpoStatus.ALLOTTED, listingDate = "2026-12-30"), today).first)
    }
}
