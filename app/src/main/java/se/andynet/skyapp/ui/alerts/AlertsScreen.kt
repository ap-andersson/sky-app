package se.andynet.skyapp.ui.alerts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Placeholder until phase 5: alerts are watched by sky-alert and pushed here (PLAN.md D34/D35). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AlertsScreen(bottomPadding: Dp) {
    Scaffold(
        topBar = { TopAppBar(title = { Text("Alerts") }) },
        contentWindowInsets = WindowInsets.statusBars,
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).padding(horizontal = 20.dp).padding(bottom = bottomPadding),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Coming soon", style = MaterialTheme.typography.titleMedium)
            Text(
                "Alerts will be watched by sky-alert on the home server and pushed to this phone, " +
                    "and to every other device that uses the same sync key.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
