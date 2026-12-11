package com.boomai.ipoedge.work

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.boomai.ipoedge.IpoEdgeApp
import com.boomai.ipoedge.util.AlertKind
import com.boomai.ipoedge.util.IpoAlert
import com.boomai.ipoedge.util.UpiReminder
import java.time.Instant
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

/** Fires the "approve UPI mandate before 5 PM" notification for an IPO the user marked as applied. */
class UpiReminderWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val id = inputData.getString(KEY_ID) ?: return Result.success()
        val name = inputData.getString(KEY_NAME) ?: "your IPO"
        val container = (applicationContext as IpoEdgeApp).container
        // Skip if the user un-marked "applied" in the meantime.
        if (id !in container.repository.appliedIds()) return Result.success()
        val alert = IpoAlert(
            ipoId = id,
            kind = AlertKind.UPI_MANDATE,
            title = "$name closes today",
            body = "Approve the UPI mandate before 5 PM or your bid will not be valid.",
        )
        if (alert.key in container.alertStore.sentKeys()) return Result.success()
        if (Notifier.show(applicationContext, alert)) container.alertStore.markSent(listOf(alert.key))
        return Result.success()
    }

    companion object {
        const val KEY_ID = "ipoId"
        const val KEY_NAME = "ipoName"
    }
}

class UpiReminderScheduler(context: Context, private val sentKeys: () -> Set<String>) {
    private val wm = WorkManager.getInstance(context.applicationContext)

    /** Schedules (replacing any earlier request) a one-time reminder; no-op when the close date is unknown or past. */
    fun schedule(ipoId: String, ipoName: String, closeDate: String?) {
        val key = IpoAlert(ipoId, AlertKind.UPI_MANDATE, "", "").key
        if (key in sentKeys()) return
        val fireAt = UpiReminder.fireAt(closeDate, ZonedDateTime.now()) ?: return
        val delay = UpiReminder.delayMillis(fireAt, Instant.now())
        val request = OneTimeWorkRequestBuilder<UpiReminderWorker>()
            .setInitialDelay(delay, TimeUnit.MILLISECONDS)
            .setInputData(workDataOf(UpiReminderWorker.KEY_ID to ipoId, UpiReminderWorker.KEY_NAME to ipoName))
            .build()
        wm.enqueueUniqueWork(UpiReminder.workName(ipoId), ExistingWorkPolicy.REPLACE, request)
    }

    fun cancel(ipoId: String) {
        wm.cancelUniqueWork(UpiReminder.workName(ipoId))
    }
}
