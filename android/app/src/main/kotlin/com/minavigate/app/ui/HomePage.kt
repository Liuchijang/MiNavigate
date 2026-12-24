package com.minavigate.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.minavigate.app.guidance.GuidanceState
import com.minavigate.app.install.BandAccess
import com.minavigate.app.install.BandAppVersion
import com.minavigate.app.link.LinkState
import com.minavigate.app.nav.NavState
import com.minavigate.app.tr
import com.minavigate.app.ui.theme.LocalStatusColors

@Composable
fun ColumnScope.HomePage(vm: MainViewModel, access: BandAccess, actions: ScreenActions, go: (Page) -> Unit) {
    val state by vm.linkState.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val creds by vm.credentials.collectAsStateWithLifecycle()
    val bandVersion by vm.bandApp.version.collectAsStateWithLifecycle()
    val guidance by vm.guidance.state.collectAsStateWithLifecycle()
    val bandMap by vm.bandMap.collectAsStateWithLifecycle()
    val mapAllowed by vm.bandBudget.mapAllowed.collectAsStateWithLifecycle()
    val status = LocalStatusColors.current
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val ready = state is LinkState.Ready
    val setupDone = access.ready && creds != null
    val nav by vm.nav.collectAsStateWithLifecycle()
    // On the way the turn matters, not the connection: it comes first, so that its map is in view as a whole.
    val guiding = nav is NavState.Active || guidance is GuidanceState.Active
    if (guiding) NavigationSection(vm, access.locationGranted) { go(Page.MAP) }

    NCard(padding = 20.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    creds?.name?.ifEmpty { null } ?: access.bondedBand ?: "Xiaomi Smart Band 9",
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StatusDot(linkColor(state), size = 6.dp)
                    Spacer(Modifier.width(6.dp))
                    Text(stateText(state), style = MaterialTheme.typography.labelMedium, color = muted, maxLines = 2)
                }
            }
            BandGlyph(active = ready)
        }
        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NStatTile(tr("Key", "Khoá"), if (creds != null) "•••• ${creds!!.authKeyHex.takeLast(4)}" else tr("None", "Chưa có"), if (creds != null) status.ok else status.bad)
            NStatTile(
                tr("Band app", "App"),
                bandAppLabel(bandVersion, vm.bandApp.bundled),
                when (bandVersion) {
                    BandAppVersion.Unknown -> muted
                    BandAppVersion.NotInstalled -> status.bad
                    is BandAppVersion.Installed -> if (needsUpdate(bandVersion, vm.bandApp.bundled)) status.warn else status.ok
                },
            )
            NStatTile(tr("Shows", "Hiện"), if (bandMap && mapAllowed) "Map" else tr("Text", "Chữ"), if (ready) status.ok else muted)
        }
        if (setupDone) {
            Spacer(Modifier.height(16.dp))
            BandDataBar(vm)
        }
        Spacer(Modifier.height(16.dp))
        if (!setupDone) {
            NPillButton(tr("Finish setup", "Hoàn tất cài đặt"), onClick = { go(Page.SETTINGS) }, modifier = Modifier.fillMaxWidth(), accent = true)
        } else if (ready) {
            NGhostButton(tr("Disconnect", "Ngắt kết nối"), onClick = vm::disconnect, modifier = Modifier.fillMaxWidth())
        } else {
            NPillButton(tr("Connect to band", "Kết nối đồng hồ"), onClick = actions.connect, modifier = Modifier.fillMaxWidth(), enabled = busy == null, accent = true)
        }
    }

    // Shown here only while there is something to do; Settings always has it.
    if (setupDone && (bandVersion == BandAppVersion.NotInstalled || needsUpdate(bandVersion, vm.bandApp.bundled))) BandAppCard(vm, actions)

    if (!guiding) NavigationSection(vm, access.locationGranted) { go(Page.MAP) }
}

@Composable
private fun linkColor(s: LinkState): Color {
    val status = LocalStatusColors.current
    return when (s) {
        is LinkState.Ready -> status.ok
        is LinkState.Failed -> status.bad
        is LinkState.Connecting -> status.warn
        LinkState.Idle -> MaterialTheme.colorScheme.onSurfaceVariant
    }
}

private fun stateText(s: LinkState) = when (s) {
    LinkState.Idle -> tr("Not connected", "Chưa kết nối")
    is LinkState.Connecting -> s.step
    is LinkState.Ready -> "${tr("Connected", "Đã kết nối")} · ${s.nodeName}"
    is LinkState.Failed -> s.reason
}
