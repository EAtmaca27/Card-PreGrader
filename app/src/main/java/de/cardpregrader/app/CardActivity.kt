package de.cardpregrader.app

import android.Manifest
import android.annotation.SuppressLint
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
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CompoundButton
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import de.cardpregrader.measure.guideRect
import de.cardpregrader.measure.AutoShot
import de.cardpregrader.measure.CardState
import de.cardpregrader.measure.Edge
import de.cardpregrader.measure.Element
import de.cardpregrader.measure.Face
import de.cardpregrader.measure.FaceState
import de.cardpregrader.measure.Measurement
import de.cardpregrader.measure.Side

/** Aufnahme und Messung einer Karte: fotografieren, live messen oder eine gespeicherte Karte öffnen. */
class CardActivity : BaseActivity() {
    override val keepsLook = true
    private lateinit var cameraScreen: View
    private lateinit var measureScreen: View
    private lateinit var permissionScreen: View
    private lateinit var preview: PreviewView
    private lateinit var measureView: MeasureView
    private lateinit var overview: OverviewView
    private lateinit var shutter: Button
    private lateinit var torch: CompoundButton
    private lateinit var resultScreen: ViewGroup
    private lateinit var result: ResultScreen
    private lateinit var camera: CameraController
    private lateinit var guide: GuideView
    private val autoShot = AutoShot()
    internal var autoOn = false
    private var lastLook = 0L

    /** Small preview image for the automatic photo; tests replace it. */
    internal var peek: () -> IntArray? = { camera.peek(AutoShot.W, AutoShot.H) }

    internal var measurement: Measurement? = null
        private set
    private lateinit var store: CardStore

    /** Karte in Arbeit; bei Live erst vorhanden, wenn das erste Bild abgelegt ist. */
    internal var cardName: String? = null
        private set
    private var finishedCard = false
    internal var face = Face.FRONT
        private set
    private var state = CardState()

    /** Seiten, zu denen ein Bild vorliegt. */
    private var photographed = emptySet<Face>()

