package dev.kindly.assistant.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BatteryRuleTest {
    @Test
    fun batterySaverPausesListening() {
        assertEquals(BatteryRule.SAVER, BatteryRule.pausedWhy(saver = true, percent = 90, charging = false))
        assertEquals(BatteryRule.SAVER, BatteryRule.pausedWhy(saver = true, percent = 90, charging = true))
    }

    @Test
    fun aLowBatteryPausesListeningUnlessCharging() {
        assertEquals(BatteryRule.LOW, BatteryRule.pausedWhy(saver = false, percent = 19, charging = false))
        assertEquals(BatteryRule.LOW, BatteryRule.pausedWhy(saver = false, percent = 0, charging = false))
        assertNull(BatteryRule.pausedWhy(saver = false, percent = 19, charging = true))
    }

    @Test
    fun otherwiseListeningGoesOn() {
        assertNull(BatteryRule.pausedWhy(saver = false, percent = 20, charging = false))
        assertNull(BatteryRule.pausedWhy(saver = false, percent = 100, charging = false))
    }

    @Test
    fun aLevelThePhoneCouldNotReadNeverPausesListening() {
        assertNull(BatteryRule.pausedWhy(saver = false, percent = -1, charging = false))
        assertNull(BatteryRule.pausedWhy(saver = false, percent = Int.MIN_VALUE, charging = false))
    }
}
