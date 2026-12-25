package com.yvgroup.viewra.core

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import androidx.core.net.toUri
import com.yvgroup.viewra.MainActivity
import com.yvgroup.viewra.R
import com.yvgroup.viewra.container
import com.yvgroup.viewra.core.model.AppError
import com.yvgroup.viewra.core.model.ContentItem
import com.yvgroup.viewra.core.model.Sort
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** New-upload check for channels whose bell is on. Exists only while the user has opted in. */
class UpdatesJob : JobService() {
    private var work: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        work = CoroutineScope(SupervisorJob() + Dispatchers.Main).launch {
            if (container.settings.flow.first().updates) check()
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        work?.cancel()
        return true
    }

    private suspend fun check() {
        val library = container.library
        for (f in library.follows.first().filter { it.notify }.take(MAX_CHANNELS)) {
            val newest = try {
                container.content.of(f.provider).channelVideos(f.channelId, Sort.NEWEST).items.firstOrNull()
            } catch (_: AppError) {
                continue // next run tries again
            }
            if (newest != null && newest.publishedAt > f.lastSeenAt) {
                notify(newest, f.name)
                library.markSeen(f.channelKey, newest.publishedAt)
            }
        }
    }

    private fun notify(item: ContentItem, channel: String) {
        if (!canNotify(this)) return
        val manager = NotificationManagerCompat.from(this)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.new_uploads), NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(
            this, item.key.hashCode(), Intent(Intent.ACTION_VIEW, item.url.toUri(), this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(channel).setContentText(item.title).setContentIntent(open).setAutoCancel(true).build()
        try {
            manager.notify(item.key.hashCode(), n)
        } catch (_: SecurityException) {
            // Permission was revoked between the check and the call.
        }
    }

    companion object {
        private const val ID = 1
        private const val CHANNEL = "updates"
        private const val MAX_CHANNELS = 30

        fun canNotify(context: Context) = Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

        fun schedule(context: Context, on: Boolean) {
            val jobs = context.getSystemService<JobScheduler>() ?: return
            if (!on) return jobs.cancel(ID)
            if (jobs.getPendingJob(ID) != null) return
            jobs.schedule(
                JobInfo.Builder(ID, ComponentName(context, UpdatesJob::class.java))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setRequiresBatteryNotLow(true)
                    .setPeriodic(12L * 60 * 60 * 1000).build(),
            )
        }
    }
}
