package com.pulsetrack.app.work

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.glance.appwidget.updateAll
import androidx.work.*
import com.pulsetrack.app.MainActivity
import com.pulsetrack.app.R
import com.pulsetrack.app.domain.Category
import com.pulsetrack.app.pulse
import com.pulsetrack.app.widget.ReportWidget
import com.pulsetrack.app.widget.TasksWidget
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.first

/** Imports usage, creates habit tasks, sends nudges and redraws widgets. Android batches it. */
class RefreshWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        refresh(applicationContext)
        return Result.success()
    }

    companion object {
        fun schedule(context: Context) {
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                "refresh", ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<RefreshWorker>(30, TimeUnit.MINUTES).build(),
            )
        }

        suspend fun refresh(context: Context) {
            val app = context.pulse
            app.repo.importUsage()
            app.repo.applyRetention()
            // Only once there is some data, so the first tasks are meaningful.
            val day = app.repo.today()
            if (app.repo.dao.tasks(day).first().none { it.source == "Habit" } && app.repo.hourOf(System.currentTimeMillis()) >= 6) {
                app.repo.generateTasks()
            }
            nudge(context)
            updateWidgets(context)
        }

        suspend fun updateWidgets(context: Context) {
            ReportWidget().updateAll(context)
            TasksWidget().updateAll(context)
        }

        suspend fun nudge(context: Context) {
            val app = context.pulse
            val day = app.repo.today()
            val totals = app.repo.dayReport(day).first().categories
            val manager = context.getSystemService(NotificationManager::class.java)
            val open = PendingIntent.getActivity(
                context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
            )
            for (category in Category.entries) {
                val limit = app.prefs.limit(category)
                val used = (totals[category] ?: 0) / 60_000
                if (limit <= 0 || used < limit || app.prefs.nudged(category, day)) continue
                if (!manager.areNotificationsEnabled()) return
                manager.notify(
                    category.ordinal + 1,
                    NotificationCompat.Builder(context, "nudges")
                        .setSmallIcon(R.drawable.ic_pulse)
                        .setContentTitle("${category.label} limit reached")
                        .setContentText("$used of $limit minutes used today. Time for a short break?")
                        .setContentIntent(open)
                        .setAutoCancel(true)
                        .build(),
                )
                app.prefs.markNudged(category, day)
            }
        }
    }
}
