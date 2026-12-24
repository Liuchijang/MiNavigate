package com.minavigate.app.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.minavigate.app.install.BandAppTask
import com.minavigate.app.install.BandAppVersion
import com.minavigate.app.tr
import com.minavigate.app.ui.theme.LocalStatusColors

fun needsUpdate(v: BandAppVersion, bundled: Long?) = v is BandAppVersion.Installed && bundled != null && v.versionCode < bundled

fun bandAppLabel(v: BandAppVersion, bundled: Long?) = when (v) {
    BandAppVersion.Unknown -> tr("Unknown", "Chưa rõ")
    BandAppVersion.NotInstalled -> tr("None", "Chưa có")
    is BandAppVersion.Installed -> if (needsUpdate(v, bundled)) "v${v.versionCode} → v$bundled" else "v${v.versionCode}"
}

/** Install, update, check and remove the app on the band. */
@Composable
fun BandAppCard(vm: MainViewModel, actions: ScreenActions) {
    val app = vm.bandApp
    val task by app.task.collectAsStateWithLifecycle()
    val version by app.version.collectAsStateWithLifecycle()
    val creds by vm.credentials.collectAsStateWithLifecycle()
    val status = LocalStatusColors.current
    val working = task is BandAppTask.Working
    val enabled = creds != null && !working
    var confirmRemove by rememberSaveable { mutableStateOf(false) }

    SectionHeader(tr("Band app", "App trên đồng hồ"), if (needsUpdate(version, app.bundled)) tr("update available", "có bản mới") else null)
    NCard(Modifier.animateContentSize(), padding = 20.dp) {
        NKeyValue(
            tr("On the band", "Trên đồng hồ"),
            when (val v = version) {
                BandAppVersion.Unknown -> tr("not checked", "chưa kiểm tra")
                BandAppVersion.NotInstalled -> tr("not installed", "chưa cài")
                is BandAppVersion.Installed -> "v${v.versionCode}"
            },
        )
        NKeyValue(tr("In this app", "Trong app này"), app.bundled?.let { "v$it" } ?: tr("missing", "thiếu"), if (app.bundled == null) status.bad else MaterialTheme.colorScheme.onSurface)
        when (val t = task) {
            is BandAppTask.Working -> {
                Spacer(Modifier.height(10.dp))
                NKeyValue(t.step, t.progress?.let { "${(it * 100).toInt()}%" } ?: "…", status.warn)
                Spacer(Modifier.height(6.dp))
                NProgress(t.progress)
            }
            is BandAppTask.Done -> Note(t.message, status.ok)
            is BandAppTask.Failed -> Note(t.reason, status.bad)
            BandAppTask.Idle -> if (creds == null) Note(tr("Import the band key above first", "Hãy nhập khoá đồng hồ ở trên trước"), MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(16.dp))
        if (working) {
            NGhostButton(tr("Cancel", "Huỷ"), onClick = app::cancel, modifier = Modifier.fillMaxWidth())
            return@NCard
        }
        val current = version is BandAppVersion.Installed && !needsUpdate(version, app.bundled)
        NPillButton(
            when {
                needsUpdate(version, app.bundled) -> tr("Update to v${app.bundled}", "Cập nhật lên v${app.bundled}")
                current -> tr("Reinstall", "Cài lại")
                else -> tr("Install on band", "Cài lên đồng hồ")
            },
            onClick = { actions.withBand(app::install) },
            modifier = Modifier.fillMaxWidth(),
            enabled = enabled && app.bundled != null,
            accent = !current,
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NGhostButton(tr("Check version", "Kiểm tra"), onClick = { actions.withBand(app::check) }, modifier = Modifier.weight(1f), enabled = enabled)
            NGhostButton(tr("Remove", "Gỡ"), onClick = { confirmRemove = true }, modifier = Modifier.weight(1f), enabled = enabled && version != BandAppVersion.NotInstalled)
        }
    }

    if (confirmRemove) AlertDialog(
        onDismissRequest = { confirmRemove = false },
        title = { Text(tr("Remove MiNavigate from the band?", "Gỡ MiNavigate khỏi đồng hồ?")) },
        text = { Text(tr("Directions will no longer show on the band until you install it again.", "Đồng hồ sẽ không hiện chỉ đường cho đến khi bạn cài lại.")) },
        confirmButton = { TextButton({ confirmRemove = false; actions.withBand(app::remove) }) { Text(tr("Remove", "Gỡ")) } },
        dismissButton = { TextButton({ confirmRemove = false }) { Text(tr("Keep", "Giữ lại")) } },
    )
}

@Composable
private fun Note(text: String, color: Color) {
    Spacer(Modifier.height(8.dp))
    Text(text, style = MaterialTheme.typography.bodySmall, color = color)
}
