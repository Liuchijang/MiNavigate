package com.minavigate.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.minavigate.app.R
import com.minavigate.app.nav.RouteChoices
import com.minavigate.app.tr
import com.minavigate.app.ui.theme.ActionBlue
import com.minavigate.app.ui.theme.LocalStatusColors
import com.minavigate.nav.Destination
import com.minavigate.nav.Route
import com.minavigate.nav.RouteLabels
import com.minavigate.nav.mainStreet

/**
 * Choosing a route, laid out as in the user's reference picture: place, time per vehicle, the routes side by side,
 * what the picked one is like, and Start. Shared by the Home card and the map.
 */
@Composable
fun RouteChooser(vm: MainViewModel, d: Destination, onStart: (Route?) -> Unit) {
    val choices by vm.trips.choices.collectAsStateWithLifecycle()
    val bandMap by vm.bandMap.collectAsStateWithLifecycle()
    val fg = MaterialTheme.colorScheme.onSurface
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val parts = d.name.split(" · ", limit = 2)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(parts[0], style = MaterialTheme.typography.headlineSmall, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (parts.size > 1) Text(parts[1], style = MaterialTheme.typography.bodyMedium, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(10.dp))
        Box(
            Modifier.size(40.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant).clickable(onClickLabel = tr("Cancel", "Huỷ"), onClick = vm.trips::clearPending),
            contentAlignment = Alignment.Center,
        ) { MapGlyph(R.drawable.ic_close, muted, 20.dp) }
    }
    Spacer(Modifier.height(10.dp))
    VehicleRow(vm)
    Spacer(Modifier.height(10.dp))
    // One height for routes, waiting and errors, so that the map above does not jump.
    Box(Modifier.fillMaxWidth().heightIn(min = 112.dp), contentAlignment = Alignment.CenterStart) {
        when {
            choices.loading -> Row(verticalAlignment = Alignment.CenterVertically) {
                NSpinner(); Spacer(Modifier.width(10.dp))
                Text(tr("Finding routes…", "Đang tìm đường…"), style = MaterialTheme.typography.bodyMedium, color = muted)
            }
            choices.error != null -> Text(choices.error!!, style = MaterialTheme.typography.bodyMedium, color = LocalStatusColors.current.bad)
            else -> Column {
                RouteCards(choices, vm.trips::pickRoute)
                Spacer(Modifier.height(8.dp))
                choices.route?.let { r ->
                    Text(r.mainStreet()?.let { tr("via $it", "qua $it") } ?: distance(r.lengthM.toInt()), style = MaterialTheme.typography.bodyMedium, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    r.durationS?.let { Text(tr("Estimated arrival ${clockIn(it.toInt())}", "Dự kiến đến lúc ${clockIn(it.toInt())}"), style = MaterialTheme.typography.bodyMedium, color = muted) }
                }
            }
        }
    }
    Spacer(Modifier.height(10.dp))
    BandChoice(bandMap, vm::setBandMap)
    BandMapNote(vm)
    Spacer(Modifier.height(10.dp))
    val ready = !choices.loading && choices.route != null
    Row(
        Modifier.fillMaxWidth().height(52.dp).clip(CircleShape).background(if (ready) ActionBlue else MaterialTheme.colorScheme.surfaceVariant)
            .clickable(enabled = ready) { onStart(choices.route) },
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
    ) {
        val c = if (ready) Color.White else muted
        MapGlyph(R.drawable.ic_go, c, 22.dp)
        Spacer(Modifier.width(12.dp))
        Text(tr("Start", "Bắt đầu"), style = MaterialTheme.typography.titleMedium, color = c)
    }
}

/** The four vehicles with the time each would take. */
@Composable
private fun VehicleRow(vm: MainViewModel) {
    val vehicle by vm.trips.vehicle.collectAsStateWithLifecycle()
    val times by vm.trips.vehicleTimes.collectAsStateWithLifecycle()
    Row(Modifier.fillMaxWidth()) {
        for ((v, icon) in VEHICLES) {
            val on = v == vehicle
            val c = if (on) LocalStatusColors.current.accent else MaterialTheme.colorScheme.onSurfaceVariant
            Row(
                Modifier.weight(1f).clip(CircleShape).background(if (on) LocalStatusColors.current.accent.copy(alpha = 0.18f) else Color.Transparent)
                    .clickable(onClickLabel = v.name.lowercase()) { vm.trips.setVehicle(v) }.padding(vertical = 10.dp),
                horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
            ) {
                MapGlyph(icon, c, 20.dp)
                Spacer(Modifier.width(5.dp))
                Text(times[v]?.let(::shortTime) ?: "–", style = MaterialTheme.typography.bodyMedium, fontWeight = if (on) FontWeight.SemiBold else null, color = c, maxLines = 1)
            }
        }
    }
}

@Composable
private fun RouteCards(choices: RouteChoices, onPick: (Int) -> Unit) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val labels = remember(choices.routes) { RouteLabels.of(choices.routes) }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        choices.routes.forEachIndexed { i, r ->
            val on = i == choices.picked
            val shape = RoundedCornerShape(14.dp)
            Column(
                Modifier.clip(shape).background(if (on) LocalStatusColors.current.accent.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surfaceVariant)
                    .border(1.5.dp, if (on) LocalStatusColors.current.accent else Color.Transparent, shape)
                    .clickable { onPick(i) }.padding(horizontal = 14.dp, vertical = 9.dp),
            ) {
                Text(r.durationS?.let(::minutes) ?: "–", style = MaterialTheme.typography.titleMedium, color = if (on) LocalStatusColors.current.accent else MaterialTheme.colorScheme.onSurface)
                Row {
                    Text(distance(r.lengthM.toInt()), style = MaterialTheme.typography.bodySmall, color = muted)
                    Spacer(Modifier.width(6.dp))
                    Text(labelOf(labels[i]), style = MaterialTheme.typography.bodySmall, color = if (on || labels[i] != "Alternative") LocalStatusColors.current.ok else muted)
                }
            }
        }
    }
}

