package de.cardpregrader.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.View
import de.cardpregrader.measure.CARD_H_MM
import de.cardpregrader.measure.CARD_W_MM
import de.cardpregrader.measure.Pt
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
        color = context.getColor(R.color.outer)
    }
    private val shade = Paint().apply { color = Color.argb(110, 0, 0, 0) }

    private val dp = resources.displayMetrics.density
    private val good = context.getColor(R.color.good)
    private val warn = context.getColor(R.color.warn)
    private val halo = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 5 * dp; color = Color.argb(120, 0, 0, 0) }
    private val mark = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2.5f * dp }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 18 * dp
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
        setShadowLayer(4 * dp, 0f, 0f, Color.BLACK)
    }
    private var wasLevel = false
    private val sensor = TiltSensor(context, ::onTilt)

    private fun onTilt() {
        val level = sensor.isLevel
        if (level && !wasLevel) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        wasLevel = level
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

    companion object {
        private const val FILL = 0.84

        fun guideRect(w: Double, h: Double): List<Pt> {
            // Bei abweichendem Seitenverhältnis zeigt die Vorschau den mittigen 3:4-Ausschnitt.
            val s = minOf(w / 3, h / 4) * 4 * FILL / CARD_H_MM
            val x = s * CARD_W_MM / 2
            val y = s * CARD_H_MM / 2
            return listOf(Pt(w / 2 - x, h / 2 - y), Pt(w / 2 + x, h / 2 - y), Pt(w / 2 + x, h / 2 + y), Pt(w / 2 - x, h / 2 + y))
        }
    }
}
