package de.cardpregrader.measure

import kotlin.math.*
import kotlin.random.Random
import kotlin.test.*

class TrackerTest {
    private val w = 480
    private val h = 640
    private val roi = listOf(Pt(70.0, 80.0), Pt(410.0, 80.0), Pt(410.0, 555.0), Pt(70.0, 555.0))
    private val blobs = Random(7).let { r -> List(60) { doubleArrayOf(r.nextDouble(70.0, 410.0), r.nextDouble(80.0, 555.0), r.nextDouble(6.0, 25.0), r.nextDouble(-90.0, 90.0)) } }

    /** Kartenähnliche Szene, an beliebiger Stelle auswertbar. */
    private fun scene(x: Double, y: Double): Double {
        fun step(d: Double) = 1 / (1 + exp(-d * 2))
        val inside = step(x - 70) * step(410 - x) * step(y - 80) * step(555 - y)
        val art = step(x - 88) * step(392 - x) * step(y - 98) * step(537 - y)
        var v = 40 + 130 * inside - 60 * art
        for (b in blobs) v += art * b[3] * exp(-((x - b[0]).pow(2) + (y - b[1]).pow(2)) / (2 * b[2] * b[2]))
        return v
    }

    private fun render(refToFrame: Homography, gain: Double = 1.0, glare: Boolean = false, noise: Random = Random(1)): Gray {
        val inv = refToFrame.inverse()!!
        val px = FloatArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val p = inv.map(Pt(x + 0.5, y + 0.5))
            var v = scene(p.x, p.y) * gain + noise.nextDouble(-4.0, 4.0)
            if (glare) v += 120 * exp(-((x - 200.0).pow(2) + (y - 250.0).pow(2)) / 1800)
            px[y * w + x] = v.coerceIn(0.0, 255.0).toFloat()
        }
        return Gray(w, h, px)
    }

    private fun motion(dx: Double, dy: Double, deg: Double, persp: Double) =
        Homography(doubleArrayOf(cos(deg * PI / 180), -sin(deg * PI / 180), dx, sin(deg * PI / 180), cos(deg * PI / 180), dy, persp, -persp, 1.0))

    private fun error(a: Homography, b: Homography) = roi.maxOf { val p = a.map(it); val q = b.map(it); hypot(p.x - q.x, p.y - q.y) }

    @Test fun followsHandMovement() {
        val t = Tracker(render(Homography.identity()), roi)
        var worst = 0.0
        for (i in 1..8) {
            val m = motion(2.5 * i, -1.5 * i, 0.3 * i, 4e-6 * i)
            val r = t.track(render(m, gain = 1 - 0.02 * i, noise = Random(i)))
            assertTrue(r.ok, "Schritt $i: ${r.quality}")
            worst = max(worst, error(m, r.refToFrame))
        }
        println("Größter Eckfehler: $worst px von 340 px Kartenbreite")
        assertTrue(worst < 0.25, "$worst")
    }

    @Test fun toleratesGlare() {
        val t = Tracker(render(Homography.identity()), roi)
        val m = motion(3.0, 2.0, 0.4, 0.0)
        val r = t.track(render(m, glare = true))
        println("Mit Reflex: ${error(m, r.refToFrame)} px, Güte ${r.quality}")
        assertTrue(r.ok)
        assertTrue(error(m, r.refToFrame) < 0.5)
    }

    @Test fun reportsLossAndRecovers() {
        val t = Tracker(render(Homography.identity()), roi)
        assertFalse(t.track(Gray(w, h, FloatArray(w * h) { Random(it).nextFloat() * 255 })).ok)
        assertTrue(t.track(render(motion(2.0, 1.0, 0.0, 0.0))).ok)
    }

    @Test fun lumaIsRotatedUpright() {
        // 4x2 roh, Zeilenabstand 5
        val y = byteArrayOf(1, 2, 3, 4, 0, 5, 6, 7, 8, 0)
        fun g(r: Int) = Gray.fromLuma(y, 5, 4, 2, r, 1).let { Triple(it.w, it.h, it.px.map(Float::toInt)) }
        assertEquals(Triple(2, 4, listOf(5, 1, 6, 2, 7, 3, 8, 4)), g(90))
        assertEquals(Triple(4, 2, listOf(8, 7, 6, 5, 4, 3, 2, 1)), g(180))
        assertEquals(Triple(2, 4, listOf(4, 8, 3, 7, 2, 6, 1, 5)), g(270))
    }
}
