package de.cardpregrader.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewConfiguration
import de.cardpregrader.measure.guideRect
import de.cardpregrader.measure.CARD_W_MM
import de.cardpregrader.measure.Edge
import de.cardpregrader.measure.Line
import de.cardpregrader.measure.Measurement
import de.cardpregrader.measure.Pt
import de.cardpregrader.measure.Side
import kotlin.math.atan2
import kotlin.math.hypot

internal fun linePaint(context: Context, color: Int, width: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    this.color = context.designColor(color)
    style = Paint.Style.STROKE
    strokeWidth = width
}

/**
 * Zwei Lupen auf dieselbe Kante. Die Linie steht fest in der Mitte, das Bild wird darunter verschoben;
 * so verdeckt der Finger nie die Kante. Die beiden Lupenmitten bestimmen Lage und Neigung der Linie.
 */
class MeasureView(context: Context, attrs: AttributeSet?) : View(context, attrs) {
    var source: ImageSource? = null
    var measurement: Measurement? = null
    var onChanged: () -> Unit = {}
    var onTap: () -> Unit = {}

    /** Bildschirmpixel je Bildpixel. */
    private var zoom = 0f
    private val dp = resources.displayMetrics.density
    private val outer = linePaint(context, R.attr.cgOuter, 1.5f * dp)
    private val inner = linePaint(context, R.attr.cgInner, 1.5f * dp)
    private val halo = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(150, 0, 0, 0); style = Paint.Style.STROKE; strokeWidth = 3 * dp }
    private val divider = Paint().apply { color = Color.WHITE }

    private var pane = -1
    private var lastX = 0f
    private var lastY = 0f
    private var travelled = 0f
    private var multi = false
    private val slop = ViewConfiguration.get(context).scaledTouchSlop

    private val scaler = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean {
            zoom = (zoom * d.scaleFactor).coerceIn(baseZoom() * 0.15f, baseZoom() * 12)
            invalidate()
            return true
        }
    }).apply { isQuickScaleEnabled = false }

    fun start(source: ImageSource, measurement: Measurement) {
        this.source = source
        this.measurement = measurement
        zoom = 0f
        invalidate()
    }

    /** Startwert: die kurze Bildschirmseite zeigt etwa 20 mm. */
    private fun baseZoom(): Float {
        val s = source ?: return 1f
        val g = guideRect(s.width.toDouble(), s.height.toDouble())
        return (width / 20.0 / ((g[1].x - g[0].x) / CARD_W_MM)).toFloat()
    }

    private fun side() = measurement?.current?.side ?: Side.BOTTOM

    private fun panes(): List<RectF> {
        val w = width.toFloat()
        val h = height.toFloat()
        val g = dp
        return if (side().vertical) listOf(RectF(0f, 0f, w, h / 2 - g), RectF(0f, h / 2 + g, w, h))
        else listOf(RectF(0f, 0f, w / 2 - g, h), RectF(w / 2 + g, 0f, w, h))
    }

    override fun onDraw(canvas: Canvas) {
        val m = measurement ?: return
        val src = source ?: return
        if (width == 0 || height == 0) return
        val step = m.current
        if (step == null) {
            drawOverview(canvas, src, m, width.toFloat(), height.toFloat(), outer, inner)
            return
        }
        if (zoom == 0f) zoom = baseZoom()
        val line = m.line(step) ?: return
        val angle = Math.toDegrees(atan2(line.b.y - line.a.y, line.b.x - line.a.x)).toFloat()
        canvas.drawPaint(divider)
        panes().forEachIndexed { i, r ->
            val p = if (i == 0) line.a else line.b
            canvas.save()
            canvas.clipRect(r)
            canvas.drawColor(Color.BLACK)
            val toView = Matrix().apply {
                setTranslate(-p.x.toFloat(), -p.y.toFloat())
                postScale(zoom, zoom)
                postTranslate(r.centerX(), r.centerY())
            }
            src.draw(canvas, toView)
            // Beim inneren Rand bleibt die gespeicherte Außenlinie zum Vergleich sichtbar.
            if (step.edge == Edge.INNER) {
                m.line(step.copy(edge = Edge.OUTER))?.let { drawExtended(canvas, it, toView, outer) }
            }
            canvas.translate(r.centerX(), r.centerY())
            canvas.rotate(angle)
            val l = r.width() + r.height()
            canvas.drawLine(-l, 0f, l, 0f, halo)
            canvas.drawLine(-l, 0f, l, 0f, if (step.edge == Edge.OUTER) outer else inner)
            canvas.restore()
        }
    }

    private fun drawExtended(canvas: Canvas, l: Line, toView: Matrix, paint: Paint) {
        val p = floatArrayOf(l.a.x.toFloat(), l.a.y.toFloat(), l.b.x.toFloat(), l.b.y.toFloat())
        toView.mapPoints(p)
        val dx = p[2] - p[0]
        val dy = p[3] - p[1]
        canvas.drawLine(p[0] - dx, p[1] - dy, p[2] + dx, p[3] + dy, paint)
    }

    @Suppress("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val m = measurement ?: return false
        val src = source ?: return false
        val step = m.current ?: return false
        scaler.onTouchEvent(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                pane = panes().indexOfFirst { it.contains(e.x, e.y) }
                lastX = e.x
                lastY = e.y
                travelled = 0f
                multi = false
            }
            MotionEvent.ACTION_POINTER_DOWN -> multi = true
            MotionEvent.ACTION_MOVE -> if (!multi && pane >= 0) {
                val dx = e.x - lastX
                val dy = e.y - lastY
                lastX = e.x
                lastY = e.y
                val before = travelled
                travelled += hypot(dx, dy)
                // Kleines Zittern beim Antippen verschiebt nichts.
                if (before <= slop) return true
                val l = m.line(step) ?: return true
                fun moved(p: Pt) = Pt(
                    (p.x - dx / zoom).coerceIn(0.0, src.width.toDouble()),
                    (p.y - dy / zoom).coerceIn(0.0, src.height.toDouble()),
                )
                val n = if (pane == 0) l.copy(a = moved(l.a)) else l.copy(b = moved(l.b))
                // Die Punkte dürfen nicht zusammenfallen, sonst ist die Neigung unbestimmt.
                if (hypot(n.b.x - n.a.x, n.b.y - n.a.y) > 0.1 * src.width) {
                    m.setCurrent(n)
                    onChanged()
                    invalidate()
                }
            }
            MotionEvent.ACTION_UP -> if (!multi && travelled <= slop && e.eventTime - e.downTime < 400) onTap()
        }
        return true
    }
}

