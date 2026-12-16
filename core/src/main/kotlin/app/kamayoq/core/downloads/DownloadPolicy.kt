package app.kamayoq.core.downloads

/** Network condition observed when the person asks to download chapters. */
enum class DownloadNetwork {
    /** An unmetered network, such as standard Wi-Fi or Ethernet. */
    UNMETERED,

    /** A metered network, such as mobile data or a Wi-Fi hotspot marked as metered. */
    METERED,

    /** No active network connection. */
    OFFLINE,
}

/** Whether an explicit chapter download request may start right now. */
enum class DownloadDecision {
    /** The download may proceed on the current network. */
    ALLOW,

    /** Blocked because "Download only on Wi-Fi" is on and the current network is not unmetered. */
    WIFI_REQUIRED,
}

/**
 * Decides whether an explicit download request may start given the "Download only on Wi-Fi"
 * preference and the current [DownloadNetwork]. Opening a chapter to read does not pass here.
 */
object DownloadPolicy {
    /** Off by default so existing behaviour (downloading on any network) does not change. */
    const val DEFAULT_WIFI_ONLY = false

    fun check(wifiOnly: Boolean, network: DownloadNetwork): DownloadDecision =
        if (wifiOnly && network != DownloadNetwork.UNMETERED) DownloadDecision.WIFI_REQUIRED
        else DownloadDecision.ALLOW
}
