package de.cardpregrader.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import de.cardpregrader.measure.CARD_H_MM
import de.cardpregrader.measure.CARD_W_MM
import de.cardpregrader.measure.Pt

/** Rahmen, in den die Karte gelegt wird. */
class GuideView(context: Context, attrs: AttributeSet?) : View(context, attrs) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2 * resources.displayMetrics.density
        color = context.getColor(R.color.outer)
    }
    private val shade = Paint().apply { color = Color.argb(110, 0, 0, 0) }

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
