package com.pulsetrack.app

import com.pulsetrack.app.domain.*
import org.junit.Assert.assertEquals
import org.junit.Test

class LogicTest {
    private fun seg(start: Long, end: Long, sub: String = "App", cat: Category = Category.SOCIAL) =
        Segment("p", cat, sub, start, end)

    @Test fun mergeNeverCountsTimeTwice() {
        val merged = Analyzer.merge(listOf(seg(0, 100)), listOf(seg(10, 30, "Reels"), seg(50, 120, "DMs")))
        assertEquals(120L, merged.sumOf { it.duration })
        assertEquals(30L, merged.filter { it.subActivity == "App" }.sumOf { it.duration })
    }

    @Test fun clipCutsAtDayBoundary() {
        assertEquals(40L, Analyzer.clip(listOf(seg(0, 100)), 60, 200).single().duration)
    }

    @Test fun drainAddsUpToTheObservedDrop() {
        val report = Drain.estimate(
            listOf(BatteryPoint(0, 80, false), BatteryPoint(1000, 70, false)), listOf(seg(0, 500)),
        )
        assertEquals(10.0, report.byPackage.values.sum() + report.idle, 0.001)
    }

    @Test fun chargingIsIgnored() {
        val report = Drain.estimate(listOf(BatteryPoint(0, 80, true), BatteryPoint(1000, 70, true)), listOf(seg(0, 500)))
        assertEquals(0.0, report.idle, 0.0)
    }

    private fun detect(pkg: String, vararg ids: String) =
        Classifier.classify(ScreenSnapshot(pkg, "", ids.toSet(), emptySet(), false), Category.OTHER).subActivity

    @Test fun detectsShortFormAndStories() {
        assertEquals("Reels", detect(Classifier.INSTAGRAM, "clips_viewer_view_pager"))
        assertEquals("Stories", detect(Classifier.INSTAGRAM, "reel_viewer_root"))
        assertEquals("Shorts", detect(Classifier.YOUTUBE, "reel_recycler"))
        assertEquals("Long Video", detect(Classifier.YOUTUBE, "watch_player"))
    }

    @Test fun customCategoriesCanBeFoundAndUnknownOnesFallBack() {
        Category.custom = listOf(Category.named("Music"))
        assertEquals("Music", Category.from("CUSTOM_Music").label)
        Category.custom = emptyList()
        assertEquals(Category.OTHER, Category.from("CUSTOM_Music"))
    }

    @Test fun formatsDurations() = assertEquals("1h 5m", formatDuration(3_900_000))
}
