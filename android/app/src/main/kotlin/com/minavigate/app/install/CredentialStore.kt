package com.minavigate.app.install

import android.content.Context
import android.net.Uri
import com.minavigate.install.BandCredentials
import com.minavigate.install.WearableLogImporter

/**
 * Keeps the band's auth key in app-private storage (not readable by other apps, excluded from
 * backup via allowBackup=false). It is the user's own device key, imported from their own log export.
 */
class CredentialStore(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("band_credentials", Context.MODE_PRIVATE)

    fun load(): BandCredentials? {
        val key = BandCredentials.parseHexKey(prefs.getString(K_KEY, null) ?: return null) ?: return null
        return BandCredentials(prefs.getString(K_DID, "") ?: "", prefs.getString(K_MODEL, "") ?: "", prefs.getString(K_NAME, "") ?: "", key)
    }

    fun save(c: BandCredentials) {
        prefs.edit()
            .putString(K_DID, c.did).putString(K_MODEL, c.model).putString(K_NAME, c.name).putString(K_KEY, c.authKeyHex)
            .apply()
    }

    fun clear() = prefs.edit().clear().apply()

    /** Reads the Mi Fitness log zip the user picked; returns the band found, or null. */
    fun importFromLogZip(uri: Uri): BandCredentials? {
        val found = app.contentResolver.openInputStream(uri)?.use { WearableLogImporter.parseZip(it) } ?: return null
        return WearableLogImporter.pickBand(found)?.also(::save)
    }

    private companion object {
        const val K_DID = "did"
        const val K_MODEL = "model"
        const val K_NAME = "name"
        const val K_KEY = "auth_key"
    }
}
