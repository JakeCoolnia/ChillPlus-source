package com.chillplus.app.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class FrameCodecTest {

    @Test
    fun `decodes a typical frame`() {
        assertEquals(52, TestFrames.typical().size)
        val s = FrameCodec.decode(TestFrames.typical())!!
        assertTrue(s.powerOn)
        assertFalse(s.buzzerOn)
        assertTrue(s.compressorOn)
        assertFalse(s.doorOpen)
        assertEquals(TempUnit.CELSIUS, s.unit)
        assertFalse(s.usbOn)
        assertEquals(0, s.pin)
        assertFalse(s.hasPin)
        assertEquals(3, s.cabinetTempC)
        assertEquals(37, s.cabinetTempF)
        assertEquals(126, s.voltageTenths)
        assertEquals(12.6, s.voltage, 1e-9)
        assertFalse(s.onMains)
        assertEquals(3, s.setTempC)
        assertEquals(37, s.setTempF)
        assertEquals(BatteryProtection.MEDIUM, s.batteryProtection)
        assertEquals(3, s.brightness)
        assertEquals(30, s.pcbTemp)
        assertEquals(3, s.cabinetTemp)
        assertEquals(3, s.setTemp)
    }

    @Test
    fun `decodes negatives, mains voltage and a raw PIN`() {
        val s = FrameCodec.decode(TestFrames.freezerOnMainsWithPin())!!
        assertTrue(s.powerOn)
        assertTrue(s.buzzerOn)
        assertFalse(s.compressorOn)
        assertEquals(-10, s.cabinetTempC)
        assertEquals(14, s.cabinetTempF)
        assertEquals(-18, s.setTempC)
        assertEquals(0, s.setTempF)
        assertEquals(2400, s.voltageTenths)
        assertTrue(s.onMains)
        assertEquals(1234, s.pin)
        assertTrue(s.hasPin)
        assertEquals(BatteryProtection.OFF, s.batteryProtection)
        assertEquals(-10, s.subTempC)
    }

    @Test
    fun `fahrenheit mode reports fahrenheit values`() {
        val bytes = TestFrames.typical()
        bytes[3] = '1'.code.toByte() // compressor only, no celsius bit
        val s = FrameCodec.decode(bytes)!!
        assertEquals(TempUnit.FAHRENHEIT, s.unit)
        assertEquals(37, s.cabinetTemp)
        assertEquals(37, s.setTemp)
    }

    @Test
    fun `rejects malformed frames`() {
        assertNull(FrameCodec.decode(TestFrames.typical().copyOf(51)))
        assertNull(FrameCodec.decode(TestFrames.typical() + byteArrayOf(0)))
        assertNull(FrameCodec.decode(TestFrames.typical().also { it[0] = '6'.code.toByte() }))
        assertNull(FrameCodec.decode(TestFrames.typical().also { it[51] = ' '.code.toByte() }))
        // any byte below '0' (other than the PIN bytes) fails, like the official app
        assertNull(FrameCodec.decode(TestFrames.typical().also { it[20] = ' '.code.toByte() }))
        // ...but the PIN bytes may be anything
        assertNotNull(FrameCodec.decode(TestFrames.typical().also { it[4] = 0; it[5] = 7 }))
    }

    @Test
    fun `encode produces the hand-built frame`() {
        val s = FrameCodec.decode(TestFrames.typical())!!
        assertEquals(TestFrames.TYPICAL_TEXT, String(FrameCodec.encode(s), Charsets.ISO_8859_1))
        val f = FrameCodec.decode(TestFrames.freezerOnMainsWithPin())!!
        assertTrue(TestFrames.freezerOnMainsWithPin().contentEquals(FrameCodec.encode(f)))
    }

    @Test
    fun `encode then decode round-trips random statuses`() {
        val r = Random(42)
        repeat(500) {
            val s = FridgeStatus(
                powerOn = r.nextBoolean(), buzzerOn = r.nextBoolean(), compressorOn = r.nextBoolean(),
                doorOpen = r.nextBoolean(), unit = TempUnit.entries.random(r), usbOn = r.nextBoolean(),
                pin = if (r.nextBoolean()) 0 else r.nextInt(1, 10_000),
                cabinetTempC = r.nextInt(-30, 50), cabinetTempF = r.nextInt(-20, 120),
                voltageTenths = r.nextInt(0, 0x10000),
                setTempC = r.nextInt(-18, 11), setTempF = r.nextInt(0, 51),
                batteryProtectionCode = r.nextInt(0, 4), brightness = r.nextInt(0, 4),
                serialNumber = r.nextInt(0, 256), pcbTemp = r.nextInt(-20, 90),
                subTempC = r.nextInt(-30, 50), subTempF = r.nextInt(-20, 120),
            )
            assertEquals(s, FrameCodec.decode(FrameCodec.encode(s)))
        }
    }

    @Test
    fun `log text escapes control and raw bytes`() {
        val text = FrameText.describe(TestFrames.freezerOnMainsWithPin())
        assertTrue(text, text.startsWith("5034\\x04\\xD2"))
        assertTrue(text.endsWith("\\r\\n"))
    }
}
