package com.minavigate.nav

import com.minavigate.protocol.Maneuver

/** One vibration for the band: [pulses] buzzes, long or short. [stage] is for logs. */
data class HapticCue(val stage: Stage, val pulses: Int, val long: Boolean) {
    enum class Stage { PREPARE, TURN, ARRIVE }
}

/**
 * When to buzz. Defaults follow G Navigation's (static analysis 2026-12-21: 200 m / 1 short, 50 m / 2 long,
 * +20 m for Xiaomi bands), so a turn is felt a little before it is reached.
 * With [distinctSides] left turns buzz once and right turns twice at every stage, so the side can be felt
 * without looking; arrival then uses three pulses so it never reads as a turn.
 */
data class HapticSettings(
    val prepareM: Int = 200,
    val turnM: Int = 70,
    val distinctSides: Boolean = false,
)

/**
 * Decides, from successive turn updates, which ones deserve a buzz. Each turn buzzes at most once per stage;
 * a turn counts as new when its maneuver or street changes (on our own route: its place), or when its distance grows again by more than
 * [REARM_M] (the route moved on or was recalculated).
 */
class TurnHaptics(var settings: HapticSettings = HapticSettings()) {
    private var turnKey: String? = null
    private var nearestM = Int.MAX_VALUE
    private var prepared = false
    private var turned = false
    private var arrived = false

    fun reset() {
        turnKey = null
        nearestM = Int.MAX_VALUE
        prepared = false
        turned = false
        arrived = false
    }

    /** [turnAtM]: where on our own route the turn is. A turn into an unnamed street shows the current street's name, which can change on the way there and buzzed twice. */
    fun update(maneuver: Maneuver, distanceM: Int, street: String, turnAtM: Int? = null): HapticCue? {
        if (distanceM < 0) return null
        val key = "${maneuver.code}|${turnAtM ?: MapsGuidance.fold(street).trim()}"
        if (key != turnKey || distanceM > nearestM + REARM_M) {
            turnKey = key
            nearestM = distanceM
            prepared = false
            turned = false
        }
        nearestM = minOf(nearestM, distanceM)

        if (maneuver == Maneuver.ARRIVE) {
            return if (distanceM <= settings.turnM) arrival() else null
        }
        if (maneuver == Maneuver.CONTINUE || maneuver == Maneuver.DEPART || maneuver == Maneuver.REROUTE) return null
        val s = settings
        return when {
            distanceM <= s.turnM && !turned -> {
                turned = true
                prepared = true
                HapticCue(HapticCue.Stage.TURN, pulsesFor(maneuver, 2), long = true)
            }
            distanceM <= s.prepareM && !prepared && !turned -> {
                prepared = true
                HapticCue(HapticCue.Stage.PREPARE, pulsesFor(maneuver, 1), long = false)
            }
            else -> null
        }
    }

    /** Arrival buzzes once per session, whether reached by distance or by the guidance ending close by. */
    fun arrival(): HapticCue? {
        if (arrived) return null
        arrived = true
        return HapticCue(HapticCue.Stage.ARRIVE, if (settings.distinctSides) 3 else 2, long = true)
    }

    private fun pulsesFor(m: Maneuver, default: Int): Int {
        if (!settings.distinctSides) return default
        return when (m) {
            Maneuver.SLIGHT_LEFT, Maneuver.LEFT, Maneuver.SHARP_LEFT -> 1
            Maneuver.SLIGHT_RIGHT, Maneuver.RIGHT, Maneuver.SHARP_RIGHT -> 2
            // A U-turn or roundabout has no single side; keep it distinct from both.
            else -> 3
        }
    }

    companion object {
        const val REARM_M = 100
    }
}
