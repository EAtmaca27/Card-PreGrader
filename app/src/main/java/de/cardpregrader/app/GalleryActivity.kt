package de.cardpregrader.app

import android.app.AlertDialog
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import android.util.LruCache
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.FrameLayout
import android.widget.GridView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioGroup
import android.widget.Space
import android.widget.Spinner
import android.widget.TextView
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import de.cardpregrader.measure.Element
import de.cardpregrader.measure.Face
import java.util.concurrent.Executors

/** Unbearbeitete und benotete Karten ansehen, sortieren, öffnen und löschen. */
class GalleryActivity : BaseActivity() {
    private enum class Order(val label: Int, val by: Comparator<Card>, val onlyFinished: Boolean = false) {
        NEWEST(R.string.sort_newest, compareByDescending { it.modified }),
        OLDEST(R.string.sort_oldest, compareBy { it.modified }),
        NAME(R.string.sort_name, compareBy(String.CASE_INSENSITIVE_ORDER) { it.name }),
        // Karten ohne Note stehen in beiden Richtungen am Ende.
        BEST(R.string.sort_best, compareByDescending<Card> { it.state.grade() ?: 0 }.thenBy { it.state.worstShare(Face.FRONT) ?: 100.0 }, true),
        WORST(R.string.sort_worst, compareBy<Card> { it.state.grade() ?: 99 }.thenByDescending { it.state.worstShare(Face.FRONT) ?: 0.0 }, true),
    }

    private lateinit var store: CardStore
    private lateinit var order: Spinner
    private val thumbs = object : LruCache<String, Bitmap>(24 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount / 1024
    }
    private val thumbLoader = Executors.newFixedThreadPool(2)
    private var finished = false
    private var deleting = false
    private var filter: Element? = null
    private var all = emptyList<Card>()
    private var cards = emptyList<Card>()
    private val adapter = Cards()

