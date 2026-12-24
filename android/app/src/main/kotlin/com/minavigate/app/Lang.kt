package com.minavigate.app

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Languages of the app and the band; [code] is also what the band is told. */
enum class Lang(val code: String) { EN("en"), VI("vi") }

/**
 * The user's language, switchable in the app without restarting it (the reason this is not in string resources:
 * those need the activity recreated, which would reload the map in the middle of a ride).
 */
object Language {
    private var shown by mutableStateOf(Lang.EN)
    private val _current = MutableStateFlow(Lang.EN)
    val current = _current.asStateFlow()

    /** Compose state, so every screen that calls [tr] follows a switch. */
    val now: Lang get() = shown

    fun load(context: Context) {
        val saved = prefs(context).getString(KEY, null)
        val system = if (Locale.getDefault().language == "vi") Lang.VI else Lang.EN
        apply(Lang.entries.firstOrNull { it.code == saved } ?: system)
    }

    fun set(context: Context, l: Lang) {
        prefs(context).edit().putString(KEY, l.code).apply()
        apply(l)
    }

    private fun apply(l: Lang) { shown = l; _current.value = l }

    private fun prefs(c: Context) = c.getSharedPreferences("ui", Context.MODE_PRIVATE)

    private const val KEY = "lang"
}

/** Both wordings side by side, so neither can be forgotten. */
fun tr(en: String, vi: String): String = if (Language.now == Lang.VI) vi else en
