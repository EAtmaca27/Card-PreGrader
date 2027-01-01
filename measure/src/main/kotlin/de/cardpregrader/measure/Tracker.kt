package de.cardpregrader.measure

import kotlin.math.abs
import kotlin.math.sqrt

class Gray(val w: Int, val h: Int, val px: FloatArray) {
    fun half(): Gray {
        val nw = w / 2
        val nh = h / 2
        val o = FloatArray(nw * nh)
        for (y in 0 until nh) for (x in 0 until nw) {
            val i = 2 * y * w + 2 * x
            o[y * nw + x] = (px[i] + px[i + 1] + px[i + w] + px[i + w + 1]) / 4
        }
        return Gray(nw, nh, o)
    }

    companion object {
        /** Verkleinert die Y-Ebene um [factor] und dreht sie um [rotation] Grad im Uhrzeigersinn aufrecht. */
        fun fromLuma(y: ByteArray, stride: Int, w: Int, h: Int, rotation: Int, factor: Int): Gray {
            val rw = w / factor
            val rh = h / factor
            val turned = rotation == 90 || rotation == 270
            val ow = if (turned) rh else rw
            val oh = if (turned) rw else rh
            val out = FloatArray(ow * oh)
            val n = (factor * factor).toFloat()
            for (r in 0 until rh) for (c in 0 until rw) {
                var s = 0
                for (yy in r * factor until (r + 1) * factor) {
                    val o = yy * stride + c * factor
                    for (k in o until o + factor) s += y[k].toInt() and 255
                }
                val i = when (rotation) {
                    90 -> c * ow + (rh - 1 - r)
                    180 -> (rh - 1 - r) * ow + (rw - 1 - c)
                    270 -> (rw - 1 - c) * ow + r
                    else -> r * ow + c
                }
                out[i] = s / n
            }
            return Gray(ow, oh, out)
        }
    }
}

/**
 * Verfolgt die ebene Karte gegenüber dem Referenzbild (inverse-compositional Lucas-Kanade, 8 Parameter).
 * Es wird immer direkt gegen die Referenz verglichen, daher summiert sich kein Fehler auf.
 */
class Tracker(ref: Gray, roi: List<Pt>, levels: Int = 3) {
    data class Result(val refToFrame: Homography, val quality: Double) {
        val ok get() = quality > 0.75
    }

    private class Level(val n: Int, val x: FloatArray, val y: FloatArray, val t: FloatArray, val j: FloatArray)

    private val cx = ref.w / 2.0
    private val cy = ref.h / 2.0
    private val s = ref.w / 2.0
    private val levels: List<Level>

    /** Abbildung in zentrierten, normierten Koordinaten. */
    private var warp = Homography.identity()

    init {
        val minX = roi.minOf { it.x }; val maxX = roi.maxOf { it.x }
        val minY = roi.minOf { it.y }; val maxY = roi.maxOf { it.y }
        var g = ref
        var f = 1.0
        val out = ArrayList<Level>()
        repeat(levels) {
            out += build(g, f, minX, maxX, minY, maxY)
            g = g.half()
            f *= 2
        }
        this.levels = out
    }

    private fun build(g: Gray, f: Double, x0: Double, x1: Double, y0: Double, y1: Double): Level {
        val xs = maxOf(1, (x0 / f).toInt())..minOf(g.w - 2, (x1 / f).toInt())
        val ys = maxOf(1, (y0 / f).toInt())..minOf(g.h - 2, (y1 / f).toInt())
        val mags = ArrayList<Float>()
        fun gx(x: Int, y: Int) = (g.px[y * g.w + x + 1] - g.px[y * g.w + x - 1]) / 2
        fun gy(x: Int, y: Int) = (g.px[(y + 1) * g.w + x] - g.px[(y - 1) * g.w + x]) / 2
        for (y in ys) for (x in xs) mags += abs(gx(x, y)) + abs(gy(x, y))
        if (mags.isEmpty()) return Level(0, FloatArray(0), FloatArray(0), FloatArray(0), FloatArray(0))
        val threshold = if (mags.size <= MAX_PX) 0f else mags.sortedDescending()[MAX_PX]
        val idx = ArrayList<Int>()
        for (y in ys) for (x in xs) if (abs(gx(x, y)) + abs(gy(x, y)) > threshold) idx += y * g.w + x
        val n = idx.size
        val l = Level(n, FloatArray(n), FloatArray(n), FloatArray(n), FloatArray(n * 8))
        val k = s / f
        for (i in 0 until n) {
            val px = idx[i] % g.w
            val py = idx[i] / g.w
            val x = (((px + 0.5) * f - cx) / s).toFloat()
            val y = (((py + 0.5) * f - cy) / s).toFloat()
            val ix = (gx(px, py) * k).toFloat()
            val iy = (gy(px, py) * k).toFloat()
            l.x[i] = x; l.y[i] = y; l.t[i] = g.px[idx[i]]
            val q = -(x * ix + y * iy)
            val o = i * 8
            l.j[o] = x * ix; l.j[o + 1] = y * ix; l.j[o + 2] = ix
            l.j[o + 3] = x * iy; l.j[o + 4] = y * iy; l.j[o + 5] = iy
            l.j[o + 6] = x * q; l.j[o + 7] = y * q
        }
        return l
    }

