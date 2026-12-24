package com.minavigate.app.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.minavigate.app.tr
import com.minavigate.app.ui.theme.LocalStatusColors
import com.minavigate.nav.BandBudget

/** How much of the data the band can take before it restarts is gone, and what that does to its map. */
@Composable
fun BandDataBar(vm: MainViewModel) {
    val used by vm.bandBudget.used.collectAsStateWithLifecycle()
    val status = LocalStatusColors.current
    val full = used >= BandBudget.MAP_LIMIT_BYTES
    val roadsOnly = used >= BandBudget.DETAIL_LIMIT_BYTES
    val color = if (full) status.bad else if (roadsOnly) status.warn else status.ok
    NKeyValue(tr("Data sent to the band", "Dữ liệu đã gửi lên đồng hồ"), "%.1f / %.1f MB".format(used / 1e6, BandBudget.MAP_LIMIT_BYTES / 1e6))
    Spacer(Modifier.height(6.dp))
    NProgress((used.toFloat() / BandBudget.MAP_LIMIT_BYTES).coerceIn(0f, 1f), color = color)
    if (roadsOnly) {
        Spacer(Modifier.height(6.dp))
        Text(
            if (full) tr("The band shows text now. Restart it to use the map again.", "Đồng hồ đang hiện chữ. Khởi động lại đồng hồ để dùng tiếp bản đồ.")
            else tr("Running low: the band map shows roads only.", "Sắp hết: bản đồ trên đồng hồ chỉ còn đường."),
            style = MaterialTheme.typography.bodySmall, color = color,
        )
    }
    if (full) {
        Spacer(Modifier.height(8.dp))
        NGhostButton(tr("I have restarted the band", "Tôi đã khởi động lại đồng hồ"), onClick = vm.bandBudget::reset, modifier = Modifier.fillMaxWidth())
    }
}