/** What the band will show, in the place where the reference has Phone | Watch. */
@Composable
fun BandChoice(map: Boolean, onChange: (Boolean) -> Unit, back: Color = MaterialTheme.colorScheme.surfaceVariant) {
    Row(Modifier.fillMaxWidth().clip(CircleShape).background(back).padding(3.dp)) {
        for ((value, label) in listOf(false to tr("Text on band", "Đồng hồ: chữ"), true to tr("Map on band", "Đồng hồ: map"))) {
            Box(
                Modifier.weight(1f).clip(CircleShape).background(if (value == map) LocalStatusColors.current.accent.copy(alpha = 0.22f) else Color.Transparent)
                    .clickable { onChange(value) }.padding(vertical = 9.dp),
                contentAlignment = Alignment.Center,
            ) { Text(label, style = MaterialTheme.typography.bodyMedium, color = if (value == map) LocalStatusColors.current.accent else MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}

/** Why the band shows text although the map is chosen; nothing while the map works. */
@Composable
fun BandMapNote(vm: MainViewModel) {
    val allowed by vm.bandBudget.mapAllowed.collectAsStateWithLifecycle()
    val wanted by vm.bandMap.collectAsStateWithLifecycle()
    if (allowed || !wanted) return
    Text(
        tr("The band shows text: it has taken all the map data it can before a restart. Restart the band, then confirm in Settings.", "Đồng hồ đang hiện chữ: đã nhận hết lượng dữ liệu bản đồ cho phép. Hãy khởi động lại đồng hồ, rồi xác nhận trong Cài đặt."),
        style = MaterialTheme.typography.bodySmall,
        color = LocalStatusColors.current.warn,
    )
}

/** From where to where, over the map while choosing. */
@Composable
fun TripEnds(d: Destination, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val fg = MaterialTheme.colorScheme.onSurface
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        MapButton(onBack, tr("Back", "Quay lại")) { MapGlyph(R.drawable.ic_back, it) }
        Spacer(Modifier.width(10.dp))
        Row(
            Modifier.weight(1f).clip(RoundedCornerShape(26.dp)).background(MaterialTheme.colorScheme.surface).padding(horizontal = 18.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                StatusDot(LocalStatusColors.current.accent, size = 11.dp)
                Box(Modifier.padding(vertical = 3.dp).width(1.dp).height(20.dp).background(muted))
                Box(Modifier.size(10.dp).background(fg, RoundedCornerShape(2.dp)))
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(tr("Your location", "Vị trí của bạn"), style = MaterialTheme.typography.titleMedium, color = LocalStatusColors.current.accent)
                NDivider(Modifier.padding(vertical = 7.dp))
                Text(d.name.substringBefore(" · "), style = MaterialTheme.typography.titleMedium, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** [RouteLabels] names, which stay English in the core module, in the user's language. */
private fun labelOf(name: String) = when (name) {
    "Fastest" -> tr("Fastest", "Nhanh nhất")
    "Shortest" -> tr("Shortest", "Ngắn nhất")
    "Fewest turns" -> tr("Fewest turns", "Ít rẽ nhất")
    else -> tr("Alternative", "Đường khác")
}
