package de.cardpregrader.app

import android.app.AlertDialog
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import de.cardpregrader.measure.Face

/** Startseite. */
class MenuActivity : BaseActivity() {
    private val pickFolder = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) load({ CardStore(this).moveTo(uri) }) {}
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(design.menu)
        val content = findViewById<View>(R.id.content)
        fitInsets(findViewById(R.id.root), listOf(content), listOf(findViewById(R.id.menu_panel) ?: content))
        if (design.elements) showHero()
        item(R.id.menu_photo, Intent(this, CardActivity::class.java))
        item(R.id.menu_live, Intent(this, CardActivity::class.java).putExtra(CardActivity.EXTRA_LIVE, true))
        item(R.id.menu_gallery, Intent(this, GalleryActivity::class.java))
        item(R.id.menu_settings, Intent(this, SettingsActivity::class.java))

        if (prefs.folder == null && !prefs.folderAsked) askForFolder()
        if (savedInstanceState == null && prefs.autoCheck && System.currentTimeMillis() - prefs.lastCheck > DAY) checkForUpdate(quiet = true)
    }

    override fun onStart() {
        super.onStart()
        // Eine nicht lesbare Ablage meldet die Galerie; das Menü bleibt dann ohne Karten.
        load({
            val newest = CardStore(this).finished().filter { it.state.grade() != null }.sortedByDescending { it.modified }.take(3)
            newest.map { it to cardBitmap(this, it, Face.FRONT, it.state.faces[Face.FRONT], 360) }
        }, failed = { showRecent(emptyList()) }, done = ::showRecent)
    }

    private fun item(id: Int, target: Intent) = findViewById<View>(id).setOnClickListener { startActivity(target) }

    /** Farbe, Muster und Symbol des gewählten Elements. */
    private fun showHero() {
        val look = prefs.element.look
        findViewById<View>(R.id.menu_photo).backgroundTintList = ColorStateList.valueOf(look.card)
        findViewById<ImageView>(R.id.hero_art).setImageResource(look.hero)
        findViewById<TextView>(R.id.hero_title).setTextColor(look.onColor)
        findViewById<TextView>(R.id.hero_hint).setTextColor(look.onColor)
        findViewById<ImageView>(R.id.hero_badge).apply {
            setImageResource(look.badge)
            imageTintList = ColorStateList.valueOf(look.onColor)
        }
        findViewById<ImageView>(R.id.hero_camera).imageTintList = ColorStateList.valueOf(look.card)
    }

    private fun showRecent(cards: List<Pair<Card, Bitmap?>>) {
        val latest = findViewById<View>(R.id.latest)
        var rest = cards
        if (latest != null) {
            rest = cards.drop(1)
            showLatest(latest, cards.firstOrNull())
        }
        findViewById<View>(R.id.recent).visibility = if (rest.isEmpty()) View.GONE else View.VISIBLE
        val row = findViewById<ViewGroup>(R.id.recent_cards)
        row.removeAllViews()
        for ((c, image) in rest) {
            val v = LayoutInflater.from(this).inflate(design.recent, row, false)
            CardViews.fill(v, c, design)
            v.findViewById<ImageView>(R.id.thumb).setImageBitmap(image)
            v.setOnClickListener { open(c) }
            row.addView(v)
        }
    }

    /** Die neueste Karte groß, wie in Design C. */
    private fun showLatest(v: View, newest: Pair<Card, Bitmap?>?) {
        val m = newest?.first?.state?.faces?.get(Face.FRONT)?.measurement()
        v.findViewById<View>(R.id.latest_values).visibility = if (newest == null) View.GONE else View.VISIBLE
        v.findViewById<ImageView>(R.id.latest_image).setImageBitmap(newest?.second)
        v.findViewById<TextView>(R.id.latest_name).text = newest?.let { cardTitle(it.first.name) } ?: getString(R.string.none_yet)
        v.findViewById<TextView>(R.id.latest_lr).text = ratioValue(m?.leftRight())
        v.findViewById<TextView>(R.id.latest_tb).text = ratioValue(m?.topBottom())
        v.findViewById<TextView>(R.id.latest_grade).text = getString(R.string.max_psa_n, "${newest?.first?.state?.grade() ?: "–"}")
        v.setOnClickListener { newest?.let { open(it.first) } }
        v.isClickable = newest != null
    }

    private fun open(c: Card) = startActivity(
        Intent(this, CardActivity::class.java).putExtra(CardActivity.EXTRA_CARD, c.name).putExtra(CardActivity.EXTRA_FINISHED, true),
    )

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
