package de.cardpregrader.app

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.util.LruCache
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.ImageView
import android.widget.ListView
import android.widget.RadioGroup
import android.widget.Spinner
import android.widget.TextView
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import de.cardpregrader.measure.Face
import java.text.DateFormat
import java.util.Date
import java.util.Locale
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
    private val dates = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, Locale.GERMANY)
    private var finished = false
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
        setContentView(R.layout.activity_gallery)
        fitInsets(findViewById(R.id.root))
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
        showOrders()
        order.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, i: Int, id: Long) = show(cards)
            override fun onNothingSelected(p: AdapterView<*>?) = Unit
        }
        findViewById<ListView>(R.id.cards).apply {
            adapter = this@GalleryActivity.adapter
            setOnItemClickListener { _, _, i, _ -> cards.getOrNull(i)?.let { if (it.finished) showResult(it) else measure(it) } }
        }
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putBoolean("finished", finished)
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
        order.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, orders().map { getString(it.label) })
            .apply { setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
    }

    private fun status(text: Int) {
        findViewById<TextView>(R.id.empty).apply { setText(text); visibility = View.VISIBLE }
    }

    private fun reload() {
        val f = finished
        if (cards.isEmpty()) status(R.string.loading)
        load({ if (f) store.finished() else store.open() }, failed = { show(emptyList()); toast(it) }) { if (f == finished) show(it) }
    }

    private fun show(items: List<Card>) {
        cards = items.sortedWith(orders().getOrElse(order.selectedItemPosition) { Order.NEWEST }.by)
        adapter.notifyDataSetChanged()
        status(if (finished) R.string.empty_done else R.string.empty_open)
        if (cards.isNotEmpty()) findViewById<View>(R.id.empty).visibility = View.GONE
    }

    private fun measure(c: Card) = startActivity(
        Intent(this, CardActivity::class.java).putExtra(CardActivity.EXTRA_CARD, c.name).putExtra(CardActivity.EXTRA_FINISHED, c.finished),
    )

    private fun showResult(c: Card) {
        val v = LayoutInflater.from(this).inflate(R.layout.dialog_result, null)
        v.findViewById<TextView>(R.id.result_text).text = c.state.faces.keys.sorted().filter(c.state::isMeasured)
            .joinToString("\n\n") { getString(it.label()) + "\n" + resultsText(c.state.faces.getValue(it).measurement()) }
        val image = c.result ?: c.images.values.first()
        load({ Photo.thumb(this, image.uri, null, 1200) }) { v.findViewById<ImageView>(R.id.result_image).setImageBitmap(it) }
        AlertDialog.Builder(this).setTitle(gradeText(c.state)).setView(v)
            .setPositiveButton(R.string.close, null)
            .setNeutralButton(R.string.measure_again) { _, _ -> measure(c) }
            .show()
    }

    private fun confirmDelete(c: Card) {
        AlertDialog.Builder(this).setTitle(R.string.delete_question).setMessage(getString(R.string.delete_text, c.name))
            .setPositiveButton(R.string.delete) { _, _ -> load({ store.delete(c) }, failed = { toast(it); reload() }) { reload() } }
            .setNegativeButton(R.string.cancel, null).show()
    }

    private fun subtitle(c: Card): String {
        val date = dates.format(Date(c.modified))
        if (c.finished) {
            return (c.state.faces.keys.sorted().filter(c.state::isMeasured)
                .map { getString(it.label()) + "\n" + ratiosText(c.state.faces.getValue(it).measurement()) } + date).joinToString("\n")
        }
        val sides = getString(if (Face.BACK in c.images) R.string.both_sides else R.string.only_front)
        val steps = c.state.faces.filterKeys { it in c.images }.values.sumOf { it.measurement().index }
        val progress = if (steps == 0) getString(R.string.not_started) else getString(R.string.progress, steps, 8 * c.images.size)
        return "$sides\n$progress\n$date"
    }

    private inner class Cards : BaseAdapter() {
        override fun getCount() = cards.size
        override fun getItem(i: Int) = cards[i]
        override fun getItemId(i: Int) = i.toLong()

        override fun getView(i: Int, old: View?, parent: ViewGroup): View {
            val v = old ?: LayoutInflater.from(this@GalleryActivity).inflate(R.layout.row_card, parent, false)
            val c = cards[i]
            v.findViewById<TextView>(R.id.name).text = c.name.replace('_', ' ')
            v.findViewById<TextView>(R.id.details).text = subtitle(c)
            v.findViewById<TextView>(R.id.badge).apply {
                visibility = if (c.finished) View.VISIBLE else View.GONE
                text = c.state.grade()?.toString() ?: "–"
                contentDescription = gradeText(c.state)
            }
            v.findViewById<Button>(R.id.delete).setOnClickListener { confirmDelete(c) }
            showThumb(v.findViewById(R.id.thumb), c)
            return v
        }

        private fun showThumb(view: ImageView, c: Card) {
            val (face, e) = c.images.entries.minBy { it.key }
            val rotation = c.state.faces[face]?.rotation
            val key = "${e.uri} ${e.modified} $rotation"
            view.tag = key
            val known = thumbs.get(key)
            view.setImageBitmap(known)
            if (known != null) return
            thumbLoader.execute {
                // Schnelles Scrollen: nur laden, was noch gebraucht wird.
                if (view.tag != key) return@execute
                val b = Photo.thumb(this@GalleryActivity, e.uri, rotation, 300) ?: return@execute
                thumbs.put(key, b)
                runOnUiThread { if (view.tag == key) view.setImageBitmap(b) }
            }
        }
    }
}
