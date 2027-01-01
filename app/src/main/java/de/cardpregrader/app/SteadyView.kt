package de.cardpregrader.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.util.AttributeSet
import android.view.View
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.sqrt

/** Libelle für die Neigung und Balken für die Handbewegung. Geht von einer waagerecht liegenden Karte aus. */
class SteadyView(context: Context, attrs: AttributeSet?) : View(context, attrs), SensorEventListener {
    private val sensors = context.getSystemService(SensorManager::class.java)
    private val gravity = sensors.getDefaultSensor(Sensor.TYPE_GRAVITY) ?: sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val gyro = sensors.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
    private var tiltX = 0f
    private var tiltY = 0f
    private var motion = 0f

    private val dp = resources.displayMetrics.density
    private val good = context.getColor(R.color.good)
    private val warn = context.getColor(R.color.warn)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.5f * dp; color = Color.GRAY }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 15 * dp }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        sensors.unregisterListener(this)
        if (!isVisible) return
        gravity?.let { sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) }
        gyro?.let { sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) }
    }

    override fun onDetachedFromWindow() {
        sensors.unregisterListener(this)
        super.onDetachedFromWindow()
    }

    override fun onSensorChanged(e: SensorEvent) {
        val (x, y, z) = e.values
        if (e.sensor.type == Sensor.TYPE_GYROSCOPE) {
            motion += (sqrt(x * x + y * y + z * z) - motion) * 0.25f
        } else {
            tiltX += (Math.toDegrees(atan2(x, abs(z)).toDouble()).toFloat() - tiltX) * 0.3f
            tiltY += (Math.toDegrees(atan2(y, abs(z)).toDouble()).toFloat() - tiltY) * 0.3f
        }
        invalidate()
    }

    override fun onAccuracyChanged(s: Sensor?, a: Int) = Unit

    override fun onDraw(canvas: Canvas) {
        val still = motion < STILL
        val level = hypot(tiltX, tiltY) < LEVEL
        val r = height / 2f - 4 * dp
        val cx = 16 * dp + r
        val cy = height / 2f
        canvas.drawCircle(cx, cy, r, line)
        canvas.drawCircle(cx, cy, r * 0.38f, line)
        // Blase wandert wie bei einer Wasserwaage zur höheren Seite; Rand entspricht 8 Grad.
        var bx = tiltX / 8
        var by = -tiltY / 8
        val len = hypot(bx, by)
        if (len > 1) { bx /= len; by /= len }
        fill.color = if (level) good else warn
        canvas.drawCircle(cx + bx * r * 0.75f, cy + by * r * 0.75f, r * 0.22f, fill)

        val left = cx + r + 14 * dp
        val label = when {
            !still -> R.string.hold_still
            !level -> R.string.level
            else -> R.string.steady
        }
        canvas.drawText(context.getString(label), left, cy - 2 * dp, text)
        val right = width - 16 * dp
        val top = cy + 7 * dp
        fill.color = Color.DKGRAY
        canvas.drawRect(left, top, right, top + 5 * dp, fill)
        fill.color = if (still) good else warn
        canvas.drawRect(left, top, left + (right - left) * (motion / (4 * STILL)).coerceIn(0f, 1f), top + 5 * dp, fill)
    }

    private companion object {
        /** rad/s */
        const val STILL = 0.05f

        /** Grad */
        const val LEVEL = 2f
    }
}
