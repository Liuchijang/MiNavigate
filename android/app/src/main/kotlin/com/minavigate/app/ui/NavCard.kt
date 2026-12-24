package com.minavigate.app.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.minavigate.app.guidance.GuidanceState
import com.minavigate.app.link.LinkState
import com.minavigate.app.nav.NavState
import com.minavigate.app.tr
import com.minavigate.app.ui.theme.LocalStatusColors
import com.minavigate.nav.Destination
import com.minavigate.nav.Guidance

/**
 * Where to go: search or a shared place, then our own route (G Navigation's main mode). While Google Maps
 * navigates instead, its turn is shown and our search stays out of the way.
 */
@Composable
fun ColumnScope.NavigationSection(vm: MainViewModel, locationGranted: Boolean, openMap: () -> Unit) {
    val nav by vm.nav.collectAsStateWithLifecycle()
    val maps by vm.guidance.state.collectAsStateWithLifecycle()
    val pending by vm.trips.pending.collectAsStateWithLifecycle()
    val muted = MaterialTheme.colorScheme.onSurfaceVariant

    SectionHeader(
        tr("Navigation", "Chỉ đường"),
        when {
            nav is NavState.Active -> tr("on route", "đang đi")
            maps is GuidanceState.Active -> tr("google maps", "google maps")
            else -> null
        },
    )
    when (val n = nav) {
        is NavState.Active -> {
            LiveCard(vm, n.turn, if (n.rerouting) tr("Rerouting…", "Đang tìm lại đường…") else tr("To ${n.dest.name}", "Đến ${n.dest.name}"), locationGranted, openMap, onStop = vm::stopNavigation)
        }
        is NavState.Planning -> NCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                NSpinner()
                Spacer(Modifier.width(10.dp))
                Text(tr("Finding a route to ${n.dest.name}", "Đang tìm đường đến ${n.dest.name}"), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
            }
        }
        else -> {
            if (n is NavState.Failed) NCard {
                Text(tr("No route to ${n.dest.name}", "Không có đường đến ${n.dest.name}"), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                Text(n.reason, style = MaterialTheme.typography.bodySmall, color = muted)
                Spacer(Modifier.height(10.dp))
                NGhostButton(tr("Try again", "Thử lại"), onClick = { vm.navigate(n.dest) })
            }
            val g = (maps as? GuidanceState.Active)?.turn
            if (g != null) {
                LiveCard(vm, g, tr("From Google Maps", "Từ Google Maps"), locationGranted, openMap, onStop = null)
            } else {
                pending?.let { PendingCard(vm, it, locationGranted, openMap) }
                SearchCard(vm)
                // Where the rider is, so that Home is not half empty before a trip.
                if (pending == null && locationGranted) Box(Modifier.fillMaxWidth().aspectRatio(1.4f).clip(MaterialTheme.shapes.large)) {
                    RouteMap(vm, true, following = true, onFollowing = {}, Modifier.fillMaxSize(), preview = true, onTap = openMap)
                }
            }
        }
    }
}

/** The trip as the band shows it, map or text; [onStop] null when Google Maps is in charge. */
@Composable
private fun LiveCard(vm: MainViewModel, turn: Guidance.Active?, note: String, locationGranted: Boolean, openMap: () -> Unit, onStop: (() -> Unit)?) {
    val link by vm.linkState.collectAsStateWithLifecycle()
    val bandMap by vm.bandMap.collectAsStateWithLifecycle()
    val fg = MaterialTheme.colorScheme.onSurface
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    BandChoice(bandMap, vm::setBandMap, back = MaterialTheme.colorScheme.surface)
    BandMapNote(vm)
    if (bandMap && turn != null) {
        // The map fills the card, with the turn above; a tap opens the full map.
        Box(Modifier.fillMaxWidth().aspectRatio(0.9f).clip(MaterialTheme.shapes.large)) {
            RouteMap(vm, locationGranted, following = true, onFollowing = {}, Modifier.fillMaxSize(), preview = true, onTap = openMap)
            TurnCard(turn, Modifier.padding(10.dp))
        }
    } else NCard(padding = 20.dp) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            if (turn == null) {
                Text(tr("Starting…", "Đang bắt đầu…"), style = MaterialTheme.typography.titleMedium, color = fg)
            } else {
                val accent = LocalStatusColors.current.accent
                Box(Modifier.size(148.dp).background(accent.copy(alpha = 0.16f), MaterialTheme.shapes.large), contentAlignment = Alignment.Center) {
                    maneuverIcon(turn.maneuver)?.let { Image(it, null, Modifier.size(104.dp), colorFilter = ColorFilter.tint(accent)) }
                }
                Spacer(Modifier.height(10.dp))
                if (turn.distanceM >= 0) Text(distance(turn.distanceM), fontSize = 52.sp, fontWeight = FontWeight.ExtraBold, color = fg)
                Text(
                    (turn.roundaboutExit?.let { tr("Exit $it · ", "Lối ra $it · ") } ?: "") + turn.street.ifEmpty { nameOf(turn.maneuver) },
                    style = MaterialTheme.typography.headlineSmall, color = fg, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
    NCard {
        TripRow(turn, note, onStop)
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            StatusDot(if (link is LinkState.Ready) LocalStatusColors.current.ok else muted, size = 7.dp)
            Spacer(Modifier.width(7.dp))
            Text(
                when (val s = link) {
                    is LinkState.Ready -> tr("Showing on your band", "Đang hiện trên đồng hồ")
                    is LinkState.Failed -> s.reason
                    else -> tr("Waiting for the band", "Đang chờ đồng hồ")
                },
                style = MaterialTheme.typography.bodySmall, color = muted,
            )
        }
    }
}

@Composable
private fun PendingCard(vm: MainViewModel, d: Destination, locationGranted: Boolean, openMap: () -> Unit) {
    Box(Modifier.fillMaxWidth().aspectRatio(1.1f).clip(MaterialTheme.shapes.large)) {
        RouteMap(vm, locationGranted, following = false, onFollowing = {}, Modifier.fillMaxSize(), preview = true, onTap = openMap)
    }
    NCard { RouteChooser(vm, d) { r -> vm.navigate(d, route = r) } }
}

@Composable
private fun SearchCard(vm: MainViewModel) {
    val results by vm.trips.results.collectAsStateWithLifecycle()
    val searching by vm.trips.searching.collectAsStateWithLifecycle()
    val vehicle by vm.trips.vehicle.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant

    NCard {
        Box(
            Modifier.fillMaxWidth()
                .border(1.dp, muted.copy(alpha = 0.4f), MaterialTheme.shapes.extraLarge)
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            PlaceField(query, tr("Where to?", "Bạn muốn đi đâu?"), { query = it; vm.trips.search(it) }, { vm.trips.search(query) })
        }
        if (searching) {
            Spacer(Modifier.height(10.dp))
            NSpinner()
        }
        results.forEachIndexed { i, d ->
            if (i > 0) NDivider()
            PlaceRow(d, PaddingValues(vertical = 10.dp)) { query = ""; vm.trips.choose(d) }
        }
        Spacer(Modifier.height(12.dp))
        NSegmented(VEHICLE_LABELS, vehicle, vm.trips::setVehicle) { v -> VEHICLES.first { it.first == v }.second }
        Spacer(Modifier.height(8.dp))
        Text(
            tr("Or share a place from Google Maps to MiNavigate. Google Maps' own navigation is shown here too.", "Hoặc chia sẻ địa điểm từ Google Maps sang MiNavigate. Chỉ đường của Google Maps cũng hiện ở đây."),
            style = MaterialTheme.typography.bodySmall,
            color = muted,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
    }
}
