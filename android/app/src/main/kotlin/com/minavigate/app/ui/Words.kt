package com.minavigate.app.ui

import android.graphics.BitmapFactory
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import com.minavigate.app.R
import com.minavigate.app.tr
import com.minavigate.nav.Vehicle
import com.minavigate.protocol.Maneuver
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

fun distance(m: Int) = if (m >= 1000) "%.1f km".format(m / 1000.0) else "$m m"

fun minutes(s: Double): String {
    val m = ((s + 59) / 60).toInt()
    return if (m < 60) "$m ${tr("min", "phút")}" else tr("${m / 60} h ${m % 60} min", "${m / 60} giờ ${m % 60} phút")
}

/** Fits a quarter of the row: "33 min", "1:53 h". */
fun shortTime(s: Double): String {
    val m = ((s + 59) / 60).toInt()
    return if (m < 60) minutes(s) else "%d:%02d %s".format(m / 60, m % 60, tr("h", "giờ"))
}

fun clockIn(seconds: Int): String =
    SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(System.currentTimeMillis() + seconds * 1000L))

fun nameOf(m: Maneuver) = when (m) {
    Maneuver.CONTINUE -> tr("Continue", "Đi thẳng")
    Maneuver.SLIGHT_LEFT -> tr("Slight left", "Chếch trái")
    Maneuver.LEFT -> tr("Turn left", "Rẽ trái")
    Maneuver.SHARP_LEFT -> tr("Sharp left", "Ngoặt trái")
    Maneuver.SLIGHT_RIGHT -> tr("Slight right", "Chếch phải")
    Maneuver.RIGHT -> tr("Turn right", "Rẽ phải")
    Maneuver.SHARP_RIGHT -> tr("Sharp right", "Ngoặt phải")
    Maneuver.U_TURN -> tr("U-turn", "Quay đầu")
    Maneuver.U_TURN_RIGHT -> tr("U-turn right", "Quay đầu phải")
    Maneuver.REROUTE -> tr("Rerouting", "Tìm đường mới")
    Maneuver.ROUNDABOUT -> tr("Roundabout", "Vòng xuyến")
    Maneuver.ARRIVE -> tr("Arrive", "Đến nơi")
    Maneuver.DEPART -> tr("Head", "Xuất phát")
}

val VEHICLES = listOf(Vehicle.MOTORCYCLE to R.drawable.ic_moto, Vehicle.CAR to R.drawable.ic_car, Vehicle.BICYCLE to R.drawable.ic_bike, Vehicle.FOOT to R.drawable.ic_walk)

val VEHICLE_LABELS: List<Pair<Vehicle, String>>
    get() = listOf(
        Vehicle.MOTORCYCLE to tr("Moto", "Xe máy"), Vehicle.CAR to tr("Car", "Ô tô"),
        Vehicle.BICYCLE to tr("Bike", "Xe đạp"), Vehicle.FOOT to tr("Walk", "Đi bộ"),
    )

/** The band's own turn icons, bundled into the APK from band/src/common/m at build time. */
@Composable
fun maneuverIcon(m: Maneuver): ImageBitmap? {
    val context = LocalContext.current
    return remember(m) {
        runCatching { context.assets.open("maneuvers/m${m.code}.png").use { BitmapFactory.decodeStream(it) }?.asImageBitmap() }.getOrNull()
    }
}
