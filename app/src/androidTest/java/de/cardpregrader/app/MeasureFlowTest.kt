package de.cardpregrader.app

import android.Manifest
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.widget.TextView
import de.cardpregrader.measure.AutoShot
import de.cardpregrader.measure.CARD_W_MM
import de.cardpregrader.measure.Edge
import de.cardpregrader.measure.Face
import de.cardpregrader.measure.Line
import de.cardpregrader.measure.Measurement
import de.cardpregrader.measure.Pt
import de.cardpregrader.measure.Side
import de.cardpregrader.measure.guideRect
import java.io.ByteArrayOutputStream
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.ActivityTestRule
import androidx.test.rule.GrantPermissionRule
import org.junit.Rule

@Suppress("DEPRECATION")
class MeasureFlowTest {
    @get:Rule(order = 0)
    val permission: GrantPermissionRule = GrantPermissionRule.grant(Manifest.permission.CAMERA)

    @get:Rule(order = 1)
    val rule = object : ActivityTestRule<CardActivity>(CardActivity::class.java) {
        // The tests open their own images, a photo in between would disturb them.
        override fun beforeActivityLaunched() {
            Prefs(InstrumentationRegistry.getInstrumentation().targetContext).autoShot = false
        }
    }

    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    private fun ui(block: () -> Unit) {
        instrumentation.runOnMainSync(block)
        instrumentation.waitForIdleSync()
    }

    private val w = 3000
    private val h = 4000
    private val guide = guideRect(w.toDouble(), h.toDouble())
    private val scale = (guide[1].x - guide[0].x) / CARD_W_MM

    /** Karte liegt 20 px neben dem Rahmen; Ränder in mm: links 2,95, rechts 3,5, oben 3,4, unten 3,1. */
    private val dx = 20.0
    private val x0 = guide[0].x + dx
    private val y0 = guide[0].y
    private val x1 = guide[2].x + dx
    private val y1 = guide[2].y

    private fun card() = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { b ->
        val c = Canvas(b)
        val p = Paint()
        c.drawColor(Color.rgb(60, 60, 70))
        p.color = Color.rgb(250, 215, 60)
        c.drawRect(x0.toFloat(), y0.toFloat(), x1.toFloat(), y1.toFloat(), p)
        p.color = Color.rgb(200, 70, 50)
        c.drawRect((x0 + 2.95 * scale).toFloat(), (y0 + 3.4 * scale).toFloat(), (x1 - 3.5 * scale).toFloat(), (y1 - 3.1 * scale).toFloat(), p)
    }

