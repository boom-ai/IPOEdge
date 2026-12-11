package com.boomai.ipoedge.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface IpoDao {
    @Query("SELECT * FROM ipo_summary ORDER BY position ASC")
    fun observeSummaries(): Flow<List<IpoSummaryEntity>>

    @Query("SELECT * FROM ipo_summary WHERE id = :id LIMIT 1")
    fun observeSummary(id: String): Flow<IpoSummaryEntity?>

    @Query("SELECT * FROM ipo_summary ORDER BY position ASC")
    suspend fun getSummaries(): List<IpoSummaryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSummaries(rows: List<IpoSummaryEntity>)

    @Query("DELETE FROM ipo_summary WHERE id NOT IN (SELECT ipoId FROM ipo_flags WHERE watched = 1 OR applied = 1)")
    suspend fun deleteUnflaggedSummaries()

    @Query("SELECT * FROM ipo_detail WHERE id = :id LIMIT 1")
    fun observeDetail(id: String): Flow<IpoDetailEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDetail(row: IpoDetailEntity)

    @Query("SELECT * FROM cache_meta WHERE metaKey = :key LIMIT 1")
    fun observeMeta(key: String): Flow<CacheMetaEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putMeta(row: CacheMetaEntity)

    @Query("SELECT * FROM ipo_flags")
    fun observeFlags(): Flow<List<IpoFlagsEntity>>

    @Query("SELECT * FROM ipo_flags")
    suspend fun getFlags(): List<IpoFlagsEntity>

    @Query("SELECT * FROM ipo_flags WHERE ipoId = :id LIMIT 1")
    suspend fun getFlag(id: String): IpoFlagsEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertFlag(row: IpoFlagsEntity)

    @Query("DELETE FROM ipo_flags WHERE watched = 0 AND applied = 0")
    suspend fun deleteEmptyFlags()
}
