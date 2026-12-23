package com.pulsetrack.app.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pulsetrack.app.domain.Analyzer
import com.pulsetrack.app.domain.Category
import com.pulsetrack.app.domain.formatDuration
import com.pulsetrack.app.tracking.PulseAccessibilityService
import java.text.DateFormat
import java.util.Date

private fun time(ms: Long) = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(ms))

fun Context.open(intent: Intent) {
    // Some settings screens differ between Android builds; fall back to the main settings page.
    runCatching { startActivity(intent) }.onFailure { startActivity(Intent(Settings.ACTION_SETTINGS)) }
}

fun appInfo(pkg: String) = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg"))

@Composable
fun Page(content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit) = LazyColumn(
    Modifier.fillMaxSize().padding(horizontal = 16.dp),
    contentPadding = PaddingValues(vertical = 16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
    content = content,
)

@Composable
fun Dashboard(vm: MainViewModel) {
    val report by vm.report.collectAsStateWithLifecycle()
    val status by PulseAccessibilityService.status.collectAsStateWithLifecycle()
    val score by vm.score.collectAsStateWithLifecycle()
    val (avg, peak) = report.volume
    val device = report.bluetooth.lastOrNull { it.endTime == null }
    Page {
        item { ArcHero(formatDuration(report.total), "screen time today", report.total / (8 * 3_600_000f)) }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SuggestionChip({}, { Text(status) })
                SuggestionChip({}, { Text(device?.name ?: "No Bluetooth") })
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                listOf("Reels" to report.reels, "Shorts" to report.shorts).forEach { (name, count) ->
                    Box(Modifier.weight(1f)) {
                        GlassCard {
                            Text("$count", style = MaterialTheme.typography.headlineMedium)
                            val ms = report.segments.filter { it.subActivity == name }.sumOf { it.duration }
                            Muted("$name · ${formatDuration(ms)}")
                        }
                    }
                }
            }
        }
        item {
            GlassCard {
                Title("Categories")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Donut(report.categories)
                    Column(Modifier.padding(start = 12.dp)) {
                        report.categories.forEach { (c, ms) ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(8.dp).background(c.color(), CircleShape))
                                Text("  ${c.label}  ${formatDuration(ms)}", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        if (report.total == 0L) Muted("No data yet. Grant permissions in Setup.")
                    }
                }
            }
        }
        item {
            GlassCard {
                Title("Focus score $score/100")
                Muted(if (avg < 0) "Volume: no playback sampled yet" else "Media volume: average $avg%, peak $peak%")
            }
        }
    }
}