/** Ganze Karte mit allen bisherigen Linien. */
class OverviewView(context: Context, attrs: AttributeSet?) : View(context, attrs) {
    var source: ImageSource? = null
    var measurement: Measurement? = null
    private val outer = linePaint(context, R.attr.cgOuter, resources.displayMetrics.density)
    private val inner = linePaint(context, R.attr.cgInner, resources.displayMetrics.density)

    override fun onDraw(canvas: Canvas) {
        drawOverview(canvas, source ?: return, measurement ?: return, width.toFloat(), height.toFloat(), outer, inner)
    }
}

internal fun drawOverview(canvas: Canvas, src: ImageSource, m: Measurement, w: Float, h: Float, outer: Paint, inner: Paint) {
    val s = minOf(w / src.width, h / src.height)
    val toView = Matrix().apply {
        setScale(s, s)
        postTranslate((w - src.width * s) / 2, (h - src.height * s) / 2)
    }
    src.draw(canvas, toView)
    for (step in Measurement.STEPS) {
        if (!m.isSaved(step) && step != m.current) continue
        val l = m.line(step) ?: continue
        val p = floatArrayOf(l.a.x.toFloat(), l.a.y.toFloat(), l.b.x.toFloat(), l.b.y.toFloat())
        toView.mapPoints(p)
        canvas.drawLine(p[0], p[1], p[2], p[3], if (step.edge == Edge.OUTER) outer else inner)
    }
}
