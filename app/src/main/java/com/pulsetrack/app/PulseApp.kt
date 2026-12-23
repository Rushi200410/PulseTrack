package com.pulsetrack.app

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import com.pulsetrack.app.data.Prefs
import com.pulsetrack.app.data.PulseDb
import com.pulsetrack.app.data.Repository
import com.pulsetrack.app.work.RefreshWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Manual dependency container: one database, one repository, shared by the whole app. */
class PulseApp : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val prefs by lazy { Prefs(this) }
    val repo by lazy { Repository(this, PulseDb.create(this).dao(), prefs) }

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel("nudges", "Gentle nudges", NotificationManager.IMPORTANCE_DEFAULT)
        )
        RefreshWorker.schedule(this)
    }
}

val Context.pulse: PulseApp get() = applicationContext as PulseApp
