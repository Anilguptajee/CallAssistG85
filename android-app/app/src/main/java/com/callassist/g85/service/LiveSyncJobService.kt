package com.callassist.g85.service

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import com.callassist.g85.data.BackendSyncHelper
import com.callassist.g85.data.PrefsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Automatically fetches live Exotel call transcript + caller WAV voice recording
 * shortly after a missed / busy / rejected call — BEFORE Render Free Tier can sleep!
 */
class LiveSyncJobService : JobService() {

    private var activeJob: Job? = null

    override fun onStartJob(params: JobParameters?): Boolean {
        val ctx = applicationContext
        activeJob = CoroutineScope(Dispatchers.IO).launch {
            try {
                val store = PrefsStore(ctx)
                val (_, added) = BackendSyncHelper.syncAndCacheAll(ctx, store)
                if (added.isNotEmpty()) {
                    val newest = added.first()
                    val audioTag = if (newest.audioPath.isNotBlank()) " [Voice Saved]" else ""
                    NotificationHelper.showCallAlert(
                        context = ctx,
                        title = "AI Call Message$audioTag",
                        body = "${newest.callerName}: ${newest.summary}",
                        urgent = newest.isUrgent
                    )
                }
            } catch (_: Exception) {
                // Best-effort sync; user can also pull manually from Inbox
            } finally {
                jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters?): Boolean {
        activeJob?.cancel()
        return true
    }

    companion object {
        private const val JOB_ID_FAST = 4101
        private const val JOB_ID_FOLLOWUP = 4102

        fun scheduleAfterCall(context: Context) {
            val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return
            val component = ComponentName(context, LiveSyncJobService::class.java)

            // Sync at +35s (short call finished) and +90s (longer AI conversation finished)
            val delays = listOf(JOB_ID_FAST to 35_000L, JOB_ID_FOLLOWUP to 90_000L)
            delays.forEach { (jobId, delayMs) ->
                val info = JobInfo.Builder(jobId, component)
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setMinimumLatency(delayMs)
                    .setOverrideDeadline(delayMs + 30_000L)
                    .build()
                scheduler.schedule(info)
            }
        }
    }
}
