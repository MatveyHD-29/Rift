package com.rift.android.data

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.time.Instant
import java.util.concurrent.TimeUnit

class SubscriptionRefreshWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val repo = AppRepository.getInstance(applicationContext)
        val state = repo.state.value
        if (state.subUpdateHours <= 0 || state.subscriptions.isEmpty()) {
            return Result.success()
        }
        val intervalMs = state.subUpdateHours * 3_600_000L
        var hadError = false
        for (sub in state.subscriptions) {
            val last = runCatching { Instant.parse(sub.updated).toEpochMilli() }.getOrDefault(0L)
            if (System.currentTimeMillis() - last < intervalMs) continue
            val res = runCatching { repo.refreshSubscription(sub.id) }
            if (res.isFailure) hadError = true
        }
        return if (hadError) Result.retry() else Result.success()
    }

    companion object {
        private const val UNIQUE_WORK_NAME = "rift_sub_refresh"

        fun schedule(context: Context, hours: Int) {
            val wm = WorkManager.getInstance(context.applicationContext)
            if (hours <= 0) {
                wm.cancelUniqueWork(UNIQUE_WORK_NAME)
                return
            }
            val safeHours = hours.coerceAtLeast(1).toLong()
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val req = PeriodicWorkRequestBuilder<SubscriptionRefreshWorker>(safeHours, TimeUnit.HOURS)
                .setConstraints(constraints)
                .build()
            wm.enqueueUniquePeriodicWork(
                UNIQUE_WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                req
            )
        }
    }
}
