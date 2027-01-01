package de.cardpregrader.app

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.util.TypedValue
import android.view.View
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.annotation.AttrRes
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import java.util.concurrent.Executors

/** Farbe des gewählten Designs. */
fun Context.designColor(@AttrRes attr: Int): Int = TypedValue().also { theme.resolveAttribute(attr, it, true) }.data

/** Wendet Design und Hell-/Dunkelmodus an und stellt einen Hintergrund-Thread bereit. */
abstract class BaseActivity : ComponentActivity() {
    /** Kamera und Messung bleiben dunkel, damit das Umfeld die Kanten nicht überstrahlt. */
    protected open val alwaysDark = false
    protected val io = Executors.newSingleThreadExecutor()
    protected lateinit var prefs: Prefs
        private set
    private var look = ""

    private fun currentLook() = "${prefs.design} ${prefs.theme}"

    override fun attachBaseContext(base: Context) {
        val night = when (if (alwaysDark) Prefs.DARK else Prefs(base).theme) {
            Prefs.DARK -> Configuration.UI_MODE_NIGHT_YES
            Prefs.LIGHT -> Configuration.UI_MODE_NIGHT_NO
            else -> return super.attachBaseContext(base)
        }
        // Nur der Nachtmodus wird überschrieben, alles andere folgt weiter dem System.
        super.attachBaseContext(base)
        applyOverrideConfiguration(Configuration().apply { uiMode = night or (base.resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK) })
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        prefs = Prefs(this)
        look = currentLook()
        setTheme(Designs.byKey(prefs.design).style)
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
    }

    override fun onStart() {
        super.onStart()
        if (!alwaysDark && look != currentLook()) recreate()
    }

    protected fun fitInsets(root: View) = ViewCompat.setOnApplyWindowInsetsListener(root) { v, i ->
        val b = i.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
        v.setPadding(b.left, b.top, b.right, b.bottom)
        WindowInsetsCompat.CONSUMED
    }

    /** Führt [work] im Hintergrund aus und [done] danach auf dem Hauptthread, sofern die Ansicht noch besteht. */
    protected fun <T> load(work: () -> T, failed: (Throwable) -> Unit = ::toast, done: (T) -> Unit) {
        if (io.isShutdown) return
        io.execute {
            val r = runCatching(work)
            runOnUiThread { if (!isDestroyed) r.onSuccess(done).onFailure(failed) }
        }
    }

    /** Sucht ein Update; [quiet] meldet weder „aktuell“ noch Netzfehler und installiert nach Wunsch selbst. */
    protected fun checkForUpdate(quiet: Boolean, finished: () -> Unit = {}) {
        val updater = Updater(this)
        load({ updater.check() }, failed = { finished(); if (!quiet) toast(it) }) { r ->
            finished()
            prefs.lastCheck = System.currentTimeMillis()
            when {
                r == null -> if (!quiet) Toast.makeText(this, R.string.update_none, Toast.LENGTH_LONG).show()
                quiet && prefs.autoInstall && packageManager.canRequestPackageInstalls() -> installUpdate(updater, r)
                else -> AlertDialog.Builder(this)
                    .setTitle(getString(R.string.update_found, r.version))
                    .setMessage(r.notes)
                    .setPositiveButton(R.string.update_install) { _, _ ->
                        if (packageManager.canRequestPackageInstalls()) {
                            installUpdate(updater, r)
                        } else {
                            Toast.makeText(this, R.string.update_allow, Toast.LENGTH_LONG).show()
                            startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.fromParts("package", packageName, null)))
                        }
                    }
                    .setNegativeButton(R.string.not_now, null)
                    .show()
            }
        }
    }

    private fun installUpdate(updater: Updater, r: Updater.Release) {
        Toast.makeText(this, R.string.update_loading, Toast.LENGTH_LONG).show()
        load({ updater.install(r) }) {}
    }

    protected fun toast(e: Throwable) {
        Toast.makeText(this, getString(R.string.error, e.message ?: e.javaClass.simpleName), Toast.LENGTH_LONG).show()
    }

    override fun onDestroy() {
        io.shutdown()
        super.onDestroy()
    }
}
