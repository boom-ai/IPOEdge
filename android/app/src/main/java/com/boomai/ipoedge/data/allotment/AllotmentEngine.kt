package com.boomai.ipoedge.data.allotment

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap

/** Fan-out over all saved PANs. Never throws (except coroutine cancellation). */
object AllotmentEngine {
    private val runner by lazy { AllotmentRunner(RegistrarRegistry.all()) }

    suspend fun checkAll(ipoName: String, registrarCode: String?, pans: List<String>): List<AllotmentResult> =
        runner.checkAll(ipoName, registrarCode, pans)

    /**
     * The registrar issue an IPO maps to, using the same matching as [checkAll] (synthetic issue with empty issueId for
     * web-only registrars when [registrarCode] is explicit). Null if not listed or unreachable. issue.registrarCode
     * identifies the client: RegistrarRegistry.get(issue.registrarCode).
     */
    suspend fun resolveIssue(ipoName: String, registrarCode: String?): RegistrarIssue? =
        runner.resolveIssue(ipoName, registrarCode)?.second

    /** Prefill URL + JS for a single PAN (used when a result is NEEDS_CAPTCHA / ERROR). */
    suspend fun webFallback(ipoName: String, registrarCode: String?, pan: String): WebFallback? =
        runner.resolveIssue(ipoName, registrarCode)?.let { (client, issue) -> client.webFallback(issue, pan) }
}

/** Marker: if [RegistrarClient.listIssues] fails, the engine hands the IPO name to the registrar page (WebView) instead of failing. */
internal interface WebFallbackOnListFailure

