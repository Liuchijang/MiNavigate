package com.minavigate.app.ui

import android.app.Application
import android.location.Location
import android.net.Uri
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.minavigate.app.BuildConfig
import com.minavigate.app.Lang
import com.minavigate.app.Language
import com.minavigate.app.MiNavApp
import com.minavigate.app.guidance.GuidanceState
import com.minavigate.app.lab.Lab
import com.minavigate.app.link.BandLink
import com.minavigate.app.link.LinkState
import com.minavigate.app.nav.TripPlanner
import com.minavigate.nav.Destination
import com.minavigate.nav.Route
import com.minavigate.protocol.BandLog
import com.minavigate.protocol.MapMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What the screens show and what their buttons do; the work itself is in the app-wide parts of [MiNavApp]. */
class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val miApp = app as MiNavApp
    private val link: BandLink = miApp.bandLink

    private val credentialStore = miApp.credentials
    private val _credentials = MutableStateFlow(credentialStore.load())
    val credentials = _credentials.asStateFlow()

    val guidance = miApp.guidance
    val linkState: StateFlow<LinkState> = link.state

    /** Version check, install, update and removal of the app on the band. */
    val bandApp = miApp.bandApp
    /** How much the band has been sent since it restarted, and what that means for its map. */
    val bandBudget = miApp.bandBudget

    private val _busy = MutableStateFlow<String?>(null)
    val busy = _busy.asStateFlow()

    // ---- settings, kept across restarts ----

    /** Shared with guidance. */
    val mode = miApp.mapSettings.mode
    fun setMode(m: MapMode) = miApp.mapSettings.setMode(m)

    val tilted = miApp.mapSettings.tilted
    fun setTilted(on: Boolean) = miApp.mapSettings.setTilted(on)

    /** Map or only the turn card on the band. */
    val bandMap = miApp.mapSettings.bandMap
    fun setBandMap(on: Boolean) = miApp.mapSettings.setBandMap(on)

    fun setLanguage(l: Lang) = Language.set(miApp, l)

    // ---- own navigation (G Navigation's main mode) ----

    /** Search, shared places and the choice of a route. */
    val trips = TripPlanner(miApp, viewModelScope, miApp.locations, bandUsable = { _credentials.value != null }, ::log)

    val nav = miApp.ownNav.state
    /** The rider on our own route, for shortening the line on the phone map. */
    val rider = miApp.ownNav.rider

    /** [simulateMps] (debug) rides without GPS. */
    fun navigate(d: Destination, simulateMps: Double? = null, route: Route? = null) {
        trips.clear()
        miApp.ownNav.start(d, simulateMps, route)
    }

    fun stopNavigation() = miApp.ownNav.stop()

    /** Plain GPS for the phone map's arrow; on a route [rider] drives it instead. */
    fun locationUpdates(): Flow<Location> = miApp.locations.fixes()

    /** Phone map style (with POIs); blocking. */
    fun styleJson(m: MapMode): String = miApp.mapStyles.json(m, forBand = false)

    // ---- band ----

    fun importKey(uri: Uri) = viewModelScope.launch {
        val c = withContext(Dispatchers.IO) { runCatching { credentialStore.importFromLogZip(uri) } }
        c.onSuccess { found ->
            // The band makes a new key when it is reset and paired again, so it has restarted too.
            if (found != null && found.authKeyHex != _credentials.value?.authKeyHex) bandBudget.reset()
            _credentials.value = found ?: _credentials.value
            log(if (found == null) "No band key found in that file" else "Key imported for ${found.name} (${found.model})")
        }.onFailure { log("Import failed: ${it.javaClass.simpleName}") }
    }

    fun clearKey() {
        credentialStore.clear()
        _credentials.value = null
        log("Key removed")
    }

    fun connect() = task(CONNECTING) {
        link.start()
        val s = link.state.value
        log("Link: $s")
        if (s is LinkState.Ready) listenForBandLogs()
    }

    fun disconnect() {
        if (lab.demoRunning) return
        viewModelScope.launch {
            link.stop()
            log("Direct link closed after ${miApp.directLink.retakes} re-take(s); Mi Fitness reconnects within a minute")
        }
    }

    private var listenJob: Job? = null

    private fun listenForBandLogs() {
        listenJob?.cancel()
        listenJob = viewModelScope.launch {
            link.incoming.filterIsInstance<BandLog>().collect { log("band: ${it.text}") }
        }
    }

    /** Runs [block] unless another one is still running; all but connecting need the band. */
    fun task(label: String, block: suspend () -> Unit) {
        if (_busy.value != null) return
        viewModelScope.launch {
            _busy.value = label
            try {
                if (label != CONNECTING && linkState.value !is LinkState.Ready) log("Connect first") else block()
            } catch (e: Exception) {
                log("$label failed: ${e.javaClass.simpleName} ${e.message}")
            } finally {
                _busy.value = null
            }
        }
    }

    // ---- tests over adb ----

    private val lab by lazy { Lab(miApp, this, viewModelScope, ::log) }

    /** Debug builds only: runs a [Lab] command. */
    fun runCommand(cmd: String) {
        if (BuildConfig.DEBUG) lab.run(cmd)
    }

    private val _page = MutableStateFlow<String?>(null)

    /** Debug: page requested over adb (`--es lab page-map`), so on-device checks need no taps. */
    val requestedPage = _page.asStateFlow()
    fun requestPage(name: String) { _page.value = name }
    fun pageShown() { _page.value = null }

    /** Only to logcat, for reading over adb; lines never carry the auth key. They may name places, so not to the ride log. */
    private fun log(line: String) { Log.i("MiNav", line) }

    override fun onCleared() {
        // Hand the band back to Mi Fitness unless guidance is using it; the ViewModel scope is already gone.
        if (guidance.state.value is GuidanceState.Waiting) CoroutineScope(Dispatchers.IO).launch { link.stop() }
    }

    private companion object {
        const val CONNECTING = "Connecting"
    }
}
