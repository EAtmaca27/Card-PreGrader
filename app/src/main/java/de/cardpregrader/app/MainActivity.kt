package de.cardpregrader.app

import android.Manifest
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.text.SpannableStringBuilder
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import android.widget.ToggleButton
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import de.cardpregrader.measure.guideRect
import de.cardpregrader.measure.Edge
import de.cardpregrader.measure.Measurement
import de.cardpregrader.measure.Ratio
import de.cardpregrader.measure.Side
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : ComponentActivity() {
    private lateinit var cameraScreen: View
    private lateinit var measureScreen: View
    private lateinit var permissionScreen: View
    private lateinit var sessionsScreen: View
    private lateinit var preview: PreviewView
    private lateinit var measureView: MeasureView
    private lateinit var overview: OverviewView
    private lateinit var shutter: Button
    private lateinit var torch: ToggleButton
    private lateinit var camera: CameraController

    internal var measurement: Measurement? = null
        private set
    /** Speicherort der laufenden Messung; bei Live erst vorhanden, wenn das erste Bild abgelegt ist. */
    internal var session: Session? = null
        private set
    private val io = Executors.newSingleThreadExecutor()
    private var liveSource: LiveSource? = null
    private var live = false
    private var busy = false
    private var lost = false
    private var zoom = 2f
    private var lastSave = 0L

    private val askPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) startCamera()
        else if (!shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)) permissionBlocked = true
    }
    private var permissionBlocked = false

    private val pickImage = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) importImage(uri)
    }

    private val back = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = leave()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        cameraScreen = findViewById(R.id.camera_screen)
        measureScreen = findViewById(R.id.measure_screen)
        permissionScreen = findViewById(R.id.permission_screen)
        sessionsScreen = findViewById(R.id.sessions_screen)
        preview = findViewById(R.id.preview)
        measureView = findViewById(R.id.measure)
        overview = findViewById(R.id.overview)
        shutter = findViewById(R.id.shutter)
        torch = findViewById(R.id.torch)

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.root)) { v, i ->
            val b = i.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(b.left, b.top, b.right, b.bottom)
            WindowInsetsCompat.CONSUMED
        }

        preview.implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        preview.scaleType = PreviewView.ScaleType.FIT_CENTER
        camera = CameraController(this, preview, ::showError)
        onBackPressedDispatcher.addCallback(this, back)

        findViewById<RadioGroup>(R.id.mode).setOnCheckedChangeListener { _, id ->
            live = id == R.id.mode_live
            startCamera()
        }
        shutter.setOnClickListener { shoot() }
        torch.setOnCheckedChangeListener { _, on -> camera.setTorch(on) }
        findViewById<View>(R.id.info).setOnClickListener {
            AlertDialog.Builder(this).setTitle(R.string.info).setMessage(camera.describe())
                .setPositiveButton(android.R.string.ok, null).show()
        }
        @Suppress("ClickableViewAccessibility")
        preview.setOnTouchListener { _, e ->
            if (e.actionMasked == MotionEvent.ACTION_UP) camera.focus(e.x, e.y)
            true
        }
        findViewById<View>(R.id.save).setOnClickListener { save() }
        findViewById<View>(R.id.undo).setOnClickListener { undo() }
        findViewById<View>(R.id.new_card).setOnClickListener { leave() }
        findViewById<View>(R.id.rotate).setOnClickListener { rotate() }
        for (id in listOf(R.id.import_image, R.id.permission_import)) findViewById<View>(id).setOnClickListener {
            if (!busy) pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }
        for (id in listOf(R.id.sessions, R.id.permission_sessions)) findViewById<View>(id).setOnClickListener {
            if (!busy) showSessions()
        }
        findViewById<View>(R.id.sessions_close).setOnClickListener { leave() }
        measureView.onChanged = ::refresh
        measureView.onTap = ::save
        findViewById<View>(R.id.permission_button).setOnClickListener {
            if (permissionBlocked) {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
            } else {
                askPermission.launch(Manifest.permission.CAMERA)
            }
        }
        if (!hasPermission()) askPermission.launch(Manifest.permission.CAMERA)
    }

    override fun onStart() {
        super.onStart()
        // Auch nach der Rückkehr aus den Systemeinstellungen.
        if (measurement == null && !busy && sessionsScreen.visibility != View.VISIBLE) startCamera()
    }

    override fun onStop() {
        persist()
        super.onStop()
    }

    override fun onDestroy() {
        camera.close()
        io.shutdown()
        super.onDestroy()
    }

    private fun hasPermission() = checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    private fun startCamera() {
        val ok = hasPermission()
        permissionScreen.visibility = if (ok) View.GONE else View.VISIBLE
        shutter.setText(if (live) R.string.start_live else R.string.capture)
        findViewById<TextView>(R.id.camera_hint).setText(if (live) R.string.hint_live else R.string.hint_photo)
        if (!ok) return
        shutter.isEnabled = false
        camera.bind(live) { max ->
            // Während des Bindens kann schon eine Messung oder die Liste geöffnet worden sein.
            if (cameraScreen.visibility != View.VISIBLE) return@bind camera.unbind()
            shutter.isEnabled = !busy
            camera.setZoom(zoom)
            camera.setTorch(torch.isChecked)
            showZooms(max)
        }
    }

    private fun showZooms(max: Float) {
        val row = findViewById<LinearLayout>(R.id.zooms)
        row.removeAllViews()
        for (z in listOf(1f, 2f, 3f).filter { it <= max }) {
            row.addView(
                Button(this).apply {
                    text = "${z.toInt()}×"
                    minWidth = 0
                    minimumWidth = 0
                    alpha = if (z == zoom) 1f else 0.55f
                    setOnClickListener { zoom = z; camera.setZoom(z); showZooms(max) }
                },
                LinearLayout.LayoutParams((52 * resources.displayMetrics.density).toInt(), LinearLayout.LayoutParams.WRAP_CONTENT),
            )
        }
    }

    private fun shoot() {
        if (busy || !shutter.isEnabled) return
        busy = true
        shutter.isEnabled = false
        if (live) return startLive()
        findViewById<TextView>(R.id.camera_hint).setText(R.string.capturing)
        camera.takePhoto { jpeg, rotation ->
            val s = Session.create(this, jpeg, rotation)
            // Zuerst in die Galerie: so bleibt das Foto auch erhalten, wenn danach etwas schiefgeht.
            val exported = runCatching { s.exportPhoto(this) }
            open(s)
            exported.onFailure { runOnUiThread { toast(it) } }
        }
    }

    /** Lädt das Foto im Hintergrund und öffnet die Messung an der gespeicherten Stelle. */
    private fun open(s: Session) {
        val photo = s.openPhoto()
        val m = s.measurement()
        runOnUiThread { if (!isDestroyed) beginMeasure(photo, m, s) }
    }

    internal fun importImage(uri: Uri) = background(R.string.importing) { open(Session.fromUri(this, uri)) }

    private fun rotate() {
        val s = session ?: return
        if (busy) return
        background(R.string.importing) { s.rotate(); open(s) }
    }

    private fun background(label: Int, work: () -> Unit) {
        busy = true
        shutter.isEnabled = false
        findViewById<TextView>(R.id.camera_hint).setText(label)
        io.execute {
            try {
                work()
            } catch (e: Throwable) {
                runOnUiThread { if (!isDestroyed) showError(e) }
            }
        }
    }

    private fun startLive() {
        val tracker = LiveTracker()
        camera.onFrame = { image ->
            val u = image.use { runCatching { tracker.process(it) } }
            runOnUiThread {
                // Bilder einer beendeten Messung verwerfen.
                if (activeTracker === tracker) u.onSuccess(::showLive).onFailure { busy = false; leave(); showError(it) }
            }
        }
        activeTracker = tracker
    }

    private var activeTracker: LiveTracker? = null

    private fun showLive(u: LiveTracker.Update) {
        val src = liveSource ?: LiveSource(u.width, u.height).also {
            liveSource = it
            beginMeasure(it, Measurement(guideRect(u.width.toDouble(), u.height.toDouble())), null)
            u.frame?.let { f -> storeLiveFrame(f, u) }
        }
        val nowLost = u.frame == null
        if (u.frame != null) src.update(u.frame, u.toRef)
        if (nowLost != lost) {
            lost = nowLost
            refresh()
        }
        measureView.invalidate()
        overview.invalidate()
    }

    /** Das erste Livebild ist die Bezugslage aller Linien; damit lässt sich die Messung später als Foto fortsetzen. */
    private fun storeLiveFrame(frame: Bitmap, u: LiveTracker.Update) {
        val m = measurement
        val toRef = Matrix(u.toRef)
        io.execute {
            val r = runCatching {
                val upright = Bitmap.createBitmap(u.width, u.height, Bitmap.Config.ARGB_8888)
                Canvas(upright).drawBitmap(frame, toRef, null)
                Session.fromBitmap(this, upright)
            }
            runOnUiThread {
                r.onFailure(::toast)
                r.onSuccess {
                    if (measurement === m) {
                        session = it
                        persist()
                        if (m?.done == true) exportResult()
                    } else {
                        io.execute { it.delete() }
                    }
                }
            }
        }
    }

    internal fun beginMeasure(source: ImageSource, m: Measurement, s: Session?) {
        busy = false
        lost = false
        session = s
        if (source !is LiveSource) {
            torch.isChecked = false
            camera.unbind()
        }
        sessionsScreen.visibility = View.GONE
        permissionScreen.visibility = View.GONE
        measurement = m
        measureView.start(source, m)
        overview.source = source
        overview.measurement = m
        cameraScreen.visibility = View.GONE
        measureScreen.visibility = View.VISIBLE
        findViewById<View>(R.id.steady_measure).visibility = if (source is LiveSource) View.VISIBLE else View.GONE
        back.isEnabled = true
        refresh()
    }

    /** Zurück zur Kamera. Der Stand ist gespeichert und lässt sich unter „Messungen“ fortsetzen. */
    private fun leave() {
        if (busy) return
        persist()
        val s = session
        // Ein Livebild ohne eine einzige Linie ist keine Messung.
        if (liveSource != null && measurement?.index == 0) io.execute { s?.delete() }
        session = null
        torch.isChecked = false
        sessionsScreen.visibility = View.GONE
        activeTracker = null
        camera.onFrame = null
        liveSource = null
        measurement = null
        measureView.source = null
        measureView.measurement = null
        overview.source = null
        overview.measurement = null
        lost = false
        back.isEnabled = false
        measureScreen.visibility = View.GONE
        cameraScreen.visibility = View.VISIBLE
        startCamera()
    }

    private fun save() {
        val m = measurement ?: return
        // Ohne erkannte Karte stünde die Linie auf einem veralteten Bild.
        if (lost || m.done) return
        val now = SystemClock.uptimeMillis()
        if (now - lastSave < 350) return
        lastSave = now
        m.save()
        persist()
        if (m.done) exportResult()
        measureView.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
        refresh()
    }

    private fun undo() {
        measurement?.undo()
        persist()
        refresh()
    }

    private fun persist() {
        val s = session ?: return
        val m = measurement ?: return
        runCatching { s.store(m) }.onFailure(::toast)
    }

    private fun exportResult() {
        val s = session ?: return
        val m = measurement ?: return
        val copy = Measurement.decode(s.guide(), m.encode())
        val text = results(copy).toString()
        io.execute {
            try {
                s.exportResult(this, copy, text)
            } catch (e: Throwable) {
                runOnUiThread { toast(e) }
            }
        }
    }

    private fun showSessions() {
        camera.unbind()
        torch.isChecked = false
        cameraScreen.visibility = View.GONE
        permissionScreen.visibility = View.GONE
        sessionsScreen.visibility = View.VISIBLE
        back.isEnabled = true
        val items = Session.list(this)
        findViewById<View>(R.id.sessions_empty).visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        val list = findViewById<ListView>(R.id.sessions_list)
        list.adapter = SessionAdapter(this, items, ::summary) { s ->
            AlertDialog.Builder(this).setMessage(R.string.delete_question)
                .setPositiveButton(R.string.delete) { _, _ -> s.delete(); showSessions() }
                .setNegativeButton(R.string.cancel, null).show()
        }
        list.setOnItemClickListener { _, _, i, _ -> if (!busy) background(R.string.importing) { open(items[i]) } }
    }

    private fun summary(s: Session): String {
        val m = s.measurement()
        if (!m.done) return getString(R.string.progress, m.index)
        return ratio(R.string.horizontal, m.leftRight()) + "\n" + ratio(R.string.vertical, m.topBottom())
    }

    private fun refresh() {
        val m = measurement ?: return
        val step = m.current
        val title = findViewById<TextView>(R.id.step)
        val hint = findViewById<TextView>(R.id.step_hint)
        if (step == null) {
            title.setText(R.string.done)
            hint.setText(R.string.done_hint)
        } else {
            val edge = getString(if (step.edge == Edge.OUTER) R.string.edge_outer else R.string.edge_inner)
            title.text = getString(R.string.step, m.index + 1, getString(name(step.side)), edge)
            hint.setText(R.string.step_hint)
        }
        title.setTextColor(getColor(if (step == null) R.color.good else if (step.edge == Edge.OUTER) R.color.outer else R.color.inner))
        if (lost) hint.setText(R.string.lost)
        hint.setTextColor(if (lost) getColor(R.color.warn) else 0xFFB8C2CC.toInt())
        findViewById<Button>(R.id.new_card).setText(if (step == null) R.string.new_card else R.string.later)
        findViewById<View>(R.id.rotate).visibility = if (m.index == 0 && liveSource == null && session != null) View.VISIBLE else View.GONE
        findViewById<View>(R.id.save).isEnabled = step != null && !lost
        findViewById<View>(R.id.undo).isEnabled = m.index > 0
        findViewById<TextView>(R.id.results).text = results(m)
        measureView.invalidate()
        overview.invalidate()
    }

    private fun name(s: Side) = when (s) {
        Side.RIGHT -> R.string.side_right
        Side.LEFT -> R.string.side_left
        Side.TOP -> R.string.side_top
        Side.BOTTOM -> R.string.side_bottom
    }

    private fun results(m: Measurement): CharSequence {
        val out = SpannableStringBuilder()
        var approx = false
        for (s in Side.entries) {
            val g = m.gap(s)
            if (g != null && !g.exact) approx = true
            val v = g?.let { (if (it.exact) "" else "≈ ") + String.format(Locale.GERMANY, "%.2f mm", it.mm) } ?: "–"
            out.append(getString(name(s))).append(": ").append(v).append('\n')
        }
        out.append(ratio(R.string.horizontal, m.leftRight())).append('\n')
        out.append(ratio(R.string.vertical, m.topBottom()))
        if (approx) out.append('\n').append(getString(R.string.approx_note))
        return out
    }

    private fun ratio(label: Int, r: Ratio?): String {
        val v = r?.let { (if (it.exact) "" else "≈ ") + String.format(Locale.GERMANY, "%.1f / %.1f %%", it.first, it.second) } ?: "–"
        return "${getString(label)}: $v"
    }

    private fun showError(e: Throwable) {
        busy = false
        shutter.isEnabled = true
        findViewById<TextView>(R.id.camera_hint).setText(if (live) R.string.hint_live else R.string.hint_photo)
        toast(e)
    }

    private fun toast(e: Throwable) {
        Toast.makeText(this, getString(R.string.error, e.message ?: e.javaClass.simpleName), Toast.LENGTH_LONG).show()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode != KeyEvent.KEYCODE_VOLUME_UP && keyCode != KeyEvent.KEYCODE_VOLUME_DOWN) return super.onKeyDown(keyCode, event)
        if (event.repeatCount == 0) {
            when {
                measurement == null -> shoot()
                keyCode == KeyEvent.KEYCODE_VOLUME_UP -> save()
                else -> undo()
            }
        }
        return true
    }

    // Sonst blendet das System beim Loslassen die Lautstärke ein.
    override fun onKeyUp(keyCode: Int, event: KeyEvent) =
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) true else super.onKeyUp(keyCode, event)
}
