package com.downloadhub.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TransferHoldTest {
    private val phone = TransferHold.Phone(unmetered = false, vpn = false, charging = false, battery = 15)

    @Test
    fun eachRuleHoldsAndNoRuleLetsThrough() {
        assertNull(TransferHold.reason(TransferHold.Rules(), phone))
        assertEquals("Waiting for a VPN", TransferHold.reason(TransferHold.Rules(vpnOnly = true), phone))
        assertEquals("Waiting for the charger", TransferHold.reason(TransferHold.Rules(chargingOnly = true), phone))
        assertEquals("Waiting: battery below 20%", TransferHold.reason(TransferHold.Rules(minBattery = 20), phone))
        assertNull(TransferHold.reason(TransferHold.Rules(minBattery = 20), phone.copy(charging = true)))
        assertNull(TransferHold.reason(TransferHold.Rules(minBattery = 15), phone))
    }
}
