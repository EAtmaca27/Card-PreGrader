package de.cardpregrader.measure

import java.util.Random
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.test.*

class AutoShotTest {
    private val w = AutoShot.W
    private val h = AutoShot.H
    private val g = guideRect(w.toDouble(), h.toDouble())
    private val noise = Random(1)

    /** Card moved by [dx] and rotated, with an art window ([back] = other pattern), on a table of brightness [table]. */
    private fun image(back: Boolean = false, table: Int = 90, border: Int = 190, dx: Double = 0.0, deg: Double = 0.0, light: Double = 1.0) = IntArray(w * h) { i ->
        val a = Math.toRadians(deg)
        val x = i % w - w / 2.0 - dx
        val y = i / w - h / 2.0
        val u = x * cos(a) + y * sin(a)
        val v = -x * sin(a) + y * cos(a)
        val hw = (g[2].x - g[0].x) / 2
        val hh = (g[2].y - g[0].y) / 2
        val c = when {
            u < -hw || u > hw || v < -hh || v > hh -> table
            u < -hw + 4 || u > hw - 4 || v < -hh + 4 || v > hh - 4 -> if (back) 60 else border
            back -> if (u * u + v * v < 500) 200 else 70
            v < 0 -> if (u < 0) 60 else 160
            else -> 210
        }
        (c * light + noise.nextGaussian() * 6).roundToInt().coerceIn(0, 255)
    }

    private val empty get() = IntArray(w * h) { (90 + noise.nextGaussian() * 6).roundToInt() }

    private var now = 1000L

    /** Runs for [ms] and returns the time of the first shot, or null. */
    private fun AutoShot.run(ms: Int, level: Boolean = true, still: (Long) -> Boolean = { true }, image: () -> IntArray): Long? {
        val start = now
        while (now - start < ms) {
            if ((now - start) % 200 == 0L) look(image(), now)
            if (step(level, still(now), now) == AutoShot.Status.SHOOT) return now - start
            now += 40
        }
        return null
    }

    @Test fun findsCardsOnlyInTheFrame() {
        assertTrue(AutoShot.hasCard(image()))
        assertTrue(AutoShot.hasCard(image(back = true)))
        assertTrue(AutoShot.hasCard(image(dx = 4.0, deg = 3.0)))
        assertTrue(AutoShot.hasCard(image(table = 215)))
        assertFalse(AutoShot.hasCard(empty))
        assertFalse(AutoShot.hasCard(IntArray(w * h)))
        assertFalse(AutoShot.hasCard(image(dx = 40.0)))
    }

    @Test fun shootsOnceWhenLevelAndStill() {
        val a = AutoShot()
        assertNull(a.run(3000, image = { empty }))
        assertNull(a.run(3000, level = false, image = { image() }))
        assertNull(a.run(3000, still = { false }, image = { image() }))
        val t = a.run(3000, image = { image() })
        assertNotNull(t)
        assertTrue(t in 500..1000, "$t")
    }

    @Test fun shortTremorDoesNotStartOver() {
        val t = AutoShot().run(4000, still = { it % 400 >= 80 }, image = { image() })
        assertNotNull(t)
        assertTrue(t < 2000, "$t")
    }

    @Test fun nextPhotoWaitsForTheOtherSide() {
        val a = AutoShot()
        assertNotNull(a.run(3000, image = { image() }))
        a.taken(now)
        // The light goes off and the phone moves a little, but the same side is still there.
        assertNull(a.run(3000, image = { image(light = 0.6) }))
        assertNull(a.run(3000, image = { image(light = 0.6, dx = 2.0) }))
        assertNull(a.run(600, image = { empty }))
        assertNull(a.run(3000, image = { image(light = 0.6, dx = 1.0) }))
        assertNotNull(a.run(3000, image = { image(back = true, light = 0.6) }))
        a.taken(now)
        assertNull(a.run(2000, image = { image(back = true) }))
        a.forget()
        assertNotNull(a.run(2000, image = { image(back = true) }))
    }

    /** The tolerance of the level may be wider because four outer lines remove the perspective completely. */
    @Test fun tiltDoesNotChangeTheMeasuredBorders() {
        for (tilt in listOf(0.0, 1.5, 3.0)) {
            val a = Math.toRadians(tilt)
            fun project(mx: Double, my: Double): Pt {
                val x = mx - CARD_W_MM / 2
                val y = my - CARD_H_MM / 2
                val z = 200 + x * sin(a) + y * sin(a)
                return Pt(1500 + 7000 * x * cos(a) / z, 2000 + 7000 * y * cos(a) / z)
            }
            val m = Measurement(guideRect(3000.0, 4000.0))
            val inner = mapOf(Side.LEFT to 2.5, Side.RIGHT to 3.5, Side.TOP to 3.0, Side.BOTTOM to 3.2)
            while (!m.done) {
                val s = m.current!!
                val d = if (s.edge == Edge.INNER) inner.getValue(s.side) else 0.0
                m.setCurrent(
                    when (s.side) {
                        Side.LEFT -> Line(project(d, 10.0), project(d, 78.0))
                        Side.RIGHT -> Line(project(CARD_W_MM - d, 10.0), project(CARD_W_MM - d, 78.0))
                        Side.TOP -> Line(project(10.0, d), project(53.0, d))
                        Side.BOTTOM -> Line(project(10.0, CARD_H_MM - d), project(53.0, CARD_H_MM - d))
                    },
                )
                m.save()
            }
            for ((side, mm) in inner) assertEquals(mm, m.gap(side)!!.mm, 0.005, "$tilt $side")
        }
    }
}
