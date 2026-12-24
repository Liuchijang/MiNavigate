package com.minavigate.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.minavigate.app.R
import com.minavigate.app.guidance.GuidanceState
import com.minavigate.app.install.BandAccess
import com.minavigate.app.nav.NavState
import com.minavigate.app.tr
import com.minavigate.nav.Guidance
import com.minavigate.nav.RouteManeuver

/**
 * The phone map, G Navigation style: interactive MapLibre map with the rider puck, the route, a long-press pin
 * for the destination, search on top and the current turn laid over it.
 */
@Composable
fun MapScreen(vm: MainViewModel, access: BandAccess, actions: ScreenActions, modifier: Modifier = Modifier, onHome: () -> Unit) {
    val mode by vm.mode.collectAsStateWithLifecycle()
    val tilted by vm.tilted.collectAsStateWithLifecycle()
    val nav by vm.nav.collectAsStateWithLifecycle()
    val maps by vm.guidance.state.collectAsStateWithLifecycle()
    val pending by vm.trips.pending.collectAsStateWithLifecycle()
    var following by rememberSaveable { mutableStateOf(true) }

    val bandMap by vm.bandMap.collectAsStateWithLifecycle()
    val navigating = nav is NavState.Active
    LaunchedEffect(navigating) { if (navigating) following = true }

    // Choosing a route takes the whole screen; see Pages for the bars.
    val choosing = pending?.takeIf { access.locationGranted && !navigating }
    var sheetPx by remember { mutableIntStateOf(0) }
    var topPx by remember { mutableIntStateOf(0) }
    BackHandler(choosing != null) { vm.trips.clearPending() }
    val turn: Guidance.Active? = (nav as? NavState.Active)?.turn ?: (maps as? GuidanceState.Active)?.turn
    Box(modifier.fillMaxSize()) {
        RouteMap(vm, access.locationGranted, following, { following = it }, Modifier.fillMaxSize(), coveredPx = if (choosing != null) sheetPx else 0, coveredTopPx = topPx)

        Column(Modifier.align(Alignment.TopCenter).fillMaxWidth().onSizeChanged { topPx = it.height }) {
            if (turn != null) {
                TurnCard(turn, Modifier.statusBarsPadding().padding(12.dp), (nav as? NavState.Active)?.let(::thenTurn))
            } else if (choosing != null) TripEnds(choosing, vm.trips::clearPending, Modifier.statusBarsPadding().padding(12.dp))
            else MapSearch(vm)
        }

        val buttons = @Composable { modifier: Modifier ->
            Column(modifier.padding(end = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                // Each button shows what a tap switches to.
                if (choosing == null) PageButton(Page.HOME) { onHome() }
                MapButton({ following = true }, tr("Follow my position", "Theo vị trí của tôi"), active = following) { MapGlyph(R.drawable.ic_locate, it) }
                MapButton({ vm.setTilted(!tilted) }, if (tilted) tr("Switch to 2D", "Chuyển sang 2D") else tr("Switch to 3D", "Chuyển sang 3D")) {
                    Text(if (tilted) "2D" else "3D", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = it)
                }
                ThemeButton(mode, vm::setMode)
            }
        }
        if (choosing != null) {
            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth(), horizontalAlignment = Alignment.End) {
                buttons(Modifier.padding(bottom = 12.dp))
                Column(
                    Modifier.fillMaxWidth().onSizeChanged { sheetPx = it.height }.clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                        .background(MaterialTheme.colorScheme.surface).navigationBarsPadding().padding(16.dp),
                ) { RouteChooser(vm, choosing) { r -> following = true; vm.navigate(choosing, route = r) } }
            }
            return@Box
        }
        buttons(Modifier.align(Alignment.CenterEnd))

        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().padding(12.dp)) {
            when {
                !access.locationGranted -> OverlayCard {
                    Text(tr("Allow location to see where you are", "Cho phép vị trí để thấy bạn đang ở đâu"), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
                    Spacer(Modifier.height(10.dp))
                    NPillButton(tr("Allow location", "Cho phép vị trí"), onClick = actions.grantLocation, accent = true, modifier = Modifier.fillMaxWidth())
                }
                nav is NavState.Active || turn != null -> OverlayCard {
                    val n = nav as? NavState.Active
                    TripRow(turn, if (n == null) tr("From Google Maps", "Từ Google Maps") else if (n.rerouting) tr("Rerouting…", "Đang tìm lại đường…") else tr("To", "Đến") + " " + n.dest.name.substringBefore(" · "), if (n != null) vm::stopNavigation else null)
                    Spacer(Modifier.height(12.dp))
                    BandChoice(bandMap, vm::setBandMap)
                    BandMapNote(vm)
                }
                nav is NavState.Planning -> OverlayCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        NSpinner(); Spacer(Modifier.width(10.dp))
                        Text(tr("Finding a route…", "Đang tìm đường…"), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
                    }
                }
                nav is NavState.Failed -> OverlayCard {
                    val f = nav as NavState.Failed
                    Text(tr("No route: ${f.reason}", "Không có đường: ${f.reason}"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
                }
            }
        }
    }
}

/** The turn after the next one, when it comes soon after (G Navigation's "Then" line). */
private fun thenTurn(n: NavState.Active): Pair<RouteManeuver, Int>? {
    val t = n.turn ?: return null
    val nextAlong = n.route.lengthM - t.remainingM + t.distanceM
    val then = n.route.maneuvers.firstOrNull { it.alongM > nextAlong + 1.0 } ?: return null
    val gap = (then.alongM - nextAlong).toInt()
    return if (gap <= THEN_WITHIN_M) then to gap else null
}

private const val THEN_WITHIN_M = 500

@Composable
private fun OverlayCard(content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().shadow(4.dp, RoundedCornerShape(24.dp)).clip(RoundedCornerShape(24.dp)).background(MaterialTheme.colorScheme.surface).padding(16.dp),
    ) { content() }
}


@Composable
private fun MapSearch(vm: MainViewModel) {
    val results by vm.trips.results.collectAsStateWithLifecycle()
    val searching by vm.trips.searching.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    Column(Modifier.fillMaxWidth().statusBarsPadding().padding(12.dp)) {
        Row(
            Modifier.fillMaxWidth().clip(MaterialTheme.shapes.extraLarge).background(MaterialTheme.colorScheme.surface)
                .padding(horizontal = 18.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f)) {
                PlaceField(query, tr("Where to? · or long-press the map", "Đi đâu? · hoặc nhấn giữ bản đồ"), { query = it; vm.trips.search(it) }, { vm.trips.search(query) })
            }
            if (searching) NSpinner()
        }
        if (results.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Column(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).background(MaterialTheme.colorScheme.surface)) {
                results.take(6).forEachIndexed { i, d ->
                    if (i > 0) NDivider()
                    PlaceRow(d, PaddingValues(horizontal = 18.dp, vertical = 12.dp)) { query = ""; vm.trips.choose(d) }
                }
            }
        }
    }
}
