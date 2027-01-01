package de.cardpregrader.app

import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts

/** Startseite. */
class MenuActivity : BaseActivity() {
    private val pickFolder = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) load({ CardStore(this).moveTo(uri) }) {}
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_menu)
        fitInsets(findViewById(R.id.root))
        item(R.id.menu_photo, R.string.menu_photo, R.string.menu_photo_hint, Intent(this, CardActivity::class.java))
        item(R.id.menu_live, R.string.menu_live, R.string.menu_live_hint, Intent(this, CardActivity::class.java).putExtra(CardActivity.EXTRA_LIVE, true))
        item(R.id.menu_gallery, R.string.gallery, R.string.menu_gallery_hint, Intent(this, GalleryActivity::class.java))
        item(R.id.menu_settings, R.string.settings, R.string.menu_settings_hint, Intent(this, SettingsActivity::class.java))

        if (prefs.folder == null && !prefs.folderAsked) askForFolder()
        if (savedInstanceState == null && prefs.autoCheck && System.currentTimeMillis() - prefs.lastCheck > DAY) checkForUpdate(quiet = true)
    }

    private fun item(id: Int, title: Int, hint: Int, target: Intent) {
        val v = findViewById<View>(id)
        v.findViewById<TextView>(R.id.item_title).setText(title)
        v.findViewById<TextView>(R.id.item_hint).setText(hint)
        v.setOnClickListener { startActivity(target) }
    }

    private fun askForFolder() {
        AlertDialog.Builder(this).setTitle(R.string.folder_ask).setMessage(R.string.folder_ask_text)
            .setPositiveButton(R.string.folder_pick) { _, _ -> prefs.folderAsked = true; pickFolder.launch(CardStore.PICTURES) }
            .setNegativeButton(R.string.not_now) { _, _ -> prefs.folderAsked = true }
            .show()
    }

    private companion object {
        const val DAY = 24 * 60 * 60 * 1000L
    }
}
