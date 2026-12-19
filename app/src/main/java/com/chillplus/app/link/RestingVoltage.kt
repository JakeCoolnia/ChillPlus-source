package com.chillplus.app.link

import com.chillplus.app.protocol.FridgeStatus

/** Battery voltage measured while the compressor was off: the battery's true level. */
data class RestingVoltage(val tenths: Int, val atMillis: Long) {
    val volts: Double get() = tenths / 10.0
}

/**
 * The supply voltage sags by about 0.6 V while the compressor runs (seen on a real MT45J:
 * 13.0 V idle, 12.4 V running). This keeps the latest reading taken once the compressor
 * has been off for [settleMillis], so the app can show the battery's real level.
 */
class RestingVoltageTracker(private val settleMillis: Long = 10_000) {
    private var offSince: Long? = null

    var resting: RestingVoltage? = null
        private set

    fun update(status: FridgeStatus, now: Long): RestingVoltage? {
        when {
            // On mains there's no battery to measure.
            status.onMains -> {
                offSince = null
                resting = null
            }
            status.compressorOn -> offSince = null
            else -> {
                val since = offSince ?: now.also { offSince = it }
                if (now - since >= settleMillis) resting = RestingVoltage(status.voltageTenths, now)
            }
        }
        return resting
    }

    fun reset() {
        offSince = null
        resting = null
    }
}
