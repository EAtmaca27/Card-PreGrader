package de.cardpregrader.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import de.cardpregrader.measure.CardState
import de.cardpregrader.measure.CARD_W_MM
import de.cardpregrader.measure.Face
import de.cardpregrader.measure.FaceState
import de.cardpregrader.measure.Gap
import de.cardpregrader.measure.guideRect
import de.cardpregrader.measure.Measurement
import de.cardpregrader.measure.Ratio
import de.cardpregrader.measure.Side
import java.util.Locale

fun Face.label() = if (this == Face.FRONT) R.string.front else R.string.back_side

fun Side.label() = when (this) {
    Side.RIGHT -> R.string.side_right
    Side.LEFT -> R.string.side_left
    Side.TOP -> R.string.side_top
    Side.BOTTOM -> R.string.side_bottom
}

/** Zum Beispiel „45,7/54,3“; ≈, solange noch nicht alle Außenränder gespeichert sind. */
fun ratioValue(r: Ratio?) =
    r?.let { (if (it.exact) "" else "≈ ") + String.format(Locale.GERMANY, "%.1f/%.1f", it.first, it.second) } ?: "–"

private fun Context.ratioText(label: Int, r: Ratio?) = "${getString(label)}: ${ratioValue(r)}"

/** Abstand in mm. Zwei Nachkommastellen nur, wenn das Bild so fein auflöst, sonst eine. */
fun Context.mmText(g: Gap, imageWidth: Int, imageHeight: Int): String {
    val rect = guideRect(imageWidth.toDouble(), imageHeight.toDouble())
    val pxPerMm = (rect[1].x - rect[0].x) / CARD_W_MM
    return (if (g.exact) "" else "≈ ") + String.format(Locale.GERMANY, if (pxPerMm >= 20) "%.2f mm" else "%.1f mm", g.mm)
}

/** Aufnahmezeitpunkt statt Dateiname; eigene Dateinamen bleiben stehen. */
fun cardTitle(name: String): String {
    val m = Regex("""Karte_\d\d(\d\d)-(\d\d)-(\d\d)_(\d\d)-(\d\d)-\d\d(?:_(\d+))?""").matchEntire(name) ?: return name.replace('_', ' ')
    val (y, mo, d, h, min, n) = m.destructured
    return "$d.$mo.$y, $h:$min" + if (n.isEmpty()) "" else " ($n)"
}

fun Context.ratiosText(m: Measurement) = ratioText(R.string.horizontal, m.leftRight()) + "\n" + ratioText(R.string.vertical, m.topBottom())

/** Alle Abstände und Verhältnisse einer Seite. */
fun Context.resultsText(f: FaceState): String = buildString {
    val m = f.measurement()
    for (s in Side.entries) append(getString(s.label())).append(": ").append(m.gap(s)?.let { mmText(it, f.width, f.height) } ?: "–").append('\n')
    append(ratiosText(m))
}

fun Context.gradeText(s: CardState): String {
    val g = s.grade() ?: return getString(R.string.grade_none)
    return getString(if (s.isMeasured(Face.BACK)) R.string.grade else R.string.grade_front_only, g)
}

/** Kartenseiten nebeneinander mit Linien, Werten und Note. */
fun renderResult(context: Context, state: CardState, sources: Map<Face, ImageSource>): Bitmap {
    val w = 1400
    val pad = 40f
    val rowHeight = 64f
    val columns = Face.entries.filter { it in sources && state.isMeasured(it) }
    val heights = columns.map { sources.getValue(it).let { s -> w * s.height / s.width } }
    val image = heights.max()
    val texts = columns.map { (context.getString(it.label()) + "\n" + context.resultsText(state.faces.getValue(it))).lines() }
    val b = Bitmap.createBitmap(w * columns.size, image + (rowHeight * (texts.maxOf { it.size } + 3)).toInt(), Bitmap.Config.ARGB_8888)
    val c = Canvas(b)
    c.drawColor(context.designColor(R.attr.cgBackground))
    val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = context.designColor(R.attr.cgText); textSize = 48f; typeface = context.designFont(R.attr.cgFont) }
    val head = Paint(text).apply { textSize = 64f; typeface = context.designFont(R.attr.cgFontHead) }
    c.drawText(context.gradeText(state), pad, image + rowHeight * 1.4f, head)
    columns.forEachIndexed { i, f ->
        c.save()
        c.translate((i * w).toFloat(), 0f)
        drawOverview(
            c, sources.getValue(f), state.faces.getValue(f).measurement(), w.toFloat(), heights[i].toFloat(),
            linePaint(context, R.attr.cgOuter, 3f), linePaint(context, R.attr.cgInner, 3f),
        )
        texts[i].forEachIndexed { r, t -> c.drawText(t, pad, image + rowHeight * (r + 2.8f), text) }
        c.restore()
    }
    return b
}
