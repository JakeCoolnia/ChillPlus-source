package com.chillplus.app.protocol

/**
 * Encodes/decodes the fridge's 52-byte ASCII status frame.
 *
 * Layout (PROTOCOL.md §2): `"50"`, two flag hex digits, two raw PIN bytes, eleven
 * 4-character numeric fields, then `\r\n`. Numeric fields are hex text, low byte first.
 */
object FrameCodec {
    const val FRAME_LENGTH = 52

    private const val CR: Byte = 0x0D
    private const val LF: Byte = 0x0A
    private const val ZERO: Byte = 0x30 // '0'
    private val HEX = "0123456789ABCDEF".toByteArray(Charsets.US_ASCII)

    // Byte offsets
    internal const val FLAGS_A = 2
    internal const val FLAGS_B = 3
    private const val PIN_HI = 4
    private const val PIN_LO = 5
    internal const val CABINET_F = 6
    internal const val CABINET_C = 10
    internal const val VOLTAGE = 14
    internal const val SET_F = 18
    internal const val SET_C = 22
    internal const val BATTERY = 26
    internal const val BRIGHTNESS = 30
    private const val SERIAL = 34
    private const val PCB_TEMP = 38
    private const val SUB_F = 42
    private const val SUB_C = 46

    // Flag bits
    internal const val A_POWER = 1
    internal const val A_BUZZER = 2
    internal const val B_COMPRESSOR = 1
    internal const val B_DOOR = 2
    internal const val B_CELSIUS = 4
    internal const val B_USB = 8

    /** True if this chunk could be the first notification of a frame (`"50"`). */
    fun isFrameStart(chunk: ByteArray): Boolean =
        chunk.size >= 2 && chunk[0] == '5'.code.toByte() && chunk[1] == '0'.code.toByte()

    /** Parses a complete frame, or returns null if it fails the same checks the official app makes. */
    fun decode(bytes: ByteArray): FridgeStatus? {
        if (bytes.size != FRAME_LENGTH || !isFrameStart(bytes)) return null
        if (bytes[50] != CR || bytes[51] != LF) return null
        for (i in 0 until 50) {
            if (i == PIN_HI || i == PIN_LO) continue
            if ((bytes[i].toInt() and 0xFF) < ZERO) return null
        }
        val a = hexValue(bytes[FLAGS_A])
        val b = hexValue(bytes[FLAGS_B])
        return FridgeStatus(
            powerOn = a and A_POWER != 0,
            buzzerOn = a and A_BUZZER != 0,
            compressorOn = b and B_COMPRESSOR != 0,
            doorOpen = b and B_DOOR != 0,
            unit = if (b and B_CELSIUS != 0) TempUnit.CELSIUS else TempUnit.FAHRENHEIT,
            usbOn = b and B_USB != 0,
            pin = decodePin(bytes),
            cabinetTempF = readS16(bytes, CABINET_F),
            cabinetTempC = readS16(bytes, CABINET_C),
            voltageTenths = readU16(bytes, VOLTAGE),
            setTempF = readS16(bytes, SET_F),
            setTempC = readS16(bytes, SET_C),
            batteryProtectionCode = readS16(bytes, BATTERY),
            brightness = readS16(bytes, BRIGHTNESS),
            serialNumber = readS16(bytes, SERIAL),
            pcbTemp = readS16(bytes, PCB_TEMP),
            subTempF = readS16(bytes, SUB_F),
            subTempC = readS16(bytes, SUB_C),
        )
    }

