package app.storywire.playback

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LinearAccelerationDetectorTest {
    @Test
    fun deliberateShakeRequiresReversalAboveThresholdAndRespectsCooldown() {
        val detector = LinearAccelerationDetector(thresholdMs2 = 5f, requireReversal = true)
        fun sample(ms: Long, x: Float) = detector.onSample(ms, x, 0f, 9.81f)
        assertFalse(sample(0, 0f))
        assertFalse(sample(90, 4f))
        assertFalse(sample(180, -4f))
        assertFalse(sample(270, 6f))
        assertFalse(sample(360, 6f))
        assertTrue(sample(450, -6f))
        assertFalse(sample(540, 6f))
        assertFalse(sample(630, -6f))
        assertFalse(sample(2_000, 6f))
        assertFalse(sample(3_000, -6f))
    }

    @Test
    fun stationaryGravityDoesNotCountAsMovement() {
        val detector = LinearAccelerationDetector()

        assertFalse(detector.onSample(0L, 0f, 0f, 9.81f))
        assertFalse(detector.onSample(100L, 0f, 0f, 9.81f))
        assertFalse(detector.onSample(200L, 0f, 0f, 9.81f))
    }

    @Test
    fun accelerationAtThresholdCountsAsMovement() {
        val detector = LinearAccelerationDetector()
        detector.onSample(0L, 0f, 0f, 9.81f)

        assertTrue(detector.onSample(100L, 0f, 0f, 12.31f))
    }

    @Test
    fun lateralAccelerationAtThresholdCountsAsMovement() {
        val detector = LinearAccelerationDetector()
        detector.onSample(0L, 0f, 0f, 9.81f)

        assertTrue(detector.onSample(100L, 2.5f, 0f, 9.81f))
    }

    @Test
    fun movementReportsAreSuppressedDuringCooldown() {
        val detector = LinearAccelerationDetector()
        detector.onSample(0L, 0f, 0f, 9.81f)

        assertTrue(detector.onSample(100L, 0f, 0f, 12.5f))
        assertFalse(detector.onSample(500L, 0f, 0f, 12.5f))
        assertTrue(detector.onSample(1_100L, 0f, 0f, 12.5f))
    }

    @Test
    fun stationaryOrientationChangeDoesNotCountAfterGravitySettles() {
        val detector = LinearAccelerationDetector()
        detector.onSample(0L, 0f, 0f, 9.81f)

        detector.onSample(100L, 3.0f, 0f, 9.34f)
        detector.onSample(200L, 5.5f, 0f, 8.12f)
        detector.onSample(300L, 7.5f, 0f, 6.32f)
        detector.onSample(400L, 8.8f, 0f, 4.33f)
        detector.onSample(500L, 9.81f, 0f, 0f)

        assertFalse(detector.onSample(1_000L, 9.81f, 0f, 0f))
    }
}
