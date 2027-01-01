package de.cardpregrader.measure

import kotlin.math.abs
import kotlin.math.hypot

data class Pt(val x: Double, val y: Double)

data class Line(val a: Pt, val b: Pt) {
    val mid get() = Pt((a.x + b.x) / 2, (a.y + b.y) / 2)

    fun intersect(o: Line): Pt? {
        val dx = b.x - a.x
        val dy = b.y - a.y
        val ex = o.b.x - o.a.x
        val ey = o.b.y - o.a.y
        val det = dx * ey - dy * ex
        if (abs(det) < 1e-9 * hypot(dx, dy) * hypot(ex, ey) || det == 0.0) return null
        val t = ((o.a.x - a.x) * ey - (o.a.y - a.y) * ex) / det
        return Pt(a.x + t * dx, a.y + t * dy)
    }

    fun distanceTo(p: Pt): Double {
        val dx = b.x - a.x
        val dy = b.y - a.y
        return abs(dy * (p.x - a.x) - dx * (p.y - a.y)) / hypot(dx, dy)
    }
}

/** Projektive Abbildung, 3x3 zeilenweise. */
class Homography(val m: DoubleArray) {
    fun map(p: Pt): Pt {
        val w = m[6] * p.x + m[7] * p.y + m[8]
        return Pt((m[0] * p.x + m[1] * p.y + m[2]) / w, (m[3] * p.x + m[4] * p.y + m[5]) / w)
    }

    fun map(l: Line) = Line(map(l.a), map(l.b))

    /** Erst [o], dann this. */
    operator fun times(o: Homography): Homography {
        val r = DoubleArray(9)
        for (i in 0..2) for (j in 0..2) for (k in 0..2) r[i * 3 + j] += m[i * 3 + k] * o.m[k * 3 + j]
        return Homography(r).normalized()
    }

    fun inverse(): Homography? {
        val (a, b, c) = m
        val d = m[3]; val e = m[4]; val f = m[5]
        val g = m[6]; val h = m[7]; val i = m[8]
        val det = a * (e * i - f * h) - b * (d * i - f * g) + c * (d * h - e * g)
        if (abs(det) < 1e-15) return null
        return Homography(
            doubleArrayOf(
                e * i - f * h, c * h - b * i, b * f - c * e,
                f * g - d * i, a * i - c * g, c * d - a * f,
                d * h - e * g, b * g - a * h, a * e - b * d,
            ).also { r -> for (k in r.indices) r[k] /= det },
        ).normalized()
    }

    private fun normalized() = if (abs(m[8]) < 1e-12) this else Homography(DoubleArray(9) { m[it] / m[8] })

    companion object {
        fun identity() = Homography(doubleArrayOf(1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0))

        fun scale(s: Double, tx: Double = 0.0, ty: Double = 0.0) =
            Homography(doubleArrayOf(s, 0.0, tx, 0.0, s, ty, 0.0, 0.0, 1.0))

        fun fromQuad(src: List<Pt>, dst: List<Pt>): Homography? {
            val a = Array(8) { DoubleArray(9) }
            for (i in 0..3) {
                val (x, y) = src[i]
                val (u, v) = dst[i]
                a[2 * i] = doubleArrayOf(x, y, 1.0, 0.0, 0.0, 0.0, -u * x, -u * y, u)
                a[2 * i + 1] = doubleArrayOf(0.0, 0.0, 0.0, x, y, 1.0, -v * x, -v * y, v)
            }
            val s = solve(a) ?: return null
            return Homography(s.copyOf(9).also { it[8] = 1.0 })
        }
    }
}

/** Gauss-Elimination mit Pivotsuche; [a] ist die erweiterte Matrix und wird überschrieben. */
internal fun solve(a: Array<DoubleArray>): DoubleArray? {
    val n = a.size
    for (c in 0 until n) {
        val p = (c until n).maxByOrNull { abs(a[it][c]) }!!
        if (abs(a[p][c]) < 1e-12) return null
        val t = a[c]; a[c] = a[p]; a[p] = t
        for (r in c + 1 until n) {
            val f = a[r][c] / a[c][c]
            for (k in c..n) a[r][k] -= f * a[c][k]
        }
    }
    val x = DoubleArray(n)
    for (r in n - 1 downTo 0) {
        var s = a[r][n]
        for (k in r + 1 until n) s -= a[r][k] * x[k]
        x[r] = s / a[r][r]
    }
    return x
}
