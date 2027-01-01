package de.cardpregrader.app

import android.graphics.Bitmap
import android.graphics.Matrix
import androidx.camera.core.ImageProxy
import de.cardpregrader.measure.guideRect
import de.cardpregrader.measure.Gray
import de.cardpregrader.measure.Homography
import de.cardpregrader.measure.Pt
import de.cardpregrader.measure.Tracker

/** Rechnet jedes Livebild auf die Lage des ersten Bildes zurück. Läuft im Hintergrund. */
class LiveTracker {
    /** [frame] ist null, wenn die Karte nicht wiedergefunden wurde. */
    class Update(val width: Int, val height: Int, val frame: Bitmap?, val toRef: Matrix)

    private var tracker: Tracker? = null
    private var factor = 1

    fun process(image: ImageProxy): Update {
        val rotation = image.imageInfo.rotationDegrees
        val w = image.width
        val h = image.height
        val turned = rotation % 180 != 0
        val uw = if (turned) h else w
        val uh = if (turned) w else h
        if (tracker == null) factor = maxOf(1, uw / 480)

        val plane = image.planes[0]
        val buf = plane.buffer.duplicate().apply { rewind() }
        val luma = ByteArray(buf.remaining()).also(buf::get)
        val gray = Gray.fromLuma(luma, plane.rowStride, w, h, rotation, factor)

        val f = factor.toDouble()
        val t = tracker
        val refToFrame = if (t == null) {
            val guide = guideRect(uw / f, uh / f).map { Pt(it.x, it.y) }
            tracker = Tracker(gray, guide)
            Homography.identity()
        } else {
            val r = t.track(gray)
            if (!r.ok) return Update(uw, uh, null, Matrix())
            Homography.scale(f) * r.refToFrame * Homography.scale(1 / f)
        }
        val inv = refToFrame.inverse() ?: return Update(uw, uh, null, Matrix())
        val toRef = uprightMatrix(rotation, w, h).apply { postConcat(inv.toMatrix()) }
        return Update(uw, uh, image.toBitmap(), toRef)
    }
}
