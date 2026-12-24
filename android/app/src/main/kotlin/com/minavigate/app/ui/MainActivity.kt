package com.minavigate.app.ui

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.DocumentsContract
import android.provider.Settings
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.minavigate.app.BuildConfig
import com.minavigate.app.install.BandAccess
import com.minavigate.app.install.BandCompanion
import com.minavigate.app.tr
import com.minavigate.app.ui.theme.MiNavTheme
import com.minavigate.protocol.MapMode
import kotlinx.coroutines.flow.MutableStateFlow

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()
    private val access = MutableStateFlow(BandAccess())

    /** Ask once per launch on our own; afterwards only when the user taps something that needs it. */
    private var autoAsked = false
    private var pending: (() -> Unit)? = null
    private val prefs by lazy { getSharedPreferences("ui", Context.MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        autoAsked = savedInstanceState?.getBoolean(K_AUTO_ASKED) ?: false
        // No foreground service yet; keeping the screen on keeps the app alive during tests.
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val pickLog = registerForActivityResult(OpenLogZip()) { uri -> uri?.let(vm::importKey) }
        val actions = ScreenActions(
            withBand = ::withBandAccess,
            connect = { withBandAccess { vm.connect() } },
            grantAccess = { withBandAccess {} },
            importKey = { pickLog.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) },
            openNotificationAccess = { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) },
            grantLocation = ::requestLocation,
            grantBackgroundLocation = ::requestBackgroundLocation,
            linkCompanion = { withBandAccess(::linkCompanion) },
        )
        setContent {
            val bandAccess by access.collectAsStateWithLifecycle()
            val dark = vm.mode.collectAsStateWithLifecycle().value == MapMode.DARK
            // The app's own setting, not the phone's, decides whether the clock and icons above it are dark.
            SideEffect {
                WindowCompat.getInsetsController(window, window.decorView).run {
                    isAppearanceLightStatusBars = !dark
                    isAppearanceLightNavigationBars = !dark
                }
            }
            MiNavTheme(dark) { MainScreen(vm, bandAccess, actions) }
        }
        if (savedInstanceState == null) { runLabCommand(intent); openShared(intent) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        runLabCommand(intent)
        openShared(intent)
    }

    /** A place shared from Google Maps (text with a link) or opened as a geo: URI becomes the pending destination. */
    private fun openShared(intent: Intent?) {
        val text = when (intent?.action) {
            Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)
            Intent.ACTION_VIEW -> intent.dataString
            else -> null
        } ?: return
        // Consumed once, so a recreation does not offer the same place again.
        intent?.action = null
        vm.trips.openShared(text)
    }

    /** `adb shell am start -f 0x20000000 -n com.minavigate.app/.ui.MainActivity --es lab connect` */
    private fun runLabCommand(intent: Intent?) {
        // For our own tests only; a release build takes no commands from outside.
        if (!BuildConfig.DEBUG) return
        val cmd = intent?.getStringExtra(EXTRA_LAB) ?: return
        // Consumed once, so a later recreation does not replay it.
        intent.removeExtra(EXTRA_LAB)
        when {
            cmd == "connect" -> withBandAccess { vm.connect() }
            cmd.startsWith("tap:") -> tap(cmd.removePrefix("tap:"))
            else -> vm.runCommand(cmd)
        }
    }

    /** Touches our own window at "x,y" px, or drags up from there with "x,y,distance": HyperOS refuses `adb shell input tap`. */
    private fun tap(at: String) {
        val (x, y) = at.split(",").mapNotNull { it.toFloatOrNull() }.takeIf { it.size >= 2 } ?: return
        val drag = at.split(",").getOrNull(2)?.toFloatOrNull() ?: 0f
        val down = SystemClock.uptimeMillis()
        fun send(action: Int, y: Float) {
            val e = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0)
            window.decorView.dispatchTouchEvent(e)
            e.recycle()
        }
        send(MotionEvent.ACTION_DOWN, y)
        if (drag != 0f) for (i in 1..10) window.decorView.postDelayed({ send(MotionEvent.ACTION_MOVE, y - drag * i / 10) }, i * 16L)
        window.decorView.postDelayed({ send(MotionEvent.ACTION_UP, y - drag) }, if (drag != 0f) 200 else 60)
    }

    override fun onResume() {
        super.onResume()
        // The user may have changed permissions or Bluetooth in Settings while we were away.
        access.value = BandAccess.read(this)
        if (!autoAsked && !access.value.permissionsGranted) {
            autoAsked = true
            requestPermissions(userInitiated = false)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(K_AUTO_ASKED, autoAsked)
    }

    private val permissionLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        access.value = BandAccess.read(this)
        val next = pending
        if (result.values.all { it }) {
            next?.let { withBandAccess(it) }
        } else {
            pending = null
            if (next != null) toast(tr("Bluetooth access is needed to reach the band", "Cần quyền Bluetooth để kết nối đồng hồ"))
        }
    }

    private val enableBluetooth = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        access.value = BandAccess.read(this)
        val next = pending
        pending = null
        if (access.value.bluetoothOn) next?.invoke() else if (next != null) toast(tr("Turn Bluetooth on to reach the band", "Hãy bật Bluetooth để kết nối đồng hồ"))
    }

    /** Runs [then] once permissions are granted and Bluetooth is on, asking for whatever is missing first. */
    private fun withBandAccess(then: () -> Unit) {
        val now = BandAccess.read(this).also { access.value = it }
        pending = then
        when {
            !now.permissionsGranted -> requestPermissions(userInitiated = true)
            !now.bluetoothOn -> enableBluetooth.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
            else -> {
                pending = null
                then()
            }
        }
    }

    private fun requestPermissions(userInitiated: Boolean) {
        val missing = access.value.missingPermissions
        // After a second denial Android stops showing the dialog and the launcher returns "denied" at once;
        // the only way forward then is the app's settings page.
        val blocked = prefs.getBoolean(K_ASKED, false) && missing.none { shouldShowRequestPermissionRationale(it) }
        if (blocked && userInitiated) {
            pending = null
            toast(tr("Allow \"Nearby devices\" for MiNavigate", "Hãy cho phép \"Thiết bị ở gần\" cho MiNavigate"))
            openAppSettings()
            return
        }
        if (blocked) return
        prefs.edit().putBoolean(K_ASKED, true).apply()
        permissionLauncher.launch(missing.toTypedArray())
    }

    private val locationLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        access.value = BandAccess.read(this)
        if (result[Manifest.permission.ACCESS_FINE_LOCATION] == false) toast(tr("Precise location is needed to place the map", "Cần vị trí chính xác để đặt bản đồ"))
    }

    private fun requestLocation() {
        val perms = arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        // Once denied twice Android answers "denied" without a dialog; the app settings page is the way out.
        if (prefs.getBoolean(K_LOCATION_ASKED, false) && !shouldShowRequestPermissionRationale(perms[0])) {
            toast(tr("Allow precise location for MiNavigate", "Hãy cho phép vị trí chính xác cho MiNavigate"))
            openAppSettings()
            return
        }
        prefs.edit().putBoolean(K_LOCATION_ASKED, true).apply()
        locationLauncher.launch(perms)
    }

    /** Android 11+ never shows a dialog for this; the request opens the app's location page with "Allow all the time". */
    private fun requestBackgroundLocation() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && prefs.getBoolean(K_BG_LOCATION_ASKED, false) &&
            !shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        ) {
            toast(tr("Location → Allow all the time", "Vị trí → Luôn cho phép"))
            openAppSettings()
            return
        }
        prefs.edit().putBoolean(K_BG_LOCATION_ASKED, true).apply()
        locationLauncher.launch(arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION))
    }

    private val companionLauncher = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        access.value = BandAccess.read(this)
        if (!access.value.companion) toast(tr("Band not linked", "Chưa liên kết đồng hồ"))
    }

    private fun linkCompanion() {
        BandCompanion.associate(
            this,
            launch = { companionLauncher.launch(IntentSenderRequest.Builder(it).build()) },
            failed = { toast(it) },
        )
    }

    /** The only way forward once Android no longer shows its permission dialog. */
    private fun openAppSettings() = startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    private companion object {
        const val K_AUTO_ASKED = "auto_asked"
        const val K_ASKED = "bt_permission_asked"
        const val K_LOCATION_ASKED = "location_permission_asked"
        const val K_BG_LOCATION_ASKED = "bg_location_permission_asked"
        const val EXTRA_LAB = "lab"
    }
}

/** Opens the picker inside Mi Fitness's log export folder, where the key zip lands. */
class OpenLogZip : ActivityResultContracts.OpenDocument() {
    override fun createIntent(context: Context, input: Array<String>): Intent =
        super.createIntent(context, input).putExtra(
            DocumentsContract.EXTRA_INITIAL_URI,
            DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Download/wearablelog"),
        )
}
