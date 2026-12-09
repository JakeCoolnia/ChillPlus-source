package com.chillplus.app.protocol

/** Temperature unit the fridge is set to (frame byte 3, bit 2). */
enum class TempUnit(val symbol: String) {
    CELSIUS("°C"),
    FAHRENHEIT("°F"),
}

/**
 * Low-voltage cut-off levels (frame bytes 26–29). The voltages are from ENGEL's
 * catalogue; the official app only labels them Off / Low / Mid / High.
 */
enum class BatteryProtection(val code: Int, val label: String, val cutoffVolts: Double?) {
    OFF(0, "Off", null),
    LOW(1, "Low", 9.6),
    MEDIUM(2, "Med", 10.2),
    HIGH(3, "High", 11.0);

    companion object {
        fun fromCode(code: Int): BatteryProtection? = entries.firstOrNull { it.code == code }
    }
}

/** Set-point limits the official app enforces. */
object TempLimits {
    val CELSIUS = -18..10
    val FAHRENHEIT = 0..50

    fun of(unit: TempUnit): IntRange = if (unit == TempUnit.CELSIUS) CELSIUS else FAHRENHEIT
}

/** Everything the fridge reports in one status frame. See PROTOCOL.md §2. */
data class FridgeStatus(
    val powerOn: Boolean,
    val buzzerOn: Boolean,
    val compressorOn: Boolean,
    val doorOpen: Boolean,
    val unit: TempUnit,
    val usbOn: Boolean,
    /** Lock code shown by the fridge; 0 = none. Only enforced by the app, not the fridge. */
    val pin: Int,
    val cabinetTempC: Int,
    val cabinetTempF: Int,
    /** Supply voltage in tenths of a volt. */
    val voltageTenths: Int,
    val setTempC: Int,
    val setTempF: Int,
    val batteryProtectionCode: Int,
    /** Display brightness 0–3. */
    val brightness: Int,
    val serialNumber: Int,
    val pcbTemp: Int,
    val subTempC: Int,
    val subTempF: Int,
) {
    val voltage: Double get() = voltageTenths / 10.0

    /** The official app shows "AC" instead of a voltage above 32 V. */
    val onMains: Boolean get() = voltage > MAINS_THRESHOLD_VOLTS

    val batteryProtection: BatteryProtection? get() = BatteryProtection.fromCode(batteryProtectionCode)

    val hasPin: Boolean get() = pin != 0

    val cabinetTemp: Int get() = if (unit == TempUnit.CELSIUS) cabinetTempC else cabinetTempF

    val setTemp: Int get() = if (unit == TempUnit.CELSIUS) setTempC else setTempF

    companion object {
        const val MAINS_THRESHOLD_VOLTS = 32.0
    }
}
