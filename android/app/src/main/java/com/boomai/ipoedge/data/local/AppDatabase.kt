package com.boomai.ipoedge.data.local

import androidx.room.Database
import androidx.room.RoomDatabase

@Database(
    entities = [IpoSummaryEntity::class, IpoDetailEntity::class, CacheMetaEntity::class, IpoFlagsEntity::class],
    version = 1,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun ipoDao(): IpoDao
}
