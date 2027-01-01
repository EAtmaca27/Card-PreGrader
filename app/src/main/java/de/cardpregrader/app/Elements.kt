package de.cardpregrader.app

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import de.cardpregrader.measure.Element

/** Aussehen eines Elements in Design B. [hero] und [result] sind breite Fassungen des Musters, falls vorhanden. */
class ElementLook(
    val label: Int,
    val card: Int,
    val symbol: Int,
    val onColor: Int,
    val icon: Int,
    val pattern: Int,
    val badge: Int,
    val hero: Int = pattern,
    val result: Int = pattern,
)

private const val INK = 0xFF191B3A.toInt()

private val LOOKS = mapOf(
    Element.WATER to ElementLook(
        R.string.element_water, 0xFF2F4BE0.toInt(), 0xFF2F4BE0.toInt(), Color.WHITE, R.drawable.el_water, R.drawable.pattern_water,
        R.drawable.hero_drop, R.drawable.hero_water, R.drawable.result_water,
    ),
    Element.FIRE to ElementLook(
        R.string.element_fire, 0xFFC43D1C.toInt(), 0xFFE4532F.toInt(), Color.WHITE, R.drawable.el_fire, R.drawable.pattern_fire, R.drawable.hero_flame,
    ),
    Element.PLANT to ElementLook(
        R.string.element_plant, 0xFF2F7D5B.toInt(), 0xFF2F7D5B.toInt(), Color.WHITE, R.drawable.el_plant, R.drawable.pattern_plant, R.drawable.hero_leaf,
    ),
    Element.ELECTRIC to ElementLook(
        R.string.element_electric, 0xFFFFC933.toInt(), 0xFFFFC933.toInt(), INK, R.drawable.el_electric, R.drawable.pattern_electric, R.drawable.hero_circle,
    ),
    Element.PSYCHIC to ElementLook(
        R.string.element_psychic, 0xFF7A5BC7.toInt(), 0xFF7A5BC7.toInt(), Color.WHITE, R.drawable.el_psycho, R.drawable.pattern_psycho, R.drawable.hero_circle,
    ),
)

val Element.look get() = LOOKS.getValue(this)

/** Fläche für Karten ohne Element. */
const val NEUTRAL_CARD = 0xFF3D4170.toInt()

/** Rundes Symbol; ohne Element ein leerer Kreis in Linienfarbe. */
fun ImageView.showElement(e: Element?) {
    backgroundTintList = ColorStateList.valueOf(e?.look?.symbol ?: context.designColor(R.attr.cgLine))
    setImageResource(e?.look?.icon ?: 0)
    imageTintList = e?.let { ColorStateList.valueOf(it.look.onColor) }
    contentDescription = context.getString(e?.look?.label ?: R.string.element_none)
}

/** Füllt [row] mit allen Elementen und markiert [selected]. */
fun fillElements(context: Context, row: LinearLayout, selected: Element?, pick: (Element) -> Unit) {
    row.removeAllViews()
    for (e in Element.entries) {
        val v = LayoutInflater.from(context).inflate(R.layout.element_choice, row, false)
        v.findViewById<ImageView>(R.id.element).showElement(e)
        v.findViewById<TextView>(R.id.element_name).apply {
            setText(e.look.label)
            if (e == selected) setTextColor(context.designColor(R.attr.cgText))
        }
        if (e == selected) v.findViewById<ViewGroup>(R.id.ring).setBackgroundResource(R.drawable.ring)
        v.isSelected = e == selected
        v.contentDescription = context.getString(e.look.label)
        v.setOnClickListener { pick(e) }
        row.addView(v)
    }
}
