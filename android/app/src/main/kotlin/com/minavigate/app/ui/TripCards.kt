package com.minavigate.app.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.minavigate.app.R
import com.minavigate.app.tr
import com.minavigate.app.ui.theme.LocalStatusColors
import com.minavigate.app.ui.theme.NothingRed
import com.minavigate.nav.Guidance
import com.minavigate.nav.RouteManeuver
import kotlinx.coroutines.delay

/** The next turn, a card over the map in the style of the route choice: icon, distance, street, and what follows soon. */
@Composable
fun TurnCard(g: Guidance.Active, modifier: Modifier = Modifier, then: Pair<RouteManeuver, Int>? = null) {
    val accent = LocalStatusColors.current.accent
    val fg = MaterialTheme.colorScheme.onSurface
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val shape = RoundedCornerShape(24.dp)
    Column(modifier.fillMaxWidth().shadow(4.dp, shape).clip(shape).background(MaterialTheme.colorScheme.surface).padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(64.dp).clip(RoundedCornerShape(16.dp)).background(accent.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
                maneuverIcon(g.maneuver)?.let { Image(it, null, Modifier.size(44.dp), colorFilter = ColorFilter.tint(accent)) }
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    (if (g.distanceM >= 0) distance(g.distanceM) else nameOf(g.maneuver)) + (g.roundaboutExit?.let { tr(" · exit $it", " · lối ra $it") } ?: ""),
                    fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.ExtraBold, color = fg, maxLines = 1,
                )
                Text(g.street.ifEmpty { nameOf(g.maneuver) }, style = MaterialTheme.typography.titleMedium, color = muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        then?.let { (m, gapM) ->
            NDivider(Modifier.padding(vertical = 10.dp))
            Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(tr("Then", "Sau đó"), style = MaterialTheme.typography.bodyMedium, color = muted)
                Spacer(Modifier.width(8.dp))
                maneuverIcon(m.maneuver)?.let { Image(it, null, Modifier.size(22.dp), colorFilter = ColorFilter.tint(fg)) }
                Spacer(Modifier.width(8.dp))
                Text("${distance(gapM)} ${m.street}", style = MaterialTheme.typography.bodyMedium, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** Time left, distance and arrival, with Stop; [note] is where the trip goes or what is happening to it. */
@Composable
fun TripRow(turn: Guidance.Active?, note: String, onStop: (() -> Unit)?) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    // Standing still changes nothing in [turn], yet the arrival moves on with the clock.
    val arrival by produceState("", turn?.remainingS) {
        while (true) { value = clockIn(turn?.remainingS ?: 0); delay(5_000) }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(
                turn?.takeIf { it.remainingS >= 0 }?.let { minutes(it.remainingS.toDouble()) } ?: tr("On the way", "Đang đi"),
                fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.ExtraBold, color = LocalStatusColors.current.accent,
            )
            val facts = listOfNotNull(
                turn?.takeIf { it.remainingM >= 0 }?.let { distance(it.remainingM) },
                turn?.takeIf { it.remainingS >= 0 }?.let { tr("arrive $arrival", "đến lúc $arrival") },
            )
            if (facts.isNotEmpty()) Text(facts.joinToString(" · "), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
            Text(note, style = MaterialTheme.typography.bodySmall, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (onStop != null) {
            Spacer(Modifier.width(12.dp))
            Row(
                Modifier.height(48.dp).clip(CircleShape).background(NothingRed).clickable(onClickLabel = tr("Stop guidance", "Dừng chỉ đường"), onClick = onStop).padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
            ) {
                MapGlyph(R.drawable.ic_close, Color.White, 18.dp)
                Spacer(Modifier.width(8.dp))
                Text(tr("Stop", "Dừng"), style = MaterialTheme.typography.titleMedium, color = Color.White)
            }
        }
    }
}
