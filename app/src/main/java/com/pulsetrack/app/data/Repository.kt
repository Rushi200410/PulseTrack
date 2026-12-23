package com.pulsetrack.app.data

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import com.pulsetrack.app.domain.*
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.withContext

data class DayReport(
    val day: Long = 0,
    val segments: List<Segment> = emptyList(),
    val bluetooth: List<BtEntity> = emptyList(),
    val drain: DrainReport = DrainReport(emptyMap(), emptyMap(), 0.0),
    val brightness: Int = 0,
) {
    val total get() = segments.sumOf { it.duration }
    val categories get() = Analyzer.byCategory(segments)
    val reels get() = Analyzer.itemCount(segments, "Reels")
    val shorts get() = Analyzer.itemCount(segments, "Shorts")
    val volume get() = Analyzer.volume(segments)
}

class Repository(private val context: Context, val dao: PulseDao, val prefs: Prefs) {
    private val labels = ConcurrentHashMap<String, String>()
    private val categories = ConcurrentHashMap<String, Category>()
    private val zone get() = ZoneId.systemDefault()

    fun today(): Long = LocalDate.now().toEpochDay()
    fun startOf(day: Long): Long = LocalDate.ofEpochDay(day).atStartOfDay(zone).toInstant().toEpochMilli()
    fun hourOf(time: Long) = Instant.ofEpochMilli(time).atZone(zone).hour
    fun dayOf(time: Long) = Instant.ofEpochMilli(time).atZone(zone).toLocalDate().toEpochDay()

    fun label(pkg: String): String = labels.getOrPut(pkg) {
        runCatching {
            val pm = context.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        }.getOrDefault(pkg.substringAfterLast('.'))
    }

    fun categoryOf(pkg: String): Category = prefs.categoryOverride(pkg) ?: categories.getOrPut(pkg) {
        val info = runCatching { context.packageManager.getApplicationInfo(pkg, 0) }.getOrNull()
        when {
            pkg == Classifier.INSTAGRAM || pkg == Classifier.SNAPCHAT -> Category.SOCIAL
            pkg == Classifier.WHATSAPP -> Category.MESSAGING
            pkg == Classifier.YOUTUBE -> Category.LONG_VIDEO
            info?.category == ApplicationInfo.CATEGORY_GAME -> Category.GAMING
            info?.category == ApplicationInfo.CATEGORY_SOCIAL -> Category.SOCIAL
            info?.category == ApplicationInfo.CATEGORY_VIDEO -> Category.LONG_VIDEO
            info?.category == ApplicationInfo.CATEGORY_PRODUCTIVITY -> Category.LEARNING
            else -> Category.OTHER
        }
    }

    fun launcherPackages(): Set<String> = context.packageManager
        .queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
        .map { it.activityInfo.packageName }.toSet()

    fun installedApps(): List<String> = context.packageManager
        .queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        .map { it.activityInfo.packageName }.distinct()
        .filter { it != context.packageName }
        .sortedBy { label(it).lowercase() }

    /** Foreground intervals between two times, built from UsageStats events. */
    fun foreground(from: Long, to: Long): List<UsageEntity> {
        val manager = context.getSystemService(UsageStatsManager::class.java)
        val events = manager.queryEvents(from, to) ?: return emptyList()
        val event = UsageEvents.Event()
        val open = mutableMapOf<String, Long>()
        val result = mutableListOf<UsageEntity>()
        val skip = launcherPackages() + context.packageName + "com.android.systemui"
        fun close(pkg: String, at: Long) {
            val start = open.remove(pkg) ?: return
            if (at > start && pkg !in skip) result += UsageEntity(pkg, start, at)
        }
        while (events.getNextEvent(event)) {
            when (event.eventType) {
                UsageEvents.Event.ACTIVITY_RESUMED -> {
                    // Only one app counts as foreground at a time (split screen is not split up).
                    open.keys.filter { it != event.packageName }.forEach { close(it, event.timeStamp) }
                    open.putIfAbsent(event.packageName, event.timeStamp)
                }
                UsageEvents.Event.ACTIVITY_PAUSED -> close(event.packageName, event.timeStamp)
                UsageEvents.Event.SCREEN_NON_INTERACTIVE, UsageEvents.Event.DEVICE_SHUTDOWN ->
                    open.keys.toList().forEach { close(it, event.timeStamp) }
            }
        }
        open.keys.toList().forEach { close(it, minOf(to, System.currentTimeMillis())) }
        return result
    }

    /** Rebuilds the baseline for yesterday and today. Safe to run any number of times. */
    suspend fun importUsage() = withContext(Dispatchers.IO) {
        if (!com.pulsetrack.app.util.Permissions.usage(context)) return@withContext
        val from = startOf(today() - 1)
        val now = System.currentTimeMillis()
        // Start earlier so an app already open at midnight is included.
        val rows = foreground(from - 6 * 3_600_000, now).filter { it.endTime > from }
            .map { it.copy(startTime = maxOf(it.startTime, from)) }
        if (rows.isNotEmpty()) dao.replaceUsage(from, now, rows)
    }

    suspend fun applyRetention() {
        val days = prefs.retentionDays
        if (days > 0) dao.prune(startOf(today() - days), today() - days)
    }

    /** Deletes recorded history. Settings and the API key stay. */
    suspend fun deleteHistory() = dao.prune(Long.MAX_VALUE, Long.MAX_VALUE)

    /** Raw merged segments for a range of days, both ends inclusive. */
    fun segments(fromDay: Long, toDay: Long): Flow<List<Segment>> {
        val from = startOf(fromDay)
        val to = startOf(toDay + 1)
        return combine(dao.usage(from, to), dao.sessions(from, to)) { usage, sessions ->
            val baseline = usage.map {
                Segment(it.packageName, categoryOf(it.packageName), "App", it.startTime, it.endTime)
            }
            val detail = sessions.map {
                Segment(
                    it.packageName, Category.from(it.category), it.subActivity, it.startTime, it.endTime,
                    it.scrollOrItemCount, it.avgVolume, it.peakVolume,
                )
            }
            Analyzer.clip(Analyzer.merge(baseline, detail), from, to)
        }.flowOn(Dispatchers.Default)
    }

    fun dayReport(day: Long): Flow<DayReport> {
        val from = startOf(day)
        val to = startOf(day + 1)
        return combine(segments(day, day), dao.bluetooth(from, to), dao.battery(from, to)) { seg, bt, battery ->
            DayReport(
                day, seg, bt,
                Drain.estimate(battery.map { BatteryPoint(it.time, it.level, it.charging) }, seg),
                battery.map { it.brightness }.average().takeIf { !it.isNaN() }?.toInt() ?: 0,
            )
        }
    }

    suspend fun insights(): Insights {
        val day = today()
        val today = segments(day, day).first()
        val history = segments(day - 7, day - 1).first()
        val learning = installedApps().firstOrNull { categoryOf(it) == Category.LEARNING }
        return Analyzer.insights(today, history, ::hourOf, ::dayOf, learning)
    }

    suspend fun generateTasks() {
        val day = today()
        dao.insertTasks(insights().tasks.map {
            TaskEntity(
                day = day, title = it.title, source = "Habit", targetPackage = it.targetPackage,
                category = it.limitCategory?.name, targetMinutes = it.targetMinutes,
            )
        })
    }
}