    /** Builds the frame a fridge would send for [status] (used by the demo fridge and tests). */
    fun encode(status: FridgeStatus): ByteArray {
        val out = ByteArray(FRAME_LENGTH) { ZERO }
        out[0] = '5'.code.toByte()
        out[1] = '0'.code.toByte()
        var a = 0
        if (status.powerOn) a = a or A_POWER
        if (status.buzzerOn) a = a or A_BUZZER
        var b = 0
        if (status.compressorOn) b = b or B_COMPRESSOR
        if (status.doorOpen) b = b or B_DOOR
        if (status.unit == TempUnit.CELSIUS) b = b or B_CELSIUS
        if (status.usbOn) b = b or B_USB
        out[FLAGS_A] = HEX[a]
        out[FLAGS_B] = HEX[b]
        encodePin(out, status.pin)
        writeS16(out, CABINET_F, status.cabinetTempF)
        writeS16(out, CABINET_C, status.cabinetTempC)
        writeU16(out, VOLTAGE, status.voltageTenths)
        writeS16(out, SET_F, status.setTempF)
        writeS16(out, SET_C, status.setTempC)
        writeS16(out, BATTERY, status.batteryProtectionCode)
        writeS16(out, BRIGHTNESS, status.brightness)
        writeS16(out, SERIAL, status.serialNumber)
        writeS16(out, PCB_TEMP, status.pcbTemp)
        writeS16(out, SUB_F, status.subTempF)
        writeS16(out, SUB_C, status.subTempC)
        out[50] = CR
        out[51] = LF
        return out
    }

    // ---- field helpers -------------------------------------------------------------------

    /** Hex digit value of an ASCII byte; unknown characters read as 0, like the official app. */
    internal fun hexValue(b: Byte): Int {
        val c = b.toInt() and 0xFF
        return when (c) {
            in '0'.code..'9'.code -> c - '0'.code
            in 'A'.code..'F'.code -> c - 'A'.code + 10
            in 'a'.code..'f'.code -> c - 'a'.code + 10
            else -> 0
        }
    }

    internal fun hexDigit(value: Int): Byte = HEX[value and 0xF]

    private fun readByte(bytes: ByteArray, at: Int): Int = hexValue(bytes[at]) * 16 + hexValue(bytes[at + 1])

    /** Signed field the way the app reads it: low byte, minus 256 if the high byte is non-zero. */
    internal fun readS16(bytes: ByteArray, at: Int): Int {
        val low = readByte(bytes, at)
        val high = readByte(bytes, at + 2)
        return if (high > 0) low - 256 else low
    }

    internal fun readU16(bytes: ByteArray, at: Int): Int = readByte(bytes, at) + 256 * readByte(bytes, at + 2)

    private fun writeByte(out: ByteArray, at: Int, value: Int) {
        out[at] = HEX[(value shr 4) and 0xF]
        out[at + 1] = HEX[value and 0xF]
    }

    /** Writes a signed field: `"FF"` high byte for negatives, `"00"` otherwise. */
    internal fun writeS16(out: ByteArray, at: Int, value: Int) {
        require(value in -256..255) { "value $value out of range for a frame field" }
        writeByte(out, at, if (value < 0) value + 256 else value)
        writeByte(out, at + 2, if (value < 0) 0xFF else 0x00)
    }

    internal fun writeU16(out: ByteArray, at: Int, value: Int) {
        require(value in 0..0xFFFF) { "value $value out of range for a frame field" }
        writeByte(out, at, value and 0xFF)
        writeByte(out, at + 2, value shr 8)
    }

    /** PIN is two raw bytes; ASCII `"00"` means no PIN. */
    private fun decodePin(bytes: ByteArray): Int =
        if (bytes[PIN_HI] == ZERO && bytes[PIN_LO] == ZERO) 0
        else (bytes[PIN_HI].toInt() and 0xFF) * 256 + (bytes[PIN_LO].toInt() and 0xFF)

    private fun encodePin(out: ByteArray, pin: Int) {
        require(pin in 0..0xFFFF) { "PIN $pin out of range" }
        require(pin != 0x3030) { "PIN 12336 can't be represented (reads as 'no PIN')" }
        if (pin == 0) return // already "00"
        out[PIN_HI] = (pin shr 8).toByte()
        out[PIN_LO] = (pin and 0xFF).toByte()
    }
}
