package com.minavigate.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.minavigate.app.install.BandAccess
import com.minavigate.app.install.BandAppTask
import com.minavigate.app.tr

enum class Page(private val en: String, private val vi: String) {
    HOME("Home", "Trang chủ"), MAP("Map", "Bản đồ"), SETTINGS("Settings", "Cài đặt");

    val label get() = tr(en, vi)
}

class ScreenActions(
    /** Runs an action that needs the band once Bluetooth access is there, asking for it if not. */
    val withBand: (() -> Unit) -> Unit,
    val connect: () -> Unit,
    val grantAccess: () -> Unit,
    val importKey: () -> Unit,
    val openNotificationAccess: () -> Unit,
    val grantLocation: () -> Unit,
    val grantBackgroundLocation: () -> Unit,
    val linkCompanion: () -> Unit,
)

@Composable
fun MainScreen(vm: MainViewModel, access: BandAccess, actions: ScreenActions) {
    var page by rememberSaveable { mutableStateOf(Page.HOME) }
    val mode by vm.mode.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val bandTask by vm.bandApp.task.collectAsStateWithLifecycle()
    val requested by vm.requestedPage.collectAsStateWithLifecycle()
    LaunchedEffect(requested) {
        Page.entries.firstOrNull { it.name.equals(requested, ignoreCase = true) }?.let { page = it }
        if (requested != null) vm.pageShown()
    }

    BackHandler(page != Page.HOME) { page = Page.HOME }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        // The map takes the whole page and its own gestures, so it is not inside the scrolling column.
        if (page == Page.MAP) MapScreen(vm, access, actions, Modifier.weight(1f)) { page = Page.HOME }
        else Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // No title or tab bar (user, 2026-12-22): the way to the other pages scrolls along with the page.
            Row(
                Modifier.fillMaxWidth().statusBarsPadding().padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                if (page != Page.HOME) PageButton(Page.HOME) { page = it } else {
                    ThemeButton(mode, vm::setMode)
                    LanguageButton(vm::setLanguage)
                }
                Spacer(Modifier.weight(1f))
                if (busy != null || bandTask is BandAppTask.Working) NSpinner()
                for (p in listOf(Page.MAP, Page.SETTINGS)) if (p != page) PageButton(p) { page = it }
            }
            when (page) {
                Page.HOME -> HomePage(vm, access, actions) { page = it }
                Page.SETTINGS -> SettingsPage(vm, access, actions)
                Page.MAP -> {}
            }
            Spacer(Modifier.navigationBarsPadding().height(20.dp))
        }
    }
}
