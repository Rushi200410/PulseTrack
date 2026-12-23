package com.pulsetrack.app.tracking

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.pulsetrack.app.data.BatteryEntity
import com.pulsetrack.app.data.SessionEntity
import com.pulsetrack.app.domain.*
import com.pulsetrack.app.pulse
import com.pulsetrack.app.util.Permissions
import com.pulsetrack.app.work.RefreshWorker
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/**
 * Event driven: no loops and no timers that keep running. All callbacks arrive on the main
 * thread, so the fields below need no locking. Database work goes through one IO queue.
 */
class PulseAccessibilityService : AccessibilityService() {

    private class Open(val pkg: String, val detection: Detection, val start: Long) {
        var lastSeen = start
        var items = if (detection.countsItems) 1 else 0
        var volumeSum = 0
        var volumeSamples = 0
        var volumePeak = -1
    }

    private val handler = Handler(Looper.getMainLooper())
    private val writes = Channel<suspend () -> Unit>(Channel.UNLIMITED)
    private var open: Open? = null
    private var pendingPackage: String? = null
    private var windowClass = ""
    private var lastScroll = 0L
    private var lastLevel = -1
    private var lastCharging = false
    private var lastSideWork = 0L
    private var launchers = emptySet<String>()
    private lateinit var audio: AudioManager
    private lateinit var prefsListener: SharedPreferences.OnSharedPreferenceChangeListener

