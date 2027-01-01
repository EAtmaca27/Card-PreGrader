package de.cardpregrader.app

import androidx.annotation.StringRes
import androidx.annotation.StyleRes

/** Wählbare Designs. Ein neues Design ist ein Stil mit allen cg-Attributen und ein Eintrag hier. */
enum class Designs(val key: String, @StringRes val label: Int, @StyleRes val style: Int) {
    STANDARD("standard", R.string.design_standard, R.style.Design_Standard);

    companion object {
        fun byKey(key: String) = entries.firstOrNull { it.key == key } ?: STANDARD
    }
}
