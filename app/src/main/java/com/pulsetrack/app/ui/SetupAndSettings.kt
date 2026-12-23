package com.pulsetrack.app.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pulsetrack.app.BuildConfig
import com.pulsetrack.app.domain.Category
import com.pulsetrack.app.tracking.BT_TYPES
import com.pulsetrack.app.tracking.Bluetooth
import com.pulsetrack.app.util.Permissions

@Composable
fun Setup(vm: MainViewModel) {
    val context = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    // Re-check every time the user comes back from a settings screen.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { tick++ }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        tick++
        Bluetooth.syncConnected(context)
    }
    val pkg = Uri.parse("package:${context.packageName}")

    data class Step(val name: String, val why: String, val ok: Boolean, val grant: () -> Unit)
    val steps = remember(tick) {
        listOf(
            Step("Usage access", "Screen time per app", Permissions.usage(context)) {
                context.open(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
            },
            Step("Accessibility service", "Detects Reels, Shorts, chats and calls on screen. Only view IDs are read; message text is not saved.", Permissions.accessibility(context)) {
                context.open(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            },
            Step("Restricted settings", "Only if the accessibility switch is greyed out: open App info, tap ⋮, Allow restricted settings", Permissions.accessibility(context)) {
                context.open(appInfo(context.packageName))
            },
            Step("Notifications", "Gentle limit nudges", Permissions.notifications(context)) {
                ask.launch(Manifest.permission.POST_NOTIFICATIONS)
            },
            Step("Bluetooth", "Connected device log", Permissions.bluetooth(context)) {
                ask.launch(Manifest.permission.BLUETOOTH_CONNECT)
            },
            Step("Battery exemption", "Stops Android delaying background updates", Permissions.battery(context)) {
                context.open(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkg))
            },
        )
    }
    Page {
        item { Title("Setup & permissions") }
        items(steps) { step ->
            GlassCard {
                Text((if (step.ok) "✅ " else "⬜ ") + step.name)
                Muted(step.why)
                if (!step.ok) TextButton(step.grant) { Text("Open") }
            }
        }
    }
}

@Composable
private fun Choice(current: String, options: List<String>, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton({ open = true }) { Text(current.ifBlank { "Choose" } + " ▾") }
        DropdownMenu(open, { open = false }) {
            options.forEach { DropdownMenuItem({ Text(it) }, { open = false; onPick(it) }) }
        }
    }
}

