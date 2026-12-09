package com.chillplus.app.protocol

import com.chillplus.app.protocol.FridgeCommand.SetBatteryProtection
import com.chillplus.app.protocol.FridgeCommand.SetBrightness
import com.chillplus.app.protocol.FridgeCommand.SetBuzzer
import com.chillplus.app.protocol.FridgeCommand.SetPower
import com.chillplus.app.protocol.FridgeCommand.SetTemperature
import com.chillplus.app.protocol.FridgeCommand.SetUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FridgeCommandTest {
    private val base = StatusFrame.parse(TestFrames.typical())!!

    /** Indexes of bytes that differ between the base frame and [frame]. */
    private fun changed(frame: StatusFrame): List<Int> {
        val a = base.toByteArray()
        val b = frame.toByteArray()
        return a.indices.filter { a[it] != b[it] }
    }

    @Test
    fun `set temperature in celsius only touches the celsius set-point`() {
        val out = base.with(SetTemperature(-5, TempUnit.CELSIUS))
        assertEquals(-5, out.status.setTempC)
        assertEquals(37, out.status.setTempF) // fridge derives this itself
        assertEquals(listOf(22, 23, 24, 25), changed(out))
        assertEquals("FBFF", String(out.toByteArray(), 22, 4, Charsets.US_ASCII))
    }

    @Test
    fun `set temperature in fahrenheit only touches the fahrenheit set-point`() {
        val out = base.with(SetTemperature(41, TempUnit.FAHRENHEIT))
        assertEquals(41, out.status.setTempF)
        assertEquals(listOf(19), changed(out)) // "2500" → "2900"
    }

    @Test
    fun `set temperature is clamped to the app's limits`() {
        assertEquals(-18, base.with(SetTemperature(-40, TempUnit.CELSIUS)).status.setTempC)
        assertEquals(10, base.with(SetTemperature(25, TempUnit.CELSIUS)).status.setTempC)
        assertEquals(0, base.with(SetTemperature(-3, TempUnit.FAHRENHEIT)).status.setTempF)
        assertEquals(50, base.with(SetTemperature(99, TempUnit.FAHRENHEIT)).status.setTempF)
    }

    @Test
    fun `power and buzzer flip their own bits only`() {
        val off = base.with(SetPower(false))
        assertFalse(off.status.powerOn)
        assertEquals(listOf(2), changed(off))
        val buzz = base.with(SetBuzzer(true))
        assertTrue(buzz.status.buzzerOn)
        assertTrue(buzz.status.powerOn)
        assertEquals('3'.code.toByte(), buzz.toByteArray()[2])
        assertEquals(base, base.with(SetPower(true))) // already on → unchanged
    }

    @Test
    fun `unit switch keeps compressor and door bits`() {
        val f = base.with(SetUnit(TempUnit.FAHRENHEIT))
        assertEquals(TempUnit.FAHRENHEIT, f.status.unit)
        assertTrue(f.status.compressorOn)
        assertEquals('1'.code.toByte(), f.toByteArray()[3])
    }

    @Test
    fun `battery protection and brightness write one character`() {
        val hi = base.with(SetBatteryProtection(BatteryProtection.HIGH))
        assertEquals(BatteryProtection.HIGH, hi.status.batteryProtection)
        assertEquals(listOf(27), changed(hi))
        val dim = base.with(SetBrightness(0))
        assertEquals(0, dim.status.brightness)
        assertEquals(listOf(31), changed(dim))
    }

    @Test
    fun `raw PIN bytes survive a command`() {
        val withPin = StatusFrame.parse(TestFrames.freezerOnMainsWithPin())!!
        val out = withPin.with(SetTemperature(-12, TempUnit.CELSIUS))
        assertEquals(1234, out.status.pin)
        assertEquals(0x04.toByte(), out.toByteArray()[4])
        assertEquals(0xD2.toByte(), out.toByteArray()[5])
    }

    @Test
    fun `preview matches what the fridge would report`() {
        val commands = listOf(
            SetPower(false), SetBuzzer(true), SetUnit(TempUnit.FAHRENHEIT),
            SetTemperature(-7, TempUnit.CELSIUS), SetBatteryProtection(BatteryProtection.LOW), SetBrightness(1),
        )
        for (c in commands) {
            val applied = base.with(c).status
            assertEquals(c.toString(), applied, c.preview(base.status))
            assertTrue(c.toString(), c.isConfirmedBy(applied))
            assertFalse(c.toString(), c.isConfirmedBy(base.status) && applied != base.status)
        }
    }
}
