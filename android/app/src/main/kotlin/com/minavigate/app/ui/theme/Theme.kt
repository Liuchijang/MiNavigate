package com.minavigate.app.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.minavigate.app.R

// Design system adapted from the author's NotiGuard (MIT, D:\Code\NotiGuard) so all their apps share
// the same look: monochrome with a red accent dot, here with a rounded typeface. Layout borrows Mi Fitness's
// grammar (device hero, soft rounded cards, pill buttons) since users come to this app from Mi Fitness.


/** Signature red: section dots, Stop, the destination. Red *text* uses [StatusColors.bad], which meets contrast on black. */
val NothingRed = Color(0xFFD71921)

@Immutable
data class StatusColors(val ok: Color, val warn: Color, val bad: Color, /** Turn arrows, the route, whatever is selected. */ val accent: Color)

/** Filled main buttons, in both themes; carries white text. */
val ActionBlue = Color(0xFF0B63F6)

private val DarkStatus = StatusColors(ok = Color(0xFF3DDC84), warn = Color(0xFFFFB733), bad = Color(0xFFFF4A52), accent = Color(0xFF4C8DFF))
private val LightStatus = StatusColors(ok = Color(0xFF00873A), warn = Color(0xFF9A6700), bad = NothingRed, accent = ActionBlue)

val LocalStatusColors = staticCompositionLocalOf { DarkStatus }

private val DarkColors = darkColorScheme(
    primary = Color(0xFFF2F2F2),
    onPrimary = Color(0xFF000000),
    secondary = Color(0xFFEDEDED),
    onSecondary = Color(0xFF000000),
    background = Color(0xFF000000),
    onBackground = Color(0xFFF2F2F2),
    surface = Color(0xFF111111),
    onSurface = Color(0xFFF2F2F2),
    surfaceVariant = Color(0xFF1C1C1C),
    onSurfaceVariant = Color(0xFF8C8C8C),
    outline = Color(0xFF262626),
    error = Color(0xFFFF4A52),
    onError = Color(0xFFFFFFFF),
    tertiary = Color(0xFFBDBDBD),
)

// Light mode follows Mi Fitness: grey page, white cards.
private val LightColors = lightColorScheme(
    primary = Color(0xFF0A0A0A),
    onPrimary = Color(0xFFFFFFFF),
    secondary = Color(0xFF1A1A1A),
    onSecondary = Color(0xFFFFFFFF),
    background = Color(0xFFF2F2F2),
    onBackground = Color(0xFF0A0A0A),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF0A0A0A),
    surfaceVariant = Color(0xFFF2F2F2),
    onSurfaceVariant = Color(0xFF6B6B6B),
    outline = Color(0xFFE2E2E2),
    error = NothingRed,
    onError = Color(0xFFFFFFFF),
    tertiary = Color(0xFF4A4A4A),
)

// Nunito's round stroke ends match the icons; nothing is lighter than Medium, and no caps with wide spacing (user,
// 2026-12-22: the former mono labels looked thin and stiff). One file per
// weight: HyperOS ignored the weight of the variable font and drew its hairline default.

private val rounded = FontFamily(
    Font(R.font.nunito_medium, FontWeight.Medium), Font(R.font.nunito_semibold, FontWeight.SemiBold),
    Font(R.font.nunito_bold, FontWeight.Bold), Font(R.font.nunito_extrabold, FontWeight.ExtraBold),
)

private fun style(weight: FontWeight, size: Int, line: Int) =
    TextStyle(fontFamily = rounded, fontWeight = weight, fontSize = size.sp, lineHeight = line.sp)

private val NTypography = Typography(
    headlineSmall = style(FontWeight.ExtraBold, 23, 29),
    titleLarge = style(FontWeight.ExtraBold, 20, 26),
    titleMedium = style(FontWeight.Bold, 17, 23),
    titleSmall = style(FontWeight.Bold, 15, 20),
    bodyLarge = style(FontWeight.SemiBold, 16, 22),
    bodyMedium = style(FontWeight.SemiBold, 15, 21),
    bodySmall = style(FontWeight.Medium, 14, 19),
    labelLarge = style(FontWeight.Bold, 15, 20),
    labelMedium = style(FontWeight.Bold, 13, 18),
    labelSmall = style(FontWeight.SemiBold, 13, 18),
)

private val NShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(22.dp),
)

@Composable
fun MiNavTheme(darkTheme: Boolean, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalStatusColors provides if (darkTheme) DarkStatus else LightStatus) {
        MaterialTheme(
            colorScheme = if (darkTheme) DarkColors else LightColors,
            typography = NTypography,
            shapes = NShapes,
            content = content,
        )
    }
}
