package de.cardpregrader.measure

import kotlin.test.*

class CardTest {
    private fun measured(left: Double, right: Double, top: Double, bottom: Double): FaceState {
        val g = guideRect(3000.0, 4000.0)
        val s = (g[1].x - g[0].x) / CARD_W_MM
        val m = Measurement(g)
        val mm = mapOf(Side.LEFT to left, Side.RIGHT to right, Side.TOP to top, Side.BOTTOM to bottom)
        while (!m.done) {
            val st = m.current!!
            if (st.edge == Edge.INNER) {
                val d = mm.getValue(st.side) * s
                val o = m.line(st.copy(edge = Edge.OUTER))!!
                fun p(p: Pt) = when (st.side) {
                    Side.LEFT -> Pt(p.x + d, p.y)
                    Side.RIGHT -> Pt(p.x - d, p.y)
                    Side.TOP -> Pt(p.x, p.y + d)
                    Side.BOTTOM -> Pt(p.x, p.y - d)
                }
                m.setCurrent(Line(p(o.a), p(o.b)))
            }
            m.save()
        }
        return FaceState(90, 3000, 4000, m.encode())
    }

    @Test fun gradeFollowsWorstSideAndSurvivesStorage() {
        val front = CardState().with(Face.FRONT, measured(2.95, 3.5, 3.2, 3.2))
        assertEquals(54.26, front.worstShare(Face.FRONT)!!, 0.01)
        assertEquals(10, front.grade())
        val both = front.with(Face.BACK, measured(1.0, 4.0, 3.0, 3.0)).copy(finishedAt = 7)
        assertEquals(9, both.grade())
        assertEquals(both, CardState.decode(both.encode()))
        assertNull(CardState().with(Face.BACK, measured(3.0, 3.0, 3.0, 3.0)).grade())
    }

    @Test fun elementIsStoredAndUnknownOnesAreIgnored() {
        val s = CardState(element = Element.PLANT)
        assertEquals(s, CardState.decode(s.encode()))
        assertNull(CardState.decode("element=stein").element)
        assertNull(CardState.decode("").element)
    }

    @Test fun restartKeepsLines() {
        val f = measured(3.0, 3.0, 3.0, 3.0)
        val m = f.restarted().measurement()
        assertEquals(0, m.index)
        for (s in Measurement.STEPS) assertEquals(f.measurement().line(s), m.line(s))
    }

    @Test fun nudgeWidensTheBorder() {
        val g = guideRect(3000.0, 4000.0)
        for (side in Side.entries) {
            val m = Measurement(g)
            while (m.current != Step(side, Edge.INNER)) m.save()
            val before = m.gap(side)!!.mm
            m.nudge(0.05)
            assertEquals(before + 0.05, m.gap(side)!!.mm, 0.002)
            m.undo()
            m.nudge(0.05)
            m.save()
            assertEquals(before + 0.1, m.gap(side)!!.mm, 0.005)
        }
    }

    @Test fun psaLimits() {
        assertEquals(10, Psa.grade(55.04, 75.0))
        assertEquals(9, Psa.grade(55.1, 75.0))
        assertEquals(9, Psa.grade(50.0, 76.0))
        assertEquals(8, Psa.grade(65.0, null))
        assertEquals(1, Psa.grade(91.0, null))
    }

    @Test fun versions() {
        assertTrue(isNewerVersion("v0.10", "0.9.5"))
        assertTrue(isNewerVersion("1.0.1", "1.0"))
        assertFalse(isNewerVersion("0.3", "0.3.0"))
        assertFalse(isNewerVersion("0.2", "0.3"))
    }

    @Test fun fileNames() {
        assertEquals("Karte_1" to Face.BACK, CardFiles.parse("Karte_1_hinten.jpg"))
        assertEquals("Karte_1" to Face.FRONT, CardFiles.parse(CardFiles.photo("Karte_1", Face.FRONT)))
        assertEquals("IMG 20" to Face.FRONT, CardFiles.parse("IMG 20.HEIC"))
        assertNull(CardFiles.parse("Karte_1_Ergebnis.jpg"))
        assertNull(CardFiles.parse("Karte_1.txt"))
        assertNull(CardFiles.parse(".trashed-1-a.jpg"))
    }
}
