package de.cardpregrader.app

import android.content.Context
import android.net.Uri
import de.cardpregrader.measure.Element

/** Einstellungen der App. */
class Prefs(context: Context) {
    // In attachBaseContext gibt es noch keinen applicationContext.
    private val p = (context.applicationContext ?: context).getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** Vom Nutzer gewählter Kartenordner; null, solange keiner gewählt ist. */
    var folder: Uri?
        get() = p.getString("folder", null)?.let(Uri::parse)
        set(v) = p.edit().putString("folder", v?.toString()).apply()

    /** Die Frage nach dem Kartenordner kommt nur einmal. */
    var folderAsked: Boolean
        get() = p.getBoolean("folderAsked", false)
        set(v) = p.edit().putBoolean("folderAsked", v).apply()

    var theme: String
        get() = p.getString("theme", SYSTEM)!!
        set(v) = p.edit().putString("theme", v).apply()

    var design: String
        get() = p.getString("design", Designs.METER.key)!!
        set(v) = p.edit().putString("design", v).apply()

    /** Element für Farbe und Symbol im Menü von Design B. */
    var element: Element
        get() = Element.byKey(p.getString("element", null)) ?: Element.WATER
        set(v) = p.edit().putString("element", v.key).apply()

    var zoom: Float
        get() = p.getFloat("zoom", 2f)
        set(v) = p.edit().putFloat("zoom", v).apply()

    /** Take the photo automatically once the phone is level and still. */
    var autoShot: Boolean
        get() = p.getBoolean("autoShot", true)
        set(v) = p.edit().putBoolean("autoShot", v).apply()

    var haptics: Boolean
        get() = p.getBoolean("haptics", true)
        set(v) = p.edit().putBoolean("haptics", v).apply()

    var autoCheck: Boolean
        get() = p.getBoolean("autoCheck", true)
        set(v) = p.edit().putBoolean("autoCheck", v).apply()

    var autoInstall: Boolean
        get() = p.getBoolean("autoInstall", false)
        set(v) = p.edit().putBoolean("autoInstall", v).apply()

    var lastCheck: Long
        get() = p.getLong("lastCheck", 0)
        set(v) = p.edit().putLong("lastCheck", v).apply()

    companion object {
        const val SYSTEM = "system"
        const val LIGHT = "light"
        const val DARK = "dark"
    }
}
