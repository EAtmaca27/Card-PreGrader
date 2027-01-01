package de.cardpregrader.measure

import kotlin.test.*

class MeasurementTest {
    // Schräg aufgenommene Karte: mm -> Bildpixel.
    private val toImage = Homography.fromQuad(
        listOf(Pt(0.0, 0.0), Pt(63.0, 0.0), Pt(63.0, 88.0), Pt(0.0, 88.0)),
        listOf(Pt(410.0, 480.0), Pt(2650.0, 560.0), Pt(2540.0, 3620.0), Pt(300.0, 3480.0)),
    )!!
    private val guide = listOf(Pt(400.0, 500.0), Pt(2600.0, 500.0), Pt(2600.0, 3573.0), Pt(400.0, 3573.0))

    private fun card(side: Side, d: Double) = when (side) {
        Side.LEFT -> Line(Pt(d, 15.0), Pt(d, 70.0))
        Side.RIGHT -> Line(Pt(63 - d, 15.0), Pt(63 - d, 70.0))
        Side.TOP -> Line(Pt(12.0, d), Pt(50.0, d))
        Side.BOTTOM -> Line(Pt(12.0, 88 - d), Pt(50.0, 88 - d))
    }

    private val borders = mapOf(Side.RIGHT to 3.5, Side.LEFT to 2.95, Side.TOP to 3.4, Side.BOTTOM to 3.1)

    private fun measured() = Measurement(guide).also { m ->
        while (!m.done) {
            val s = m.current!!
            m.setCurrent(toImage.map(card(s.side, if (s.edge == Edge.OUTER) 0.0 else borders.getValue(s.side))))
            m.save()
        }
    }

    @Test fun orderIsRightLeftTopBottomOuterFirst() {
        assertEquals(listOf(Side.RIGHT, Side.RIGHT, Side.LEFT, Side.LEFT, Side.TOP, Side.TOP, Side.BOTTOM, Side.BOTTOM), Measurement.STEPS.map { it.side })
        assertEquals(Edge.OUTER, Measurement.STEPS[0].edge)
        assertEquals(Edge.INNER, Measurement.STEPS[1].edge)
    }

    @Test fun tiltedCardIsMeasuredExactly() {
        val m = measured()
        for ((s, mm) in borders) {
            assertEquals(mm, m.gap(s)!!.mm, 1e-6)
            assertTrue(m.gap(s)!!.exact)
        }
        assertEquals(100 * 2.95 / 6.45, m.leftRight()!!.first, 1e-6)
        assertEquals(100 * 3.4 / 6.5, m.topBottom()!!.first, 1e-6)
    }

    @Test fun gapIsShownWhileInnerLineMoves() {
        val m = Measurement(guide)
        assertNull(m.gap(Side.RIGHT))
        m.save()
        assertEquals(3.0, m.gap(Side.RIGHT)!!.mm, 1e-6)
        assertFalse(m.gap(Side.RIGHT)!!.exact)
        assertNull(m.leftRight())
    }

    @Test fun undoKeepsLines() {
        val m = measured()
        val before = m.gap(Side.LEFT)!!.mm
        repeat(8) { m.undo() }
        assertEquals(0, m.index)
        m.undo()
        repeat(8) { m.save() }
        assertEquals(before, m.gap(Side.LEFT)!!.mm, 1e-9)
    }

    @Test fun interruptedMeasurementCanBeContinued() {
        val full = measured()
        repeat(3) { full.undo() }
        val m = Measurement.decode(guide, full.encode())
        assertEquals(5, m.index)
        assertEquals(full.line(m.current!!), m.line(m.current!!))
        while (!m.done) m.save()
        for ((s, mm) in borders) assertEquals(mm, m.gap(s)!!.mm, 1e-6)
        assertFailsWith<Exception> { Measurement.decode(guide, "4\nRIGHT OUTER 1 2 3") }
    }

    @Test fun innerOutsideOuterGivesNoRatio() {
        val m = measured()
        m.undo()
        m.setCurrent(toImage.map(card(Side.BOTTOM, -1.0)))
        assertEquals(-1.0, m.gap(Side.BOTTOM)!!.mm, 1e-6)
        assertNull(m.topBottom())
    }
}
