package de.cardpregrader.app

import android.view.View
import android.widget.ImageView
import android.widget.TextView
import de.cardpregrader.measure.Face

/** Füllt die Kartenansichten von Menü und Galerie. */
object CardViews {
    fun fill(v: View, c: Card, design: Designs) {
        val context = v.context
        val m = c.state.faces[Face.FRONT]?.takeIf { c.state.isMeasured(Face.FRONT) }?.measurement()
        val grade = c.state.grade()
        val lr = ratioValue(m?.leftRight())
        val tb = ratioValue(m?.topBottom())
        v.findViewById<TextView>(R.id.name).text = cardTitle(c.name)
        v.findViewById<TextView>(R.id.details)?.text =
            if (v.id == R.id.recent_small) "$lr\n$tb"
            else context.getString(R.string.horizontal_value, lr) + "\n" + context.getString(R.string.vertical_value, tb)
        v.findViewById<TextView>(R.id.lr)?.text = lr
        v.findViewById<TextView>(R.id.tb)?.text = tb
        v.findViewById<TextView>(R.id.badge).apply {
            text = "${grade ?: "–"}".let { if (design == Designs.TILES) it else context.getString(if (v.id == R.id.recent_small) R.string.max_psa_n else R.string.psa_n, it) }
            contentDescription = context.gradeText(c.state)
        }
        if (v.id == R.id.recent_tile) {
            val e = c.state.element
            v.findViewById<ImageView>(R.id.element).apply {
                visibility = if (e == null) View.GONE else View.VISIBLE
                showElement(e)
            }
            v.findViewById<View>(R.id.tile_frame).backgroundTintList =
                android.content.res.ColorStateList.valueOf(e?.look?.card ?: context.designColor(R.attr.cgLine))
        }
    }
}