@Composable
fun SettingsScreen(vm: MainViewModel) {
    val prefs = vm.prefs
    val context = LocalContext.current
    val models by vm.models.collectAsStateWithLifecycle()
    val report by vm.report.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    var version by remember { mutableIntStateOf(0) }
    var provider by rememberSaveable { mutableStateOf(prefs.provider) }
    var key by remember { mutableStateOf("") }
    var model by rememberSaveable { mutableStateOf(prefs.model) }
    var url by rememberSaveable { mutableStateOf(prefs.baseUrl) }
    var search by rememberSaveable { mutableStateOf("") }
    val apps = remember { vm.repo.installedApps() }
    val csv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { it?.let { uri -> vm.export(uri, true) } }
    val json = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { it?.let { uri -> vm.export(uri, false) } }

    fun save() {
        prefs.provider = provider
        prefs.model = model
        prefs.baseUrl = url
        if (key.isNotBlank()) { prefs.apiKey = key; key = "" }
        version++
    }

    Page {
        item {
            GlassCard {
                Title("AI coach (your own key)")
                Choice(provider, listOf("Gemini", "Groq", "OpenAI-compatible")) {
                    if (it != provider) {
                        // Never send one provider's key to another.
                        prefs.apiKey = ""
                        model = ""
                        vm.models.value = emptyList()
                    }
                    provider = it
                    save()
                }
                if (provider == "OpenAI-compatible") OutlinedTextField(url, {
                    if (it != url) prefs.apiKey = ""
                    url = it
                }, label = { Text("Base URL (https)") })
                val saved = remember(version, provider, url) { prefs.apiKey.isNotBlank() }
                OutlinedTextField(
                    key, { key = it }, visualTransformation = PasswordVisualTransformation(),
                    label = { Text(if (saved) "Key saved. Paste to replace" else "API key") }, singleLine = true,
                )
                Button({ save(); vm.testConnection() }, enabled = !busy) { Text("Save & test connection") }
                if (models.isNotEmpty()) Choice(model, models) { model = it; save() }
                OutlinedTextField(model, { model = it; prefs.model = it }, label = { Text("Model") }, singleLine = true)
                Muted("Only today's totals and counts are sent, when you tap AI report.")
            }
        }
        item {
            GlassCard {
                Title("Daily limits (minutes, 0 = off)")
                Category.entries.forEach { c ->
                    var value by rememberSaveable(c) { mutableStateOf(prefs.limit(c).toString()) }
                    OutlinedTextField(value, {
                        value = it.filter(Char::isDigit).take(4)
                        prefs.setLimit(c, value.toIntOrNull() ?: 0)
                    }, label = { Text(c.label) }, singleLine = true)
                }
            }
        }
        item {
            GlassCard {
                Title("Export the day selected in Report")
                Row {
                    TextButton({ csv.launch("pulsetrack.csv") }) { Text("CSV") }
                    TextButton({ json.launch("pulsetrack.json") }) { Text("JSON") }
                }
            }
        }
        item {
            GlassCard {
                Title("Your own categories")
                var name by rememberSaveable { mutableStateOf("") }
                OutlinedTextField(name, { name = it }, label = { Text("New category name") }, singleLine = true)
                TextButton({ prefs.addCategory(name); name = ""; version++ }) { Text("Add category") }
                val custom = remember(version) { Category.custom }
                custom.forEach { c ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(c.label, Modifier.weight(1f))
                        TextButton({ prefs.removeCategory(c); version++ }) { Text("Remove") }
                    }
                }
                Muted("Assign apps to it in the list at the bottom.")
            }
        }
        item {
            GlassCard {
                Title("Data & updates")
                var days by remember { mutableIntStateOf(prefs.retentionDays) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Keep history")
                    Choice(if (days == 0) "Forever" else "$days days", listOf("30 days", "90 days", "365 days", "Forever")) {
                        days = it.substringBefore(' ').toIntOrNull() ?: 0
                        prefs.retentionDays = days
                    }
                }
                var confirm by remember { mutableStateOf(false) }
                TextButton({ if (confirm) vm.deleteHistory(); confirm = !confirm }) {
                    Text(if (confirm) "Tap again to delete all history" else "Delete history")
                }
                Muted("Version ${BuildConfig.VERSION_NAME}")
                if (BuildConfig.REPO.isNotEmpty()) TextButton({
                    context.open(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/${BuildConfig.REPO}/releases/latest")))
                }) { Text("Check for updates") }
            }
        }
        item {
            GlassCard {
                Title("Bluetooth device types")
                Muted("Applies from the next connection.")
                report.bluetooth.distinctBy { it.address }.forEach { bt ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(bt.name, Modifier.weight(1f))
                        val type = remember(version) { prefs.btType(bt.address) ?: bt.type }
                        Choice(type, BT_TYPES) { prefs.setBtType(bt.address, it); version++ }
                    }
                }
            }
        }
        item {
            GlassCard {
                Title("Screen ID inspector")
                Muted("For fixing detection after an app update. Turn on, use a tracked app, come back and copy.")
                var on by remember { mutableStateOf(prefs.inspector) }
                Switch(on, { on = it; prefs.inspector = it; if (!it) prefs.inspectorDump = "" })
                TextButton({
                    context.getSystemService(ClipboardManager::class.java)
                        .setPrimaryClip(ClipData.newPlainText("ids", prefs.inspectorDump))
                }) { Text("Copy last screen") }
            }
        }
        item {
            Title("Apps: tracking & category")
            OutlinedTextField(search, { search = it }, Modifier.fillMaxWidth(), label = { Text("Search apps") })
        }
        items(apps.filter { vm.repo.label(it).contains(search, true) }, key = { it }) { pkg ->
            Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                val tracked = remember(version) { pkg in prefs.trackedApps }
                Checkbox(tracked, { on ->
                    prefs.trackedApps = if (on) prefs.trackedApps + pkg else prefs.trackedApps - pkg
                    version++
                })
                Text(vm.repo.label(pkg), Modifier.width(150.dp))
                val category = remember(version) { vm.repo.categoryOf(pkg) }
                Choice(category.label, Category.entries.map { it.label }) { picked ->
                    prefs.setCategory(pkg, Category.entries.first { it.label == picked })
                    version++
                }
            }
        }
    }
}
