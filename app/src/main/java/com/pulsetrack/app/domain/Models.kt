package com.pulsetrack.app.domain

/** Built-in categories plus any the user creates. `name` is the stable ID stored in the database. */
data class Category(val name: String, val label: String, val drainWeight: Double) {
    val ordinal: Int get() = entries.indexOf(this)

    companion object {
        val SOCIAL = Category("SOCIAL", "Social Media", 1.2)
        val SHORT_VIDEO = Category("SHORT_VIDEO", "Short-Form Video", 1.5)
        val LONG_VIDEO = Category("LONG_VIDEO", "Long-Form Video", 1.4)
        val MESSAGING = Category("MESSAGING", "Messaging", 0.9)
        val CALLS = Category("CALLS", "Calls", 1.3)
        val GAMING = Category("GAMING", "Gaming", 1.8)
        val LEARNING = Category("LEARNING", "Learning/Productivity", 1.0)
        val OTHER = Category("OTHER", "Browser/Other", 1.0)

        private val builtIn = listOf(SOCIAL, SHORT_VIDEO, LONG_VIDEO, MESSAGING, CALLS, GAMING, LEARNING, OTHER)

        @Volatile
        var custom: List<Category> = emptyList()

        val entries: List<Category> get() = builtIn + custom

        fun named(label: String) = Category("CUSTOM_$label", label, 1.0)
        fun find(name: String?): Category? = entries.firstOrNull { it.name == name }
        fun from(name: String?): Category = find(name) ?: OTHER
    }
}

/** A stretch of time spent in one app. Times are epoch milliseconds. */
data class Segment(
    val packageName: String,
    val category: Category,
    val subActivity: String,
    val start: Long,
    val end: Long,
    val items: Int = 0,
    val avgVolume: Int = -1,
    val peakVolume: Int = -1,
) {
    val duration: Long get() = (end - start).coerceAtLeast(0)
}

data class BatteryPoint(val time: Long, val level: Int, val charging: Boolean)

fun formatDuration(ms: Long): String {
    val minutes = ms / 60_000
    return if (minutes >= 60) "${minutes / 60}h ${minutes % 60}m" else "${minutes}m"
}
