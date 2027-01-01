package de.cardpregrader.app

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import de.cardpregrader.measure.Hysteresis
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.sqrt

/** Neigung gegen die Waagerechte und Handbewegung, geglättet. Geht von einer waagerecht liegenden Karte aus. */
class TiltSensor(context: Context, private val onChange: () -> Unit) : SensorEventListener {
    private val sensors = context.getSystemService(SensorManager::class.java)
    private val gravity = sensors.getDefaultSensor(Sensor.TYPE_GRAVITY) ?: sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val gyro = sensors.getDefaultSensor(Sensor.TYPE_GYROSCOPE)

    /** Grad; x nach rechts, y zur Oberkante des Handys. */
    var tiltX = 0f
        private set
    var tiltY = 0f
        private set

    /** rad/s */
    var motion = 0f
        private set

    val tilt get() = hypot(tiltX, tiltY)
    private val still = Hysteresis(STILL, 1.6f * STILL)
    private val level = Hysteresis(LEVEL, LEVEL + 0.5f)
    val isStill get() = still.on
    val isLevel get() = level.on

    fun start() {
        stop()
        // Without a gyroscope only the image can tell whether the phone is still.
        if (gyro == null) still.update(0f)
        gravity?.let { sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) }
        gyro?.let { sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) }
    }

    fun stop() = sensors.unregisterListener(this)

    override fun onSensorChanged(e: SensorEvent) {
        val (x, y, z) = e.values
        if (e.sensor.type == Sensor.TYPE_GYROSCOPE) {
            motion += (sqrt(x * x + y * y + z * z) - motion) * 0.25f
            still.update(motion)
        } else {
            tiltX += (Math.toDegrees(atan2(x, abs(z)).toDouble()).toFloat() - tiltX) * 0.3f
            tiltY += (Math.toDegrees(atan2(y, abs(z)).toDouble()).toFloat() - tiltY) * 0.3f
            level.update(tilt)
        }
        onChange()
    }

    override fun onAccuracyChanged(s: Sensor?, a: Int) = Unit

    companion object {
        const val STILL = 0.05f

        /** Degrees. The four outer lines remove the remaining perspective, so this does not limit the accuracy. */
        const val LEVEL = 1.5f
    }
}
