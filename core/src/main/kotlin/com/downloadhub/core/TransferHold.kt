package com.downloadhub.core

/** Whether the phone's rules let transfers run right now. */
object TransferHold {
    data class Rules(
        val wifiOnly: Boolean = false,
        val vpnOnly: Boolean = false,
        val chargingOnly: Boolean = false,
        /** Hold below this battery percentage while unplugged; 0 turns it off. */
        val minBattery: Int = 0
    )

    data class Phone(val unmetered: Boolean, val vpn: Boolean, val charging: Boolean, val battery: Int)

    /** Why transfers must wait, or null when they may run. */
    fun reason(rules: Rules, phone: Phone): String? = when {
        rules.wifiOnly && !phone.unmetered -> "Waiting for an unmetered network"
        rules.vpnOnly && !phone.vpn -> "Waiting for a VPN"
        rules.chargingOnly && !phone.charging -> "Waiting for the charger"
        !phone.charging && phone.battery < rules.minBattery -> "Waiting: battery below ${rules.minBattery}%"
        else -> null
    }
}
