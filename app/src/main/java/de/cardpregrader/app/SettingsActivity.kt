package de.cardpregrader.app

import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.RadioGroup
import android.widget.Switch
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import de.cardpregrader.measure.Psa

class SettingsActivity : BaseActivity() {
    private val pickFolder = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) moveCards(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        fitInsets(findViewById(R.id.root))
        findViewById<View>(R.id.close).setOnClickListener { finish() }

        val themes = mapOf(R.id.theme_system to Prefs.SYSTEM, R.id.theme_light to Prefs.LIGHT, R.id.theme_dark to Prefs.DARK)
        choice(R.id.theme, themes, prefs.theme) { prefs.theme = it; recreate() }
        choice(R.id.zoom, mapOf(R.id.zoom_1 to 1f, R.id.zoom_2 to 2f, R.id.zoom_3 to 3f), prefs.zoom) { prefs.zoom = it }
        toggle(R.id.haptics, prefs.haptics) { prefs.haptics = it }

        val design = findViewById<Button>(R.id.design)
        design.text = getString(R.string.design_current, getString(Designs.byKey(prefs.design).label))
        design.setOnClickListener {
            AlertDialog.Builder(this).setTitle(R.string.design)
                .setSingleChoiceItems(Designs.entries.map { getString(it.label) }.toTypedArray(), Designs.byKey(prefs.design).ordinal) { d, i ->
                    d.dismiss()
                    prefs.design = Designs.entries[i].key
                    recreate()
                }.show()
        }

        findViewById<View>(R.id.folder_change).setOnClickListener { pickFolder.launch(CardStore.PICTURES) }
        showFolder()

        toggle(R.id.auto_check, prefs.autoCheck) { prefs.autoCheck = it }
        toggle(R.id.auto_install, prefs.autoInstall) {
            prefs.autoInstall = it
            if (it && !packageManager.canRequestPackageInstalls()) {
                startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.fromParts("package", packageName, null)))
            }
        }
        findViewById<View>(R.id.check_now).setOnClickListener { b ->
            b.isEnabled = false
            checkForUpdate(quiet = false) { b.isEnabled = true }
        }

        findViewById<View>(R.id.grades).setOnClickListener {
            val rows = Psa.LIMITS.joinToString("\n") { (g, f, b) -> getString(R.string.grade_row, g, f, 100 - f, b, 100 - b) }
            AlertDialog.Builder(this).setTitle(R.string.grades).setMessage(rows + "\n\n" + getString(R.string.grades_note))
                .setPositiveButton(android.R.string.ok, null).show()
        }
        findViewById<TextView>(R.id.version).text = getString(R.string.version, packageManager.getPackageInfo(packageName, 0).versionName)
    }

    private fun <T> choice(group: Int, options: Map<Int, T>, value: T, set: (T) -> Unit) {
        val g = findViewById<RadioGroup>(group)
        options.entries.firstOrNull { it.value == value }?.let { g.check(it.key) }
        g.setOnCheckedChangeListener { _, id -> options[id]?.let { if (it != value || g.tag != null) { g.tag = true; set(it) } } }
    }

    private fun toggle(id: Int, value: Boolean, set: (Boolean) -> Unit) {
        val s = findViewById<Switch>(id)
        s.isChecked = value
        s.setOnCheckedChangeListener { _, on -> set(on) }
    }

    private fun showFolder() {
        val t = findViewById<TextView>(R.id.folder)
        t.text = CardStore(this).location()
    }

    private fun moveCards(uri: Uri) {
        val button = findViewById<Button>(R.id.folder_change)
        button.isEnabled = false
        findViewById<TextView>(R.id.folder).setText(R.string.folder_moving)
        val end = { button.isEnabled = true; showFolder() }
        load({ CardStore(this).moveTo(uri) }, failed = { end(); toast(it) }) { end() }
    }
}
