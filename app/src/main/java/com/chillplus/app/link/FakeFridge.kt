package com.chillplus.app.link

import com.chillplus.app.protocol.BatteryProtection
import com.chillplus.app.protocol.FridgeStatus
import com.chillplus.app.protocol.TempUnit
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * A simulated MT45F for demo mode and tests: a thermostat, a compressor, a battery and a
 * door. Time runs fast (degrees per second, not per minute) so changes are visible.
 */
class FakeFridge(private val random: Random = Random.Default) {
    var powerOn = true
    var buzzerOn = true
    var unit = TempUnit.CELSIUS
    var usbOn = false
    var pin = 0
    var setC = 3
    var setF = 37
    var batteryProtection = BatteryProtection.MEDIUM.code
    var brightness = 2

    var cabinetC = 7.5
    var ambientC = 24.0
    var compressorOn = false
        private set
    var doorOpen = false
    var onMains = false
    /** Resting battery voltage; the reading sags while the compressor runs. */
    var batteryVolts = 12.8

    private var noise = 0.0

    /** Advances the simulation by [seconds]. */
    fun step(seconds: Double) {
        val cutoff = BatteryProtection.fromCode(batteryProtection)?.cutoffVolts
        val lowVoltage = !onMains && cutoff != null && batteryVolts < cutoff
        compressorOn = when {
            !powerOn || lowVoltage -> false
            cabinetC > setC + 1.0 -> true
            cabinetC <= setC - 0.5 -> false
            else -> compressorOn
        }
        val leak = (ambientC - cabinetC) * (if (doorOpen) DOOR_OPEN_LEAK else LEAK)
        val cooling = if (compressorOn) COOLING_PER_SEC else 0.0
        cabinetC += (leak - cooling) * seconds
        if (compressorOn && !onMains) batteryVolts = (batteryVolts - 0.0004 * seconds).coerceAtLeast(9.0)
        noise = random.nextDouble(-0.05, 0.05)
    }

    fun status(): FridgeStatus {
        val reading = when {
            onMains -> MAINS_TENTHS
            else -> ((batteryVolts - (if (compressorOn) LOAD_SAG else 0.0) + noise) * 10).roundToInt()
        }
        val cabinet = cabinetC.roundToInt()
        return FridgeStatus(
            powerOn = powerOn,
            buzzerOn = buzzerOn,
            compressorOn = compressorOn,
            doorOpen = doorOpen,
            unit = unit,
            usbOn = usbOn,
            pin = pin,
            cabinetTempC = cabinet,
            cabinetTempF = cToF(cabinetC),
            voltageTenths = reading.coerceIn(0, 0xFFFF),
            setTempC = setC,
            setTempF = setF,
            batteryProtectionCode = batteryProtection,
            brightness = brightness,
            serialNumber = 42,
            pcbTemp = (ambientC + 6).roundToInt(),
            subTempC = cabinet,
            subTempF = cToF(cabinetC),
        )
    }

    /** Applies a frame written by the app. Only the current unit's set-point is trusted. */
    fun apply(s: FridgeStatus) {
        powerOn = s.powerOn
        buzzerOn = s.buzzerOn
        usbOn = s.usbOn
        unit = s.unit
        if (s.unit == TempUnit.CELSIUS) {
            setC = s.setTempC
            setF = cToF(s.setTempC.toDouble())
        } else {
            setF = s.setTempF
            setC = ((s.setTempF - 32) * 5 / 9.0).roundToInt()
        }
        batteryProtection = s.batteryProtectionCode
        brightness = s.brightness
    }

    companion object {
        // At 3 °C inside / 24 °C outside: leaks in 0.063 °C/s, compressor nets −0.19 °C/s.
        // Gives ~8 s on / ~24 s off cycles in the demo.
        const val COOLING_PER_SEC = 0.25
        const val LEAK = 0.003
        const val DOOR_OPEN_LEAK = 0.03
        const val LOAD_SAG = 0.7
        const val MAINS_TENTHS = 2400

        fun cToF(c: Double): Int = (c * 9 / 5 + 32).roundToInt()
    }
}
