package de.cardpregrader.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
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
import de.cardpregrader.measure.Step
import kotlin.math.atan2
import kotlin.math.hypot

internal fun linePaint(context: Context, color: Int, width: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    this.color = context.designColor(color)
    style = Paint.Style.STROKE
    strokeWidth = width
}

/**
 * Messbild in zwei Bauarten. Mit [Loupe] liegt die Karte ganz im Bild und eine Lupe zeigt ein Linienende groß:
 * Ziehen in einer Bildhälfte verschiebt fein deren Linienende, Ziehen am Griff grob die ganze Linie.
 * Ohne [Loupe]: zwei Ausschnitte auf dieselbe Kante. Die Linie steht fest in der Mitte, das Bild wird darunter verschoben;
 * so verdeckt der Finger nie die Kante. Die beiden Lupenmitten bestimmen Lage und Neigung der Linie.
 */
class MeasureView(context: Context, attrs: AttributeSet?) : View(context, attrs) {
    var source: ImageSource? = null
    var measurement: Measurement? = null
    var onChanged: () -> Unit = {}
    var onTap: () -> Unit = {}

    private val loupe = Designs.byKey(Prefs(context).design).loupe
    private val handle = Paint(Paint.ANTI_ALIAS_FLAG)
    private val arrow = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = context.designFont(R.attr.cgFontHead) }
    private val stage = context.designColor(R.attr.cgStage)
    private val path = Path()

    /** Linienende in der Lupe: 0 oben oder links, 1 unten oder rechts. */
    private var end = 0
    private var onHandle = false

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
        end = 0
        invalidate()
    }

    /** Ganzes Bild eingepasst. */
    private fun fitted(src: ImageSource) = Matrix().apply {
        val s = minOf(width.toFloat() / src.width, height.toFloat() / src.height)
        setScale(s, s)
        postTranslate((width - src.width * s) / 2, (height - src.height * s) / 2)
    }

    /** Griff am unteren oder rechten Rand auf der Linie, neben der Karte. */
    private fun handleAt(line: Line, toView: Matrix): PointF {
        val p = line.on(toView)
        val m = 22 * dp
        return if (side().vertical) {
            val y = height - m
            PointF((p[0] + (p[2] - p[0]) * (y - p[1]) / (p[3] - p[1])).coerceIn(m, width - m), y)
        } else {
            val x = width - m
            PointF(x, (p[1] + (p[3] - p[1]) * (x - p[0]) / (p[2] - p[0])).coerceIn(m, height - m))
        }
    }

    private fun Line.on(m: Matrix) = floatArrayOf(a.x.toFloat(), a.y.toFloat(), b.x.toFloat(), b.y.toFloat()).also(m::mapPoints)

    private fun drawHandle(canvas: Canvas, x: Float, y: Float, edge: Edge) {
        handle.color = (if (edge == Edge.OUTER) outer else inner).color
        canvas.drawCircle(x, y, 14 * dp, handle)
        canvas.save()
        canvas.translate(x, y)
        if (!side().vertical) canvas.rotate(90f)
        arrow.color = stage
        arrow.strokeWidth = 2 * dp
        for (s in listOf(-1f, 1f)) {
            path.rewind()
            path.moveTo(s * 3.5f * dp, -5 * dp)
            path.lineTo(s * 8 * dp, 0f)
            path.lineTo(s * 3.5f * dp, 5 * dp)
            canvas.drawPath(path, arrow)
        }
        canvas.restore()
    }

    private fun drawWithLoupe(canvas: Canvas, src: ImageSource, m: Measurement, step: Step, line: Line) {
        val toView = fitted(src)
        src.draw(canvas, toView)
        val paint = if (step.edge == Edge.OUTER) outer else inner
        val outerLine = if (step.edge == Edge.INNER) m.line(step.copy(edge = Edge.OUTER)) else null
        outerLine?.let { drawExtended(canvas, it, toView, outer) }
        drawExtended(canvas, line, toView, paint)
        val p = line.on(toView)
        handle.color = paint.color
        canvas.drawCircle(p[2 * end], p[2 * end + 1], 5 * dp, handle)
        handleAt(line, toView).let { drawHandle(canvas, it.x, it.y, step.edge) }

        val r = 74 * dp
        val cx = width / 2f
        val cy = height / 2f
        val at = if (end == 0) line.a else line.b
        val near = Matrix().apply {
            setTranslate(-at.x.toFloat(), -at.y.toFloat())
            postScale(zoom, zoom)
            postTranslate(cx, cy)
        }
        val corner = if (loupe == Loupe.CIRCLE) r else 24 * dp
        path.rewind()
        path.addRoundRect(cx - r, cy - r, cx + r, cy + r, corner, corner, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(path)
        canvas.drawColor(stage)
        src.draw(canvas, near)
        outerLine?.let { drawExtended(canvas, it, near, outer) }
        drawExtended(canvas, line, near, paint)
        canvas.restore()
        arrow.color = Color.WHITE
        arrow.strokeWidth = (if (loupe == Loupe.CIRCLE) 1.5f else 4f) * dp
        canvas.drawPath(path, arrow)
    }

    /** Doppelpfeil zwischen äußerem und innerem Rand mit dem Abstand. */
    private fun drawGap(canvas: Canvas, src: ImageSource, m: Measurement, step: Step, line: Line, toView: Matrix, r: RectF) {
        val gap = m.gap(step.side) ?: return
        val o = m.line(step.copy(edge = Edge.OUTER))?.on(toView) ?: return
        val i = line.on(toView)
        // Schnitt beider Linien mit der Mitte des Ausschnitts.
        fun cut(p: FloatArray) = if (step.side.vertical) p[0] + (p[2] - p[0]) * (r.centerY() - p[1]) / (p[3] - p[1])
        else p[1] + (p[3] - p[1]) * (r.centerX() - p[0]) / (p[2] - p[0])
        val a = minOf(cut(o), cut(i))
        val b = maxOf(cut(o), cut(i))
        arrow.color = stage
        arrow.strokeWidth = 1.5f * dp
        canvas.save()
        if (!step.side.vertical) { canvas.translate(r.centerX(), 0f); canvas.rotate(90f) } else canvas.translate(0f, r.centerY())
        if (b - a > 16 * dp) {
            path.rewind()
            path.moveTo(a, 0f); path.lineTo(b, 0f)
            path.moveTo(a + 6 * dp, -6 * dp); path.lineTo(a, 0f); path.lineTo(a + 6 * dp, 6 * dp)
            path.moveTo(b - 6 * dp, -6 * dp); path.lineTo(b, 0f); path.lineTo(b - 6 * dp, 6 * dp)
            canvas.drawPath(path, arrow)
        }
        canvas.restore()
        val text = context.mmText(gap, src.width, src.height)
        label.textSize = 22 * dp
        val w = label.measureText(text) / 2 + 10 * dp
        val x = if (step.side.vertical) ((a + b) / 2).coerceIn(r.left + w, r.right - w) else r.centerX()
        val y = if (step.side.vertical) r.centerY() - 30 * dp else a - 26 * dp
        label.color = Color.WHITE
        canvas.drawRoundRect(x - w, y - 17 * dp, x + w, y + 17 * dp, 8 * dp, 8 * dp, label)
        label.color = stage
        canvas.drawText(text, x, y + 8 * dp, label)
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
        if (loupe != Loupe.NONE) return drawWithLoupe(canvas, src, m, step, line)
        val angle = Math.toDegrees(atan2(line.b.y - line.a.y, line.b.x - line.a.x)).toFloat()
        canvas.drawPaint(divider)
        panes().forEachIndexed { i, r ->
            val p = if (i == 0) line.a else line.b
            canvas.save()
            canvas.clipRect(r)
            canvas.drawColor(stage)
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
            canvas.save()
            canvas.translate(r.centerX(), r.centerY())
            canvas.rotate(angle)
            val l = r.width() + r.height()
            canvas.drawLine(-l, 0f, l, 0f, halo)
            canvas.drawLine(-l, 0f, l, 0f, if (step.edge == Edge.OUTER) outer else inner)
            canvas.restore()
            if (i == 0 && step.edge == Edge.INNER) drawGap(canvas, src, m, step, line, toView, r)
            if (step.side.vertical) drawHandle(canvas, r.centerX(), r.bottom - 22 * dp, step.edge) else drawHandle(canvas, r.right - 22 * dp, r.centerY(), step.edge)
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
                if (loupe != Loupe.NONE) {
                    pane = if (if (step.side.vertical) e.y < height / 2f else e.x < width / 2f) 0 else 1
                    val h = m.line(step)?.let { handleAt(it, fitted(src)) }
                    onHandle = h != null && hypot(e.x - h.x, e.y - h.y) < 30 * dp
                    if (!onHandle) end = pane
                    invalidate()
                }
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
                // Im Ausschnitt wandert das Bild unter der festen Linie, sonst folgt die Linie dem Finger.
                val scale = when {
                    loupe == Loupe.NONE -> -zoom
                    onHandle -> minOf(width.toFloat() / src.width, height.toFloat() / src.height)
                    else -> zoom
                }
                // In der Lupe zählt nur die Richtung quer zur Linie, sonst wanderte der Punkt an ihr entlang.
                val mx = if (loupe == Loupe.NONE || step.side.vertical) dx else 0f
                val my = if (loupe == Loupe.NONE || !step.side.vertical) dy else 0f
                fun moved(p: Pt) = Pt(
                    (p.x + mx / scale).coerceIn(0.0, src.width.toDouble()),
                    (p.y + my / scale).coerceIn(0.0, src.height.toDouble()),
                )
                val n = if (loupe != Loupe.NONE && onHandle) Line(moved(l.a), moved(l.b)) else if (pane == 0) l.copy(a = moved(l.a)) else l.copy(b = moved(l.b))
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
