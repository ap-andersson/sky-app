package se.andynet.skyapp

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.ui.Alignment
import se.andynet.skyapp.ui.FloatingNavBar
import se.andynet.skyapp.ui.FloatingNavBarDefaults
import se.andynet.skyapp.ui.NavItem
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import se.andynet.skyapp.ui.map.MapScreen
import se.andynet.skyapp.ui.map.MapViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import se.andynet.skyapp.data.AppSettings
import se.andynet.skyapp.ui.placeholder.ConnectionCheckScreen
import se.andynet.skyapp.ui.settings.SettingsScreen
import se.andynet.skyapp.ui.theme.SkyTheme
import se.andynet.skyapp.ui.theme.isDark

enum class Tab(val label: String, val icon: ImageVector) {
    MAP("Map", Icons.Filled.Map),
    RADIO("Radio", Icons.Filled.Radio),
    HISTORY("History", Icons.Filled.History),
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val repo = (application as SkyApp).settings
        setContent {
            val settings by repo.settings.collectAsStateWithLifecycle(initialValue = AppSettings())
            val dark = isDark(settings.theme)
            LaunchedEffect(dark) {
                val style = if (dark) SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                else SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
            }
            SkyTheme(settings.theme) {
                AppRoot(settings, repo)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppRoot(settings: AppSettings, repo: se.andynet.skyapp.data.SettingsRepository) {
    var tab by rememberSaveable { mutableStateOf(Tab.MAP) }
    var showSettings by rememberSaveable { mutableStateOf(false) }

    if (showSettings) {
        BackHandler { showSettings = false }
        SettingsScreen(settings = settings, repo = repo, onBack = { showSettings = false })
        return
    }

    val app = LocalContext.current.applicationContext as SkyApp
    val mapVm: MapViewModel = viewModel { MapViewModel(app.settings) }

    val barSpace = FloatingNavBarDefaults.contentPadding()

    Box(Modifier.fillMaxSize()) {
        when (tab) {
            // The map fills the whole screen; overlays keep clear of the floating bar.
            Tab.MAP -> MapScreen(
                vm = mapVm,
                onOpenSettings = { showSettings = true },
                bottomInset = barSpace,
            )
            // Placeholders until each phase lands. They prove the network path works.
            Tab.RADIO, Tab.HISTORY -> Scaffold(
                topBar = {
                    TopAppBar(
                        title = { Text(tab.label) },
                        actions = {
                            IconButton(onClick = { showSettings = true }) {
                                Icon(Icons.Filled.Settings, contentDescription = "Settings")
                            }
                        },
                    )
                },
                contentWindowInsets = WindowInsets.statusBars,
            ) { padding ->
                val mod = Modifier.padding(padding).padding(bottom = barSpace)
                if (tab == Tab.RADIO) ConnectionCheckScreen(
                    title = "Radio — Phase 2",
                    url = "${settings.airbandUrl}/api/mounts",
                    modifier = mod,
                ) else ConnectionCheckScreen(
                    title = "History — Phase 3",
                    url = "${settings.historyUrl}/api/stats",
                    modifier = mod,
                )
            }
        }

        FloatingNavBar(
            items = Tab.entries.map { NavItem(it.label, it.icon) },
            selectedIndex = tab.ordinal,
            onSelect = { tab = Tab.entries[it] },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = FloatingNavBarDefaults.BottomMargin),
        )
    }
}
