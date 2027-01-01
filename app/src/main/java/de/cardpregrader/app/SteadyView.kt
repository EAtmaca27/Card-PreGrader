package de.cardpregrader.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import kotlin.math.hypot

/** Libelle für die Neigung und Balken für die Handbewegung. Geht von einer waagerecht liegenden Karte aus. */
class SteadyView(context: Context, attrs: AttributeSet?) : View(context, attrs) {
    private val sensor = TiltSensor(context, ::invalidate)
    private val dp = resources.displayMetrics.density
    private val good = context.getColor(R.color.stage_good)
    private val warn = context.getColor(R.color.stage_warn)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.5f * dp; color = Color.GRAY }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 15 * dp; typeface = context.designFont(R.attr.cgFont) }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isVisible) sensor.start() else sensor.stop()
    }

    override fun onDetachedFromWindow() {
        sensor.stop()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val still = sensor.isStill
        val level = sensor.isLevel
        val r = height / 2f - 4 * dp
        val cx = 16 * dp + r
        val cy = height / 2f
        canvas.drawCircle(cx, cy, r, line)
        canvas.drawCircle(cx, cy, r * 0.38f, line)
        // Blase wandert wie bei einer Wasserwaage zur höheren Seite; Rand entspricht 8 Grad.
        var bx = sensor.tiltX / 8
        var by = -sensor.tiltY / 8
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
        canvas.drawRect(left, top, left + (right - left) * (sensor.motion / (4 * TiltSensor.STILL)).coerceIn(0f, 1f), top + 5 * dp, fill)
    }
}
