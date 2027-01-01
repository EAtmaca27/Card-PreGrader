package de.cardpregrader.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.View
import de.cardpregrader.measure.guideRect
import java.util.Locale
import kotlin.math.sqrt

/**
 * Rahmen, in den die Karte gelegt wird, mit Wasserwaage in der Mitte: Das bewegliche Kreuz muss
 * auf dem festen liegen, dann steht das Handy parallel zur waagerecht liegenden Karte.
 */
class GuideView(context: Context, attrs: AttributeSet?) : View(context, attrs) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2 * resources.displayMetrics.density
        color = context.designColor(R.attr.cgOuter)
    }
    private val shade = Paint().apply { color = Color.argb(110, 0, 0, 0) }

    private val dp = resources.displayMetrics.density
    private val good = context.getColor(R.color.stage_good)
    private val warn = context.getColor(R.color.stage_warn)
    private val halo = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 5 * dp; color = Color.argb(120, 0, 0, 0) }
    private val mark = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2.5f * dp }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 18 * dp
        textAlign = Paint.Align.CENTER
        typeface = context.designFont(R.attr.cgFontStrong)
        setShadowLayer(4 * dp, 0f, 0f, Color.BLACK)
    }
    private val ring = RectF()
    private var wasLevel = false

    /** Called with every sensor value while the view is visible. */
    var onSensor: ((TiltSensor) -> Unit)? = null

    /** What is missing for the automatic photo; null hides it. */
    var status: String? = null

    /** Progress of holding still, 0 to 1. */
    var progress = 0f
    private val sensor = TiltSensor(context, ::onTilt)

    private fun onTilt() {
        val level = sensor.isLevel
        if (level && !wasLevel) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        wasLevel = level
        onSensor?.invoke(sensor)
        invalidate()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isVisible) sensor.start() else sensor.stop()
    }

    override fun onDetachedFromWindow() {
        sensor.stop()
        super.onDetachedFromWindow()
    }

    private fun drawLevel(canvas: Canvas, cx: Float, cy: Float, reach: Float) {
        // Der Rand des Kreises entspricht 15 Grad; nahe null wird gespreizt, damit kleine Fehler sichtbar sind.
        val tilt = sensor.tilt
        val d = if (tilt < 0.01f) 0f else reach * sqrt((tilt / 15f).coerceAtMost(1f)) / tilt
        val color = if (sensor.isLevel) good else warn
        mark.color = Color.WHITE
        cross(canvas, cx, cy, 16 * dp, halo)
        canvas.drawCircle(cx, cy, 26 * dp, halo)
        cross(canvas, cx, cy, 16 * dp, mark)
        canvas.drawCircle(cx, cy, 26 * dp, mark)
        mark.color = color
        val x = cx + sensor.tiltX * d
        val y = cy - sensor.tiltY * d
        cross(canvas, x, y, 22 * dp, halo)
        cross(canvas, x, y, 22 * dp, mark)
        text.color = color
        canvas.drawText(String.format(Locale.GERMANY, "%.1f°", tilt), cx, cy + 54 * dp, text)
        if (progress > 0) {
            val r = 34 * dp
            ring.set(cx - r, cy - r, cx + r, cy + r)
            mark.color = good
            canvas.drawArc(ring, -90f, 360 * progress, false, halo)
            canvas.drawArc(ring, -90f, 360 * progress, false, mark)
        }
        status?.let {
            text.color = Color.WHITE
            canvas.drawText(it, cx, cy + 84 * dp, text)
        }
    }

    private fun cross(canvas: Canvas, x: Float, y: Float, r: Float, p: Paint) {
        canvas.drawLine(x - r, y, x + r, y, p)
        canvas.drawLine(x, y - r, x, y + r, p)
    }

    override fun onDraw(canvas: Canvas) {
        // Vorschau ist 3:4 und eingepasst.
        val s = minOf(width / 3f, height / 4f)
        val iw = 3 * s
        val ih = 4 * s
        val g = guideRect(iw.toDouble(), ih.toDouble())
        val r = RectF(g[0].x.toFloat(), g[0].y.toFloat(), g[2].x.toFloat(), g[2].y.toFloat())
        r.offset((width - iw) / 2, (height - ih) / 2)
        canvas.save()
        canvas.clipOutRect(r)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), shade)
        canvas.restore()
        val c = r.width() * 0.045f
        canvas.drawRoundRect(r, c, c, paint)
        drawLevel(canvas, r.centerX(), r.centerY(), r.width() * 0.4f)
    }
}
