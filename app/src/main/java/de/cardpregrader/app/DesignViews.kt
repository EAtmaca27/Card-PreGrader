package de.cardpregrader.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import android.widget.ImageView
import de.cardpregrader.measure.CARD_H_MM
import de.cardpregrader.measure.CARD_W_MM
import de.cardpregrader.measure.Edge
import de.cardpregrader.measure.FaceState
import de.cardpregrader.measure.Measurement
import de.cardpregrader.measure.Side

/** Acht Abschnitte der Messung; der aktuelle trägt die Farbe seiner Linie. */
class StepBar(context: Context, attrs: AttributeSet?) : View(context, attrs) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val gap = 4 * resources.displayMetrics.density
    private var index = 0

    fun show(index: Int) {
        this.index = index
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val n = Measurement.STEPS.size
        val w = (width - gap * (n - 1)) / n
        for ((i, s) in Measurement.STEPS.withIndex()) {
            val color = when {
                i < index -> R.attr.cgAccent
                i > index -> R.attr.cgLine
                s.edge == Edge.OUTER -> R.attr.cgOuter
                else -> R.attr.cgInner
            }
            paint.color = context.designColor(color)
            val x = i * (w + gap)
            canvas.drawRoundRect(x, 0f, x + w, height.toFloat(), height / 2f, height / 2f, paint)
        }
    }
}

/** Zwei Balken im Verhältnis der beiden Ränder. */
class RatioBar(context: Context, attrs: AttributeSet?) : View(context, attrs) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var first = 0.5f

    fun show(percent: Double) {
        first = (percent / 100).toFloat().coerceIn(0f, 1f)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val gap = 4 * resources.displayMetrics.density
        val x = (width - gap) * first
        val r = height / 2f
        paint.color = context.designColor(R.attr.cgPrimary)
        canvas.drawRoundRect(0f, 0f, x, height.toFloat(), r, r, paint)
        paint.alpha = 100
        canvas.drawRoundRect(x + gap, 0f, width.toFloat(), height.toFloat(), r, r, paint)
    }
}

/** Entzerrte Kartenseite mit ihrem äußeren und inneren Rand. */
class CardFaceView(context: Context, attrs: AttributeSet?) : View(context, attrs) {
    private val dp = resources.displayMetrics.density
    private val outer = linePaint(context, R.attr.cgOuter, 2 * dp)
    private val inner = linePaint(context, R.attr.cgInner, 2 * dp)
    private val filter = Paint(Paint.FILTER_BITMAP_FLAG)
    private val path = Path()
    private var image: Bitmap? = null
    private var gaps = emptyMap<Side, Double>()

    fun show(image: Bitmap?, m: Measurement) {
        this.image = image
        gaps = Side.entries.mapNotNull { s -> m.gap(s)?.let { s to it.mm } }.toMap()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val r = RectF(dp, dp, width - dp, height - dp)
        val c = r.width() * 3 / CARD_W_MM.toFloat()
        path.rewind()
        path.addRoundRect(r, c, c, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(path)
        image?.let { canvas.drawBitmap(it, null, r, filter) }
        canvas.restore()
        canvas.drawPath(path, outer)
        if (gaps.size < 4) return
        val sx = r.width() / CARD_W_MM.toFloat()
        val sy = r.height() / CARD_H_MM.toFloat()
        fun mm(s: Side) = gaps.getValue(s).toFloat()
        canvas.drawRect(r.left + mm(Side.LEFT) * sx, r.top + mm(Side.TOP) * sy, r.right - mm(Side.RIGHT) * sx, r.bottom - mm(Side.BOTTOM) * sy, inner)
    }
}

/** Vorschaubild eines Designs im festen Seitenverhältnis mit Rahmen. */
class PreviewFrame(context: Context, attrs: AttributeSet?) : ImageView(context, attrs) {
    private val dp = resources.displayMetrics.density
    private val border = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val path = Path()

    override fun onMeasure(w: Int, h: Int) {
        super.onMeasure(w, h)
        setMeasuredDimension(measuredWidth, measuredWidth * 150 / 116)
    }

    override fun onDraw(canvas: Canvas) {
        val r = RectF(0f, 0f, width.toFloat(), height.toFloat())
        val c = 12 * dp
        path.rewind()
        path.addRoundRect(r, c, c, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(path)
        super.onDraw(canvas)
        canvas.restore()
        border.strokeWidth = (if (isSelected) 3 else 2) * dp
        border.color = context.designColor(if (isSelected) R.attr.cgAccent else R.attr.cgLine)
        val i = border.strokeWidth / 2
        canvas.drawRoundRect(RectF(i, i, width - i, height - i), c - i, c - i, border)
    }
}

/** Kartenseite ohne Umgebung in [width] Pixeln Breite; ohne gespeicherte Außenränder das ganze Bild. */
fun cardBitmap(context: Context, card: Card, face: de.cardpregrader.measure.Face, state: FaceState?, width: Int): Bitmap? {
    val image = card.images[face] ?: return null
    // Die Karte füllt nur einen Teil des Bildes, deshalb doppelt so fein laden.
    val b = Photo.thumb(context, image.uri, state?.rotation, width * 2) ?: return null
    val toCard = state?.measurement()?.toCard() ?: return b
    val height = (width * CARD_H_MM / CARD_W_MM).toInt()
    val s = (width / CARD_W_MM).toFloat()
    val m = Matrix().apply {
        setScale(state.width.toFloat() / b.width, state.height.toFloat() / b.height)
        postConcat(toCard.toMatrix())
        postScale(s, s)
    }
    return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { Canvas(it).drawBitmap(b, m, Paint(Paint.FILTER_BITMAP_FLAG)) }
}
