package se.andynet.skyapp.ui.map

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import se.andynet.skyapp.data.AppSettings
import se.andynet.skyapp.data.SettingsRepository
import se.andynet.skyapp.data.adsb.AdsbApi
import se.andynet.skyapp.data.adsb.Aircraft
import se.andynet.skyapp.data.adsb.Receiver
import se.andynet.skyapp.data.adsb.TrailPoint

data class CameraState(val lat: Double, val lon: Double, val zoom: Double, val bearing: Double)

data class MapUiState(
    val receiver: Receiver? = null,
    /** Aircraft with a position fresh enough to draw. */
    val aircraft: List<Aircraft> = emptyList(),
    /** Recent positions per hex, oldest first, limited to the trail setting. */
    val trails: Map<String, List<TrailPoint>> = emptyMap(),
    val selectedHex: String? = null,
    /** Full recent track of the selected aircraft (server trace + live points). */
    val selectedTrail: List<TrailPoint> = emptyList(),
    val lastSuccessMs: Long = 0,
    val error: String? = null,
    val totalAircraft: Int = 0,
) {
    val selected: Aircraft? get() = selectedHex?.let { h -> aircraft.firstOrNull { it.hex == h } }
}

class MapViewModel(settingsRepo: SettingsRepository) : ViewModel() {

    val settings: StateFlow<AppSettings> =
        settingsRepo.settings.stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())

    private val api = AdsbApi { settings.value.adsbUrl }

    private val _state = MutableStateFlow(MapUiState())
    val state: StateFlow<MapUiState> = _state.asStateFlow()

    /** Last camera, so the map comes back where it was after switching tabs. */
    var camera: CameraState? = null

    private val trails = HashMap<String, ArrayDeque<TrailPoint>>()
    private var traceJob: Job? = null

    /** Polls while the caller's coroutine is active (the map screen runs it while STARTED). */
    suspend fun runPolling() {
        var failures = 0
        while (true) {
            try {
                val receiver = _state.value.receiver ?: api.receiver().also { r ->
                    _state.update { it.copy(receiver = r) }
                }
                val (now, list) = api.aircraft()
                applyPoll(now, list)
                failures = 0
                delay(receiver.refreshMs)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failures++
                Log.w(TAG, "poll failed ($failures)", e)
                _state.update { it.copy(error = e.message ?: e.javaClass.simpleName) }
                // Back off gently: 1 s, 2 s, 4 s … capped at 10 s.
                delay((1000L shl (failures - 1).coerceAtMost(4)).coerceAtMost(10_000))
            }
        }
    }

    private fun applyPoll(now: Double, list: List<Aircraft>) {
        val visible = list.filter { it.hasPosition && (it.seenPos ?: 0.0) < MAX_POSITION_AGE_S }
        val keepSeconds = settings.value.trailSeconds
        val selectedHex = _state.value.selectedHex
        var selectedTrail = _state.value.selectedTrail

        for (a in visible) {
            val p = TrailPoint(a.lat!!, a.lon!!, a.altitude, a.onGround, now - (a.seenPos ?: 0.0))
            val q = trails.getOrPut(a.hex) { ArrayDeque() }
            val last = q.lastOrNull()
            if (last == null || last.lat != p.lat || last.lon != p.lon) q.addLast(p)
            if (a.hex == selectedHex) {
                val sl = selectedTrail.lastOrNull()
                if (sl == null || (p.t > sl.t && (sl.lat != p.lat || sl.lon != p.lon))) selectedTrail = selectedTrail + p
            }
        }
        // Drop old points, and trails of aircraft that have gone.
        val cutoff = now - keepSeconds
        val it = trails.entries.iterator()
        while (it.hasNext()) {
            val (_, q) = it.next()
            while (q.isNotEmpty() && q.first().t < cutoff) q.removeFirst()
            if (q.isEmpty()) it.remove()
        }

        _state.update { s ->
            s.copy(
                aircraft = visible,
                trails = if (keepSeconds > 0) trails.mapValues { (_, q) -> q.toList() } else emptyMap(),
                selectedTrail = selectedTrail,
                lastSuccessMs = System.currentTimeMillis(),
                error = null,
                totalAircraft = list.size,
            )
        }
    }

    fun select(hex: String?) {
        if (hex == _state.value.selectedHex) return
        traceJob?.cancel()
        val live = hex?.let { trails[it]?.toList() }.orEmpty()
        _state.update { it.copy(selectedHex = hex, selectedTrail = live) }
        if (hex == null || _state.value.receiver?.haveTraces == false) return
        traceJob = viewModelScope.launch {
            val trace = runCatching { api.recentTrace(hex) }
                .onFailure { e -> if (e !is CancellationException) Log.w(TAG, "trace $hex failed", e) }
                .getOrNull() ?: return@launch
            _state.update { s ->
                if (s.selectedHex != hex) return@update s
                // Server trace first, then live points newer than its end.
                val end = trace.lastOrNull()?.t ?: 0.0
                s.copy(selectedTrail = trace + s.selectedTrail.filter { it.t > end })
            }
        }
    }

    companion object {
        private const val TAG = "MapViewModel"
        /** Hide aircraft whose last position is older than this. */
        const val MAX_POSITION_AGE_S = 60.0
    }
}
