package se.andynet.skyapp.ui.map

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import se.andynet.skyapp.data.FlagFilter
import se.andynet.skyapp.data.KindFilter
import se.andynet.skyapp.data.MapFilter
import se.andynet.skyapp.data.adsb.Aircraft
import se.andynet.skyapp.ui.AppIcons
import java.util.Locale
import kotlin.math.roundToInt

/** How many search hits to list for jumping to them. */
private const val MAX_HITS = 8

/**
 * The map filter (PLAN.md D37/D40): a search that also lists matching aircraft to jump to,
 * chips for kinds and flags, and an altitude band. Changes apply to the map at once.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun FilterSheet(
    filter: MapFilter,
    aircraft: List<Aircraft>,
    onChange: (MapFilter) -> Unit,
    onJumpTo: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Filters", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                TextButton(onClick = { onChange(MapFilter()) }, enabled = filter.isActive) { Text("Clear all") }
            }

            OutlinedTextField(
                value = filter.text,
                onValueChange = { onChange(filter.copy(text = it)) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                placeholder = { Text("Callsign, registration, type or hex") },
                leadingIcon = { Icon(painterResource(AppIcons.Search), null, Modifier.size(20.dp)) },
                trailingIcon = if (filter.text.isNotEmpty()) {
                    {
                        IconButton(onClick = { onChange(filter.copy(text = "")) }) {
                            Icon(painterResource(AppIcons.Close), "Clear search", Modifier.size(20.dp))
                        }
                    }
                } else null,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, imeAction = ImeAction.Done),
            )
            if (filter.text.isNotBlank()) SearchHits(filter.text, aircraft, onJumpTo)

            Section("Aircraft")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                KindFilter.entries.forEach { k ->
                    FilterChip(
                        selected = k in filter.kinds,
                        onClick = { onChange(filter.copy(kinds = filter.kinds.toggle(k))) },
                        label = { Text(k.title) },
                    )
                }
            }

            Section("Flags")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FlagFilter.entries.forEach { f ->
                    FilterChip(
                        selected = f in filter.flags,
                        onClick = { onChange(filter.copy(flags = filter.flags.toggle(f))) },
                        label = { Text(f.title) },
                    )
                }
            }

            AltitudeBand(filter, onChange)

            Text(
                "Several chips in one group show any of them; the groups, the altitude band and the search must all match. " +
                    "Hide or dim the rest in Settings → Map.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun Section(title: String) {
    Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 4.dp))
}

/** Aircraft on the map matching the search text; tap one to select it and move the map. */
@Composable
private fun SearchHits(text: String, aircraft: List<Aircraft>, onJumpTo: (String) -> Unit) {
    val hits = remember(text, aircraft) { aircraft.filter { MapFilter.matchesText(it, text) } }
    if (hits.isEmpty()) {
        Text("No aircraft on the map match", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    Column {
        hits.take(MAX_HITS).forEach { a ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable { onJumpTo(a.hex) }
                    .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(painterResource(AppIcons.Plane), null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                Column(Modifier.weight(1f)) {
                    Text(
                        a.callsign ?: a.registration ?: a.hex.uppercase(),
                        style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        listOfNotNull(a.registration.takeIf { a.callsign != null }, a.typeCode, a.hex.uppercase()).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Fmt.altitude(a)?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
            }
        }
        if (hits.size > MAX_HITS) {
            Text(
                "and ${hits.size - MAX_HITS} more",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AltitudeBand(filter: MapFilter, onChange: (MapFilter) -> Unit) {
    val top = MapFilter.ALT_TOP.toFloat()
    val step = MapFilter.ALT_STEP
    // Local while dragging; the map updates when the thumb is released.
    var range by remember(filter.minFt, filter.maxFt) { mutableStateOf(filter.minFt.toFloat()..filter.maxFt.toFloat()) }
    val lo = (range.start / step).roundToInt() * step
    val hi = (range.endInclusive / step).roundToInt() * step
    Section("Altitude: " + altitudeText(lo, hi))
    RangeSlider(
        value = range,
        onValueChange = { range = it },
        valueRange = 0f..top,
        steps = MapFilter.ALT_TOP / step - 1,
        onValueChangeFinished = { onChange(filter.copy(minFt = lo, maxFt = hi)) },
    )
}

private fun altitudeText(lo: Int, hi: Int): String {
    fun ft(v: Int) = "%,d ft".format(Locale.ROOT, v).replace(',', ' ')
    return when {
        lo == 0 && hi >= MapFilter.ALT_TOP -> "any"
        hi >= MapFilter.ALT_TOP -> "from ${ft(lo)}"
        lo == 0 -> "up to ${ft(hi)} (ground included)"
        else -> "${ft(lo)} – ${ft(hi)}"
    }
}

private fun <T> Set<T>.toggle(v: T): Set<T> = if (v in this) this - v else this + v
