package com.minavigate.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.minavigate.app.ui.theme.ActionBlue
import com.minavigate.app.ui.theme.LocalStatusColors
import com.minavigate.app.ui.theme.NothingRed

// Nothing-style building blocks (adapted from the author's NotiGuard, MIT), laid out the Mi Fitness way:
// soft cards, pill buttons, a device hero. Corners come from MaterialTheme.shapes so they stay consistent.


@Composable
fun StatusDot(color: Color, modifier: Modifier = Modifier, size: Dp = 8.dp) {
    Canvas(modifier.size(size)) { drawCircle(color = color) }
}

/** Sized on both axes: a height-only modifier leaves the default 40dp width and the ring renders off-center. */
@Composable
fun NSpinner(modifier: Modifier = Modifier, size: Dp = 16.dp) {
    CircularProgressIndicator(modifier.size(size), color = LocalStatusColors.current.accent, strokeWidth = 2.dp, trackColor = Color.Transparent)
}

/** Mi Fitness-style group title: small label above a card, no rule. */
@Composable
fun SectionHeader(text: String, trailing: String? = null) {
    Row(
        Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 14.dp, bottom = 2.dp).semantics { heading() },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(6.dp).background(NothingRed, CircleShape))
        Spacer(Modifier.width(8.dp))
        Text(text, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        trailing?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

/** Unchecked state uses grey so it stays visible on the black surface (3:1 component contrast). */
@Composable
fun NSwitch(checked: Boolean, onCheckedChange: ((Boolean) -> Unit)?, modifier: Modifier = Modifier, enabled: Boolean = true) {
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        modifier = modifier,
        enabled = enabled,
        colors = SwitchDefaults.colors(
            checkedTrackColor = LocalStatusColors.current.accent,
            checkedThumbColor = Color.White,
            uncheckedThumbColor = MaterialTheme.colorScheme.onSurfaceVariant,
            uncheckedBorderColor = MaterialTheme.colorScheme.onSurfaceVariant,
            uncheckedTrackColor = MaterialTheme.colorScheme.surface,
        ),
    )
}

/** Soft rounded card, the container for every group. */
@Composable
fun NCard(modifier: Modifier = Modifier, padding: Dp = 16.dp, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(MaterialTheme.colorScheme.surface)
            .padding(padding),
        content = content,
    )
}

@Composable
fun NDivider(modifier: Modifier = Modifier) {
    HorizontalDivider(modifier, color = MaterialTheme.colorScheme.outline)
}

/** Key/value row: key on the left, value on the right. */
@Composable
fun NKeyValue(key: String, value: String, valueColor: Color = MaterialTheme.colorScheme.onSurface) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(key, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.labelLarge, color = valueColor)
    }
}

/** One metric in the hero strip: small caption over a value, with a status dot. */
@Composable
fun RowScope.NStatTile(label: String, value: String, dot: Color) {
    Column(
        Modifier
            .weight(1f)
            .clip(MaterialTheme.shapes.medium)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            StatusDot(dot, size = 6.dp)
            Spacer(Modifier.width(6.dp))
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(4.dp))
        Text(value, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface, maxLines = 1)
    }
}

/**
 * Numbered checklist row ("1 Bluetooth access ... Allow"). A done step drops its action and shows a
 * green tick so the remaining work stands out.
 */
@Composable
fun NStepRow(index: Int, title: String, detail: String, done: Boolean, action: String?, onAction: () -> Unit) {
    val status = LocalStatusColors.current
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "$index",
            Modifier.width(32.dp),
            style = MaterialTheme.typography.labelLarge,
            color = if (done) MaterialTheme.colorScheme.onSurfaceVariant else NothingRed,
        )
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(10.dp))
        if (done) {
            CheckMark(status.ok)
        } else if (action != null) {
            NPillButton(action, onClick = onAction, compact = true)
        }
    }
}

