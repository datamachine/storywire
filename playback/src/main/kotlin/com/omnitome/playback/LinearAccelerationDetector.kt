package com.omnitome.playback

import kotlin.math.sqrt

internal class LinearAccelerationDetector(
    private val thresholdMs2: Float = 2.5f,
    private val cooldownMs: Long = 1_000L,
) {
    private var gravityX = 0f
    private var gravityY = 0f
    private var gravityZ = 0f
    private var initialized = false
    private var lastReportTimestampMs: Long? = null

    fun onSample(timestampMs: Long, x: Float, y: Float, z: Float): Boolean {
        if (!initialized) {
            gravityX = x
            gravityY = y
            gravityZ = z
            initialized = true
            return false
        }

        if (isStationaryGravity(x, y, z)) {
            gravityX = (gravityX * (1f - GRAVITY_FILTER_ALPHA)) + (x * GRAVITY_FILTER_ALPHA)
            gravityY = (gravityY * (1f - GRAVITY_FILTER_ALPHA)) + (y * GRAVITY_FILTER_ALPHA)
            gravityZ = (gravityZ * (1f - GRAVITY_FILTER_ALPHA)) + (z * GRAVITY_FILTER_ALPHA)
            return false
        }

        val linearX = x - gravityX
        val linearY = y - gravityY
        val linearZ = z - gravityZ
        val linearMagnitude = sqrt((linearX * linearX) + (linearY * linearY) + (linearZ * linearZ))
        val cooldownElapsed = lastReportTimestampMs?.let { timestampMs - it >= cooldownMs } ?: true

        if (linearMagnitude < thresholdMs2 || !cooldownElapsed) return false

        lastReportTimestampMs = timestampMs
        return true
    }

    fun reset() {
        gravityX = 0f
        gravityY = 0f
        gravityZ = 0f
        initialized = false
        lastReportTimestampMs = null
    }

    private fun isStationaryGravity(x: Float, y: Float, z: Float): Boolean {
        val magnitude = sqrt((x * x) + (y * y) + (z * z))
        return magnitude in (NORMAL_GRAVITY_MS2 - STATIONARY_GRAVITY_TOLERANCE_MS2)..
            (NORMAL_GRAVITY_MS2 + STATIONARY_GRAVITY_TOLERANCE_MS2)
    }

    private companion object {
        const val GRAVITY_FILTER_ALPHA = 0.2f
        const val NORMAL_GRAVITY_MS2 = 9.81f
        const val STATIONARY_GRAVITY_TOLERANCE_MS2 = 0.25f
    }
}
