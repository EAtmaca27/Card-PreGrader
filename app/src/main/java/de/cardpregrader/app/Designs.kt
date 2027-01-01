package de.cardpregrader.app

import androidx.annotation.DrawableRes
import androidx.annotation.LayoutRes
import androidx.annotation.StringRes
import androidx.annotation.StyleRes

/** Form der Lupe über der ganzen Karte; [NONE] zeigt stattdessen zwei große Ausschnitte. */
enum class Loupe { NONE, ROUNDED, CIRCLE }

/** Wählbare Designs. Farben, Schriften und Formen stehen im Stil, der Aufbau der Bildschirme in den Layouts. */
enum class Designs(
    val key: String,
    @StringRes val label: Int,
    @StyleRes val style: Int,
    @DrawableRes val preview: Int,
    @LayoutRes val menu: Int,
    @LayoutRes val recent: Int,
    @LayoutRes val panel: Int,
    @LayoutRes val result: Int,
    @LayoutRes val gallery: Int,
    @LayoutRes val card: Int,
    val loupe: Loupe,
    /** Karten haben ein vom Nutzer gewähltes Element. */
    val elements: Boolean = false,
) {
    METER(
        "meter", R.string.design_meter, R.style.Design_Meter, R.drawable.preview_a, R.layout.menu_meter, R.layout.recent_meter,
        R.layout.panel_meter, R.layout.result_meter, R.layout.gallery_list, R.layout.recent_meter, Loupe.NONE,
    ),
    TILES(
        "tiles", R.string.design_tiles, R.style.Design_Tiles, R.drawable.preview_b, R.layout.menu_tiles, R.layout.recent_tiles,
        R.layout.panel_tiles, R.layout.result_tiles, R.layout.gallery_tiles, R.layout.tile_card, Loupe.ROUNDED, elements = true,
    ),
    CLASSIC(
        "classic", R.string.design_classic, R.style.Design_Classic, R.drawable.preview_c, R.layout.menu_classic, R.layout.recent_classic,
        R.layout.panel_classic, R.layout.result_classic, R.layout.gallery_list, R.layout.recent_meter, Loupe.CIRCLE,
    );

    companion object {
        fun byKey(key: String) = entries.firstOrNull { it.key == key } ?: METER
    }
}
