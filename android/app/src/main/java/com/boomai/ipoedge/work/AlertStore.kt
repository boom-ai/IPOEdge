package com.boomai.ipoedge.work

import android.content.Context

/** Remembers which notifications were already sent so each (kind, IPO) fires once. */
class AlertStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("ipoedge_alerts", Context.MODE_PRIVATE)

    fun sentKeys(): Set<String> = prefs.getStringSet(KEY, emptySet()) ?: emptySet()

    fun markSent(keys: Collection<String>) {
        if (keys.isEmpty()) return
        val merged = HashSet(sentKeys())
        merged.addAll(keys)
        prefs.edit().putStringSet(KEY, merged).apply()
    }

    companion object {
        private const val KEY = "sent"
    }
}
