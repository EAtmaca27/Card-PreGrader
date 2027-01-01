package de.cardpregrader.measure

import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** True once the value drops below [enter], false again only above [leave], so that hand tremor does not toggle it. */
class Hysteresis(private val enter: Float, private val leave: Float) {
    var on = false
        private set

    fun update(v: Float): Boolean {
        on = v < if (on) leave else enter
        return on
    }
}

/**
 * Decides when to take the photo on its own: a card lies in the guide frame, the phone is level and everything
 * has been still for [HOLD_MS]. The side that was just photographed does not trigger again until it is turned over.
 */
class AutoShot {
    enum class Status { NO_CARD, SAME_CARD, NOT_LEVEL, NOT_STILL, HOLD, SHOOT }

    private var card = false
    private var calm = false
    private var pattern: DoubleArray? = null
    private val taken = mutableListOf<DoubleArray>()
    private var changed = true
    private var shotAt = 0L
    private var settled = true
    private var missingSince = 0L
    private var held = 0f
    private var last = 0L

    /** 0 to 1 */
    val progress get() = (held / HOLD_MS).coerceIn(0f, 1f)

    /** Takes a [W] × [H] grey preview image; about five per second are enough. */
    fun look(gray: IntArray, now: Long) {
        card = hasCard(gray)
        val p = pattern(gray)
        calm = pattern?.let { old -> p.indices.sumOf { abs(p[it] - old[it]) } / p.size < CALM } ?: false
        pattern = p
        if (!card || !calm) changed = true
        if (!settled && now - shotAt > 500) {
            // Switching off the light changes the image, so the same side is remembered with and without it.
            taken += p
            settled = true
            changed = false
        }
        if (card) missingSince = 0 else if (missingSince == 0L) missingSince = now
    }

    fun step(level: Boolean, still: Boolean, now: Long): Status {
        val dt = (now - last).coerceIn(0, 100).toFloat()
        last = now
        val status = when {
            !card -> Status.NO_CARD
            isTaken() -> Status.SAME_CARD
            !level -> Status.NOT_LEVEL
            !still || !calm -> Status.NOT_STILL
            else -> Status.HOLD
        }
        // A short tremor only costs a little time instead of starting over.
        held = when (status) {
            Status.HOLD -> held + dt
            Status.NO_CARD, Status.SAME_CARD -> 0f
            else -> (held - 2 * dt).coerceAtLeast(0f)
        }
        if (status != Status.HOLD || held < HOLD_MS) return status
        held = 0f
        return Status.SHOOT
    }

    /** Call when a photo is taken, by whatever trigger. */
    fun taken(now: Long) {
        taken.clear()
        pattern?.let { taken += it }
        changed = false
        settled = false
        shotAt = now
        held = 0f
    }

    /** The side may be photographed again, for example after "repeat". */
    fun forget() {
        taken.clear()
        settled = true
        changed = true
        held = 0f
    }

    fun pause() {
        held = 0f
    }

    /** The card has been out of view for a while, so an identical looking one is a new one. */
    fun cardGone(now: Long) = missingSince != 0L && now - missingSince > 1500

    private fun isTaken(): Boolean {
        if (taken.isEmpty()) return false
        val p = pattern ?: return true
        return !changed || !settled || taken.any { correlation(it, p) > SAME }
    }

    companion object {
        const val W = 90
        const val H = 120
        const val HOLD_MS = 600f
        private const val CALM = 5.0
        private const val SAME = 0.75
        private const val EDGE = 8.0
        private const val REACH = 8
        private const val PARTS = 4
        private const val COLS = 8
        private const val ROWS = 11
        private val GUIDE = guideRect(W.toDouble(), H.toDouble())
        private val X0 = GUIDE[0].x.roundToInt()
        private val Y0 = GUIDE[0].y.roundToInt()
        private val X1 = GUIDE[2].x.roundToInt()
        private val Y1 = GUIDE[2].y.roundToInt()

        /** An edge has to be visible close to all four sides of the guide frame. */
        internal fun hasCard(g: IntArray): Boolean {
            fun column(x: Int, a: Int, b: Int) = (a until b).sumOf { g[it * W + x] } / (b - a).toDouble()
            fun row(y: Int, a: Int, b: Int) = (a until b).sumOf { g[y * W + it] } / (b - a).toDouble()
            return side(X0, Y0, Y1, W, ::column) && side(X1, Y0, Y1, W, ::column) &&
                side(Y0, X0, X1, H, ::row) && side(Y1, X0, X1, H, ::row)
        }

        /** Looks at parts of the side on their own, so that a slightly rotated card is found as well. */
        private fun side(at: Int, from: Int, to: Int, limit: Int, mean: (Int, Int, Int) -> Double): Boolean {
            val inset = (to - from) / 10
            val a = from + inset
            val len = to - from - 2 * inset
            val found = (0 until PARTS).count { i ->
                val s = a + len * i / PARTS
                val e = a + len * (i + 1) / PARTS
                val m = ((at - REACH).coerceAtLeast(0)..(at + REACH).coerceAtMost(limit - 1)).map { mean(it, s, e) }
                (2 until m.size).maxOf { abs(m[it] - m[it - 2]) } > EDGE
            }
            return found >= PARTS - 1
        }

        /** Mean brightness of the card in coarse fields. */
        private fun pattern(g: IntArray) = DoubleArray(COLS * ROWS) { i ->
            val c = i % COLS
            val r = i / COLS
            var sum = 0
            var n = 0
            for (y in Y0 + (Y1 - Y0) * r / ROWS until Y0 + (Y1 - Y0) * (r + 1) / ROWS) {
                for (x in X0 + (X1 - X0) * c / COLS until X0 + (X1 - X0) * (c + 1) / COLS) {
                    sum += g[y * W + x]
                    n++
                }
            }
            sum.toDouble() / n
        }

        private fun correlation(a: DoubleArray, b: DoubleArray): Double {
            val ma = a.average()
            val mb = b.average()
            var ab = 0.0
            var aa = 0.0
            var bb = 0.0
            for (i in a.indices) {
                ab += (a[i] - ma) * (b[i] - mb)
                aa += (a[i] - ma) * (a[i] - ma)
                bb += (b[i] - mb) * (b[i] - mb)
            }
            // Two evenly coloured images have no pattern to tell them apart.
            return if (aa < 1e-6 || bb < 1e-6) 1.0 else ab / sqrt(aa * bb)
        }
    }
}