    fun track(frame: Gray): Result {
        val pyr = generateSequence(frame) { it.half() }.take(levels.size).toList()
        var w = warp
        var quality = 0.0
        for (li in levels.indices.reversed()) {
            val f = (1 shl li).toDouble()
            for (iter in 0 until 12) {
                val r = iterate(levels[li], pyr[li], f, w) ?: return Result(pixels(warp), 0.0)
                quality = r.second
                w = r.first
                if (r.third < 0.02 * f / s) break
            }
        }
        // Eine gescheiterte Schätzung darf den nächsten Versuch nicht verderben.
        if (quality > 0.75) warp = w
        return Result(pixels(w), quality)
    }

    private fun pixels(w: Homography): Homography {
        val norm = Homography(doubleArrayOf(1 / s, 0.0, -cx / s, 0.0, 1 / s, -cy / s, 0.0, 0.0, 1.0))
        return Homography.scale(s, cx, cy) * w * norm
    }

    /** Liefert neue Abbildung, Korrelation und Schrittweite. */
    private fun iterate(l: Level, g: Gray, f: Double, w: Homography): Triple<Homography, Double, Double>? {
        val v = FloatArray(l.n)
        val m = w.m
        var cnt = 0
        var sv = 0.0; var st = 0.0; var svv = 0.0; var stt = 0.0; var svt = 0.0
        for (i in 0 until l.n) {
            val x = l.x[i]; val y = l.y[i]
            val d = m[6] * x + m[7] * y + m[8]
            val u = ((m[0] * x + m[1] * y + m[2]) / d * s + cx) / f - 0.5
            val q = ((m[3] * x + m[4] * y + m[5]) / d * s + cy) / f - 0.5
            if (!(u >= 0 && q >= 0 && u < g.w - 1 && q < g.h - 1)) { v[i] = Float.NaN; continue }
            val x0 = u.toInt(); val y0 = q.toInt()
            val ax = (u - x0).toFloat(); val ay = (q - y0).toFloat()
            val o = y0 * g.w + x0
            val p = g.px
            val r = (p[o] * (1 - ax) + p[o + 1] * ax) * (1 - ay) + (p[o + g.w] * (1 - ax) + p[o + g.w + 1] * ax) * ay
            v[i] = r
            val t = l.t[i]
            cnt++; sv += r; st += t; svv += r * r; stt += t * t; svt += r * t
        }
        if (cnt < 100 || cnt < l.n * 0.6) return null
        val mv = sv / cnt; val mt = st / cnt
        val dv = sqrt(maxOf(svv / cnt - mv * mv, 1e-9)); val dt = sqrt(maxOf(stt / cnt - mt * mt, 1e-9))
        val ncc = (svt / cnt - mv * mt) / (dv * dt)
        val gain = dt / dv
        val a = Array(8) { DoubleArray(9) }
        // Huber-Gewichte dämpfen wandernde Reflexe auf Holo-Karten.
        val huber = 0.35 * dt
        for (i in 0 until l.n) {
            if (v[i].isNaN()) continue
            val e = (v[i] - mv) * gain + mt - l.t[i]
            val wt = if (abs(e) <= huber) 1.0 else huber / abs(e)
            val o = i * 8
            for (r in 0..7) {
                val jr = l.j[o + r] * wt
                val row = a[r]
                for (c in r..7) row[c] += jr * l.j[o + c]
                row[8] += jr * e
            }
        }
        for (r in 0..7) for (c in 0 until r) a[r][c] = a[c][r]
        val p = solve(a) ?: return null
        val inc = Homography(doubleArrayOf(1 + p[0], p[1], p[2], p[3], 1 + p[4], p[5], p[6], p[7], 1.0))
        val inv = inc.inverse() ?: return null
        return Triple(w * inv, ncc, p.maxOf { abs(it) })
    }

    private companion object {
        const val MAX_PX = 12000
    }
}
