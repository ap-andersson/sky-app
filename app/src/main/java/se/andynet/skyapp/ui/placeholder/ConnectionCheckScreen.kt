package se.andynet.skyapp.ui.placeholder

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import se.andynet.skyapp.data.Http

/** Temporary screen: fetches one endpoint and shows the start of the response. */
@Composable
fun ConnectionCheckScreen(title: String, url: String, modifier: Modifier = Modifier) {
    var result by remember(url) { mutableStateOf("Loading…") }
    var attempt by remember { mutableIntStateOf(0) }

    LaunchedEffect(url, attempt) {
        result = "Loading…"
        result = runCatching { Http.getText(url) }
            .fold({ "OK\n\n" + it.take(800) }, { "Failed: ${it.message}" })
    }

    Column(
        modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(title, style = MaterialTheme.typography.titleLarge)
        Text(url, style = MaterialTheme.typography.bodySmall)
        Button(onClick = { attempt++ }) { Text("Retry") }
        Text(result, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
    }
}
