package com.boomai.ipoedge.data.allotment

import android.content.Context

/**
 * Keeps the registrar's final answers, because registrars take an IPO off their site soon after it lists.
 * Holds no PAN: the key is the saved PAN's random id plus a hash, so editing a PAN drops its old results.
 */
class SavedResults(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("ipoedge_allotment_results", Context.MODE_PRIVATE)

    fun get(ipoId: String, entryId: String, pan: String): AllotmentResult? =
        prefs.getString(key(ipoId, entryId, pan), null)?.let { decode(it, pan) }

    fun put(ipoId: String, entryId: String, result: AllotmentResult, date: String) {
        val value = encode(result, date) ?: return
        prefs.edit().putString(key(ipoId, entryId, result.pan), value).apply()
    }

    companion object {
        internal fun key(ipoId: String, entryId: String, pan: String) = "$ipoId|$entryId|${pan.trim().uppercase().hashCode()}"

        /** Only allotted / not allotted are final; anything else can still change and is never stored. */
        internal fun encode(r: AllotmentResult, date: String): String? =
            if (r.state != AllotmentState.ALLOTTED && r.state != AllotmentState.NOT_ALLOTTED) null
            else listOf(r.state.name, r.sharesApplied ?: "", r.sharesAllotted ?: "", r.registrar, date).joinToString("|")

        internal fun decode(raw: String, pan: String): AllotmentResult? {
            val p = raw.split("|")
            if (p.size != 5) return null
            val state = AllotmentState.entries.firstOrNull { it.name == p[0] } ?: return null
            return AllotmentResult(pan = pan, state = state, sharesApplied = p[1].toIntOrNull(), sharesAllotted = p[2].toIntOrNull(), message = "Checked on ${p[4]}", registrar = p[3])
        }
    }
}