@Composable
fun Report(vm: MainViewModel) {
    val report by vm.selectedReport.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var expanded by rememberSaveable { mutableStateOf("") }
    val (avg, peak) = report.volume
    Page {
        item { Title("Categories (tap to expand)") }
        items(report.categories.toList()) { (category, ms) ->
            GlassCard(onClick = { expanded = if (expanded == category.name) "" else category.name }) {
                Text("${category.label}  ·  ${formatDuration(ms)}")
                if (expanded == category.name) {
                    report.segments.filter { it.category == category }
                        .groupBy { it.packageName to it.subActivity }
                        .forEach { (key, list) ->
                            val items = list.sumOf { it.items }
                            Muted(
                                "${vm.repo.label(key.first)} · ${key.second} · ${formatDuration(list.sumOf { it.duration })}" +
                                    if (items > 0) " · $items items" else ""
                            )
                        }
                }
            }
        }
        item {
            GlassCard {
                Title("Audio")
                Muted(if (avg < 0) "No playback sampled" else "Average $avg% · Peak $peak%")
            }
        }
        item {
            GlassCard {
                Title("Bluetooth log")
                if (report.bluetooth.isEmpty()) Muted("No connections recorded today")
                report.bluetooth.forEach { bt ->
                    val start = maxOf(bt.startTime, vm.repo.startOf(report.day))
                    val end = minOf(bt.endTime ?: System.currentTimeMillis(), vm.repo.startOf(report.day + 1))
                    val apps = Analyzer.clip(report.segments, start, end).groupBy { it.packageName }
                        .mapValues { e -> e.value.sumOf { it.duration } }.entries.sortedByDescending { it.value }.take(3)
                    Text("${bt.name} (${bt.type})")
                    Muted("${time(start)} to ${if (bt.endTime == null) "now" else time(end)} · ${formatDuration(end - start)}")
                    if (apps.isNotEmpty()) Muted("Used: " + apps.joinToString { "${vm.repo.label(it.key)} ${formatDuration(it.value)}" })
                }
            }
        }
        item {
            GlassCard {
                Title("Estimated battery drain")
                Muted("An estimate from battery level changes, not a system measurement.")
                report.drain.byCategory.forEach { (c, p) -> Text("${c.label}: ${"%.1f".format(p)}%") }
                Muted("Idle / background: ${"%.1f".format(report.drain.idle)}%")
                report.drain.byPackage.entries.take(5).forEach { (pkg, percent) ->
                    TextButton({ context.open(appInfo(pkg)) }) { Text("${vm.repo.label(pkg)} ${"%.1f".format(percent)}% · App info") }
                }
            }
        }
        item {
            val tips = buildList {
                report.drain.byPackage.keys.firstOrNull()?.let { add("Top drainer: ${vm.repo.label(it)}. Restrict its background use.") }
                if (report.brightness > 60) add("Brightness averaged ${report.brightness}%. Lowering it saves power.")
                if (avg > 70) add("Volume averaged $avg%. Turning it down protects your hearing.")
                if (report.reels + report.shorts > 50) add("${report.reels + report.shorts} short videos today. Set a limit in Settings.")
                if (report.bluetooth.sumOf { (it.endTime ?: System.currentTimeMillis()) - it.startTime } > 3 * 3_600_000) add("Long Bluetooth use today. Disconnect idle devices.")
                if ((report.categories[Category.GAMING] ?: 0) > 3_600_000) add("Over an hour of games. Try battery saver while playing.")
            }
            GlassCard {
                Title("Optimization tips")
                if (tips.isEmpty()) Muted("Nothing stands out yet.") else tips.forEach { Text("• $it") }
                TextButton({ context.open(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }) { Text("Battery optimization settings") }
            }
        }
        item { Title("Timeline") }
        items(report.segments.filter { it.duration >= 5_000 }.reversed()) {
            Row {
                Text(time(it.start), Modifier.width(84.dp), color = it.category.color())
                Column {
                    Text("${vm.repo.label(it.packageName)} · ${it.subActivity}")
                    Muted(formatDuration(it.duration))
                }
            }
        }
    }
}

@Composable
private fun FocusCard(vm: MainViewModel) {
    var until by remember { mutableLongStateOf(vm.prefs.focusUntil) }
    var blocked by remember { mutableStateOf(vm.prefs.focusCategories) }
    val active = System.currentTimeMillis() < until
    GlassCard {
        Title("Focus mode")
        Muted(if (active) "Blocking until ${time(until)}" else "Sends you to the home screen when you open these. Needs the accessibility service.")
        Category.entries.filter { it != Category.CALLS }.forEach { c ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(c.name in blocked, { on ->
                    blocked = if (on) blocked + c.name else blocked - c.name
                    vm.prefs.focusCategories = blocked
                }, enabled = !active)
                Text(c.label)
            }
        }
        Row {
            fun set(minutes: Int) {
                until = if (minutes == 0) 0 else System.currentTimeMillis() + minutes * 60_000L
                vm.prefs.focusUntil = until
            }
            if (active) TextButton({ set(0) }) { Text("Stop") }
            else listOf(25, 50, 90).forEach { m -> TextButton({ set(m) }) { Text("$m min") } }
        }
    }
}

@Composable
fun Coach(vm: MainViewModel) {
    val tasks by vm.tasks.collectAsStateWithLifecycle()
    val habits by vm.habits.collectAsStateWithLifecycle()
    val coaching by vm.coaching.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    var text by rememberSaveable { mutableStateOf("") }
    val context = LocalContext.current
    Page {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(text, { text = it }, Modifier.weight(1f), label = { Text("New task") }, singleLine = true)
                TextButton({ vm.addTask(text); text = "" }) { Text("Add") }
            }
        }
        item { FocusCard(vm) }
        items(tasks, key = { it.id }) { task ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(task.done, { vm.toggle(task.id) })
                Column(Modifier.weight(1f)) {
                    Text(task.title, textDecoration = if (task.done) TextDecoration.LineThrough else null)
                    Muted(task.source)
                }
                task.targetPackage?.let { context.packageManager.getLaunchIntentForPackage(it) }?.let {
                    TextButton({ context.open(it) }) { Text("Open") }
                }
                TextButton({ vm.delete(task.id) }) { Text("✕") }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({ vm.analyzeLocal() }, enabled = !busy) { Text("Analyze on device") }
                OutlinedButton({ vm.analyzeAi() }, enabled = !busy) { Text("AI report") }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        item {
            GlassCard {
                Title("Habit insights")
                if (habits.isEmpty()) Muted("Habits appear after a few days of data.") else habits.forEach { Text("• $it") }
            }
        }
        if (coaching.isNotBlank()) item { GlassCard { Title("AI coaching report"); Text(coaching) } }
    }
}
