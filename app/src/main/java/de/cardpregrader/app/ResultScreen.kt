package de.cardpregrader.app

import android.graphics.Bitmap
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.RadioGroup
import android.widget.TextView
import de.cardpregrader.measure.CardState
import de.cardpregrader.measure.Element
import de.cardpregrader.measure.Face
import de.cardpregrader.measure.Psa
import de.cardpregrader.measure.Side

/** Füllt die Ergebnisansicht. Jedes Design zeigt nur einen Teil der Felder, fehlende werden übersprungen. */
class ResultScreen(private val root: View, private val design: Designs) {
    private val context = root.context
    private var images = emptyMap<Face, Bitmap?>()
    private var state = CardState()

    private fun text(id: Int, v: CharSequence) {
        root.findViewById<TextView>(id)?.text = v
    }

    fun show(name: String, state: CardState, images: Map<Face, Bitmap?>, saveLabel: Int) {
        this.state = state
        this.images = images
        val back = state.isMeasured(Face.BACK)
        val grade = state.grade()
        text(R.id.result_name, cardTitle(name))
        text(R.id.grade, if (design == Designs.TILES) "${grade ?: "–"}" else context.getString(if (design == Designs.CLASSIC) R.string.max_psa_n else R.string.psa_n, "${grade ?: "–"}"))
        text(R.id.grade_label, context.getString(if (back) R.string.graded_both else R.string.graded_front))
        for ((f, lr, tb) in listOf(Triple(Face.FRONT, R.id.front_lr, R.id.front_tb), Triple(Face.BACK, R.id.back_lr, R.id.back_tb))) {
            val m = state.faces[f]?.takeIf { state.isMeasured(f) }?.measurement()
            text(lr, ratioValue(m?.leftRight()))
            text(tb, ratioValue(m?.topBottom()))
        }
        val limit = Psa.LIMITS.firstOrNull { it.first == grade }
        root.findViewById<View>(R.id.limits)?.visibility = if (limit == null) View.GONE else View.VISIBLE
        limit?.let { (g, f, b) ->
            text(R.id.limit_label, context.getString(R.string.limit, g))
            text(R.id.limit_front, "$f/${100 - f}")
            text(R.id.limit_back, "$b/${100 - b}")
        }
        root.findViewById<Button>(R.id.result_save).setText(saveLabel)
        showElement(state.element)
        root.findViewById<RadioGroup>(R.id.result_sides).apply {
            visibility = if (back) View.VISIBLE else View.GONE
            setOnCheckedChangeListener { _, id -> showFace(if (id == R.id.result_back) Face.BACK else Face.FRONT) }
            check(R.id.result_front)
        }
        showFace(Face.FRONT)
    }

    private fun showFace(f: Face) {
        val s = state.faces[f] ?: return
        val m = s.measurement()
        root.findViewById<CardFaceView>(R.id.result_card).show(images[f], m)
        for ((side, id) in GAPS) text(id, m.gap(side)?.let { context.mmText(it, s.width, s.height) } ?: "–")
        m.leftRight().let { text(R.id.lr, ratioValue(it)); root.findViewById<RatioBar>(R.id.lr_bar)?.show(it?.first ?: 50.0) }
        m.topBottom().let { text(R.id.tb, ratioValue(it)); root.findViewById<RatioBar>(R.id.tb_bar)?.show(it?.first ?: 50.0) }
    }

    fun showElement(e: Element?) {
        val stage = root.findViewById<View>(R.id.result_stage) ?: return
        stage.setBackgroundColor(e?.look?.card ?: NEUTRAL_CARD)
        root.findViewById<ImageView>(R.id.result_art).setImageResource(e?.look?.result ?: 0)
        val on = e?.look?.onColor ?: android.graphics.Color.WHITE
        root.findViewById<TextView>(R.id.result_title).setTextColor(on)
        root.findViewById<ImageView>(R.id.result_close).imageTintList = android.content.res.ColorStateList.valueOf(on)
        root.findViewById<ImageView>(R.id.element).showElement(e)
        text(R.id.element_name, context.getString(e?.look?.label ?: R.string.element_pick))
    }
}

val GAPS = mapOf(Side.RIGHT to R.id.gap_right, Side.LEFT to R.id.gap_left, Side.TOP to R.id.gap_top, Side.BOTTOM to R.id.gap_bottom)
