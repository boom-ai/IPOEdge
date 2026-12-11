package com.boomai.ipoedge.work

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.boomai.ipoedge.IpoEdgeApp
import com.boomai.ipoedge.util.AlertPlanner
import com.boomai.ipoedge.util.Fmt
import java.util.concurrent.TimeUnit

class RefreshWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val container = (applicationContext as IpoEdgeApp).container
        val repo = container.repository

        val previous = repo.currentStatuses()
        val refreshed = repo.refresh()
        if (refreshed.isFailure) {
            return if (runAttemptCount < 2) Result.retry() else Result.success()
        }

        val alerts = AlertPlanner.plan(
            previousStatus = previous,
            current = repo.currentSummaries(),
            trackedIds = repo.trackedIds(),
            today = Fmt.todayIst(),
            alreadySent = container.alertStore.sentKeys(),
        )
        // Keep UPI mandate reminders in step with refreshed close dates for applied IPOs.
        val applied = repo.appliedIds()
        repo.currentSummaries().filter { it.id in applied }.forEach {
            container.upiReminders.schedule(it.id, it.name, it.closeDate)
        }
        val posted = alerts.filter { Notifier.show(applicationContext, it) }
        container.alertStore.markSent(posted.map { it.key })
        return Result.success()
    }

    companion object {
        const val UNIQUE_NAME = "ipoedge_refresh"
    }
}

object RefreshScheduler {
    fun schedule(context: Context) {
        val request = PeriodicWorkRequestBuilder<RefreshWorker>(3, TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            RefreshWorker.UNIQUE_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            request,
        )
    }
}
