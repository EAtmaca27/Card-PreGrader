package de.cardpregrader.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.util.Size
import de.cardpregrader.measure.Homography

/** Bild, dessen Koordinaten aufrecht und in vollen Pixeln gemeint sind. */
interface ImageSource {
    val width: Int
    val height: Int

    /** [toView] bildet Bildpixel auf die Zeichenfläche ab. */
    fun draw(canvas: Canvas, toView: Matrix)
}

private val filter = Paint(Paint.FILTER_BITMAP_FLAG)

/** Dreht Rohbildkoordinaten im Uhrzeigersinn aufrecht. */
fun uprightMatrix(rotation: Int, w: Int, h: Int) = Matrix().apply {
    postRotate(rotation.toFloat())
    when (rotation) {
        90 -> postTranslate(h.toFloat(), 0f)
        180 -> postTranslate(w.toFloat(), h.toFloat())
        270 -> postTranslate(0f, w.toFloat())
    }
}

fun Homography.toMatrix() = Matrix().also { it.setValues(FloatArray(9) { i -> m[i].toFloat() }) }

/** Foto in Kacheln, weil ein einzelnes Bitmap dieser Größe nicht gezeichnet werden könnte. */
class PhotoSource private constructor(
    override val width: Int,
    override val height: Int,
    private val upright: Matrix,
    private val tiles: List<Pair<RectF, Bitmap>>,
) : ImageSource {

    // Die Variante ohne EdgeType gibt es erst ab Android 11.
    @Suppress("DEPRECATION")
    override fun draw(canvas: Canvas, toView: Matrix) {
        canvas.save()
        canvas.concat(toView)
        canvas.concat(upright)
        for ((r, b) in tiles) if (!canvas.quickReject(r, Canvas.EdgeType.BW)) canvas.drawBitmap(b, null, r, filter)
        canvas.restore()
    }

    companion object {
        private const val TILE = 2048

        /** Größe des aufrechten Bildes. */
        fun size(jpeg: ByteArray, rotation: Int): Size {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, o)
            check(o.outWidth > 0) { "Bild nicht lesbar" }
            return if (rotation % 180 != 0) Size(o.outHeight, o.outWidth) else Size(o.outWidth, o.outHeight)
        }

        fun decode(jpeg: ByteArray, rotation: Int): PhotoSource {
            var sample = 1
            while (true) {
                try {
                    return decode(jpeg, rotation, sample)
                } catch (e: OutOfMemoryError) {
                    if (sample >= 8) throw e
                    sample *= 2
                }
            }
        }

        @Suppress("DEPRECATION")
        private fun decode(jpeg: ByteArray, rotation: Int, sample: Int): PhotoSource {
            val d = BitmapRegionDecoder.newInstance(jpeg, 0, jpeg.size, false)
                ?: error("Bild nicht lesbar")
            try {
                val w = d.width
                val h = d.height
                val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                val tiles = ArrayList<Pair<RectF, Bitmap>>()
                for (y in 0 until h step TILE) for (x in 0 until w step TILE) {
                    val r = Rect(x, y, minOf(x + TILE, w), minOf(y + TILE, h))
                    tiles += RectF(r) to d.decodeRegion(r, opts)
                }
                val turned = rotation % 180 != 0
                return PhotoSource(if (turned) h else w, if (turned) w else h, uprightMatrix(rotation, w, h), tiles)
            } finally {
                d.recycle()
            }
        }
    }
}

/** Aktuelles Kamerabild, zurückgerechnet auf die Lage des ersten Bildes der Messung. */
class LiveSource(override val width: Int, override val height: Int) : ImageSource {
    private var bitmap: Bitmap? = null
    private var toRef = Matrix()

    fun update(frame: Bitmap, frameToRef: Matrix) {
        bitmap = frame
        toRef = frameToRef
    }

    override fun draw(canvas: Canvas, toView: Matrix) {
        val b = bitmap ?: return
        canvas.save()
        canvas.concat(toView)
        canvas.concat(toRef)
        canvas.drawBitmap(b, 0f, 0f, filter)
        canvas.restore()
    }
}
