package com.boomai.ipoedge.data.pan

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.boomai.ipoedge.util.Pan
import com.boomai.ipoedge.util.PanFormErrors
import com.boomai.ipoedge.util.PanValidation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.util.UUID

@Serializable
data class PanEntry(val id: String, val nickname: String, val pan: String) {
    // Never let a PAN leak through toString() (logs, crash text).
    override fun toString(): String = "PanEntry(id=$id, nickname=$nickname, pan=${Pan.mask(pan)})"
}

enum class VaultStatus { LOADING, READY, UNAVAILABLE }

/**
 * On-device PAN storage. A single JSON list lives in EncryptedSharedPreferences (AES256-GCM values, key in Android Keystore).
 * PANs are never logged and never leave the device except to the registrar the user is checking against.
 */
class PanVault(context: Context, scope: CoroutineScope) {
    private val appContext = context.applicationContext
    private val lock = Any()
    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = ListSerializer(PanEntry.serializer())

    private var prefs: SharedPreferences? = null

    private val _entries = MutableStateFlow<List<PanEntry>>(emptyList())
    val entries: StateFlow<List<PanEntry>> = _entries.asStateFlow()

    private val _status = MutableStateFlow(VaultStatus.LOADING)
    val status: StateFlow<VaultStatus> = _status.asStateFlow()

    init {
        scope.launch(Dispatchers.IO) { load() }
    }

    private fun load() {
        try {
            val masterKey = MasterKey.Builder(appContext)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            val p = EncryptedSharedPreferences.create(
                appContext,
                FILE,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
            )
            val raw = p.getString(KEY_LIST, null)
            val list = if (raw == null) emptyList() else runCatching { json.decodeFromString(serializer, raw) }.getOrDefault(emptyList())
            synchronized(lock) {
                prefs = p
                _entries.value = list
            }
            _status.value = VaultStatus.READY
        } catch (e: Exception) {
            // Message deliberately not propagated/logged.
            _status.value = VaultStatus.UNAVAILABLE
        }
    }

    private fun persist(list: List<PanEntry>) {
        val p = prefs ?: return
        p.edit().putString(KEY_LIST, json.encodeToString(serializer, list)).apply()
    }

    private fun existingPairs(list: List<PanEntry>) = list.map { it.id to it.pan }

    /** @return validation errors, or null when saved. */
    fun add(nickname: String, panInput: String): PanFormErrors? = synchronized(lock) {
        if (_status.value != VaultStatus.READY) return PanFormErrors(pan = "Secure storage is not available")
        val cur = _entries.value
        val errors = PanValidation.validate(nickname, panInput, existingPairs(cur))
        if (errors.hasErrors) return errors
        val next = cur + PanEntry(UUID.randomUUID().toString(), nickname.trim(), Pan.normalize(panInput))
        persist(next)
        _entries.value = next
        null
    }

    fun update(id: String, nickname: String, panInput: String): PanFormErrors? = synchronized(lock) {
        if (_status.value != VaultStatus.READY) return PanFormErrors(pan = "Secure storage is not available")
        val cur = _entries.value
        val errors = PanValidation.validate(nickname, panInput, existingPairs(cur), editingId = id)
        if (errors.hasErrors) return errors
        val next = cur.map { if (it.id == id) it.copy(nickname = nickname.trim(), pan = Pan.normalize(panInput)) else it }
        persist(next)
        _entries.value = next
        null
    }

    fun delete(id: String) = synchronized(lock) {
        val next = _entries.value.filterNot { it.id == id }
        persist(next)
        _entries.value = next
    }

    companion object {
        private const val FILE = "ipoedge_pan_vault"
        private const val KEY_LIST = "pans_v1"
    }
}
