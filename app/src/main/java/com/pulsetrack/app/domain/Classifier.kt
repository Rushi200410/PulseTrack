package com.pulsetrack.app.domain

/** What the accessibility service saw. Only view IDs and tab names, never message text. */
data class ScreenSnapshot(
    val packageName: String,
    val windowClass: String,
    val viewIds: Set<String>,
    val selectedTabs: Set<String>,
    val inCall: Boolean,
)

data class Detection(val subActivity: String, val category: Category, val countsItems: Boolean = false)

/**
 * ALL app-specific detection rules live here. Instagram, YouTube etc. rename their view IDs in
 * updates, so if something is detected wrongly, use Settings > Screen ID inspector and edit this file.
 */
object Classifier {
    const val INSTAGRAM = "com.instagram.android"
    const val YOUTUBE = "com.google.android.youtube"
    const val WHATSAPP = "com.whatsapp"
    const val SNAPCHAT = "com.snapchat.android"

    val DEFAULT_TRACKED = setOf(INSTAGRAM, YOUTUBE, WHATSAPP, SNAPCHAT)

    fun classify(s: ScreenSnapshot, fallback: Category): Detection {
        val callScreen = s.windowClass.contains("voip", true) || s.windowClass.contains("call", true) &&
            !s.windowClass.contains("callback", true)
        if (s.inCall || callScreen) return Detection("Call", Category.CALLS)
        return when (s.packageName) {
            INSTAGRAM -> instagram(s)
            YOUTUBE -> youtube(s)
            WHATSAPP -> whatsapp(s)
            SNAPCHAT -> snapchat(s)
            else -> Detection("App", fallback)
        }
    }

    private fun ScreenSnapshot.has(vararg parts: String) =
        viewIds.any { id -> parts.any { id.contains(it) } }

    private fun ScreenSnapshot.tab(name: String) = selectedTabs.any { it.startsWith(name, true) }

    private fun instagram(s: ScreenSnapshot) = when {
        s.has("clips_viewer", "clips_video_container") -> Detection("Reels", Category.SHORT_VIDEO, true)
        // Instagram's internal name for Stories is "reel_viewer"
        s.has("reel_viewer") -> Detection("Stories", Category.SOCIAL, true)
        s.has("direct_thread", "row_thread_composer", "direct_inbox", "inbox_refreshable") ->
            Detection("DMs", Category.MESSAGING)
        s.tab("Search") || s.has("explore_action_bar") -> Detection("Explore", Category.SOCIAL)
        else -> Detection("Feed", Category.SOCIAL)
    }

    private fun youtube(s: ScreenSnapshot) = when {
        s.has("reel_recycler", "reel_player", "reel_watch") -> Detection("Shorts", Category.SHORT_VIDEO, true)
        s.has("watch_player", "watch_while_layout_player", "player_view", "watch_panel") ->
            Detection("Long Video", Category.LONG_VIDEO)
        s.has("search_edit_text", "search_query") -> Detection("Search", Category.OTHER)
        else -> Detection("Browse", Category.OTHER)
    }

    private fun whatsapp(s: ScreenSnapshot) = when {
        s.windowClass.contains("Status", true) || s.has("status_playback") ||
            s.tab("Updates") || s.tab("Status") -> Detection("Status", Category.SOCIAL)
        else -> Detection("Chats", Category.MESSAGING)
    }

    private fun snapchat(s: ScreenSnapshot) = when {
        s.tab("Spotlight") || s.has("spotlight") -> Detection("Spotlight", Category.SHORT_VIDEO, true)
        s.tab("Stories") -> Detection("Stories", Category.SOCIAL)
        else -> Detection("Chats/Snaps", Category.MESSAGING)
    }
}
