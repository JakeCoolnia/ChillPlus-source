package com.chillplus.app.protocol

import com.chillplus.app.protocol.FrameCodec.A_BUZZER
import com.chillplus.app.protocol.FrameCodec.A_POWER
import com.chillplus.app.protocol.FrameCodec.BATTERY
import com.chillplus.app.protocol.FrameCodec.BRIGHTNESS
import com.chillplus.app.protocol.FrameCodec.B_CELSIUS
import com.chillplus.app.protocol.FrameCodec.FLAGS_A
import com.chillplus.app.protocol.FrameCodec.FLAGS_B
import com.chillplus.app.protocol.FrameCodec.SET_C
import com.chillplus.app.protocol.FrameCodec.SET_F

/**
 * A change to send to the fridge. There are no opcodes: each command edits a copy of the
 * last status frame, exactly like the official app's `Protocol.setXxx` methods.
 */
sealed interface FridgeCommand {
    /** Edits [frame] (a copy of the last status frame) in place. */
    fun applyTo(frame: ByteArray, current: FridgeStatus)

    /** True once a status from the fridge shows this change took effect. */
    fun isConfirmedBy(status: FridgeStatus): Boolean

    /** What the status should look like once applied — used to show changes instantly. */
    fun preview(status: FridgeStatus): FridgeStatus

    /** Short description for the log and messages, e.g. "power off". */
    val label: String

    data class SetPower(val on: Boolean) : FridgeCommand {
        override val label get() = if (on) "power on" else "power off"
        override fun applyTo(frame: ByteArray, current: FridgeStatus) = setBit(frame, FLAGS_A, A_POWER, on)
        override fun isConfirmedBy(status: FridgeStatus) = status.powerOn == on
        override fun preview(status: FridgeStatus) = status.copy(powerOn = on)
    }

    data class SetBuzzer(val on: Boolean) : FridgeCommand {
        override val label get() = if (on) "buzzer on" else "buzzer off"
        override fun applyTo(frame: ByteArray, current: FridgeStatus) = setBit(frame, FLAGS_A, A_BUZZER, on)
        override fun isConfirmedBy(status: FridgeStatus) = status.buzzerOn == on
        override fun preview(status: FridgeStatus) = status.copy(buzzerOn = on)
    }

    data class SetUnit(val unit: TempUnit) : FridgeCommand {
        override val label get() = "units ${unit.symbol}"
        override fun applyTo(frame: ByteArray, current: FridgeStatus) =
            setBit(frame, FLAGS_B, B_CELSIUS, unit == TempUnit.CELSIUS)
        override fun isConfirmedBy(status: FridgeStatus) = status.unit == unit
        override fun preview(status: FridgeStatus) = status.copy(unit = unit)
    }

    /**
     * Set-point in [unit]. Like the official app, only that unit's field is written;
     * the fridge works out the other. Values are clamped to [TempLimits].
     */
    data class SetTemperature(val value: Int, val unit: TempUnit) : FridgeCommand {
        val clamped: Int get() = value.coerceIn(TempLimits.of(unit))
        override val label get() = "set to $clamped${unit.symbol}"

        override fun applyTo(frame: ByteArray, current: FridgeStatus) =
            FrameCodec.writeS16(frame, if (unit == TempUnit.CELSIUS) SET_C else SET_F, clamped)

        override fun isConfirmedBy(status: FridgeStatus) =
            (if (unit == TempUnit.CELSIUS) status.setTempC else status.setTempF) == clamped

        override fun preview(status: FridgeStatus) =
            if (unit == TempUnit.CELSIUS) status.copy(setTempC = clamped) else status.copy(setTempF = clamped)
    }

    data class SetBatteryProtection(val level: BatteryProtection) : FridgeCommand {
        override val label get() = "battery protection ${level.label}"
        // The app only rewrites the second character of the field.
        override fun applyTo(frame: ByteArray, current: FridgeStatus) {
            frame[BATTERY + 1] = FrameCodec.hexDigit(level.code)
        }
        override fun isConfirmedBy(status: FridgeStatus) = status.batteryProtectionCode == level.code
        override fun preview(status: FridgeStatus) = status.copy(batteryProtectionCode = level.code)
    }

    data class SetBrightness(val level: Int) : FridgeCommand {
        override val label get() = "brightness ${level + 1}"
        init {
            require(level in 0..3) { "brightness must be 0–3" }
        }
        override fun applyTo(frame: ByteArray, current: FridgeStatus) {
            frame[BRIGHTNESS + 1] = FrameCodec.hexDigit(level)
        }
        override fun isConfirmedBy(status: FridgeStatus) = status.brightness == level
        override fun preview(status: FridgeStatus) = status.copy(brightness = level)
    }
}

private fun setBit(frame: ByteArray, index: Int, mask: Int, on: Boolean) {
    val digit = FrameCodec.hexValue(frame[index])
    val next = if (on) digit or mask else digit and mask.inv() and 0xF
    frame[index] = FrameCodec.hexDigit(next)
}
