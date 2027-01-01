package de.cardpregrader.measure

import kotlin.math.hypot

const val CARD_W_MM = 63.0
const val CARD_H_MM = 88.0

enum class Side(val vertical: Boolean) { RIGHT(true), LEFT(true), TOP(false), BOTTOM(false) }

enum class Edge { OUTER, INNER }

data class Step(val side: Side, val edge: Edge)

/** Abstand einer Seite. [exact] ist erst wahr, wenn alle vier Außenkanten gespeichert sind. */
data class Gap(val mm: Double, val exact: Boolean)

/** Anteile zweier gegenüberliegender Ränder in Prozent. */
data class Ratio(val first: Double, val second: Double, val exact: Boolean)

/**
 * Ablauf und Rechnung einer Messung. Alle Punkte liegen in Bildpixeln.
 * [guide] ist die ungefähre Lage der Karte (Ecken: oben links, oben rechts, unten rechts, unten links)
 * und dient nur als Startwert der Linien.
 */
class Measurement(private val guide: List<Pt>) {
    private val lines = HashMap<Step, Line>()

    /** Zahl der gespeicherten Linien; zugleich Index der aktuellen. */
    var index = 0
        private set

    val done get() = index >= STEPS.size
    val current: Step? get() = STEPS.getOrNull(index)

    init {
        prepareCurrent()
    }

    fun line(step: Step): Line? = lines[step]

    fun isSaved(step: Step) = STEPS.indexOf(step) < index

    fun setCurrent(line: Line) {
        current?.let { lines[it] = line }
    }

    fun save() {
        if (done) return
        index++
        prepareCurrent()
    }

    fun undo() {
        if (index > 0) index--
    }

    /** Zwischenstand als Text: erste Zeile Index, danach eine Zeile je Linie. */
    fun encode(): String = buildString {
        append(index)
        for (s in STEPS) lines[s]?.let { append("\n${s.side} ${s.edge} ${it.a.x} ${it.a.y} ${it.b.x} ${it.b.y}") }
    }

    private fun prepareCurrent() {
        val s = current ?: return
        if (s.edge == Edge.OUTER) {
            if (s !in lines) lines[s] = defaultOuter(s.side)
            return
        }
        // Innenlinie folgt der gespeicherten Außenlinie, bis sie selbst einmal gesetzt wurde.
        if (s in lines) return
        lines[s] = shifted(lines.getValue(Step(s.side, Edge.OUTER)), 3.0 * pxPerMm(s.side))
    }

    /** Verbreitert den Rand an der aktuellen Linie um [mm]: außen nach außen, innen nach innen. */
    fun nudge(mm: Double) {
        val s = current ?: return
        val l = lines[s] ?: return
        setCurrent(shifted(l, (if (s.edge == Edge.INNER) mm else -mm) * pxPerMm(s.side)))
    }

    /** Parallel um [d] Bildpixel zur Kartenmitte verschoben. */
    private fun shifted(o: Line, d: Double): Line {
        val len = hypot(o.b.x - o.a.x, o.b.y - o.a.y)
        var nx = -(o.b.y - o.a.y) / len
        var ny = (o.b.x - o.a.x) / len
        val c = Pt(guide.sumOf { it.x } / 4, guide.sumOf { it.y } / 4)
        if ((c.x - o.a.x) * nx + (c.y - o.a.y) * ny < 0) { nx = -nx; ny = -ny }
        return Line(Pt(o.a.x + nx * d, o.a.y + ny * d), Pt(o.b.x + nx * d, o.b.y + ny * d))
    }

    private fun defaultOuter(side: Side): Line {
        val (tl, tr, br, bl) = guide
        val (p, q) = when (side) {
            Side.RIGHT -> tr to br
            Side.LEFT -> tl to bl
            Side.TOP -> tl to tr
            Side.BOTTOM -> bl to br
        }
        // Abstand zu den Ecken, weil diese abgerundet sind.
        fun at(t: Double) = Pt(p.x + (q.x - p.x) * t, p.y + (q.y - p.y) * t)
        return Line(at(0.2), at(0.8))
    }

    private fun savedOuter(side: Side) = Step(side, Edge.OUTER).takeIf(::isSaved)?.let(lines::get)

