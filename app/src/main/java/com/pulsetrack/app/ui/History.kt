package com.pulsetrack.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pulsetrack.app.domain.Analyzer
import com.pulsetrack.app.domain.Category
import com.pulsetrack.app.domain.formatDuration
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** Report tab: any past day, or the 7 days ending on that day. */
@Composable
fun History(vm: MainViewModel) {
    var weekly by rememberSaveable { mutableStateOf(false) }
    val day by vm.selectedDay.collectAsStateWithLifecycle()
    Column {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton({ vm.moveDay(-1) }) { Text("‹") }
            Text(LocalDate.ofEpochDay(day).format(DateTimeFormatter.ofPattern("EEE, d MMM")))
            TextButton({ vm.moveDay(1) }, enabled = day < vm.repo.today()) { Text("›") }
            Spacer(Modifier.weight(1f))
            FilterChip(!weekly, { weekly = false }, { Text("Day") })
            Spacer(Modifier.width(6.dp))
            FilterChip(weekly, { weekly = true }, { Text("Week") })
        }
        if (weekly) Week(vm, day) else Report(vm)
    }
}

@Composable
private fun Week(vm: MainViewModel, last: Long) {
    // 14 days: the week shown, and the one before it for comparison.
    val flow = remember(last) { vm.repo.segments(last - 13, last) }
    val segments by flow.collectAsStateWithLifecycle(emptyList())
    val repo = vm.repo
    val thisWeek = Analyzer.clip(segments, repo.startOf(last - 6), repo.startOf(last + 1))
    val before = Analyzer.clip(segments, repo.startOf(last - 13), repo.startOf(last - 6))
    val days = (last - 6..last).toList()
    val perDay = days.map { d -> Analyzer.clip(thisWeek, repo.startOf(d), repo.startOf(d + 1)).sumOf { it.duration } }
    val total = perDay.sum()
    val previous = before.sumOf { it.duration }
    val totals: Map<Category, Long> = Analyzer.byCategory(thisWeek)
    Page {
        item {
            GlassCard {
                Title("7 days: ${formatDuration(total)}")
                Muted("Daily average over days with data: ${formatDuration(total / perDay.count { it > 0 }.coerceAtLeast(1))}")
                if (previous > 0) Muted("${if (total >= previous) "Up" else "Down"} ${kotlin.math.abs(total - previous) * 100 / previous}% on the week before")
                Bars(perDay, days.map { LocalDate.ofEpochDay(it).dayOfWeek.name.take(2) })
            }
        }
        item {
            GlassCard {
                Title("By category")
                totals.forEach { (c, ms) -> Text("${c.label}: ${formatDuration(ms)}", color = c.color()) }
                Muted("Reels ${Analyzer.itemCount(thisWeek, "Reels")} · Shorts ${Analyzer.itemCount(thisWeek, "Shorts")}")
            }
        }
    }
}
