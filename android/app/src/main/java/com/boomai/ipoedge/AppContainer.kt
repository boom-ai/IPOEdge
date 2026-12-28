package com.boomai.ipoedge

import android.content.Context
import androidx.room.Room
import com.boomai.ipoedge.data.local.AppDatabase
import com.boomai.ipoedge.data.pan.PanVault
import com.boomai.ipoedge.data.remote.IpoApi
import com.boomai.ipoedge.data.repo.IpoRepository
import com.boomai.ipoedge.work.AlertStore
import com.boomai.ipoedge.work.UpiReminderScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.serialization.json.Json

/** Manual dependency container (no Hilt, per contract). */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val json: Json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        encodeDefaults = true
    }

    private val httpClient = IpoApi.buildClient()
    val api = IpoApi(httpClient, json)

    private val database: AppDatabase =
        Room.databaseBuilder(appContext, AppDatabase::class.java, "ipoedge.db")
            .fallbackToDestructiveMigration()
            .build()

    val repository = IpoRepository(database, api, json)
    val panVault = PanVault(appContext, appScope)
    val savedResults = com.boomai.ipoedge.data.allotment.SavedResults(appContext)
    val alertStore = AlertStore(appContext)
    val upiReminders = UpiReminderScheduler(appContext) { alertStore.sentKeys() }
}
