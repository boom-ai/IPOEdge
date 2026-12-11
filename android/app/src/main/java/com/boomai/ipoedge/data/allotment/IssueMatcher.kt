package com.boomai.ipoedge.data.allotment

/**
 * Maps an IPO name onto a registrar's dropdown entry (CONTRACT: lowercase, strip
 * "limited/ltd/ipo/sme/-/./&", token overlap >= 0.8).
 *
 * Overlap = |A ∩ B| / max(|A|, |B|), so "Acme" can never match "Acme Industries" (0.5).
 * Ambiguity is refused: we would rather say "not found" than route a PAN to the wrong IPO.
 */
object IssueMatcher {
    const val THRESHOLD = 0.8

    private val STOP_WORDS = setOf("limited", "ltd", "ipo", "sme")
    private val NON_ALNUM = Regex("[^a-z0-9]+")

    fun normalize(name: String): String = tokens(name).joinToString(" ")

    fun tokens(name: String): List<String> =
        name.lowercase()
            .replace("&", " ")
            .replace(NON_ALNUM, " ")
            .split(' ')
            .filter { it.isNotEmpty() && it !in STOP_WORDS }

    fun score(a: String, b: String): Double {
        val ta = tokens(a).toSet()
        val tb = tokens(b).toSet()
        if (ta.isEmpty() || tb.isEmpty()) return 0.0
        val common = ta.intersect(tb).size
        return common.toDouble() / maxOf(ta.size, tb.size)
    }

    fun isMatch(a: String, b: String): Boolean = score(a, b) >= THRESHOLD

    /**
     * Best issue for [ipoName], or null if none reaches the threshold or the top score is shared by
     * different issues with different normalized names (ambiguous). Exact normalized equality wins.
     */
    fun bestMatch(ipoName: String, issues: List<RegistrarIssue>): RegistrarIssue? {
        val want = normalize(ipoName)
        if (want.isEmpty()) return null
        val exact = issues.filter { normalize(it.issueName) == want }
        if (exact.isNotEmpty()) return pickUnique(exact)
        val scored = issues.map { it to score(ipoName, it.issueName) }.filter { it.second >= THRESHOLD }
        if (scored.isEmpty()) return null
        val top = scored.maxOf { it.second }
        return pickUnique(scored.filter { it.second == top }.map { it.first })
    }

    private fun pickUnique(candidates: List<RegistrarIssue>): RegistrarIssue? {
        if (candidates.size == 1) return candidates[0]
        // Same issue listed twice (same id) is fine; different ids are ambiguous.
        return if (candidates.map { it.issueId }.distinct().size == 1) candidates[0] else null
    }
}