    private val pick = registerForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { uris ->
        if (uris.isNotEmpty()) {
            status(R.string.importing)
            load({ uris.forEach(store::import) }, failed = { toast(it); reload() }) { reload() }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(design.gallery)
        val grid = findViewById<GridView>(R.id.cards)
        fitInsets(findViewById(R.id.root), listOf(findViewById(R.id.header)), listOf(grid))
        store = CardStore(this)
        order = findViewById(R.id.order)
        finished = savedInstanceState?.getBoolean("finished") ?: false
        findViewById<View>(R.id.close).setOnClickListener { finish() }
        findViewById<View>(R.id.import_images).setOnClickListener {
            pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }
        findViewById<RadioGroup>(R.id.tabs).apply {
            check(if (finished) R.id.tab_done else R.id.tab_open)
            setOnCheckedChangeListener { _, id ->
                val f = id == R.id.tab_done
                if (f != finished) {
                    finished = f
                    showOrders()
                    reload()
                }
            }
        }
        deleting = savedInstanceState?.getBoolean("deleting") ?: false
        findViewById<View>(R.id.delete_mode).setOnClickListener {
            deleting = !deleting
            showDeleting()
        }
        showDeleting()
        if (design.elements) showFilters()
        showOrders()
        order.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, i: Int, id: Long) = show(all)
            override fun onNothingSelected(p: AdapterView<*>?) = Unit
        }
        grid.adapter = adapter
        grid.setOnItemClickListener { _, _, i, _ -> cards.getOrNull(i)?.let(::open) }
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putBoolean("finished", finished)
        out.putBoolean("deleting", deleting)
    }

    override fun onStart() {
        super.onStart()
        reload()
    }

    override fun onDestroy() {
        thumbLoader.shutdownNow()
        super.onDestroy()
    }

    private fun orders() = Order.entries.filter { finished || !it.onlyFinished }

    private fun showOrders() {
        order.adapter = ArrayAdapter(this, R.layout.spinner_item, orders().map { getString(it.label) })
            .apply { setDropDownViewResource(R.layout.spinner_choice) }
        findViewById<View>(R.id.import_images).visibility = if (finished) View.GONE else View.VISIBLE
        findViewById<View>(R.id.list_label)?.visibility = if (finished) View.VISIBLE else View.INVISIBLE
        findViewById<View>(R.id.filters)?.visibility = if (finished) View.VISIBLE else View.GONE
    }

    /** Papierkorb in der Kopfzeile: blendet an jeder Karte einen Löschknopf ein. */
    private fun showDeleting() {
        findViewById<ImageButton>(R.id.delete_mode).apply {
            setImageResource(if (deleting) R.drawable.ic_check else R.drawable.ic_trash)
            contentDescription = getString(if (deleting) R.string.finish else R.string.delete_cards)
        }
        adapter.notifyDataSetChanged()
    }

    /** „Alle“ und die fünf Elemente. */
    private fun showFilters() {
        val row = findViewById<LinearLayout>(R.id.filters)
        row.removeAllViews()
        val chip = Button(this, null, 0, if (filter == null) R.style.Button_Primary else R.style.Button).apply {
            setText(R.string.all)
            textSize = 16f
            setOnClickListener { pickFilter(null) }
        }
        row.addView(chip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48)).apply { marginEnd = dp(4) })
        for (e in Element.entries) {
            val cell = FrameLayout(this).apply {
                if (e == filter) setBackgroundResource(R.drawable.ring)
                isSelected = e == filter
                contentDescription = getString(e.look.label)
                setOnClickListener { pickFilter(if (filter == e) null else e) }
            }
            val icon = ImageView(this).apply {
                setBackgroundResource(R.drawable.circle)
                setPadding(dp(8), dp(8), dp(8), dp(8))
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                showElement(e)
            }
            cell.addView(icon, FrameLayout.LayoutParams(dp(42), dp(42), Gravity.CENTER))
            row.addView(Space(this), LinearLayout.LayoutParams(0, 1, 1f))
            row.addView(cell, LinearLayout.LayoutParams(dp(50), dp(50)))
        }
    }

    private fun pickFilter(e: Element?) {
        filter = e
        showFilters()
        show(all)
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun status(text: Int) {
        findViewById<TextView>(R.id.empty).apply { setText(text); visibility = View.VISIBLE }
    }

    private fun reload() {
        val f = finished
        if (all.isEmpty()) status(R.string.loading)
        load({ if (f) store.finished() else store.open() }, failed = { show(emptyList()); toast(it) }) { if (f == finished) show(it) }
    }

    private fun show(items: List<Card>) {
        all = items
        val filtered = items.filter { !finished || !design.elements || filter == null || it.state.element == filter }
        cards = filtered.sortedWith(orders().getOrElse(order.selectedItemPosition) { Order.NEWEST }.by)
        adapter.notifyDataSetChanged()
        status(if (!finished) R.string.empty_open else if (items.isEmpty()) R.string.empty_done else R.string.empty_filter)
        if (cards.isNotEmpty()) findViewById<View>(R.id.empty).visibility = View.GONE
    }

    /** Benotete Karten zeigen ihr Ergebnis, unbearbeitete die Messung. */
    private fun open(c: Card) = startActivity(
        Intent(this, CardActivity::class.java).putExtra(CardActivity.EXTRA_CARD, c.name).putExtra(CardActivity.EXTRA_FINISHED, c.finished),
    )

    private fun confirmDelete(c: Card) {
        AlertDialog.Builder(this).setTitle(R.string.delete_question).setMessage(getString(R.string.delete_text, c.name))
            .setPositiveButton(R.string.delete) { _, _ -> load({ store.delete(c) }, failed = { toast(it); reload() }) { reload() } }
            .setNegativeButton(R.string.cancel, null).show()
    }

    private fun subtitle(c: Card): String {
        val sides = getString(if (Face.BACK in c.images) R.string.both_sides else R.string.only_front)
        val steps = c.state.faces.filterKeys { it in c.images }.values.sumOf { it.measurement().index }
        val progress = if (steps == 0) getString(R.string.not_started) else getString(R.string.progress, steps, 8 * c.images.size)
        return if (design == Designs.TILES) "$sides\n$progress" else "$sides, ${progress.replaceFirstChar(Char::lowercase)}"
    }

    private inner class Cards : BaseAdapter() {
        override fun getCount() = cards.size
        override fun getItem(i: Int) = cards[i]
        override fun getItemId(i: Int) = i.toLong()

        override fun getView(i: Int, old: View?, parent: ViewGroup): View {
            val v = old ?: LayoutInflater.from(this@GalleryActivity).inflate(design.card, parent, false)
            val c = cards[i]
            CardViews.fill(v, c, design)
            if (!c.finished) v.findViewById<TextView>(R.id.details).text = subtitle(c)
            v.findViewById<View>(R.id.badge).visibility = if (c.finished) View.VISIBLE else View.GONE
            if (design.elements) paint(v, c)
            v.findViewById<View>(R.id.delete).apply {
                visibility = if (deleting) View.VISIBLE else View.GONE
                // Ein fokussierbarer Knopf würde sonst das Antippen der Zeile schlucken.
                isFocusable = false
                setOnClickListener { confirmDelete(c) }
            }
            showThumb(v.findViewById(R.id.thumb), c)
            return v
        }

        /** Kachel in der Farbe des Elements. */
        private fun paint(v: View, c: Card) {
            val look = c.state.element?.look
            val on = look?.onColor ?: Color.WHITE
            v.backgroundTintList = ColorStateList.valueOf(look?.card ?: NEUTRAL_CARD)
            v.findViewById<ImageView>(R.id.art).setImageResource(look?.pattern ?: 0)
            v.findViewById<ImageView>(R.id.element).apply {
                setImageResource(look?.icon ?: 0)
                imageTintList = ColorStateList.valueOf(on)
                contentDescription = look?.let { getString(it.label) }
            }
            for (id in listOf(R.id.name, R.id.details)) v.findViewById<TextView>(id).setTextColor(on)
            // Gelbe Note, außer auf gelbem Grund.
            v.findViewById<TextView>(R.id.badge).setTextColor(if (on == Color.WHITE) Element.ELECTRIC.look.card else on)
        }

        private fun showThumb(view: ImageView, c: Card) {
            val (face, e) = c.images.entries.minBy { it.key }
            val s = c.state.faces[face]
            val key = "${e.uri} ${e.modified} ${s.hashCode()}"
            view.tag = key
            val known = thumbs.get(key)
            view.setImageBitmap(known)
            if (known != null) return
            thumbLoader.execute {
                // Schnelles Scrollen: nur laden, was noch gebraucht wird.
                if (view.tag != key) return@execute
                val b = cardBitmap(this@GalleryActivity, c, face, s, 300) ?: return@execute
                thumbs.put(key, b)
                runOnUiThread { if (view.tag == key) view.setImageBitmap(b) }
            }
        }
    }
}