    private fun pxPerMm(side: Side): Double {
        val (s1, s2, mm) =
            if (side.vertical) Triple(Side.LEFT, Side.RIGHT, CARD_W_MM) else Triple(Side.TOP, Side.BOTTOM, CARD_H_MM)
        val l1 = savedOuter(s1)
        val l2 = savedOuter(s2)
        if (l1 != null && l2 != null) return (l1.distanceTo(l2.mid) + l2.distanceTo(l1.mid)) / 2 / mm
        // Sonst die bereits gemessene Breite nutzen, zuletzt den Rahmen.
        if (!side.vertical) return pxPerMm(Side.LEFT)
        return hypot(guide[1].x - guide[0].x, guide[1].y - guide[0].y) / CARD_W_MM
    }

    /** Bild -> Karte in mm, sobald alle Außenkanten gespeichert sind. */
    fun toCard(): Homography? {
        val l = savedOuter(Side.LEFT) ?: return null
        val r = savedOuter(Side.RIGHT) ?: return null
        val t = savedOuter(Side.TOP) ?: return null
        val b = savedOuter(Side.BOTTOM) ?: return null
        val src = listOf(
            t.intersect(l) ?: return null, t.intersect(r) ?: return null,
            b.intersect(r) ?: return null, b.intersect(l) ?: return null,
        )
        val dst = listOf(Pt(0.0, 0.0), Pt(CARD_W_MM, 0.0), Pt(CARD_W_MM, CARD_H_MM), Pt(0.0, CARD_H_MM))
        return Homography.fromQuad(src, dst)
    }

    /** Randbreite in der Seitenmitte; auch während die Innenlinie noch bewegt wird. Negativ, wenn innen außerhalb liegt. */
    fun gap(side: Side): Gap? {
        val inner = Step(side, Edge.INNER)
        if (!isSaved(inner) && current != inner) return null
        val i = lines[inner] ?: return null
        val h = toCard()
        if (h != null) {
            val p = h.map(i)
            val midW = Line(Pt(0.0, CARD_H_MM / 2), Pt(CARD_W_MM, CARD_H_MM / 2))
            val midH = Line(Pt(CARD_W_MM / 2, 0.0), Pt(CARD_W_MM / 2, CARD_H_MM))
            val c = p.intersect(if (side.vertical) midW else midH) ?: return null
            val mm = when (side) {
                Side.LEFT -> c.x
                Side.RIGHT -> CARD_W_MM - c.x
                Side.TOP -> c.y
                Side.BOTTOM -> CARD_H_MM - c.y
            }
            return Gap(mm, true)
        }
        val o = savedOuter(side) ?: return null
        return Gap(o.distanceTo(i.mid) / pxPerMm(side), false)
    }

    fun leftRight() = ratio(Side.LEFT, Side.RIGHT)

    fun topBottom() = ratio(Side.TOP, Side.BOTTOM)

    private fun ratio(a: Side, b: Side): Ratio? {
        val x = gap(a) ?: return null
        val y = gap(b) ?: return null
        if (x.mm < 0 || y.mm < 0 || x.mm + y.mm <= 0) return null
        val f = 100 * x.mm / (x.mm + y.mm)
        return Ratio(f, 100 - f, x.exact && y.exact)
    }

    companion object {
        fun decode(guide: List<Pt>, text: String): Measurement {
            val rows = text.lines()
            val m = Measurement(guide)
            for (r in rows.drop(1)) {
                val f = r.split(' ')
                val (ax, ay, bx, by) = f.drop(2).map(String::toDouble)
                m.lines[Step(Side.valueOf(f[0]), Edge.valueOf(f[1]))] = Line(Pt(ax, ay), Pt(bx, by))
            }
            m.index = rows[0].toInt().coerceIn(0, STEPS.size)
            require(STEPS.take(m.index).all { it in m.lines })
            m.prepareCurrent()
            return m
        }

        /** Reihenfolge: rechts, links, oben, unten; jeweils erst außen, dann innen. */
        val STEPS = Side.entries.flatMap { listOf(Step(it, Edge.OUTER), Step(it, Edge.INNER)) }
    }
}
