package app.storywire.playback

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock

interface MotionResetMonitor {
    fun start(onMovement: () -> Unit)
    fun stop()
}

class AccelerometerMotionResetMonitor(context: Context) : MotionResetMonitor {
    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    var thresholdMs2 = 5f
    private var detector = LinearAccelerationDetector()
    private var onMovement: (() -> Unit)? = null

    private val listener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            val values = event.values
            if (values.size < 3) return

            if (detector.onSample(SystemClock.elapsedRealtime(), values[0], values[1], values[2])) {
                onMovement?.invoke()
            }
        }

        override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit
    }

    override fun start(onMovement: () -> Unit) {
        stop()
        detector = LinearAccelerationDetector(thresholdMs2, cooldownMs = 2_500L, requireReversal = true)
        this.onMovement = onMovement

        val accelerometer = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: run {
            this.onMovement = null
            return
        }
        val registered = try {
            sensorManager.registerListener(listener, accelerometer, SensorManager.SENSOR_DELAY_UI)
        } catch (_: Exception) {
            false
        }
        if (!registered) this.onMovement = null
    }

    override fun stop() {
        onMovement = null
        sensorManager.unregisterListener(listener)
    }
}
