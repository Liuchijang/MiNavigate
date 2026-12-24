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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.minavigate.app.BuildConfig
import com.minavigate.app.Lang
import com.minavigate.app.Language
import com.minavigate.app.install.BandAccess
import com.minavigate.app.render.MapStyles
import com.minavigate.app.tr
import com.minavigate.app.ui.theme.LocalStatusColors
import com.minavigate.protocol.MapMode

@Composable
fun ColumnScope.SettingsPage(vm: MainViewModel, access: BandAccess, actions: ScreenActions) {
    val creds by vm.credentials.collectAsStateWithLifecycle()
    val status = LocalStatusColors.current
    val muted = MaterialTheme.colorScheme.onSurfaceVariant

    val steps = listOf(access.permissionsGranted, access.bluetoothOn, creds != null, access.guidanceAccess, access.backgroundLocation, access.companion)
    SectionHeader(tr("Setup", "Thiết lập"), "${steps.count { it }}/${steps.size} ${tr("ready", "xong")}")
    NCard {
        NStepRow(1, tr("Bluetooth access", "Quyền Bluetooth"), tr("Lets MiNavigate talk to your band directly", "Để MiNavigate nói chuyện thẳng với đồng hồ"), access.permissionsGranted, tr("Allow", "Cho phép"), actions.grantAccess)
        NDivider(Modifier.padding(start = 32.dp))
        NStepRow(2, "Bluetooth", if (access.bluetoothOn) tr("On", "Đang bật") else tr("Off — the band is unreachable", "Đang tắt — không tới được đồng hồ"), access.bluetoothOn, tr("Turn on", "Bật"), actions.grantAccess)
        NDivider(Modifier.padding(start = 32.dp))
        NStepRow(
            3, tr("Band key", "Khoá đồng hồ"),
            creds?.let { "${it.model} · ${tr("imported", "đã nhập")}" } ?: tr("Mi Fitness → Profile → About, tap ~6× to export logs, then pick the zip", "Mi Fitness → Hồ sơ → Giới thiệu, chạm khoảng 6 lần để xuất log, rồi chọn file zip"),
            creds != null, tr("Import", "Nhập"), actions.importKey,
        )
        if (creds != null) {
            Row(Modifier.padding(start = 32.dp, bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NGhostButton(tr("Re-import", "Nhập lại"), onClick = actions.importKey)
                NGhostButton(tr("Remove", "Xoá"), onClick = vm::clearKey)
            }
        }
        NDivider(Modifier.padding(start = 32.dp))
        NStepRow(
            4, tr("Read Google Maps", "Đọc Google Maps"),
            if (access.guidanceAccess) tr("Allowed", "Đã cho phép") else tr("Notification access lets MiNavigate read Google Maps' turn-by-turn", "Quyền đọc thông báo để lấy chỉ đường của Google Maps"),
            access.guidanceAccess, tr("Allow", "Cho phép"), actions.openNotificationAccess,
        )
        NDivider(Modifier.padding(start = 32.dp))
        NStepRow(
            5, tr("Map with the screen off", "Bản đồ khi tắt màn hình"),
            if (access.backgroundLocation) tr("Location: allowed all the time", "Vị trí: luôn cho phép")
            else tr("Location → \"Allow all the time\", so the band map follows you while the phone is in your pocket", "Vị trí → \"Luôn cho phép\", để bản đồ trên đồng hồ chạy theo khi điện thoại ở trong túi"),
            access.backgroundLocation, tr("Allow", "Cho phép"),
            if (access.locationGranted) actions.grantBackgroundLocation else actions.grantLocation,
        )
        NDivider(Modifier.padding(start = 32.dp))
        NStepRow(
            6, tr("Band as companion", "Liên kết đồng hồ"),
            if (access.companion) tr("Linked", "Đã liên kết") else tr("Lets navigation start the band map by itself when Google Maps starts", "Để bản đồ trên đồng hồ tự bật khi Google Maps bắt đầu chỉ đường"),
            access.companion, tr("Link", "Liên kết"), actions.linkCompanion,
        )
    }

    val haptics by vm.guidance.settings.collectAsStateWithLifecycle()
    val bandMap by vm.bandMap.collectAsStateWithLifecycle()
    val mode by vm.mode.collectAsStateWithLifecycle()
    SectionHeader(tr("Appearance", "Giao diện"), tr("app, map and band", "app, bản đồ, đồng hồ"))
    NCard { NSegmented(listOf(MapMode.DARK to tr("Dark", "Tối"), MapMode.NORMAL to tr("Light", "Sáng")), mode, vm::setMode) }

    SectionHeader(tr("Language", "Ngôn ngữ"), tr("app and band", "app và đồng hồ"))
    NCard { NSegmented(listOf(Lang.VI to "Tiếng Việt", Lang.EN to "English"), Language.now, vm::setLanguage) }

    SectionHeader(tr("On the band", "Trên đồng hồ"))
    NCard { NSegmented(listOf(false to tr("Text", "Chữ"), true to tr("Map", "Bản đồ")), bandMap, vm::setBandMap) }
    BandMapData(vm)

    SectionHeader(tr("Vibration", "Rung"))
    NCard {
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(tr("Different buzz for left and right", "Rung khác nhau cho trái và phải"), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
                Text(
                    if (haptics.distinctSides) tr("Left 1 · right 2 · U-turn/roundabout 3 · arrival 3 long", "Trái 1 · phải 2 · quay đầu/vòng xuyến 3 · đến nơi 3 dài")
                    else tr("Every turn: 1 short at ${haptics.prepareM} m, 2 long at ${haptics.turnM} m", "Mỗi lần rẽ: 1 ngắn khi còn ${haptics.prepareM} m, 2 dài khi còn ${haptics.turnM} m"),
                    style = MaterialTheme.typography.bodySmall,
                    color = muted,
                )
            }
            NSwitch(haptics.distinctSides, vm.guidance::setDistinctSides)
        }
    }

    BandAppCard(vm, actions)

    SectionHeader(tr("About", "Thông tin"))
    NCard {
        NKeyValue(tr("Version", "Phiên bản"), BuildConfig.VERSION_NAME)
        Spacer(Modifier.height(4.dp))
        Text(MapStyles.ATTRIBUTION, style = MaterialTheme.typography.bodySmall, color = muted)
    }
}

/** The same with its explanation, and the way to say the band was restarted at any time. */
@Composable
private fun BandMapData(vm: MainViewModel) {
    val allowed by vm.bandBudget.mapAllowed.collectAsStateWithLifecycle()
    NCard {
        BandDataBar(vm)
        Spacer(Modifier.height(6.dp))
        Text(
            tr("The band restarts by itself after about 3 MB, so the map changes to text before that. Restart the band to use the map again, and only then tap the button.", "Đồng hồ tự khởi động lại sau khoảng 3 MB, nên bản đồ chuyển sang chữ trước mức đó. Khởi động lại đồng hồ để dùng tiếp bản đồ, xong rồi mới bấm nút này."),
            style = MaterialTheme.typography.bodySmall,
            color = if (allowed) MaterialTheme.colorScheme.onSurfaceVariant else LocalStatusColors.current.warn,
        )
        // At the limit the bar above has this button.
        if (allowed) {
            Spacer(Modifier.height(8.dp))
            NGhostButton(tr("I have restarted the band", "Tôi đã khởi động lại đồng hồ"), onClick = vm.bandBudget::reset)
        }
    }
}
