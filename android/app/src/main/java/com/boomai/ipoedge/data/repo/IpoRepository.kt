package com.boomai.ipoedge.data.repo

import androidx.room.withTransaction
import com.boomai.ipoedge.data.local.AppDatabase
import com.boomai.ipoedge.data.local.CacheMetaEntity
import com.boomai.ipoedge.data.local.IpoDetailEntity
import com.boomai.ipoedge.data.local.IpoFlagsEntity
import com.boomai.ipoedge.data.local.IpoSummaryEntity
import com.boomai.ipoedge.data.remote.IpoApi
import com.boomai.ipoedge.data.remote.IpoDetail
import com.boomai.ipoedge.data.remote.IpoStatus
import com.boomai.ipoedge.data.remote.IpoSummary
import com.boomai.ipoedge.util.Fmt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import java.time.Instant

data class IpoFlags(val watched: Boolean = false, val applied: Boolean = false)

data class CachedDetail(val detail: IpoDetail, val fetchedAt: Instant)

/** Offline-first: the UI only ever reads the Room cache; [refresh] / [refreshDetail] update it from the Worker. */
class IpoRepository(
    private val db: AppDatabase,
    private val api: IpoApi,
    private val json: Json,
) {
    private val dao = db.ipoDao()
    private val listMutex = Mutex()

    val ipos: Flow<List<IpoSummary>> = dao.observeSummaries().map { rows -> rows.mapNotNull { decodeSummary(it.json) } }

    val flags: Flow<Map<String, IpoFlags>> = dao.observeFlags().map { rows ->
        rows.associate { it.ipoId to IpoFlags(it.watched, it.applied) }
    }

    /** When the list data was last updated (server timestamp when provided, otherwise fetch time). */
    val lastUpdated: Flow<Instant?> = dao.observeMeta(META_LIST_UPDATED).map { row ->
        row?.metaValue?.toLongOrNull()?.let { Instant.ofEpochMilli(it) }
    }

    fun observeSummary(id: String): Flow<IpoSummary?> = dao.observeSummary(id).map { it?.let { r -> decodeSummary(r.json) } }

    fun observeDetail(id: String): Flow<CachedDetail?> = dao.observeDetail(id).map { row ->
        row?.let { r ->
            val d = runCatching { api.parseDetail(r.json) }.getOrNull()
            d?.let { CachedDetail(it, Instant.ofEpochMilli(r.fetchedAt)) }
        }
    }

    fun observeFlags(id: String): Flow<IpoFlags> = flags.map { it[id] ?: IpoFlags() }

    suspend fun refresh(): Result<Unit> = listMutex.withLock {
        try {
            val resp = api.listIpos()
            val now = System.currentTimeMillis()
            val rows = resp.ipos.mapIndexed { i, s ->
                IpoSummaryEntity(s.id, json.encodeToString(IpoSummary.serializer(), s), i)
            }
            val stamp = (Fmt.parseInstant(resp.updatedAt)?.toEpochMilli() ?: now).toString()
            db.withTransaction {
                dao.deleteUnflaggedSummaries()
                dao.upsertSummaries(rows)
                dao.putMeta(CacheMetaEntity(META_LIST_UPDATED, stamp))
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun refreshDetail(id: String): Result<Unit> = try {
        val body = api.fetchDetailBody(id)
        api.parseDetail(body) // validate before caching
        dao.upsertDetail(IpoDetailEntity(id, body, System.currentTimeMillis()))
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    /** Past IPOs (not cached offline; the History tab shows an error when offline). */
    suspend fun history(year: Int?, type: String?, query: String?): Result<com.boomai.ipoedge.data.remote.HistoryResponse> = try {
        Result.success(api.history(year, type, query))
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    suspend fun appliedIds(): Set<String> = dao.getFlags().filter { it.applied }.map { it.ipoId }.toSet()

    suspend fun toggleWatch(id: String) = updateFlags(id) { it.copy(watched = !it.watched) }

    /** @return the new "applied" state. */
    suspend fun toggleApplied(id: String): Boolean = updateFlags(id) { it.copy(applied = !it.applied) }.applied

    private suspend fun updateFlags(id: String, change: (IpoFlags) -> IpoFlags): IpoFlags {
        return db.withTransaction {
            val cur = dao.getFlag(id)?.let { IpoFlags(it.watched, it.applied) } ?: IpoFlags()
            val next = change(cur)
            dao.upsertFlag(IpoFlagsEntity(id, next.watched, next.applied))
            dao.deleteEmptyFlags()
            next
        }
    }

    // --- snapshots for the background worker

    suspend fun currentSummaries(): List<IpoSummary> = dao.getSummaries().mapNotNull { decodeSummary(it.json) }

    suspend fun currentStatuses(): Map<String, IpoStatus> = currentSummaries().associate { it.id to it.status }

    suspend fun trackedIds(): Set<String> = dao.getFlags().filter { it.watched || it.applied }.map { it.ipoId }.toSet()

    private fun decodeSummary(raw: String): IpoSummary? =
        runCatching { json.decodeFromString(IpoSummary.serializer(), raw) }.getOrNull()

    companion object {
        private const val META_LIST_UPDATED = "list_updated_ms"
    }
}