/** Engine implementation with injectable clients/limits so it is unit-testable with fakes. */
class AllotmentRunner(
    private val clients: List<RegistrarClient>,
    private val concurrencyPerRegistrar: Int = 3,
    private val perCallTimeoutMs: Long = 60_000,
    private val listTimeoutMs: Long = 45_000,
    private val issueCacheTtlMs: Long = 5 * 60_000,
    private val clock: () -> Long = System::currentTimeMillis
) {
    private sealed interface Resolution {
        data class Found(val client: RegistrarClient, val issue: RegistrarIssue) : Resolution
        data class NotListed(val client: RegistrarClient) : Resolution
        data class Failed(val client: RegistrarClient, val reason: String) : Resolution
    }

    private val issueCache = ConcurrentHashMap<String, Pair<Long, List<RegistrarIssue>>>()

    suspend fun checkAll(ipoName: String, registrarCode: String?, pans: List<String>): List<AllotmentResult> {
        val ordered = pans.map { PanUtil.normalize(it) }.filter { it.isNotEmpty() }.distinct()
        val fallbackCode = RegistrarRegistry.canonicalCode(registrarCode) ?: registrarCode?.uppercase() ?: "UNKNOWN"
        return try {
            doCheckAll(ipoName, registrarCode, ordered)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ordered.map { Parse.error(fallbackCode, it, "Unexpected ${e.javaClass.simpleName}") }
        }
    }

    private suspend fun doCheckAll(ipoName: String, registrarCode: String?, ordered: List<String>): List<AllotmentResult> {
        val explicit = RegistrarRegistry.canonicalCode(registrarCode)
        val targets = targets(explicit)
        val labelCode = explicit ?: "UNKNOWN"
        val valid = ordered.filter { PanUtil.isValid(it) }
        val invalid = ordered.filterNot { PanUtil.isValid(it) }.associateWith { Parse.error(labelCode, it, "Invalid PAN format") }
        if (valid.isEmpty()) return ordered.map { invalid.getValue(it) }

        val resolutions = resolveAll(targets, ipoName, synthesizeAllowed = explicit != null)
        val matched = resolutions.filterIsInstance<Resolution.Found>()

        val perPan: Map<String, AllotmentResult> = if (matched.isEmpty()) {
            val failed = resolutions.filterIsInstance<Resolution.Failed>()
            valid.associateWith { pan ->
                if (failed.isNotEmpty()) {
                    // A registrar we could not read might be the one that holds this IPO: never guess "not listed".
                    Parse.error(explicit ?: failed.first().client.code, pan,
                        "Couldn't load the registrar's IPO list: ${failed.first().reason}. Please retry.")
                } else {
                    Parse.result(explicit ?: "UNKNOWN", pan, AllotmentState.NOT_YET_PUBLISHED,
                        message = if (explicit != null) "This IPO isn't listed on the registrar's site yet"
                        else "This IPO isn't listed on any registrar's site yet")
                }
            }
        } else {
            val all: List<Pair<String, AllotmentResult>> = supervisorScope {
                matched.map { m -> async { runRegistrar(m.client, m.issue, valid) } }.awaitAll().flatten()
            }
            valid.associateWith { pan -> best(all.filter { it.first == pan }.map { it.second }, pan, matched.first().client.code) }
        }
        return ordered.map { invalid[it] ?: perPan.getValue(it) }
    }

    private fun targets(explicit: String?): List<RegistrarClient> {
        if (explicit != null) clients.filter { it.code == explicit }.takeIf { it.isNotEmpty() }?.let { return it }
        return clients
    }

    private suspend fun runRegistrar(client: RegistrarClient, issue: RegistrarIssue, pans: List<String>): List<Pair<String, AllotmentResult>> =
        supervisorScope {
            val sem = Semaphore(concurrencyPerRegistrar)
            pans.map { pan ->
                async {
                    sem.withPermit {
                        val r = try {
                            withTimeoutOrNull(perCallTimeoutMs) { client.check(issue, pan) }
                                ?: Parse.error(client.code, pan, "Timed out, please retry")
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Parse.error(client.code, pan, "Unexpected ${e.javaClass.simpleName}")
                        }
                        pan to r
                    }
                }
            }.awaitAll()
        }

    private fun rank(s: AllotmentState) = when (s) {
        AllotmentState.ALLOTTED -> 0
        AllotmentState.NOT_ALLOTTED -> 1
        AllotmentState.NEEDS_CAPTCHA -> 2
        AllotmentState.ERROR -> 3
        AllotmentState.NOT_YET_PUBLISHED -> 4
        AllotmentState.NOT_APPLIED -> 5
    }

    private fun best(results: List<AllotmentResult>, pan: String, code: String): AllotmentResult =
        results.minByOrNull { rank(it.state) } ?: Parse.error(code, pan, "No result")

    suspend fun resolveIssue(ipoName: String, registrarCode: String?): Pair<RegistrarClient, RegistrarIssue>? {
        val explicit = RegistrarRegistry.canonicalCode(registrarCode)
        val found = try {
            resolveAll(targets(explicit), ipoName, synthesizeAllowed = explicit != null).filterIsInstance<Resolution.Found>()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emptyList()
        }
        val f = found.firstOrNull() ?: return null
        return f.client to f.issue
    }

    private suspend fun resolveAll(targets: List<RegistrarClient>, ipoName: String, synthesizeAllowed: Boolean): List<Resolution> =
        supervisorScope {
            targets.map { c -> async { resolveOne(c, ipoName, synthesizeAllowed) } }.awaitAll()
        }

    private suspend fun resolveOne(client: RegistrarClient, ipoName: String, synthesizeAllowed: Boolean): Resolution {
        if (client is SynthesizesIssue) {
            return if (synthesizeAllowed) Resolution.Found(client, RegistrarIssue(client.code, "", ipoName)) else Resolution.NotListed(client)
        }
        val issues = try {
            cachedIssues(client)
        } catch (e: CancellationException) {
            throw e
        } catch (e: RegistrarException) {
            return listFailure(client, synthesizeAllowed, ipoName, e.message ?: "unreachable")
        } catch (e: Exception) {
            return listFailure(client, synthesizeAllowed, ipoName, e.javaClass.simpleName)
        }
        val hit = IssueMatcher.bestMatch(ipoName, issues)
        if (hit != null) return Resolution.Found(client, hit)
        // Ambiguity (several near-identical names) must not be reported as "not listed".
        val ambiguous = issues.count { IssueMatcher.isMatch(ipoName, it.issueName) } > 1
        return if (ambiguous) Resolution.Failed(client, "ambiguous IPO name on ${client.code}") else Resolution.NotListed(client)
    }

    /**
     * A registrar whose list could not be loaded is a failure, except for clients marked [WebFallbackOnListFailure] when the
     * registrar is explicit: then the user gets a synthetic issue (empty id) and the registrar page opens in the WebView.
     * That is NEEDS_CAPTCHA, never "not listed" / "not applied".
     */
    private fun listFailure(client: RegistrarClient, synthesizeAllowed: Boolean, ipoName: String, reason: String): Resolution =
        if (synthesizeAllowed && client is WebFallbackOnListFailure) Resolution.Found(client, RegistrarIssue(client.code, "", ipoName))
        else Resolution.Failed(client, reason)

    private suspend fun cachedIssues(client: RegistrarClient): List<RegistrarIssue> {
        val now = clock()
        issueCache[client.code]?.let { (at, list) -> if (now - at < issueCacheTtlMs) return list }
        val list = withTimeoutOrNull(listTimeoutMs) { client.listIssues() } ?: throw RegistrarException("timed out loading IPO list")
        issueCache[client.code] = clock() to list
        return list
    }
}
