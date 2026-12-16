package app.kamayoq.android

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import app.kamayoq.core.downloads.DownloadNetwork
import app.kamayoq.core.downloads.DownloadPolicy

/**
 * Device-local preferences for explicit chapter downloads. Kept outside the library backup because
 * restricting downloads to Wi-Fi depends on each device and its data plan.
 */
class DownloadPreferences(context: Context) {
    private val preferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** Whether explicit chapter downloads are restricted to unmetered networks. */
    fun wifiOnly(): Boolean = preferences.getBoolean(KEY_WIFI_ONLY, DownloadPolicy.DEFAULT_WIFI_ONLY)

    /** Saves whether explicit chapter downloads are restricted to unmetered networks. */
    fun setWifiOnly(enabled: Boolean) {
        preferences.edit().putBoolean(KEY_WIFI_ONLY, enabled).apply()
    }

    private companion object {
        const val PREFS_NAME = "downloads"
        const val KEY_WIFI_ONLY = "wifi_only"
    }
}

/**
 * Classifies the device's current active network for explicit chapter downloads using
 * [NetworkCapabilities.NET_CAPABILITY_NOT_METERED], so metered Wi-Fi hotspots count as metered.
 */
internal fun currentDownloadNetwork(context: Context): DownloadNetwork {
    val connectivity = (context.applicationContext ?: context).getSystemService(ConnectivityManager::class.java)
        ?: return DownloadNetwork.OFFLINE
    val network = connectivity.activeNetwork ?: return DownloadNetwork.OFFLINE
    val capabilities = connectivity.getNetworkCapabilities(network) ?: return DownloadNetwork.OFFLINE
    return if (capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)) {
        DownloadNetwork.UNMETERED
    } else {
        DownloadNetwork.METERED
    }
}
