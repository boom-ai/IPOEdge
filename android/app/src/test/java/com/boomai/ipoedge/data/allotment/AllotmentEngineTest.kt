package com.boomai.ipoedge.data.allotment

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

/** Engine behaviour with fake registrar clients (no network). */
class AllotmentEngineTest {
    private val p1 = "ABCDE1234F"
    private val p2 = "PQRST6789K"
    private val p3 = "AAAPL1234C"

    private class Fake(
        override val code: String,
        private val issues: List<RegistrarIssue>? = null,   // null => listIssues throws
        private val behaviour: suspend (String) -> AllotmentResult = { AllotmentResult(it, AllotmentState.ALLOTTED, registrar = code) }
    ) : RegistrarClient {
        val inFlight = AtomicInteger(0)
        val maxInFlight = AtomicInteger(0)
        var listCalls = 0
        override suspend fun listIssues(): List<RegistrarIssue> {
            listCalls++
            return issues ?: throw RegistrarException("down")
        }
        override suspend fun check(issue: RegistrarIssue, pan: String): AllotmentResult {
            val n = inFlight.incrementAndGet()
            maxInFlight.updateAndGet { maxOf(it, n) }
            try { return behaviour(pan) } finally { inFlight.decrementAndGet() }
        }
        override fun webFallback(issue: RegistrarIssue, pan: String) = WebFallback("https://x", "js")
    }

    private fun issue(code: String, name: String) = RegistrarIssue(code, "1", name)

    @Test fun invalidPansBecomeErrorWithoutNetwork() = runBlocking {
        val c = Fake("KFINTECH", listOf(issue("KFINTECH", "Acme Limited")))
        val out = AllotmentRunner(listOf(c)).checkAll("Acme", "KFINTECH", listOf("bad", p1))
        assertEquals(AllotmentState.ERROR, out[0].state)
        assertEquals(AllotmentState.ALLOTTED, out[1].state)
    }

    @Test fun lowercasePansAreNormalizedAndDeduplicated() = runBlocking {
        val c = Fake("KFINTECH", listOf(issue("KFINTECH", "Acme Limited")))
        val out = AllotmentRunner(listOf(c)).checkAll("Acme Ltd", "KFINTECH", listOf(p1.lowercase(), p1))
        assertEquals(1, out.size); assertEquals(p1, out[0].pan)
    }

    @Test fun concurrencyIsCappedAtThreePerRegistrar() = runBlocking {
        val c = Fake("KFINTECH", listOf(issue("KFINTECH", "Acme Limited"))) { pan -> delay(50); AllotmentResult(pan, AllotmentState.NOT_ALLOTTED, registrar = "KFINTECH") }
        val pans = (0 until 9).map { "ABCDE123${it}F" }
        val out = AllotmentRunner(listOf(c)).checkAll("Acme", "KFINTECH", pans)
        assertEquals(9, out.size)
        assertTrue("max in flight was ${c.maxInFlight.get()}", c.maxInFlight.get() in 1..3)
    }

    @Test fun throwingClientNeverPropagates() = runBlocking {
        val c = Fake("KFINTECH", listOf(issue("KFINTECH", "Acme Limited"))) { error("boom") }
        val out = AllotmentRunner(listOf(c)).checkAll("Acme", "KFINTECH", listOf(p1, p2))
        assertTrue(out.all { it.state == AllotmentState.ERROR })
        assertFalse(out.any { it.message.orEmpty().contains(p1) })
    }

    @Test fun timeoutBecomesError() = runBlocking {
        val c = Fake("KFINTECH", listOf(issue("KFINTECH", "Acme Limited"))) { delay(5_000); AllotmentResult(it, AllotmentState.ALLOTTED, registrar = "KFINTECH") }
        val out = AllotmentRunner(listOf(c), perCallTimeoutMs = 100).checkAll("Acme", "KFINTECH", listOf(p1))
        assertEquals(AllotmentState.ERROR, out.single().state)
    }

    @Test fun oneRegistrarFailingDoesNotBlockOthers() = runBlocking {
        val good = Fake("MUFG", listOf(issue("MUFG", "Acme Limited - IPO")))
        val bad = Fake("KFINTECH", null)
        val out = AllotmentRunner(listOf(bad, good)).checkAll("Acme Limited", null, listOf(p1))
        // KFINTECH list failed but MUFG matched: the matched result wins.
        assertEquals(AllotmentState.ALLOTTED, out.single().state)
        assertEquals("MUFG", out.single().registrar)
    }

    @Test fun listFailureWithNoMatchIsErrorNotNotListed() = runBlocking {
        val bad = Fake("KFINTECH", null)
        val other = Fake("MUFG", listOf(issue("MUFG", "Something Else")))
        val out = AllotmentRunner(listOf(bad, other)).checkAll("Acme Limited", null, listOf(p1))
        assertEquals(AllotmentState.ERROR, out.single().state)
    }