    private fun jpeg(b: Bitmap) = ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, 95, it) }.toByteArray()

    private fun shot(a: CardActivity, name: String) {
        val v = a.findViewById<View>(R.id.root)
        instrumentation.waitForIdleSync()
        val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        ui { v.draw(Canvas(b)) }
        File(a.getExternalFilesDir(null), "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 90, it) }
    }

    private fun key(a: CardActivity, code: Int) {
        SystemClock.sleep(400)
        ui {
            a.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
            a.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
        }
    }

    private fun touch(v: View, action: Int, x: Float, y: Float, t: Long) =
        ui { MotionEvent.obtain(0, t, action, x, y, 0).let { v.dispatchTouchEvent(it); it.recycle() } }

    @Test fun volumeKeysRecordAllBorders() {
        val a = rule.activity
        shot(a, "kamera")
        val photo = PhotoSource.decode(jpeg(card()), 0)
        ui { a.beginMeasure(photo, Measurement(guide)) }
        val m = a.measurement!!
        while (!m.done) {
            val s = m.current!!
            val inner = s.edge == Edge.INNER
            fun d(mm: Double) = if (inner) mm * scale else 0.0
            val line =
                when (s.side) {
                    Side.RIGHT -> (x1 - d(3.5)).let { Line(Pt(it, 1200.0), Pt(it, 2800.0)) }
                    Side.LEFT -> (x0 + d(2.95)).let { Line(Pt(it, 1200.0), Pt(it, 2800.0)) }
                    Side.TOP -> (y0 + d(3.4)).let { Line(Pt(900.0, it), Pt(2100.0, it)) }
                    Side.BOTTOM -> (y1 - d(3.1)).let { Line(Pt(900.0, it), Pt(2100.0, it)) }
                }
            ui {
                m.setCurrent(line)
                a.findViewById<View>(R.id.measure).invalidate()
            }
            if (m.index == 3) shot(a, "links-innen")
            if (m.index == 4) shot(a, "oben-aussen")
            key(a, KeyEvent.KEYCODE_VOLUME_UP)
        }
        shot(a, "ergebnis")
        assertEquals("2,95 mm", a.findViewById<TextView>(R.id.gap_left).text.toString())
        assertEquals("45,7/54,3\n52,3/47,7", a.findViewById<TextView>(R.id.ratio).text.toString())
        key(a, KeyEvent.KEYCODE_VOLUME_DOWN)
        assertEquals(7, m.index)
    }

    @Test fun dragMovesOnlyTouchedEndAndTapSaves() {
        val a = rule.activity
        val photo = PhotoSource.decode(jpeg(card()), 0)
        ui { a.beginMeasure(photo, Measurement(guide)) }
        shot(a, "start")
        val v = a.findViewById<View>(R.id.measure)
        val m = a.measurement!!
        val before = m.line(m.current!!)!!
        touch(v, MotionEvent.ACTION_DOWN, 500f, 100f, 0)
        for (i in 1..10) touch(v, MotionEvent.ACTION_MOVE, 500f - 20 * i, 100f, i * 10L)
        touch(v, MotionEvent.ACTION_UP, 300f, 100f, 110)
        val after = m.line(m.current!!)!!
        assertTrue(after.a.x > before.a.x + 5)
        assertEquals(before.b, after.b)
        assertEquals(0, m.index)
        SystemClock.sleep(400)
        touch(v, MotionEvent.ACTION_DOWN, 500f, 100f, 0)
        touch(v, MotionEvent.ACTION_UP, 500f, 100f, 50)
        assertEquals(1, m.index)
    }

    private fun waitFor(what: String, cond: () -> Boolean) = waitFor({ what }, cond)

    private fun waitFor(what: () -> String, cond: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + 90_000
        var ok = false
        while (!ok && SystemClock.uptimeMillis() < end) {
            SystemClock.sleep(200)
            instrumentation.runOnMainSync { ok = cond() }
        }
        if (!ok) throw AssertionError(what())
    }

    /** Karte mit zwei Seiten: unterbrechen, fortsetzen, abschließen. Nutzt den App-Speicher als Kartenordner. */
    @Test fun cardWithBackIsContinuedGradedAndFiled() {
        val context = instrumentation.targetContext
        Prefs(context).folder = null
        // Its running camera slows a software-only emulator down until the system reports the app as hung.
        ui { rule.activity.finish() }
        SystemClock.sleep(3000)
        val store = CardStore(context)
        val small = Bitmap.createScaledBitmap(card(), 900, 1200, true)
        val name = store.newName()
        store.putPhoto(name, Face.FRONT, Photo.of(small))
        store.putPhoto(name, Face.BACK, Photo.of(small))
        assertEquals(setOf(Face.FRONT, Face.BACK), store.find(name, false).images.keys)

        fun launch() = instrumentation.startActivitySync(
            android.content.Intent(context, CardActivity::class.java).putExtra(CardActivity.EXTRA_CARD, name)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as CardActivity
        fun click(a: CardActivity, id: Int) = ui { a.findViewById<View>(id).performClick() }

        var a = launch()
        waitFor("Öffnen") { a.measurement != null }
        repeat(3) { key(a, KeyEvent.KEYCODE_VOLUME_UP) }
        val third = a.measurement!!.line(Measurement.STEPS[2])
        click(a, R.id.leave)

        a = launch()
        waitFor("Fortsetzen") { a.measurement != null }
        assertEquals(3, a.measurement!!.index)
        assertEquals(third, a.measurement!!.line(Measurement.STEPS[2]))
        repeat(5) { key(a, KeyEvent.KEYCODE_VOLUME_UP) }
        shot(a, "vorne-fertig")
        click(a, R.id.save)
        waitFor("Rückseite") { a.face == Face.BACK && a.measurement?.index == 0 }
        repeat(8) { key(a, KeyEvent.KEYCODE_VOLUME_UP) }
        click(a, R.id.save)
        waitFor("Ergebnis") { a.showingResult }
        shot(a, "ergebnis-ansicht")
        // Erst „Speichern“ legt die Karte ab.
        assertTrue(store.open().any { it.name == name })
        click(a, R.id.result_save)
        waitFor("Ablegen") { a.cardName == null }

        assertTrue(store.open().none { it.name == name })
        val done = store.find(name, true)
        assertEquals(10, done.state.grade())
        assertEquals(2, done.images.size)
        val result = context.contentResolver.openInputStream(done.result!!.uri)!!.use { android.graphics.BitmapFactory.decodeStream(it) }
        assertEquals(2800, result.width)
        File(context.getExternalFilesDir(null), "abschluss.jpg").outputStream().use { result.compress(Bitmap.CompressFormat.JPEG, 80, it) }
        store.delete(done)
        assertTrue(store.finished().none { it.name == name })
        ui { a.finish() }
    }

    /** Small preview image: the card from [card], with a dark back and a bright ball for [back]. */
    private fun small(back: Boolean): IntArray {
        val b = card()
        if (back) Canvas(b).apply {
            val p = Paint()
            p.color = Color.rgb(20, 40, 120)
            drawRect(x0.toFloat(), y0.toFloat(), x1.toFloat(), y1.toFloat(), p)
            p.color = Color.WHITE
            drawCircle(w / 2f, h / 2f, 500f, p)
        }
        val s = Bitmap.createScaledBitmap(b, AutoShot.W, AutoShot.H, true)
        return IntArray(AutoShot.W * AutoShot.H) { Color.green(s.getPixel(it % AutoShot.W, it / AutoShot.W)) }
    }

    /** The emulator has to lie flat. Both sides are photographed without any touch, the front only once. */
    @Test fun bothSidesAreTakenAutomatically() {
        val context = instrumentation.targetContext
        Prefs(context).folder = null
        val a = rule.activity
        instrumentation.runOnMainSync { a.autoOn = true }
        // The real preview arrives upright and in the right size.
        var real: IntArray? = null
        waitFor("Vorschau") { real = a.peek(); real?.any { it > 20 } == true }
        val g = Bitmap.createBitmap(AutoShot.W, AutoShot.H, Bitmap.Config.ARGB_8888)
        real!!.forEachIndexed { i, v -> g.setPixel(i % AutoShot.W, i / AutoShot.W, Color.rgb(v, v, v)) }
        File(a.cacheDir, "peek.png").outputStream().use { g.compress(Bitmap.CompressFormat.PNG, 90, it) }
        instrumentation.uiAutomation.takeScreenshot().let { s ->
            File(a.cacheDir, "peek-screen.png").outputStream().use { s.compress(Bitmap.CompressFormat.PNG, 90, it) }
        }

        val front = small(false)
        val back = small(true)
        instrumentation.runOnMainSync { a.peek = { front } }
        waitFor({ "Vorderseite, Hinweis: ${a.findViewById<GuideView>(R.id.guide).status}, Fokus: ${a.hasWindowFocus()}" }) { a.face == Face.BACK }
        val name = a.cardName!!
        SystemClock.sleep(4000)
        val store = CardStore(context)
        assertEquals(setOf(Face.FRONT), store.find(name, false).images.keys)
        instrumentation.uiAutomation.takeScreenshot().let { s ->
            File(a.cacheDir, "umdrehen.png").outputStream().use { s.compress(Bitmap.CompressFormat.PNG, 90, it) }
        }
        instrumentation.runOnMainSync { a.peek = { back } }
        waitFor("Rückseite") { Face.BACK in store.find(name, false).images }
        store.delete(store.find(name, false))
        instrumentation.runOnMainSync { a.finish() }
    }

    @Test fun rotatedPhotoIsShownUpright() {
        val upright = Bitmap.createScaledBitmap(card(), w / 4, h / 4, true)
        // Sensorbild: gegenüber aufrecht um 90 Grad gegen den Uhrzeigersinn gedreht.
        val raw = Bitmap.createBitmap(upright, 0, 0, w / 4, h / 4, Matrix().apply { postRotate(-90f) }, true)
        val src = PhotoSource.decode(jpeg(raw), 90)
        assertEquals(w / 4 to h / 4, src.width to src.height)
        val out = Bitmap.createBitmap(w / 4, h / 4, Bitmap.Config.ARGB_8888)
        src.draw(Canvas(out), Matrix())
        // Rechter Rand ist breiter als der linke: 3,2 mm vom Rand ist links schon Bild, rechts noch gelb.
        val y = h / 8
        val left = out.getPixel(((x0 + 3.2 * scale) / 4).toInt(), y)
        val right = out.getPixel(((x1 - 3.2 * scale) / 4).toInt(), y)
        assertTrue(Color.green(left) < 120)
        assertTrue(Color.green(right) > 180)
    }
}
