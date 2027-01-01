package de.cardpregrader.app

import android.content.Context
import android.net.Uri

/** Einstellungen der App. */
class Prefs(context: Context) {
    private val p = context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** Vom Nutzer gewählter Kartenordner; null, solange keiner gewählt ist. */
    var folder: Uri?
        get() = p.getString("folder", null)?.let(Uri::parse)
        set(v) = p.edit().putString("folder", v?.toString()).apply()
}
