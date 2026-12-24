package com.minavigate.app

import android.app.ActivityManager
import android.content.Context
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.util.Log
import com.minavigate.log.CappedLog
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * What happened on a ride, kept on the phone for reading afterwards: logcat is overwritten within the hour. At most 10 MB, in the
 * app's own storage that is never backed up, and without places, streets or keys ([com.minavigate.log.LogScrub]).
 * Read with `tools/pull-ride-log.sh`.
 */
object RideLog {
    private val io = Executors.newSingleThreadExecutor { Thread(it, "ride-log").apply { isDaemon = true } }
    private val time = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)
    private var log: CappedLog? = null

    fun open(app: Context) {
        io.execute { log = CappedLog(File(app.noBackupFilesDir, "ride-log")) }
        add("==== app ${BuildConfig.VERSION_NAME}, Android ${Build.VERSION.SDK_INT}, ${Build.MODEL}")
        // HyperOS may kill the app in the background; this is the only trace of it.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) runCatching {
            app.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(null, 0, 3).forEach {
                add("earlier exit at ${synchronized(time) { time.format(Date(it.timestamp)) }}: reason ${it.reason}, status ${it.status}, importance ${it.importance}")
            }
        }
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            add("CRASH on ${t.name}: ${e.javaClass.name}: ${e.message}")
            generateSequence(e) { it.cause }.take(3).forEach { c -> c.stackTrace.take(12).forEach { add("  at $it") } }
            runCatching { io.submit {}.get(1, TimeUnit.SECONDS) }
            before?.uncaughtException(t, e)
        }
    }

    fun add(line: String) {
        val stamp = synchronized(time) { time.format(Date()) }
        // A full disk must not stop navigation.
        io.execute { runCatching { log?.write(stamp, line) } }
    }

    /** To logcat and the file. */
    fun d(tag: String, line: String) { Log.d(tag, line); add(line) }

    fun w(tag: String, line: String) { Log.w(tag, line); add(line) }

    /** Phone state once a minute of riding. */
    fun phone(app: Context, bandBytes: Long) {
        val battery = app.getSystemService(BatteryManager::class.java).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        val power = app.getSystemService(PowerManager::class.java)
        add("phone battery $battery %, screen ${if (power.isInteractive) "on" else "off"}, saver ${power.isPowerSaveMode}, band bytes $bandBytes")
    }
}
