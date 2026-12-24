package com.minavigate.app.install

import android.os.Build
import com.minavigate.install.BandCredentials
import com.minavigate.miwear.MiWearSession
import com.minavigate.miwear.MiWearTransport
import java.util.Locale
import kotlinx.coroutines.CoroutineScope

/** A started session over [transport] that names this phone to the band; [scope] ends it. */
fun startBandSession(transport: MiWearTransport, creds: BandCredentials, scope: CoroutineScope, log: (String) -> Unit): MiWearSession =
    MiWearSession(
        transport, creds.authKey, scope, log,
        phoneModel = Build.MODEL,
        apiLevel = Build.VERSION.SDK_INT.toFloat(),
        region = Locale.getDefault().country.ifEmpty { "VN" }.uppercase(),
    ).also { it.start() }
