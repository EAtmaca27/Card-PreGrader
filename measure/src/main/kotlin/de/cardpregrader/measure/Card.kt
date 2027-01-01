package de.cardpregrader.measure

import java.io.StringReader
import java.io.StringWriter
import java.util.Properties

enum class Face(val suffix: String) { FRONT("vorne"), BACK("hinten") }

/** Element einer Karte. Der Nutzer wählt es selbst, gemessen wird es nicht. */
enum class Element(val key: String) {
    WATER("wasser"), FIRE("feuer"), PLANT("pflanze"), ELECTRIC("elektro"), PSYCHIC("psycho");

    companion object {
        fun byKey(key: String?) = entries.firstOrNull { it.key == key }
    }
}

/** Ungefähre Kartenlage in einem Bild: mittig, wie der Rahmen in der Kamera (oben links im Uhrzeigersinn). */
fun guideRect(w: Double, h: Double): List<Pt> {
    // Bei abweichendem Seitenverhältnis zeigt die Vorschau den mittigen 3:4-Ausschnitt.
    val s = minOf(w / 3, h / 4) * 4 * 0.84 / CARD_H_MM
    val x = s * CARD_W_MM / 2
    val y = s * CARD_H_MM / 2
    return listOf(Pt(w / 2 - x, h / 2 - y), Pt(w / 2 + x, h / 2 - y), Pt(w / 2 + x, h / 2 + y), Pt(w / 2 - x, h / 2 + y))
}

/** Messstand einer Kartenseite. [rotation] stellt das Bild aufrecht, Größe und Linien gelten für das gedrehte Bild. */
data class FaceState(val rotation: Int, val width: Int, val height: Int, val lines: String? = null) {
    fun measurement(): Measurement {
        val g = guideRect(width.toDouble(), height.toDouble())
        return lines?.let { runCatching { Measurement.decode(g, it) }.getOrNull() } ?: Measurement(g)
    }

    /** Derselbe Stand mit Schritt 1 als nächstem; die Linien bleiben als Startlage erhalten. */
    fun restarted() = copy(lines = measurement().apply { while (index > 0) undo() }.encode())

    fun rotated() = FaceState((rotation + 90) % 360, height, width)
}

data class CardState(val faces: Map<Face, FaceState> = emptyMap(), val finishedAt: Long = 0, val element: Element? = null) {
    fun with(face: Face, s: FaceState) = copy(faces = faces + (face to s))

    fun isMeasured(face: Face) = faces[face]?.measurement()?.done == true

    /** Größerer Anteil des schlechteren Randpaars, z. B. 54,3 für 45,7/54,3. */
    fun worstShare(face: Face): Double? {
        val m = faces[face]?.measurement()?.takeIf { it.done } ?: return null
        val a = m.leftRight() ?: return null
        val b = m.topBottom() ?: return null
        return maxOf(a.first, a.second, b.first, b.second)
    }

    /** Höchste PSA-Note, die das Centering zulässt; ohne gemessene Vorderseite null. */
    fun grade(): Int? = worstShare(Face.FRONT)?.let { Psa.grade(it, worstShare(Face.BACK)) }

    fun encode(): String {
        val p = Properties()
        if (finishedAt > 0) p["finished"] = "$finishedAt"
        element?.let { p["element"] = it.key }
        grade()?.let { p["psa.centering"] = "$it" }
        for ((f, s) in faces) {
            p["${f.suffix}.rotation"] = "${s.rotation}"
            p["${f.suffix}.width"] = "${s.width}"
            p["${f.suffix}.height"] = "${s.height}"
            s.lines?.let { p["${f.suffix}.lines"] = it }
        }
        return StringWriter().also { p.store(it, null) }.toString()
    }

    companion object {
        fun decode(text: String): CardState {
            val p = Properties().apply { load(StringReader(text)) }
            val faces = Face.entries.mapNotNull { f ->
                val rotation = p.getProperty("${f.suffix}.rotation")?.toInt() ?: return@mapNotNull null
                f to FaceState(
                    rotation,
                    p.getProperty("${f.suffix}.width").toInt(),
                    p.getProperty("${f.suffix}.height").toInt(),
                    p.getProperty("${f.suffix}.lines"),
                )
            }
            return CardState(faces.toMap(), p.getProperty("finished")?.toLong() ?: 0, Element.byKey(p.getProperty("element")))
        }
    }
}

/** Centering-Grenzen der PSA-Notenskala. Andere Mängel wie Ecken oder Oberfläche fließen nicht ein. */
object Psa {
    /** Note, größter Anteil vorne, größter Anteil hinten. */
    val LIMITS = listOf(
        Triple(10, 55, 75), Triple(9, 60, 90), Triple(8, 65, 90), Triple(7, 70, 90), Triple(6, 80, 90),
        Triple(5, 85, 90), Triple(4, 85, 90), Triple(3, 90, 90), Triple(2, 90, 90),
    )

    fun grade(front: Double, back: Double?): Int {
        // Auf eine Nachkommastelle wie in der Anzeige, sonst stünde dort 55,0 mit Note 9.
        fun r(v: Double) = Math.round(v * 10) / 10.0
        return LIMITS.firstOrNull { (_, f, b) -> r(front) <= f && (back == null || r(back) <= b) }?.first ?: 1
    }
}

/** Dateinamen: `<Karte>_vorne.jpg`, `<Karte>_hinten.jpg`, `<Karte>_Ergebnis.jpg`, `<Karte>.txt`. */
object CardFiles {
    private val IMAGE = Regex("(?i).+\\.(jpe?g|png|webp|heic|heif)")
    private val PAIR = Regex("(?i)(.+)_(vorne|hinten)\\.[^.]+")
    const val RESULT = "_Ergebnis.jpg"

    fun photo(card: String, face: Face) = "${card}_${face.suffix}.jpg"

    /** Karte und Seite zu einem Bild; fremde Bilder gelten als eigene Karte mit Vorderseite. Null für alles andere. */
    fun parse(file: String): Pair<String, Face>? {
        if (!IMAGE.matches(file) || file.startsWith(".") || file.endsWith(RESULT, ignoreCase = true)) return null
        val m = PAIR.matchEntire(file) ?: return file.substringBeforeLast('.') to Face.FRONT
        return m.groupValues[1] to if (m.groupValues[2].equals(Face.BACK.suffix, true)) Face.BACK else Face.FRONT
    }
}