    private val classifyLater = Runnable { classifyNow() }
    private val rescope = Runnable { applyScope() }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    handler.removeCallbacks(classifyLater)
                    pendingPackage = null
                    closeSession()
                    status.value = "Paused (screen off)"
                    recordBattery(force = true)
                }
                Intent.ACTION_SCREEN_ON -> {
                    status.value = "Watching"
                    recordBattery(force = true)
                }
                Intent.ACTION_BATTERY_CHANGED -> onBattery(intent)
                "android.media.VOLUME_CHANGED_ACTION" -> sampleVolume()
            }
        }
    }

    private val playback = object : AudioManager.AudioPlaybackCallback() {
        override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>?) = sampleVolume()
    }

    override fun onServiceConnected() {
        audio = getSystemService(AudioManager::class.java)
        launchers = pulse.repo.launcherPackages()
        pulse.scope.launch {
            for (job in writes) runCatching { job() }.onFailure { android.util.Log.e("PulseTrack", "Write failed", it) }
        }
        applyScope()
        val sp = getSharedPreferences("pulse", MODE_PRIVATE)
        prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "tracked" || key == "focusUntil" || key == "focus_categories") applyScope()
        }
        sp.registerOnSharedPreferenceChangeListener(prefsListener)
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction("android.media.VOLUME_CHANGED_ACTION")
        }
        ContextCompat.registerReceiver(this, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
        audio.registerAudioPlaybackCallback(playback, handler)
        status.value = "Watching"
    }

    /** Only tracked apps, plus launcher and system UI so we notice when you leave them. */
    private fun applyScope() {
        val info = serviceInfo ?: return
        handler.removeCallbacks(rescope)
        var watched = pulse.prefs.trackedApps + launchers + "com.android.systemui"
        if (pulse.prefs.focusActive) {
            watched = watched + focusApps()
            // One-shot: narrow the scope again when the focus session ends.
            handler.postDelayed(rescope, pulse.prefs.focusUntil - System.currentTimeMillis() + 1_000)
        }
        info.packageNames = watched.toTypedArray()
        serviceInfo = info
    }

    private fun focusApps(): Set<String> {
        val blocked = pulse.prefs.focusCategories
        return pulse.repo.installedApps()
            .filter { it !in launchers && pulse.repo.categoryOf(it).name in blocked }.toSet()
    }

    /** Sends the user home if a focus session blocks this category. */
    private fun blockedByFocus(category: Category): Boolean {
        if (!pulse.prefs.focusActive || category.name !in pulse.prefs.focusCategories) return false
        if (audio.mode != AudioManager.MODE_NORMAL) return false // never interrupt a ringing or active call
        closeSession()
        performGlobalAction(GLOBAL_ACTION_HOME)
        Toast.makeText(this, "Focus mode: ${category.label} is paused", Toast.LENGTH_SHORT).show()
        return true
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        val pkg = event.packageName?.toString() ?: return
        if (!getSystemService(PowerManager::class.java).isInteractive) return
        if (pkg !in pulse.prefs.trackedApps) {
            if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && pkg !in launchers &&
                pkg != "com.android.systemui" && blockedByFocus(pulse.repo.categoryOf(pkg))
            ) return
            // Home or recents came to the front. Notification shade over a video does not count.
            if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && pkg in launchers) {
                handler.removeCallbacks(classifyLater)
                pendingPackage = null
                closeSession()
            }
            return
        }
        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                val name = event.className?.toString().orEmpty()
                if (name.startsWith(pkg) || name.endsWith("Activity")) windowClass = name
            }
            AccessibilityEvent.TYPE_VIEW_SCROLLED -> {
                // One swipe fires a burst of events; a pause of 600 ms starts the next item.
                val current = open
                val now = event.eventTime
                val pager = event.className?.toString().orEmpty().let {
                    it.contains("Pager") || it.contains("RecyclerView")
                }
                if (current?.detection?.countsItems == true && current.pkg == pkg && pager) {
                    if (now - lastScroll > 600) current.items++
                    lastScroll = now
                }
                return
            }
        }
        // Throttle: at most one screen inspection per 700 ms, even while events keep arriving.
        if (pendingPackage != pkg) {
            handler.removeCallbacks(classifyLater)
            pendingPackage = pkg
            handler.postDelayed(classifyLater, 700)
        }
    }

    private fun classifyNow() {
        val pkg = pendingPackage ?: return
        pendingPackage = null
        val root = rootInActiveWindow ?: return
        if (root.packageName?.toString() != pkg) return

        val ids = HashSet<String>()
        val tabs = HashSet<String>()
        val queue = ArrayDeque<AccessibilityNodeInfo>().apply { add(root) }
        var visited = 0
        while (queue.isNotEmpty() && visited++ < 400) {
            val node = queue.removeFirst()
            if (node.isVisibleToUser) {
                node.viewIdResourceName?.let { ids += it.substringAfter(":id/") }
                if (node.isSelected) node.contentDescription?.toString()?.take(20)?.let { tabs += it }
                for (i in 0 until node.childCount) node.getChild(i)?.let(queue::add)
            }
        }
        val inCall = audio.mode == AudioManager.MODE_IN_COMMUNICATION
        val detection = Classifier.classify(
            ScreenSnapshot(pkg, windowClass, ids, tabs, inCall), pulse.repo.categoryOf(pkg),
        )
        if (pulse.prefs.inspector) {
            pulse.prefs.inspectorDump = "$pkg\n$windowClass\n=> ${detection.subActivity}\n" + ids.sorted().joinToString("\n")
        }
        // A call is never interrupted.
        if (detection.category != Category.CALLS && blockedByFocus(detection.category)) return
        val now = System.currentTimeMillis()
        val current = open
        if (current == null || current.pkg != pkg || current.detection != detection) {
            closeSession()
            open = Open(pkg, detection, now)
            status.value = "${pulse.repo.label(pkg)}: ${detection.subActivity}"
        } else {
            current.lastSeen = now
        }
        sampleVolume()
    }

    private fun sampleVolume() {
        val current = open ?: return
        val call = audio.mode == AudioManager.MODE_IN_COMMUNICATION
        if (!call && !audio.isMusicActive) return
        val stream = if (call) AudioManager.STREAM_VOICE_CALL else AudioManager.STREAM_MUSIC
        val percent = audio.getStreamVolume(stream) * 100 / audio.getStreamMaxVolume(stream).coerceAtLeast(1)
        current.volumeSum += percent
        current.volumeSamples++
        current.volumePeak = maxOf(current.volumePeak, percent)
    }

    private fun closeSession() {
        val s = open ?: return
        open = null
        status.value = "Watching"
        val closedAt = System.currentTimeMillis()
        writes.trySend {
            // UsageStats knows exactly when the app left the screen, so trim the end to that.
            val end = if (Permissions.usage(this)) {
                pulse.repo.foreground(s.start - 3_600_000, closedAt)
                    .lastOrNull { it.packageName == s.pkg && it.startTime <= s.lastSeen && it.endTime >= s.start }
                    ?.endTime?.coerceIn(s.start, closedAt) ?: s.lastSeen
            } else {
                minOf(closedAt, s.lastSeen + 5 * 60_000)
            }
            if (end - s.start >= 1_000) {
                pulse.repo.dao.insertSessions(
                    listOf(
                        SessionEntity(
                            packageName = s.pkg, category = s.detection.category.name,
                            subActivity = s.detection.subActivity, startTime = s.start, endTime = end,
                            durationMs = end - s.start, scrollOrItemCount = s.items,
                            avgVolume = if (s.volumeSamples > 0) s.volumeSum / s.volumeSamples else -1,
                            peakVolume = s.volumePeak,
                        )
                    )
                )
                sideWork()
            }
        }
    }

    /** Nudges and widgets, at most once a minute. */
    private suspend fun sideWork() {
        val now = System.currentTimeMillis()
        if (now - lastSideWork < 60_000) return
        lastSideWork = now
        pulse.repo.importUsage()
        RefreshWorker.nudge(this)
        RefreshWorker.updateWidgets(this)
    }

    private fun onBattery(intent: Intent) {
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) * 100 /
            intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        val charging = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        if (level == lastLevel && charging == lastCharging) return
        lastLevel = level
        lastCharging = charging
        recordBattery(force = false)
    }

    private fun recordBattery(force: Boolean) {
        if (lastLevel < 0) return
        val row = BatteryEntity(
            time = System.currentTimeMillis(), level = lastLevel, charging = lastCharging,
            brightness = Settings.System.getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS, 0) * 100 / 255,
        )
        writes.trySend {
            pulse.repo.dao.insertBattery(row)
            if (!force) sideWork()
        }
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        closeSession()
        writes.close()
        runCatching { unregisterReceiver(receiver) }
        if (::audio.isInitialized) audio.unregisterAudioPlaybackCallback(playback)
        status.value = "Tracking off"
        super.onDestroy()
    }

    companion object {
        val status = MutableStateFlow("Tracking off")
    }
}
