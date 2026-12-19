package com.chillplus.app.link

import com.chillplus.app.protocol.FridgeStatus
import com.chillplus.app.protocol.TempUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RestingVoltageTest {
    private fun status(compressor: Boolean, tenths: Int) = FridgeStatus(
        powerOn = true, buzzerOn = true, compressorOn = compressor, doorOpen = false,
        unit = TempUnit.CELSIUS, usbOn = true, pin = 0,
        cabinetTempC = -18, cabinetTempF = 0, voltageTenths = tenths,
        setTempC = -18, setTempF = 0, batteryProtectionCode = 0, brightness = 3,
        serialNumber = 0, pcbTemp = 40, subTempC = 30, subTempF = 86,
    )

    @Test
    fun `needs the compressor off for the settle time`() {
        val t = RestingVoltageTracker(settleMillis = 10_000)
        assertNull(t.update(status(compressor = true, tenths = 124), 0))
        assertNull(t.update(status(compressor = false, tenths = 128), 1_000)) // just stopped, still recovering
        assertNull(t.update(status(compressor = false, tenths = 129), 9_000))
        assertEquals(130, t.update(status(compressor = false, tenths = 130), 11_000)?.tenths)
    }

    @Test
    fun `keeps the last resting reading while the compressor runs`() {
        val t = RestingVoltageTracker(settleMillis = 10_000)
        t.update(status(false, 130), 0)
        t.update(status(false, 131), 10_000)
        val r = t.update(status(true, 124), 12_000)
        assertEquals(131, r?.tenths)
        assertEquals(10_000L, r?.atMillis)
    }

    @Test
    fun `a new rest period needs the full settle time again`() {
        val t = RestingVoltageTracker(settleMillis = 10_000)
        t.update(status(false, 130), 0)
        t.update(status(false, 130), 10_000)
        t.update(status(true, 124), 20_000)
        assertEquals(130, t.update(status(false, 126), 21_000)?.tenths) // old value kept, new one not settled
        assertEquals(128, t.update(status(false, 128), 31_000)?.tenths)
    }

    @Test
    fun `mains power clears it`() {
        val t = RestingVoltageTracker(settleMillis = 0)
        assertEquals(130, t.update(status(false, 130), 0)?.tenths)
        assertNull(t.update(status(false, 2400), 1_000)) // 240 V = on mains
    }
}
