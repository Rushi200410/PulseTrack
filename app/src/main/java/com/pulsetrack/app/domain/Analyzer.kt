package com.pulsetrack.app.domain

data class Task(
    val title: String,
    val targetPackage: String? = null,
    val limitCategory: Category? = null,
    val targetMinutes: Int = 0,
)

data class Insights(val habits: List<String>, val tasks: List<Task>, val score: Int)

object Analyzer {
    /**
     * Combines the baseline (UsageStats) with the detailed (accessibility) segments without
     * counting any minute twice: detail wins, and baseline only fills the gaps.
     */
    fun merge(baseline: List<Segment>, detail: List<Segment>): List<Segment> {
        val result = detail.filter { it.duration > 0 }.toMutableList()
        val byPackage = result.groupBy { it.packageName }
        for (base in baseline) {
            var cursor = base.start
            for (d in byPackage[base.packageName].orEmpty().sortedBy { it.start }) {
                if (d.end <= cursor || d.start >= base.end) continue
                if (d.start > cursor) result += base.copy(start = cursor, end = d.start)
                cursor = maxOf(cursor, d.end)
            }
            if (cursor < base.end) result += base.copy(start = cursor)
        }
        return result.sortedBy { it.start }
    }

    /** Cuts segments so they lie inside [from, to). */
    fun clip(segments: List<Segment>, from: Long, to: Long): List<Segment> = segments.mapNotNull {
        val start = maxOf(it.start, from)
        val end = minOf(it.end, to)
        if (end <= start) null
        // Items belong to the day the segment started in, so they are not counted twice.
        else it.copy(start = start, end = end, items = if (it.start >= from) it.items else 0)
    }

    fun byCategory(segments: List<Segment>): Map<Category, Long> =
        segments.groupBy { it.category }.mapValues { e -> e.value.sumOf { it.duration } }
            .toList().sortedByDescending { it.second }.toMap()

    fun itemCount(segments: List<Segment>, subActivity: String): Int =
        segments.filter { it.subActivity == subActivity }.sumOf { it.items }

    /** Time-weighted average and peak volume in percent; -1 when nothing was sampled. */
    fun volume(segments: List<Segment>): Pair<Int, Int> {
        val sampled = segments.filter { it.avgVolume >= 0 && it.duration > 0 }
        if (sampled.isEmpty()) return -1 to -1
        val avg = sampled.sumOf { it.avgVolume * it.duration } / sampled.sumOf { it.duration }
        return avg.toInt() to sampled.maxOf { it.peakVolume }
    }

    /**
     * @param today segments for today
     * @param history segments from previous days (used to find habits)
     * @param hourOf converts a timestamp to local hour 0-23
     * @param dayOf converts a timestamp to a local day number
     */
    fun insights(
        today: List<Segment>,
        history: List<Segment>,
        hourOf: (Long) -> Int,
        dayOf: (Long) -> Long,
        learningPackage: String?,
    ): Insights {
        val habits = mutableListOf<String>()
        val tasks = mutableListOf<Task>()
        val all = history + today

        val distracting = setOf(Category.SHORT_VIDEO, Category.SOCIAL, Category.GAMING)
        val perHour = all.filter { it.category in distracting }
            .groupBy { hourOf(it.start) }.mapValues { e -> e.value.sumOf { it.duration } }
        perHour.maxByOrNull { it.value }?.takeIf { it.value > 10 * 60_000 }?.let {
            habits += "Your peak distraction hour starts around ${it.key}:00."
            tasks += Task("No social apps from ${it.key}:00 to ${(it.key + 1) % 24}:00")
        }

        // A habit = the same activity in the same hour on 3 or more different days.
        all.filter { it.subActivity != "App" }
            .groupBy { it.subActivity to hourOf(it.start) }
            .mapValues { e -> e.value.map { dayOf(it.start) }.distinct().size }
            .filter { it.value >= 3 }
            .entries.sortedByDescending { it.value }.take(3)
            .forEach { habits += "You often use ${it.key.first} around ${it.key.second}:00 (${it.value} days)." }

        val totals = byCategory(today)
        val shortMs = totals[Category.SHORT_VIDEO] ?: 0
        if (shortMs > 0) habits += "You spent ${formatDuration(shortMs)} on short videos today."

        // Base targets on the daily average so they are achievable: 20% below usual.
        val days = history.map { dayOf(it.start) }.distinct().size
        for (cat in listOf(Category.SHORT_VIDEO, Category.SOCIAL, Category.GAMING)) {
            val usual = if (days > 0) (byCategory(history)[cat] ?: 0) / days else totals[cat] ?: 0
            if (usual > 20 * 60_000) {
                val target = (usual * 8 / 10 / 60_000).toInt().coerceAtLeast(15)
                tasks += Task("Keep ${cat.label} under $target min", limitCategory = cat, targetMinutes = target)
            }
        }
        if (learningPackage != null) {
            tasks += Task("Open your learning app for 20 min", targetPackage = learningPackage, targetMinutes = 20)
        }
        if (tasks.isEmpty()) tasks += Task("Take a 10 minute screen-free break")

        val penalty = (shortMs / 60_000) / 2 + ((totals[Category.SOCIAL] ?: 0) / 60_000) / 4 +
            ((totals[Category.GAMING] ?: 0) / 60_000) / 4
        return Insights(habits, tasks, (100 - penalty).toInt().coerceIn(0, 100))
    }
}
