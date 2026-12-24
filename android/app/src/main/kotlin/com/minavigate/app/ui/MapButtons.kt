package com.minavigate.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.minavigate.app.Lang
import com.minavigate.app.Language
import com.minavigate.app.R
import com.minavigate.app.tr
import com.minavigate.app.ui.theme.LocalStatusColors
import com.minavigate.protocol.MapMode

@Composable
fun MapButton(onClick: () -> Unit, label: String, active: Boolean = false, glyph: @Composable (Color) -> Unit) {
    Box(
        Modifier.size(52.dp).shadow(4.dp, CircleShape).clip(CircleShape)
            .background(MaterialTheme.colorScheme.surface)
            .clickable(onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { glyph(if (active) LocalStatusColors.current.accent else MaterialTheme.colorScheme.onSurface) }
}

/** One switch for the app, the phone map and the band map; shows what a tap switches to. */
@Composable
fun ThemeButton(mode: MapMode, set: (MapMode) -> Unit) {
    val dark = mode == MapMode.DARK
    MapButton({ set(if (dark) MapMode.NORMAL else MapMode.DARK) }, if (dark) tr("Switch to light", "Chuyển sang sáng") else tr("Switch to dark", "Chuyển sang tối")) {
        MapGlyph(if (dark) R.drawable.ic_sun else R.drawable.ic_moon, it)
    }
}

/** App and band language; shows what a tap switches to. */
@Composable
fun LanguageButton(set: (Lang) -> Unit) {
    val other = if (Language.now == Lang.VI) Lang.EN else Lang.VI
    MapButton({ set(other) }, if (other == Lang.VI) "Chuyển sang tiếng Việt" else "Switch to English") {
        Text(other.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = it)
    }
}

@Composable
fun MapGlyph(id: Int, colour: Color, size: Dp = 24.dp) = Image(painterResource(id), null, Modifier.size(size), colorFilter = ColorFilter.tint(colour))

/** Round button to another page, with a line glyph. */
@Composable
fun PageButton(p: Page, go: (Page) -> Unit) = MapButton({ go(p) }, p.label) { c ->
    val back = MaterialTheme.colorScheme.surface
    Canvas(Modifier.size(24.dp)) { drawTabIcon(p, c, back) }
}

private fun DrawScope.drawTabIcon(p: Page, c: Color, back: Color) {
    val w = size.width
    val h = size.height
    val stroke = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
    when (p) {
        // Band outline with a turn arrow, the app's subject.
        Page.HOME -> {
            drawRoundRect(c, Offset(w * 0.28f, h * 0.06f), Size(w * 0.44f, h * 0.88f), CornerRadius(w * 0.22f), style = stroke)
            val a = Path().apply {
                moveTo(w * 0.42f, h * 0.66f); lineTo(w * 0.42f, h * 0.44f); lineTo(w * 0.60f, h * 0.44f)
                moveTo(w * 0.54f, h * 0.37f); lineTo(w * 0.61f, h * 0.44f); lineTo(w * 0.54f, h * 0.51f)
            }
            drawPath(a, c, style = stroke)
        }
        // Folded map.
        Page.MAP -> {
            val m = Path().apply {
                moveTo(w * 0.08f, h * 0.22f); lineTo(w * 0.36f, h * 0.10f); lineTo(w * 0.64f, h * 0.22f); lineTo(w * 0.92f, h * 0.10f)
                lineTo(w * 0.92f, h * 0.78f); lineTo(w * 0.64f, h * 0.90f); lineTo(w * 0.36f, h * 0.78f); lineTo(w * 0.08f, h * 0.90f); close()
                moveTo(w * 0.36f, h * 0.10f); lineTo(w * 0.36f, h * 0.78f)
                moveTo(w * 0.64f, h * 0.22f); lineTo(w * 0.64f, h * 0.90f)
            }
            drawPath(m, c, style = stroke)
        }
        // Three sliders, dot-matrix style knobs.
        Page.SETTINGS -> {
            listOf(0.22f to 0.32f, 0.5f to 0.66f, 0.78f to 0.44f).forEach { (y, knob) ->
                drawLine(c, Offset(w * 0.1f, h * y), Offset(w * 0.9f, h * y), stroke.width, StrokeCap.Round)
                drawCircle(back, w * 0.1f, Offset(w * knob, h * y))
                drawCircle(c, w * 0.1f, Offset(w * knob, h * y), style = stroke)
            }
        }
    }
}
