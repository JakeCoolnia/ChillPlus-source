package com.chillplus.app.protocol

/** Hand-built frames, written out field by field from PROTOCOL.md §2. */
object TestFrames {
    /**
     * Power on, buzzer off, compressor on, °C mode, no PIN, inside 3 °C / 37 °F,
     * 12.6 V, set 3 °C / 37 °F, battery protection Med, brightness 3, PCB 30.
     */
    const val TYPICAL_TEXT =
        "50" + // header
            "1" + // flags A: power
            "5" + // flags B: compressor (1) + celsius (4)
            "00" + // no PIN
            "2500" + // cabinet °F = 0x25 = 37
            "0300" + // cabinet °C = 3
            "7E00" + // voltage = 0x7E = 126 → 12.6 V
            "2500" + // set °F = 37
            "0300" + // set °C = 3
            "0200" + // battery protection = 2 (Med)
            "0300" + // brightness = 3
            "0000" + // serial
            "1E00" + // PCB temp = 30
            "2500" + // sub °F
            "0300" + // sub °C
            "\r\n"

    fun typical(): ByteArray = TYPICAL_TEXT.toByteArray(Charsets.ISO_8859_1)

    /** Freezer at -18 °C (0xEE,"FF"), inside -10 °C (0xF6), on mains 240.0 V (0x0960), PIN 1234. */
    fun freezerOnMainsWithPin(): ByteArray {
        val text = "50" + "3" + "4" + "??" +
            "0E00" + // cabinet °F = 14
            "F6FF" + // cabinet °C = -10
            "6009" + // voltage = 0x0960 = 2400 → 240.0 V
            "0000" + // set °F = 0
            "EEFF" + // set °C = -18
            "0000" + "0000" + "2A00" + "2800" + "0E00" + "F6FF" + "\r\n"
        val bytes = text.toByteArray(Charsets.ISO_8859_1)
        bytes[4] = 0x04 // 1234 = 0x04D2, raw binary
        bytes[5] = 0xD2.toByte()
        return bytes
    }
}
