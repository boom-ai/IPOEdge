package com.boomai.ipoedge.data.allotment

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IssueMatcherTest {
    private fun issue(id: String, name: String) = RegistrarIssue("X", id, name)

    @Test fun normalizeStripsNoiseWords() {
        assertEquals("acme industries", IssueMatcher.normalize("ACME Industries Limited"))
        assertEquals("acme industries", IssueMatcher.normalize("Acme Industries Ltd. - IPO"))
        assertEquals("acme industries", IssueMatcher.normalize("Acme Industries Ltd - SME IPO"))
        assertEquals("tata sons", IssueMatcher.normalize("Tata & Sons"))
    }

    @Test fun exactAfterNormalizationScoresOne() {
        assertEquals(1.0, IssueMatcher.score("Acme Industries Limited", "ACME INDUSTRIES LTD."), 1e-9)
    }

    @Test fun thresholdIsPointEight() {
        // 4 of 5 tokens shared -> 0.8 -> match
        assertTrue(IssueMatcher.isMatch("alpha beta gamma delta epsilon", "alpha beta gamma delta zeta"))
        // 3 of 4 -> 0.75 -> no match
        assertFalse(IssueMatcher.isMatch("alpha beta gamma delta", "alpha beta gamma omega"))
    }

    @Test fun shortNameDoesNotMatchLongerName() {
        assertFalse(IssueMatcher.isMatch("Acme", "Acme Industries"))
    }

    @Test fun bestMatchPicksExactOverFuzzy() {
        val issues = listOf(issue("1", "Acme Industries Limited"), issue("2", "Acme Industries India Limited"))
        assertEquals("1", IssueMatcher.bestMatch("Acme Industries", issues)?.issueId)
    }

    @Test fun bestMatchRefusesAmbiguity() {
        val issues = listOf(issue("1", "Acme Industries - IPO"), issue("2", "Acme Industries - SME IPO"))
        // Same normalized name, different ids: refuse to guess.
        assertNull(IssueMatcher.bestMatch("Acme Industries Limited", issues))
    }

    @Test fun duplicateListingWithSameIdIsFine() {
        val issues = listOf(issue("1", "Acme Industries"), issue("1", "ACME INDUSTRIES LTD"))
        assertNotNull(IssueMatcher.bestMatch("Acme Industries Limited", issues))
    }

    @Test fun noMatchReturnsNull() {
        assertNull(IssueMatcher.bestMatch("Zeta Corp", listOf(issue("1", "Acme Industries"))))
        assertNull(IssueMatcher.bestMatch("", listOf(issue("1", "Acme Industries"))))
    }

    @Test fun mufgSuffixIsIgnored() {
        assertTrue(IssueMatcher.isMatch("Manika Plastech Limited", "MANIKA PLASTECH LIMITED - IPO"))
    }
}
