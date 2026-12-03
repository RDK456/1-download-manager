package com.downloadhub.app.download

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import com.downloadhub.app.data.DownloadSettings
import com.downloadhub.core.TransferHold

/** Small connectivity helper used for the "download on Wi-Fi only" setting. */
class NetworkMonitor(context: Context) {
    private val app = context.applicationContext
    private val connectivity =
        app.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager

    fun isConnected(): Boolean {
        val manager = connectivity ?: return true
        val network = manager.activeNetwork ?: return false
        val capabilities = manager.getNetworkCapabilities(network) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    /** True when the active network looks like metered mobile data. */
    fun isMetered(): Boolean {
        val manager = connectivity ?: return false
        val network = manager.activeNetwork ?: return false
        val capabilities = manager.getNetworkCapabilities(network) ?: return false
        if (!capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return true
        return !capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
            !capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) &&
            !capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
    }

    fun isWifiOnly(): Boolean = isConnected() && !isMetered()

    private fun isVpn(): Boolean {
        val manager = connectivity ?: return false
        val capabilities = manager.getNetworkCapabilities(manager.activeNetwork ?: return false) ?: return false
        return capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
    }

    /** Why the user's rules hold transfers right now, or null when they may run. */
    fun holdReason(settings: DownloadSettings): String? {
        val battery = app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, 100)?.takeIf { it > 0 } ?: 100
        return TransferHold.reason(
            TransferHold.Rules(settings.wifiOnly, settings.vpnOnly, settings.chargingOnly, settings.minBattery),
            TransferHold.Phone(
                unmetered = isWifiOnly(),
                vpn = isVpn(),
                charging = (battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0,
                battery = (battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, scale) ?: scale) * 100 / scale
            )
        )
    }
}