@Composable
private fun CheckMark(color: Color) {
    Canvas(Modifier.size(22.dp)) {
        drawCircle(color.copy(alpha = 0.16f))
        val p = Path().apply {
            moveTo(size.width * 0.30f, size.height * 0.52f)
            lineTo(size.width * 0.45f, size.height * 0.66f)
            lineTo(size.width * 0.71f, size.height * 0.38f)
        }
        drawPath(p, color, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

/** Filled pill — the one primary action per card. */
@Composable
fun NPillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    accent: Boolean = false,
    compact: Boolean = false,
) {
    Button(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        shape = CircleShape,
        contentPadding = if (compact) PaddingValues(horizontal = 14.dp, vertical = 4.dp) else PaddingValues(horizontal = 20.dp, vertical = 14.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = if (accent) ActionBlue else MaterialTheme.colorScheme.primary,
            contentColor = if (accent) Color.White else MaterialTheme.colorScheme.onPrimary,
            disabledContainerColor = MaterialTheme.colorScheme.surfaceVariant,
            disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        ),
    ) { Text(text, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center) }
}

@Composable
fun NGhostButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    OutlinedButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        shape = CircleShape,
        border = BorderStroke(1.dp, if (enabled) MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f) else MaterialTheme.colorScheme.outline),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelMedium,
            color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
fun NProgress(progress: Float?, modifier: Modifier = Modifier, color: Color = LocalStatusColors.current.accent) {
    val m = modifier.fillMaxWidth().height(4.dp).clip(CircleShape)
    val track = MaterialTheme.colorScheme.surfaceVariant
    if (progress == null) {
        LinearProgressIndicator(m, color = color, trackColor = track)
    } else {
        LinearProgressIndicator(progress = { progress }, modifier = m, color = color, trackColor = track, drawStopIndicator = {})
    }
}

/** Pill segmented control; the active segment is tinted. */
@Composable
fun <T> NSegmented(
    options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit, modifier: Modifier = Modifier,
    /** Drawn instead of the label, which screen readers still get. */
    icon: ((T) -> Int)? = null,
) {
    Row(
        modifier
            .fillMaxWidth()
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        options.forEach { (value, label) ->
            val active = value == selected
            Box(
                Modifier
                    .weight(1f)
                    .clip(CircleShape)
                    .background(if (active) LocalStatusColors.current.accent.copy(alpha = 0.18f) else Color.Transparent)
                    .clickable(onClickLabel = label) { onSelect(value) }
                    .padding(vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                val c = if (active) LocalStatusColors.current.accent else MaterialTheme.colorScheme.onSurfaceVariant
                if (icon != null) MapGlyph(icon(value), c, 26.dp)
                else Text(label, style = MaterialTheme.typography.labelLarge, color = c)
            }
        }
    }
}

/**
 * Line drawing of a Band 9: pill body, strap stubs, AMOLED screen showing a turn arrow and a dot-matrix
 * route — what the band will look like once the app is on it. [active] lights the arrow up.
 */
@Composable
fun BandGlyph(active: Boolean, modifier: Modifier = Modifier) {
    val strap = MaterialTheme.colorScheme.surfaceVariant
    val rim = MaterialTheme.colorScheme.onSurfaceVariant
    val dots = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
    val arrow = if (active) NothingRed else MaterialTheme.colorScheme.onSurfaceVariant
    Canvas(modifier.size(width = 64.dp, height = 112.dp)) {
        val w = size.width
        val h = size.height
        val bodyW = w * 0.78f
        val bodyH = h * 0.62f
        val bodyLeft = (w - bodyW) / 2
        val bodyTop = (h - bodyH) / 2
        val strapW = w * 0.56f
        drawRoundRect(strap, Offset((w - strapW) / 2, 0f), Size(strapW, h), CornerRadius(strapW / 2))
        drawRoundRect(Color.Black, Offset(bodyLeft, bodyTop), Size(bodyW, bodyH), CornerRadius(bodyW / 2))
        drawRoundRect(rim, Offset(bodyLeft, bodyTop), Size(bodyW, bodyH), CornerRadius(bodyW / 2), style = Stroke(1.2.dp.toPx()))

        // Route as a dotted line rising to the turn.
        val cx = w / 2
        val step = 4.dp.toPx()
        var y = bodyTop + bodyH * 0.86f
        while (y > bodyTop + bodyH * 0.52f) {
            drawCircle(dots, 1.dp.toPx(), Offset(cx, y))
            y -= step
        }
        // Right-turn arrow.
        val turnY = bodyTop + bodyH * 0.46f
        val p = Path().apply {
            moveTo(cx, bodyTop + bodyH * 0.58f)
            lineTo(cx, turnY)
            lineTo(cx + bodyW * 0.24f, turnY)
        }
        drawPath(p, arrow, style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        val head = Path().apply {
            moveTo(cx + bodyW * 0.32f, turnY)
            lineTo(cx + bodyW * 0.18f, turnY - bodyW * 0.12f)
            lineTo(cx + bodyW * 0.18f, turnY + bodyW * 0.12f)
            close()
        }
        drawPath(head, arrow)
    }
}
