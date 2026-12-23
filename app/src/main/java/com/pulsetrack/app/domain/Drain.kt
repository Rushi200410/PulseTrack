package com.pulsetrack.app.domain

data class DrainReport(val byPackage: Map<String, Double>, val byCategory: Map<Category, Double>, val idle: Double)

/**
 * ESTIMATE only. Every observed battery percentage drop is shared between the apps that were
 * on screen during that interval, weighted by duration and by how heavy the category usually is.
 */
object Drain {
    private const val IDLE_WEIGHT = 0.1

    fun estimate(points: List<BatteryPoint>, segments: List<Segment>): DrainReport {
        val apps = mutableMapOf<String, Double>()
        val cats = mutableMapOf<Category, Double>()
        var idle = 0.0
        for ((a, b) in points.sortedBy { it.time }.zipWithNext()) {
            val drop = a.level - b.level
            if (drop <= 0 || a.charging || b.time <= a.time) continue
            val active = segments.mapNotNull { s ->
                val overlap = minOf(s.end, b.time) - maxOf(s.start, a.time)
                if (overlap > 0) Triple(s, overlap, overlap * s.category.drainWeight) else null
            }
            val idleWeight = (b.time - a.time - active.sumOf { it.second }).coerceAtLeast(0) * IDLE_WEIGHT
            val total = active.sumOf { it.third } + idleWeight
            if (total <= 0) continue
            for ((s, _, weight) in active) {
                val share = drop * weight / total
                apps.merge(s.packageName, share, Double::plus)
                cats.merge(s.category, share, Double::plus)
            }
            idle += drop * idleWeight / total
        }
        return DrainReport(
            apps.toList().sortedByDescending { it.second }.toMap(),
            cats.toList().sortedByDescending { it.second }.toMap(),
            idle,
        )
    }
}
