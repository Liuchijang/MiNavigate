package com.minavigate.app.map

import android.content.Context
import com.minavigate.nav.Vehicle
import com.minavigate.protocol.MapMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Map style (phone frame and band) and vehicle for our own routes, kept across restarts. */
class MapSettings(context: Context) {
    private val prefs = context.getSharedPreferences("map", Context.MODE_PRIVATE)
    private val _mode = MutableStateFlow(MapMode.of(prefs.getString(K_MODE, MapMode.DARK.wire).orEmpty()))
    val mode: StateFlow<MapMode> = _mode.asStateFlow()

    private val _vehicle = MutableStateFlow(
        Vehicle.entries.firstOrNull { it.name == prefs.getString(K_VEHICLE, null) } ?: Vehicle.MOTORCYCLE,
    )
    val vehicle: StateFlow<Vehicle> = _vehicle.asStateFlow()

    fun setVehicle(v: Vehicle) {
        _vehicle.value = v
        prefs.edit().putString(K_VEHICLE, v.name).apply()
    }

    fun setMode(m: MapMode) {
        _mode.value = m
        prefs.edit().putString(K_MODE, m.wire).apply()
    }

    private val _tilted = MutableStateFlow(prefs.getBoolean(K_TILTED, true))

    /** Phone map in 3D (tilted, with buildings) or flat. The band map is always flat. */
    val tilted: StateFlow<Boolean> = _tilted.asStateFlow()

    fun setTilted(on: Boolean) {
        _tilted.value = on
        prefs.edit().putBoolean(K_TILTED, on).apply()
    }

    private val _bandMap = MutableStateFlow(prefs.getBoolean(K_BAND_MAP, true))

    /** The user's choice: map on the band, or only the big turn card. What it really shows is MiNavApp.bandMapShown. */
    val bandMap: StateFlow<Boolean> = _bandMap.asStateFlow()

    fun setBandMap(on: Boolean) {
        _bandMap.value = on
        prefs.edit().putBoolean(K_BAND_MAP, on).apply()
    }

    private companion object {
        const val K_BAND_MAP = "band_map"
        const val K_TILTED = "tilted"
        const val K_MODE = "mode"
        const val K_VEHICLE = "vehicle"
    }
}
