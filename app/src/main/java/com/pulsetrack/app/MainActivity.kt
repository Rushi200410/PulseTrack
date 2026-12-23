package com.pulsetrack.app

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import com.pulsetrack.app.tracking.Bluetooth
import com.pulsetrack.app.ui.*
import com.pulsetrack.app.util.Permissions

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(0), navigationBarStyle = SystemBarStyle.dark(0))
        setContent {
            PulseTheme {
                val tabs = listOf("Home" to "◔", "Report" to "≡", "Coach" to "✓", "Setup" to "◇", "Settings" to "⚙")
                var tab by rememberSaveable { mutableIntStateOf(if (Permissions.usage(this)) 0 else 3) }
                val message by vm.message.collectAsState()
                LaunchedEffect(message) {
                    if (message.isNotBlank()) {
                        Toast.makeText(this@MainActivity, message, Toast.LENGTH_LONG).show()
                        vm.message.value = ""
                    }
                }
                Scaffold(bottomBar = {
                    NavigationBar {
                        tabs.forEachIndexed { index, (name, icon) ->
                            NavigationBarItem(tab == index, { tab = index }, { Text(icon) }, label = { Text(name) })
                        }
                    }
                }) { padding ->
                    Box(Modifier.padding(padding)) {
                        when (tab) {
                            0 -> Dashboard(vm)
                            1 -> History(vm)
                            2 -> Coach(vm)
                            3 -> Setup(vm)
                            else -> SettingsScreen(vm)
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        Bluetooth.syncConnected(this)
        vm.refresh()
    }
}