    @Test fun notListedAnywhereIsNotYetPublished() = runBlocking {
        val a = Fake("KFINTECH", listOf(issue("KFINTECH", "Other Co")))
        val b = Fake("MUFG", listOf(issue("MUFG", "Another Co")))
        val out = AllotmentRunner(listOf(a, b)).checkAll("Acme Limited", null, listOf(p1))
        assertEquals(AllotmentState.NOT_YET_PUBLISHED, out.single().state)
    }

    @Test fun explicitRegistrarOnlyQueriesThatRegistrar() = runBlocking {
        val a = Fake("KFINTECH", listOf(issue("KFINTECH", "Acme Limited")))
        val b = Fake("MUFG", listOf(issue("MUFG", "Acme Limited")))
        AllotmentRunner(listOf(a, b)).checkAll("Acme", "LINKINTIME", listOf(p1))
        assertEquals(0, a.listCalls); assertEquals(1, b.listCalls)
    }

    @Test fun issueListIsCached() = runBlocking {
        val a = Fake("KFINTECH", listOf(issue("KFINTECH", "Acme Limited")))
        val r = AllotmentRunner(listOf(a))
        r.checkAll("Acme", "KFINTECH", listOf(p1)); r.checkAll("Acme", "KFINTECH", listOf(p2))
        assertEquals(1, a.listCalls)
    }

    @Test fun bestResultAcrossRegistrarsPrefersRealRecord() = runBlocking {
        val a = Fake("KFINTECH", listOf(issue("KFINTECH", "Acme Limited"))) { AllotmentResult(it, AllotmentState.NOT_APPLIED, registrar = "KFINTECH") }
        val b = Fake("MUFG", listOf(issue("MUFG", "Acme Limited"))) { AllotmentResult(it, AllotmentState.ERROR, registrar = "MUFG") }
        val out = AllotmentRunner(listOf(a, b)).checkAll("Acme", null, listOf(p1))
        // an ERROR on the other registrar could hide a record, so it outranks NOT_APPLIED
        assertEquals(AllotmentState.ERROR, out.single().state)
    }

    @Test fun webOnlyRegistrarSynthesizesIssueWhenExplicit() = runBlocking {
        val w = WebOnlyClient("BEETAL", "https://beetal.in/investor-services/")
        val out = AllotmentRunner(listOf(w)).checkAll("Acme Limited", "BEETAL", listOf(p1))
        assertEquals(AllotmentState.NEEDS_CAPTCHA, out.single().state)
        val fb = w.webFallback(RegistrarIssue("BEETAL", "", "Acme Limited"), p1)
        assertTrue(fb.prefillJs.contains("Acme Limited")); assertTrue(fb.prefillJs.contains(p1))
        assertFalse(fb.toString().contains(p1))
    }

    @Test fun emptyPanListReturnsEmpty() = runBlocking {
        assertTrue(AllotmentRunner(emptyList()).checkAll("Acme", null, emptyList()).isEmpty())
    }

    @Test fun registryCodeAliases() {
        assertEquals("MUFG", RegistrarRegistry.canonicalCode("Link Intime India Pvt Ltd"))
        assertEquals("KFINTECH", RegistrarRegistry.canonicalCode("KFin Technologies Limited"))
        assertEquals("BIGSHARE", RegistrarRegistry.canonicalCode("Bigshare Services Pvt. Ltd."))
        assertEquals(null, RegistrarRegistry.canonicalCode("OTHER"))
        assertEquals(12, RegistrarRegistry.all().size)
    }

    private class FallbackFake(override val code: String) : RegistrarClient, WebFallbackOnListFailure {
        override suspend fun listIssues(): List<RegistrarIssue> = throw RegistrarException("list down")
        override suspend fun check(issue: RegistrarIssue, pan: String) =
            if (issue.issueId.isBlank()) AllotmentResult(pan, AllotmentState.NEEDS_CAPTCHA, registrar = code)
            else AllotmentResult(pan, AllotmentState.ALLOTTED, registrar = code)
        override fun webFallback(issue: RegistrarIssue, pan: String) = WebFallback("https://page", "name=${issue.issueName}")
    }

    @Test fun listFailureOnFallbackClientOpensRegistrarPageForExplicitRegistrar() = runBlocking {
        val runner = AllotmentRunner(listOf(FallbackFake("MUFG")))
        val out = runner.checkAll("Acme Limited", "MUFG", listOf(p1))
        assertEquals(AllotmentState.NEEDS_CAPTCHA, out.single().state)
        val issue = runner.resolveIssue("Acme Limited", "MUFG")!!.second
        assertEquals("", issue.issueId); assertEquals("Acme Limited", issue.issueName)
    }

    @Test fun listFailureOnFallbackClientStaysFailedWhenSearchingAllRegistrars() = runBlocking {
        val out = AllotmentRunner(listOf(FallbackFake("MUFG"))).checkAll("Acme Limited", null, listOf(p1))
        assertEquals(AllotmentState.ERROR, out.single().state)
    }
}
