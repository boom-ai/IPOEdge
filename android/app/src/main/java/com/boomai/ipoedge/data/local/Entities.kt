package com.boomai.ipoedge.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

/** Summary JSON is stored as received so schema additions in the Worker never need a DB migration. */
@Entity(tableName = "ipo_summary")
data class IpoSummaryEntity(
    @PrimaryKey val id: String,
    val json: String,
    val position: Int,
)

@Entity(tableName = "ipo_detail")
data class IpoDetailEntity(
    @PrimaryKey val id: String,
    val json: String,
    val fetchedAt: Long,
)

@Entity(tableName = "cache_meta")
data class CacheMetaEntity(
    @PrimaryKey val metaKey: String,
    val metaValue: String,
)

@Entity(tableName = "ipo_flags")
data class IpoFlagsEntity(
    @PrimaryKey val ipoId: String,
    val watched: Boolean,
    val applied: Boolean,
)