    /** Nach der Aufnahme der Rückseite gleich weitermessen, statt nach der nächsten Karte zu fragen. */
    private var measureAfterShot = false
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
        val name = cardName
        if (uri != null && name != null) background(R.string.importing) {
            store.putPhoto(name, Face.BACK, Photo.read(this, uri))
            openFace(Face.BACK)
        }
    }

    private val back = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = leave()
    }

    /** The ids of the panel and of the result come from the layouts of the chosen design, which lint does not see. */
    @SuppressLint("MissingInflatedId")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_card)
        cameraScreen = findViewById(R.id.camera_screen)
        measureScreen = findViewById(R.id.measure_screen)
        permissionScreen = findViewById(R.id.permission_screen)
        preview = findViewById(R.id.preview)
        measureView = findViewById(R.id.measure)
        overview = findViewById(R.id.overview)
        shutter = findViewById(R.id.shutter)
        torch = findViewById(R.id.torch)
        guide = findViewById(R.id.guide)
        guide.onSensor = ::watch

        resultScreen = findViewById(R.id.result_screen)
        val panel = layoutInflater.inflate(design.panel, findViewById<ViewGroup>(R.id.measure_panel), true)
        layoutInflater.inflate(design.result, resultScreen, true)
        result = ResultScreen(resultScreen, design)
        fitInsets(
            findViewById(R.id.root),
            listOf(cameraScreen, measureScreen, findViewById(R.id.result_header)),
            listOf(findViewById(R.id.camera_panel), panel, findViewById(R.id.result_scroll)),
        )
        lightStatusIcons(true)

        zoom = prefs.zoom
        preview.implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        preview.scaleType = PreviewView.ScaleType.FIT_CENTER
        camera = CameraController(this, preview, ::showError)
        store = CardStore(this)
        live = intent.getBooleanExtra(EXTRA_LIVE, false)
        findViewById<View>(R.id.skip_back).setOnClickListener { if (!busy) askNext() }
        findViewById<View>(R.id.retake).setOnClickListener {
            if (!busy) {
                face = Face.FRONT
                autoShot.forget()
                showCameraTexts()
            }
        }
        onBackPressedDispatcher.addCallback(this, back)

        shutter.setOnClickListener { shoot() }
        val torchLive = findViewById<CompoundButton>(R.id.torch_live)
        torch.setOnCheckedChangeListener { _, on -> camera.setTorch(on); torchLive.isChecked = on }
        torchLive.setOnCheckedChangeListener { _, on -> torch.isChecked = on }
        findViewById<View>(R.id.close_camera).setOnClickListener { onBackPressedDispatcher.onBackPressed() }
        findViewById<View>(R.id.minus)?.setOnClickListener { nudge(-NUDGE_MM) }
        findViewById<View>(R.id.plus)?.setOnClickListener { nudge(NUDGE_MM) }
        findViewById<View>(R.id.overview).visibility = if (design.loupe == Loupe.NONE) View.VISIBLE else View.GONE
        findViewById<View>(R.id.result_close).setOnClickListener { leave() }
        findViewById<View>(R.id.result_again).setOnClickListener { measureAgain() }
        findViewById<View>(R.id.result_save).setOnClickListener { saveResult() }
        findViewById<View>(R.id.result_element)?.setOnClickListener { pickElement {} }
        findViewById<View>(R.id.info).setOnClickListener {
            AlertDialog.Builder(this).setTitle(R.string.info).setMessage(camera.describe())
                .setPositiveButton(android.R.string.ok, null).show()
        }
        @Suppress("ClickableViewAccessibility")
        preview.setOnTouchListener { _, e ->
            if (e.actionMasked == MotionEvent.ACTION_UP) camera.focus(e.x, e.y)
            true
        }
        findViewById<View>(R.id.save).setOnClickListener { if (measurement?.done == true) next() else save() }
        findViewById<View>(R.id.undo).setOnClickListener { undo() }
        findViewById<View>(R.id.leave).setOnClickListener { leave() }
        findViewById<View>(R.id.rotate).setOnClickListener { rotate() }
        findViewById<View>(R.id.switch_side).setOnClickListener {
            if (!busy) {
                persist()
                background(R.string.importing) { openFace(other(face)) }
            }
        }
        measureView.onChanged = ::refresh
        measureView.onTap = ::save
        findViewById<View>(R.id.permission_button).setOnClickListener {
            if (permissionBlocked) {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
            } else {
                askPermission.launch(Manifest.permission.CAMERA)
            }
        }
        val name = intent.getStringExtra(EXTRA_CARD)
        if (name != null) {
            finishedCard = intent.getBooleanExtra(EXTRA_FINISHED, false)
            cameraScreen.visibility = View.INVISIBLE
            open(name)
        } else if (!hasPermission()) {
            askPermission.launch(Manifest.permission.CAMERA)
        }
    }

    override fun onStart() {
        super.onStart()
        // Auch nach der Rückkehr aus den Systemeinstellungen.
        if (measurement == null && !busy && !showingResult) startCamera()
    }

    override fun onStop() {
        persist()
        super.onStop()
    }

    override fun onDestroy() {
        camera.close()
        super.onDestroy()
    }

    private fun hasPermission() = checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    private fun startCamera() {
        val ok = hasPermission()
        autoOn = prefs.autoShot
        permissionScreen.visibility = if (ok) View.GONE else View.VISIBLE
        shutter.setText(if (live) R.string.start_live else R.string.capture)
        showCameraTexts()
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
                Button(this, null, 0, if (z == zoom) R.style.Button_Primary else R.style.Button).apply {
                    textSize = 16f
                    setPadding(0, 0, 0, 0)
                    text = "${z.toInt()}×"
                    minWidth = 0
                    minimumWidth = 0
                    setOnClickListener { zoom = z; camera.setZoom(z); showZooms(max) }
                },
                LinearLayout.LayoutParams(dp(50), dp(48)).apply { marginEnd = dp(8) },
            )
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun shoot() {
        if (busy || showingResult || !shutter.isEnabled) return
        busy = true
        shutter.isEnabled = false
        if (live) return startLive()
        findViewById<TextView>(R.id.camera_hint).setText(R.string.capturing)
        autoShot.taken(SystemClock.uptimeMillis())
        val side = face
        val known = cardName
        camera.takePhoto { jpeg, rotation ->
            val name = known ?: store.newName()
            store.putPhoto(name, side, Photo(jpeg, rotation))
            runOnUiThread { if (!isDestroyed) captured(name, side) }
        }
    }

    /** Takes the photo as soon as a card lies in the frame and the phone is level and still. */
    private fun watch(sensor: TiltSensor) {
        val now = SystemClock.uptimeMillis()
        if (live || !autoOn || cameraScreen.visibility != View.VISIBLE) return showAuto(null)
        // Keep looking during the capture so that the next side is told apart from this one.
        if (now - lastLook >= 200) {
            lastLook = now
            peek()?.let { autoShot.look(it, now) }
        }
        if (busy) return showAuto(R.string.auto_hold)
        // Without focus a dialog is open.
        if (!shutter.isEnabled || !hasWindowFocus()) {
            autoShot.pause()
            return showAuto(null)
        }
        if (face == Face.FRONT && autoShot.cardGone(now)) autoShot.forget()
        when (autoShot.step(sensor.isLevel, sensor.isStill, now)) {
            AutoShot.Status.NO_CARD -> showAuto(R.string.auto_no_card)
            AutoShot.Status.SAME_CARD -> showAuto(if (face == Face.BACK) R.string.auto_turn else R.string.auto_next)
            AutoShot.Status.NOT_LEVEL -> showAuto(R.string.level)
            AutoShot.Status.NOT_STILL -> showAuto(R.string.hold_still)
            AutoShot.Status.HOLD -> showAuto(R.string.auto_hold)
            AutoShot.Status.SHOOT -> {
                showAuto(R.string.auto_hold)
                shoot()
            }
        }
    }

    private fun showAuto(text: Int?) {
        guide.status = text?.let(::getString)
        guide.progress = if (text == null) 0f else if (busy) 1f else autoShot.progress
    }

    private fun showCameraTexts() {
        val second = face == Face.BACK
        findViewById<TextView>(R.id.camera_title).setText(if (live) R.string.live_title else if (second) R.string.shoot_back else R.string.shoot_front)
        findViewById<TextView>(R.id.camera_hint).setText(if (live) R.string.hint_live else if (autoOn) R.string.hint_auto else R.string.hint_photo)
        findViewById<View>(R.id.capture_row).visibility = if (second && !live && !measureAfterShot) View.VISIBLE else View.GONE
    }

    private fun captured(name: String, side: Face) {
        busy = false
        torch.isChecked = false
        cardName = name
        photographed = photographed + side
        shutter.isEnabled = true
        // The phone may move again.
        if (prefs.haptics) guide.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        when {
            measureAfterShot -> background(R.string.importing) { openFace(Face.BACK) }
            side == Face.FRONT -> {
                face = Face.BACK
                showCameraTexts()
            }
            else -> askNext()
        }
    }

    /** Karte ist aufgenommen: nächste Karte oder messen. */
    private fun askNext() {
        val name = cardName ?: return
        showCameraTexts()
        val options = arrayOf(R.string.next_card, R.string.to_centering, if (Face.BACK in photographed) R.string.retake_back else R.string.back_shoot, R.string.to_menu)
        AlertDialog.Builder(this).setTitle(R.string.card_saved).setCancelable(false)
            .setItems(options.map(::getString).toTypedArray()) { _, i ->
                when (options[i]) {
                    R.string.next_card -> nextCard()
                    R.string.to_centering -> open(name)
                    R.string.retake_back, R.string.back_shoot -> {
                        face = Face.BACK
                        if (options[i] == R.string.retake_back) autoShot.forget()
                        showCameraTexts()
                    }
                    else -> finish()
                }
            }.show()
    }

    private fun nextCard() {
        cardName = null
        finishedCard = false
        face = Face.FRONT
        state = CardState()
        photographed = emptySet()
        measureAfterShot = false
        showCamera()
    }

    /** Öffnet die erste noch nicht gemessene Seite an der gespeicherten Stelle. */
    private fun open(name: String) {
        cardName = name
        background(R.string.importing) {
            val c = store.find(name, finishedCard)
            // Benotete Karten zeigen zuerst ihr Ergebnis.
            if (finishedCard && c.state.grade() != null && c.images.keys.all(c.state::isMeasured)) prepareResult(c, c.state)
            else openFace(Face.entries.firstOrNull { it in c.images && !c.state.isMeasured(it) } ?: c.images.keys.min(), c)
        }
    }

    /** Lädt im Hintergrund das Bild einer Seite und zeigt die Messung. */
    private fun openFace(side: Face, card: Card = store.find(cardName!!, finishedCard)) {
        val (photo, s) = store.load(card, side)
        runOnUiThread {
            if (isDestroyed) return@runOnUiThread
            face = side
            photographed = card.images.keys
            state = card.state.with(side, s)
            measureAfterShot = false
            beginMeasure(photo, s.measurement())
        }
    }

    private fun other(f: Face) = if (f == Face.FRONT) Face.BACK else Face.FRONT

    private fun rotate() {
        val name = cardName ?: return
        val s = state.faces[face] ?: return
        if (busy) return
        val turned = state.with(face, s.rotated())
        background(R.string.importing) {
            store.saveState(name, finishedCard, turned)
            openFace(face)
        }
    }

    private fun background(label: Int, work: () -> Unit) {
        busy = true
        shutter.isEnabled = false
        findViewById<TextView>(R.id.camera_hint).setText(label)
        findViewById<TextView>(R.id.step_hint).setText(label)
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
                if (activeTracker === tracker) u.onSuccess(::showLive).onFailure { toast(it); busy = false; leave() }
            }
        }
        activeTracker = tracker
    }

    private var activeTracker: LiveTracker? = null

    private fun showLive(u: LiveTracker.Update) {
        val src = liveSource ?: LiveSource(u.width, u.height).also {
            liveSource = it
            beginMeasure(it, Measurement(guideRect(u.width.toDouble(), u.height.toDouble())))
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
        val side = face
        val known = cardName
        liveStored = false
        io.execute {
            val r = runCatching {
                val upright = Bitmap.createBitmap(u.width, u.height, Bitmap.Config.ARGB_8888)
                Canvas(upright).drawBitmap(frame, toRef, null)
                (known ?: store.newName()).also { store.putPhoto(it, side, Photo.of(upright)) }
            }
            runOnUiThread {
                r.onFailure(::toast)
                r.onSuccess {
                    if (measurement === m) {
                        cardName = it
                        photographed = photographed + side
                        state = state.with(side, FaceState(0, u.width, u.height))
                        liveStored = true
                        persist()
                        refresh()
                    } else if (known == null) {
                        discard(it)
                    }
                }
            }
        }
    }

    private var liveStored = false

    private fun discard(name: String) {
        val work = Runnable { runCatching { store.delete(store.find(name, false)) } }
        if (io.isShutdown) Thread(work).start() else io.execute(work)
    }

    internal fun beginMeasure(source: ImageSource, m: Measurement) {
        busy = false
        lost = false
        if (source !is LiveSource) {
            activeTracker = null
            camera.onFrame = null
            liveSource = null
            torch.isChecked = false
            camera.unbind()
        }
        permissionScreen.visibility = View.GONE
        hideResult()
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

    /** Verlässt die Messung. Der Stand ist gespeichert und lässt sich in der Galerie fortsetzen. */
    private fun leave() {
        if (busy) return
        persist()
        val name = cardName
        // Ein Livebild ohne eine einzige Linie ist keine Messung.
        if (liveSource != null && liveStored && face == Face.FRONT && measurement?.index == 0 && name != null) discard(name)
        stopMeasure()
        finish()
    }

    private fun stopMeasure() {
        torch.isChecked = false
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
    }

    private fun showCamera() {
        stopMeasure()
        hideResult()
        measureScreen.visibility = View.GONE
        cameraScreen.visibility = View.VISIBLE
        if (hasPermission()) startCamera() else askPermission.launch(Manifest.permission.CAMERA)
    }

    /** Seite ist gemessen: andere Seite messen, Rückseite nachholen oder abschließen. */
    private fun next() {
        if (busy || cardName == null) return
        persist()
        if (state.worstShare(face) == null) {
            return Toast.makeText(this, R.string.invalid_lines, Toast.LENGTH_LONG).show()
        }
        val o = other(face)
        when {
            o in photographed && !state.isMeasured(o) -> background(R.string.importing) { openFace(o) }
            o == Face.BACK && o !in photographed && !finishedCard -> askForBack()
            else -> complete()
        }
    }

    private fun askForBack() {
        val options = listOfNotNull(
            if (live) R.string.back_live else R.string.back_shoot,
            R.string.back_pick,
            R.string.back_none,
        )
        AlertDialog.Builder(this).setTitle(R.string.back_question)
            .setItems(options.map(::getString).toTypedArray()) { _, i ->
                when (options[i]) {
                    R.string.back_pick -> pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    R.string.back_none -> complete()
                    else -> {
                        face = Face.BACK
                        measureAfterShot = true
                        showCamera()
                    }
                }
            }.show()
    }

    /** Alle Seiten sind gemessen: Ergebnis zeigen. Abgelegt wird erst mit „Speichern“. */
    private fun complete() {
        val name = cardName ?: return
        val s = state
        background(R.string.importing) { prepareResult(store.find(name, finishedCard), s) }
    }

    internal var showingResult = false
        private set

    /** Die Karte liegt genau so schon in „Centered Cards“. */
    private var filed = false

    /** Im Hintergrund: Bilder der gemessenen Seiten laden und dann die Ansicht wechseln. */
    private fun prepareResult(card: Card, s: CardState) {
        val images = s.faces.keys.filter(s::isMeasured).associateWith { cardBitmap(this, card, it, s.faces[it], 700) }
        runOnUiThread {
            if (isDestroyed) return@runOnUiThread
            stopMeasure()
            camera.unbind()
            busy = false
            state = s
            photographed = card.images.keys
            filed = card.finished && !card.pending
            showingResult = true
            back.isEnabled = true
            cameraScreen.visibility = View.GONE
            measureScreen.visibility = View.GONE
            permissionScreen.visibility = View.GONE
            resultScreen.visibility = View.VISIBLE
            result.show(card.name, s, images, if (filed) R.string.finish else R.string.save)
            lightStatusIcons(design != Designs.METER || !resources.getBoolean(R.bool.light_bars))
        }
    }

    private fun hideResult() {
        showingResult = false
        resultScreen.visibility = View.GONE
        lightStatusIcons(true)
    }

    private fun measureAgain() {
        if (busy) return
        val sides = Face.entries.filter(state::isMeasured)
        if (sides.size < 2) return restart(sides.firstOrNull() ?: return)
        AlertDialog.Builder(this).setTitle(R.string.which_side)
            .setItems(sides.map { getString(it.label()) }.toTypedArray()) { _, i -> restart(sides[i]) }.show()
    }

    /** Beginnt eine Seite von vorn; die alten Linien bleiben als Startlage stehen. */
    private fun restart(side: Face) {
        val name = cardName ?: return
        val s = state.with(side, state.faces.getValue(side).restarted())
        background(R.string.importing) {
            store.saveState(name, finishedCard, s)
            openFace(side)
        }
    }

    private fun pickElement(then: () -> Unit) {
        val name = cardName ?: return
        if (busy) return
        val v = LayoutInflater.from(this).inflate(R.layout.dialog_elements, null)
        val dialog = AlertDialog.Builder(this).setTitle(R.string.element_ask).setView(v)
            .setNegativeButton(R.string.element_none) { _, _ -> setElement(name, null); then() }.create()
        fillElements(this, v.findViewById(R.id.elements), state.element) {
            dialog.dismiss()
            setElement(name, it)
            then()
        }
        dialog.show()
    }

    private fun setElement(name: String, e: Element?) {
        if (e == state.element) return
        state = state.copy(element = e)
        filed = false
        runCatching { store.saveState(name, finishedCard, state) }.onFailure(::toast)
        findViewById<Button>(R.id.result_save).setText(R.string.save)
        result.showElement(e)
    }

    private fun saveResult() {
        if (busy) return
        if (filed) return finish()
        if (design.elements && state.element == null) return pickElement(::file)
        file()
    }

    private fun file() {
        val name = cardName ?: return
        val s = state
        val button = findViewById<Button>(R.id.result_save)
        busy = true
        button.isEnabled = false
        button.setText(R.string.finishing)
        load({
            val card = store.find(name, finishedCard)
            val sources = s.faces.keys.filter { s.isMeasured(it) && it in card.images }.associateWith { store.load(card, it).first }
            store.finish(card, s, renderResult(this, s, sources))
        }, failed = {
            busy = false
            button.isEnabled = true
            button.setText(R.string.save)
            toast(it)
        }) {
            busy = false
            button.isEnabled = true
            cardName = null
            askAfterSaving()
        }
    }

    private fun askAfterSaving() {
        if (intent.getStringExtra(EXTRA_CARD) != null) {
            Toast.makeText(this, R.string.card_saved, Toast.LENGTH_SHORT).show()
            return finish()
        }
        AlertDialog.Builder(this).setTitle(R.string.card_saved).setCancelable(false)
            .setPositiveButton(R.string.next_card) { _, _ -> nextCard() }
            .setNegativeButton(R.string.to_menu) { _, _ -> finish() }.show()
    }

    private fun nudge(mm: Double) {
        if (busy || lost) return
        measurement?.nudge(mm)
        refresh()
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
        if (prefs.haptics) measureView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        refresh()
    }

    private fun undo() {
        measurement?.undo()
        persist()
        refresh()
    }

    private fun persist() {
        val name = cardName ?: return
        val m = measurement ?: return
        if (liveSource != null && !liveStored) return
        val f = state.faces[face] ?: return
        state = state.with(face, f.copy(lines = m.encode()))
        runCatching { store.saveState(name, finishedCard, state) }.onFailure(::toast)
    }

    private fun refresh() {
        val m = measurement ?: return
        val step = m.current
        val title = findViewById<TextView>(R.id.step)
        val count = findViewById<TextView>(R.id.count)
        val hint = findViewById<TextView>(R.id.step_hint)
        count?.text = getString(R.string.step_count, minOf(m.index + 1, Measurement.STEPS.size))
        findViewById<StepBar>(R.id.progress)?.show(m.index)
        if (step == null) {
            title.setText(R.string.done)
            hint.setText(R.string.done_hint)
        } else {
            val name = getString(if (step.edge == Edge.OUTER) R.string.step_outer else R.string.step_inner, getString(step.side.label()))
            title.text = if (count != null) name else getString(R.string.step, m.index + 1, name)
            hint.text = if (design.loupe == Loupe.NONE) getString(R.string.step_hint)
            else getString(R.string.step_hint_loupe, getString(if (step.side.vertical) R.string.halves_vertical else R.string.halves_horizontal))
        }
        if (lost) hint.setText(R.string.lost)
        hint.setTextColor(designColor(if (lost) R.attr.cgWarn else R.attr.cgMuted))
        findViewById<TextView>(R.id.face).text = getString(face.label()).let { if (liveSource != null) "${getString(R.string.live_title)}, $it" else it }
        findViewById<View>(R.id.torch_live).visibility = if (liveSource != null) View.VISIBLE else View.GONE
        showValues(m)
        findViewById<Button>(R.id.save).setText(if (step != null) R.string.save else if (other(face) in photographed && !state.isMeasured(other(face))) R.string.next_side else R.string.complete)
        findViewById<View>(R.id.switch_side).visibility = if (liveSource == null && other(face) in photographed) View.VISIBLE else View.GONE
        findViewById<View>(R.id.rotate).visibility = if (m.index == 0 && liveSource == null && cardName != null) View.VISIBLE else View.GONE
        findViewById<View>(R.id.save).isEnabled = if (step == null) cardName != null else !lost
        findViewById<View>(R.id.undo).isEnabled = m.index > 0
        for (id in listOf(R.id.minus, R.id.plus)) findViewById<View>(id)?.isEnabled = step != null && !lost
        measureView.invalidate()
        overview.invalidate()
    }

    private fun showValues(m: Measurement) {
        val src = measureView.source ?: return
        val step = m.current
        for ((side, id) in GAPS) findMeasureText(id)?.apply {
            val g = m.gap(side)
            text = g?.let { mmText(it, src.width, src.height) } ?: getString(R.string.gap_open)
            setTextColor(designColor(if (g == null) R.attr.cgMuted else R.attr.cgText))
        }
        findMeasureText(R.id.gap)?.apply {
            visibility = if (step == null) View.GONE else View.VISIBLE
            // Beim äußeren Rand steht noch kein Abstand fest.
            text = step?.takeIf { it.edge == Edge.INNER }?.let { m.gap(it.side) }?.let { mmText(it, src.width, src.height) } ?: getString(R.string.gap_missing)
        }
        val label = findMeasureText(R.id.ratio_label) ?: return
        val value = findMeasureText(R.id.ratio) ?: return
        val lr = m.leftRight()
        val tb = m.topBottom()
        if (step == null) {
            label.text = getString(R.string.horizontal) + "\n" + getString(R.string.vertical)
            value.text = ratioValue(lr) + "\n" + ratioValue(tb)
        } else {
            val vertical = step.side == Side.RIGHT || step.side == Side.LEFT
            val r = if (vertical) lr else tb
            val name = getString(if (vertical) R.string.horizontal else R.string.vertical)
            label.text = if (r != null && !r.exact) getString(R.string.provisional, name) else name
            value.text = ratioValue(r)
        }
    }

    /** Ergebnis- und Messansicht verwenden dieselben Kennungen für die Abstände. */
    private fun findMeasureText(id: Int): TextView? = measureScreen.findViewById(id)

    private fun showError(e: Throwable) {
        busy = false
        shutter.isEnabled = true
        toast(e)
        // Ohne geöffnete Karte und ohne Kamerabild gäbe es nichts anzuzeigen.
        if (measurement == null && !showingResult && cameraScreen.visibility != View.VISIBLE) return finish()
        showCameraTexts()
        if (measurement != null) refresh()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode != KeyEvent.KEYCODE_VOLUME_UP && keyCode != KeyEvent.KEYCODE_VOLUME_DOWN) return super.onKeyDown(keyCode, event)
        if (event.repeatCount == 0) {
            when {
                showingResult -> Unit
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

    companion object {
        /** Schritt der Knöpfe − und +. */
        private const val NUDGE_MM = 0.05
        const val EXTRA_LIVE = "live"
        const val EXTRA_CARD = "card"
        const val EXTRA_FINISHED = "finished"
    }
}
