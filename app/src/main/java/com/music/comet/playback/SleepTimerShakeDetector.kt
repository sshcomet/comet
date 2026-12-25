package com.music.comet.playback

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlin.math.sqrt

/**
 * Lightweight shake detector used strictly while a sleep timer is running.
 * Always call [stop] when the timer ends or the host service is destroyed.
 */
class SleepTimerShakeDetector(
    context: Context,
    private val thresholdG: Float = DEFAULT_THRESHOLD_G,
    private val cooldownMs: Long = DEFAULT_COOLDOWN_MS,
    private val onShake: () -> Unit,
) : SensorEventListener {
    private val sensorManager =
        context.applicationContext.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private val accelerometer = sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private var registered = false
    private var lastTriggerMs = 0L

    fun start(): Boolean {
        if (registered || sensorManager == null || accelerometer == null) return false
        registered = sensorManager.registerListener(
            this,
            accelerometer,
            SensorManager.SENSOR_DELAY_UI,
        )
        return registered
    }

    fun stop() {
        if (!registered) return
        sensorManager?.unregisterListener(this)
        registered = false
    }

    override fun onSensorChanged(event: SensorEvent?) {
        val values = event?.values ?: return
        if (values.size < 3) return
        val gForce = magnitudeInG(values[0], values[1], values[2])
        val nowMs = System.currentTimeMillis()
        if (gForce >= thresholdG && nowMs - lastTriggerMs >= cooldownMs) {
            lastTriggerMs = nowMs
            onShake()
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    companion object {
        const val DEFAULT_THRESHOLD_G = 2.4f
        const val DEFAULT_COOLDOWN_MS = 5_000L

        fun magnitudeInG(x: Float, y: Float, z: Float): Float {
            val gx = x / SensorManager.GRAVITY_EARTH
            val gy = y / SensorManager.GRAVITY_EARTH
            val gz = z / SensorManager.GRAVITY_EARTH
            return sqrt(gx * gx + gy * gy + gz * gz)
        }
    }
}
