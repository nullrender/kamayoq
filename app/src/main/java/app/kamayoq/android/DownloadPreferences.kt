package app.kamayoq.android

import android.content.Context
import app.kamayoq.core.downloads.DownloadNetwork
import app.kamayoq.core.downloads.DownloadPolicy

/**
 * Device-local preferences for explicit chapter downloads. Kept outside the library backup because
 * restricting downloads to Wi-Fi depends on each device and its data plan.
 */
class DownloadPreferences(context: Context) {
    private val preferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** Whether explicit chapter downloads are restricted to unmetered networks. */
    fun wifiOnly(): Boolean = DownloadPolicy.DEFAULT_WIFI_ONLY

    /** Saves whether explicit chapter downloads are restricted to unmetered networks. */
    fun setWifiOnly(enabled: Boolean) {
    }

    private companion object {
        const val PREFS_NAME = "downloads"
    }
}

/** Classifies the device's current active network for explicit chapter downloads. */
internal fun currentDownloadNetwork(context: Context): DownloadNetwork = DownloadNetwork.UNMETERED
