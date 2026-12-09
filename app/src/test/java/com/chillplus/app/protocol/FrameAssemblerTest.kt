package com.chillplus.app.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FrameAssemblerTest {
    private val frame = TestFrames.typical()
    private val chunks = frame.writeChunks() // 20 + 20 + 12

    @Test
    fun `splits into 20, 20, 12`() {
        assertEquals(listOf(20, 20, 12), chunks.map { it.size })
    }

    @Test
    fun `assembles three notifications into one frame`() {
        val a = FrameAssembler()
        assertTrue(a.accept(chunks[0]).isEmpty())
        assertTrue(a.isAssembling)
        assertTrue(a.accept(chunks[1]).isEmpty())
        val result = a.accept(chunks[2])
        assertEquals(1, result.size)
        assertFalse(a.isAssembling)
        assertEquals(3, result[0].status.cabinetTempC)
    }

    @Test
    fun `whole frame in one notification works`() {
        assertEquals(1, FrameAssembler().accept(frame).size)
    }

    @Test
    fun `frames that straddle notifications are all recovered`() {
        // Five frames back to back, cut into 20-byte notifications regardless of boundaries.
        val stream = ByteArray(0).let { var s = it; repeat(5) { s += frame }; s }
        val a = FrameAssembler()
        val got = stream.writeChunks().flatMap { a.accept(it) }
        assertEquals(5, got.size)
        assertEquals(0, a.droppedFrames)
    }

    @Test
    fun `a split right between 5 and 0 still works`() {
        val a = FrameAssembler()
        assertTrue(a.accept("xx5".toByteArray()).isEmpty())
        assertEquals(1, a.accept(frame.copyOfRange(1, 52)).size)
    }

    @Test
    fun `ignores noise and false starts`() {
        val a = FrameAssembler()
        assertTrue(a.accept("hello 50 there, 5050".toByteArray()).isEmpty())
        assertTrue(a.accept(chunks[1]).isEmpty())
        val got = chunks.flatMap { a.accept(it) }
        assertEquals(1, got.size)
    }

    @Test
    fun `recovers after a lost chunk`() {
        val a = FrameAssembler()
        a.accept(chunks[0]) // chunks[1] lost
        a.accept(chunks[2])
        val got = chunks.flatMap { a.accept(it) } + chunks.flatMap { a.accept(it) }
        assertEquals(2, got.size)
        assertTrue(a.droppedFrames >= 1)
    }

    @Test
    fun `drops a frame that fails validation`() {
        val bad = frame.copyOf().also { it[51] = 'x'.code.toByte() }
        val a = FrameAssembler()
        assertTrue(bad.writeChunks().flatMap { a.accept(it) }.isEmpty())
        assertEquals(1, chunks.flatMap { a.accept(it) }.size)
    }

    /**
     * Notifications captured from a real ENGEL MT45J, including a burst where frames ran
     * together. (The PIN bytes and the "serial" field are replaced with dummy values.)
     * The old assembler (same rules as the official app) lost most of these.
     */
    @Test
    fun `real MT45J capture decodes every frame`() {
        val captured = listOf(
            "503D\\x04\\xD2FDFFEDFF7E0000", "00EEFF000003002A0071", "0064002500\\r\\n503D\\x04\\xD2FD",
            "FFEDFF7C000000EEFF00", "0003002A007100640025", "00\\r\\n503D\\x04\\xD2FDFFEDFF7D",
            "000000EEFF000003002A", "00710064002500\\r\\n503D", "\\x04\\xD2FDFFEDFF7D000000EE",
            "FF000003002A00710064", "002500\\r\\n503D\\x04\\xD2FDFFED", "FF7C000000EEFF000003",
            "002A00710064002500\\r\\n", "503D\\x04\\xD2FDFFEDFF7D0000", "00EEFF000003002A0071",
            "0064002500\\r\\n503D\\x04\\xD2FD", "FFEDFF7C000000EEFF00", "0003002A007100640025",
            "00\\r\\n503D\\x04\\xD2FDFFEDFF7C", "000000EEFF000003002A", "00710064002500\\r\\n503D",
            "\\x04\\xD2FDFFEDFF7D000000EE", "FF000003002A00710064", "002500\\r\\n503D\\x04\\xD2FDFFED",
            "FF7D000000EEFF000003", "002A00710064002500\\r\\n", "503D\\x04\\xD2FDFFEDFF7D0000",
            "00EEFF000003002A0071", "0064002500\\r\\n",
        ).map(::unescape)

        val total = captured.sumOf { it.size }
        assertEquals(0, total % 52)

        val a = FrameAssembler()
        val frames = captured.flatMap { a.accept(it) }
        assertEquals(total / 52, frames.size)
        assertEquals(0, a.droppedFrames)

        val s = frames.first().status
        assertTrue(s.powerOn)
        assertTrue(s.buzzerOn)
        assertTrue(s.compressorOn)
        assertFalse(s.doorOpen)
        assertEquals(TempUnit.CELSIUS, s.unit)
        assertEquals(-19, s.cabinetTempC)
        assertEquals(-3, s.cabinetTempF)
        assertEquals(-18, s.setTempC)
        assertEquals(0, s.setTempF)
        assertEquals(126, s.voltageTenths)
        assertEquals(BatteryProtection.OFF, s.batteryProtection)
        assertEquals(3, s.brightness)
        assertEquals(1234, s.pin) // bytes 4–5 (dummy PIN in this copy of the capture)
        assertEquals(setOf(124, 125, 126), frames.map { it.status.voltageTenths }.toSet())
    }

    /** Reverses [FrameText.describe]: `\xHH`, `\r`, `\n`. */
    private fun unescape(s: String): ByteArray {
        val out = mutableListOf<Byte>()
        var i = 0
        while (i < s.length) {
            if (s[i] == '\\') {
                when (s[i + 1]) {
                    'r' -> { out += 0x0D; i += 2 }
                    'n' -> { out += 0x0A; i += 2 }
                    'x' -> { out += s.substring(i + 2, i + 4).toInt(16).toByte(); i += 4 }
                    else -> error("bad escape in $s")
                }
            } else {
                out += s[i].code.toByte()
                i++
            }
        }
        return out.toByteArray()
    }
}
