package de.cardpregrader.app

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.widget.GridView
import android.widget.TextView
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import de.cardpregrader.measure.CARD_H_MM
import de.cardpregrader.measure.CARD_W_MM
import de.cardpregrader.measure.CardState
import de.cardpregrader.measure.Edge
import de.cardpregrader.measure.Element
import de.cardpregrader.measure.Face
import de.cardpregrader.measure.FaceState
import de.cardpregrader.measure.Line
import de.cardpregrader.measure.Measurement
import de.cardpregrader.measure.Pt
import de.cardpregrader.measure.Side
import de.cardpregrader.measure.guideRect
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** Öffnet jeden Bildschirm in jedem Design und legt Bildschirmfotos unter files/designs ab. */
class DesignTest {
    @get:Rule
    val permission: GrantPermissionRule = GrantPermissionRule.grant(Manifest.permission.CAMERA)

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val prefs = Prefs(context)
    private val store = CardStore(context)
    private val names = ArrayList<String>()
    private val w = 1500
    private val h = 2000

    private fun ui(block: () -> Unit) {
        instrumentation.runOnMainSync(block)
        instrumentation.waitForIdleSync()
    }

    private fun waitFor(what: String, cond: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + 60_000
        var ok = false
        while (!ok && SystemClock.uptimeMillis() < end) {
            SystemClock.sleep(150)
            ui { ok = cond() }
        }
        assertTrue(what, ok)
    }

    /** Ränder in mm: links, rechts, oben, unten. */
    private fun image(g: List<Double>, sky: Int, ground: Int, border: Int) = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { b ->
        val c = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val r = guideRect(w.toDouble(), h.toDouble())
        val s = (r[1].x - r[0].x) / CARD_W_MM
        fun rect(x0: Double, y0: Double, x1: Double, y1: Double, color: Int) {
            p.color = color
            c.drawRect((r[0].x + x0 * s).toFloat(), (r[0].y + y0 * s).toFloat(), (r[0].x + x1 * s).toFloat(), (r[0].y + y1 * s).toFloat(), p)
        }
        c.drawColor(Color.rgb(70, 72, 80))
        rect(0.0, 0.0, CARD_W_MM, CARD_H_MM, border)
        rect(g[0], g[2], CARD_W_MM - g[1], CARD_H_MM - g[3], sky)
        rect(g[0], 50.0, CARD_W_MM - g[1], CARD_H_MM - g[3], ground)
        p.color = border
        c.drawCircle((r[0].x + 42 * s).toFloat(), (r[0].y + 24 * s).toFloat(), (7 * s).toFloat(), p)
    }

    private fun face(g: List<Double>, steps: Int = 8): FaceState {
        val r = guideRect(w.toDouble(), h.toDouble())
        val s = (r[1].x - r[0].x) / CARD_W_MM
        val m = Measurement(r)
        fun x(mm: Double) = (r[0].x + mm * s).let { Line(Pt(it, 700.0), Pt(it, 1300.0)) }
        fun y(mm: Double) = (r[0].y + mm * s).let { Line(Pt(500.0, it), Pt(1000.0, it)) }
        while (true) {
            val st = m.current ?: break
            val inner = st.edge == Edge.INNER
            m.setCurrent(
                when (st.side) {
                    Side.LEFT -> x(if (inner) g[0] else 0.0)
                    Side.RIGHT -> x(CARD_W_MM - if (inner) g[1] else 0.0)
                    Side.TOP -> y(if (inner) g[2] else 0.0)
                    Side.BOTTOM -> y(CARD_H_MM - if (inner) g[3] else 0.0)
                },
            )
            if (m.index == steps) break
            m.save()
        }
        return FaceState(0, w, h, m.encode())
    }

    private fun add(g: List<Double>, element: Element?, sky: Int, back: List<Double>? = null, steps: Int = 8, file: Boolean = true): String {
        val name = store.newName()
        val front = image(g, sky, Color.rgb(50, 70, 90), Color.rgb(250, 205, 70))
        store.putPhoto(name, Face.FRONT, Photo.of(front))
        var state = CardState(element = element).with(Face.FRONT, face(g, steps))
        if (back != null) {
            store.putPhoto(name, Face.BACK, Photo.of(image(back, Color.rgb(40, 60, 140), Color.rgb(30, 40, 100), Color.rgb(60, 90, 180))))
            state = state.with(Face.BACK, face(back))
        }
        store.saveState(name, false, state)
        val kept = if (file) store.finish(store.find(name, false), state, front) else name
        names += kept
        return kept
    }

    @Before fun setUp() {
        prefs.folder = null
        prefs.folderAsked = true
        prefs.autoCheck = false
        prefs.theme = Prefs.LIGHT
        (store.open() + store.finished()).forEach(store::delete)
    }

    @After fun cleanUp() {
        prefs.design = Designs.METER.key
        prefs.theme = Prefs.SYSTEM
        prefs.element = Element.WATER
        (store.open() + store.finished()).filter { it.name in names }.forEach(store::delete)
    }

    private inline fun <reified A : Activity> open(card: String? = null, finished: Boolean = false): A = instrumentation.startActivitySync(
        Intent(context, A::class.java).putExtra(CardActivity.EXTRA_CARD, card).putExtra(CardActivity.EXTRA_FINISHED, finished)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    ) as A

    private fun shot(a: Activity, name: String) {
        SystemClock.sleep(300)
        val v = a.window.decorView
        val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        ui { v.draw(Canvas(b)) }
        val dir = File(context.getExternalFilesDir(null), "designs").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 90, it) }
    }

    private fun walk(d: Designs, theme: String) {
        prefs.design = d.key
        prefs.theme = theme
        val good = listOf(2.95, 3.1, 3.2, 3.0)
        val latest = add(good, Element.WATER, Color.rgb(240, 190, 120), back = listOf(2.0, 3.0, 3.0, 2.6))
        add(listOf(3.5, 2.6, 3.0, 3.2), Element.FIRE, Color.rgb(200, 90, 60))
        add(listOf(3.7, 2.3, 3.0, 3.0), Element.PLANT, Color.rgb(60, 130, 100))
        add(listOf(3.0, 3.2, 3.9, 2.4), Element.ELECTRIC, Color.rgb(120, 130, 160))
        add(good, null, Color.rgb(150, 120, 200))
        val open = add(good, null, Color.rgb(240, 190, 120), steps = 3, file = false)
        val tag = "${d.key}-$theme"

        val menu = open<MenuActivity>()
        waitFor("Zuletzt gemessen") { menu.findViewById<View>(R.id.recent).visibility == View.VISIBLE }
        shot(menu, "$tag-1-menue")
        ui { menu.finish() }

        val gallery = open<GalleryActivity>()
        val grid = gallery.findViewById<GridView>(R.id.cards)
        waitFor("Ungemessen") { grid.count == 1 }
        ui { gallery.findViewById<View>(R.id.tab_done).performClick() }
        waitFor("Centered Cards") { grid.count == 5 }
        assertEquals(View.GONE, grid.getChildAt(0).findViewById<View>(R.id.delete).visibility)
        SystemClock.sleep(1500)
        shot(gallery, "$tag-4-galerie")
        ui { gallery.findViewById<View>(R.id.delete_mode).performClick() }
        assertEquals(View.VISIBLE, grid.getChildAt(0).findViewById<View>(R.id.delete).visibility)
        ui { gallery.finish() }

        val settings = open<SettingsActivity>()
        assertEquals(if (d.elements) View.VISIBLE else View.GONE, settings.findViewById<View>(R.id.element_section).visibility)
        shot(settings, "$tag-5-einstellungen")
        ui { settings.finish() }

        val measure = open<CardActivity>(open)
        waitFor("Messung") { measure.measurement?.index == 3 }
        shot(measure, "$tag-2-messen")
        ui { measure.finish() }

        val result = open<CardActivity>(latest, finished = true)
        waitFor("Ergebnis") { result.showingResult }
        // Schlechtester Rand: vorne 51,6, hinten 60; beides reicht für PSA 10.
        assertTrue(result.findViewById<TextView>(R.id.grade).text.endsWith("10"))
        shot(result, "$tag-3-ergebnis")
        ui { result.findViewById<View>(R.id.result_back).performClick() }
        assertEquals("2,0 mm", result.findViewById<View>(R.id.result_screen).findViewById<TextView>(R.id.gap_left).text.toString())
        ui { result.finish() }
    }

    @Test fun meterLight() = walk(Designs.METER, Prefs.LIGHT)
    @Test fun meterDark() = walk(Designs.METER, Prefs.DARK)
    @Test fun tilesLight() = walk(Designs.TILES, Prefs.LIGHT)
    @Test fun tilesDark() = walk(Designs.TILES, Prefs.DARK)
    @Test fun classicLight() = walk(Designs.CLASSIC, Prefs.LIGHT)
    @Test fun classicDark() = walk(Designs.CLASSIC, Prefs.DARK)

    private fun drag(v: View, x0: Float, y0: Float, x1: Float, y1: Float) {
        fun send(action: Int, x: Float, y: Float, t: Long) = ui { MotionEvent.obtain(0, t, action, x, y, 0).let { v.dispatchTouchEvent(it); it.recycle() } }
        send(MotionEvent.ACTION_DOWN, x0, y0, 0)
        for (i in 1..10) send(MotionEvent.ACTION_MOVE, x0 + (x1 - x0) * i / 10, y0 + (y1 - y0) * i / 10, i * 10L)
        send(MotionEvent.ACTION_UP, x1, y1, 110)
    }

    @Test fun loupeMovesOneEndFinelyAndHandleMovesTheLine() {
        prefs.design = Designs.CLASSIC.key
        val a = open<CardActivity>(add(listOf(3.0, 3.0, 3.0, 3.0), null, Color.GRAY, steps = 2, file = false))
        waitFor("Messung") { a.measurement?.index == 2 }
        val m = a.measurement!!
        val v = a.findViewById<View>(R.id.measure)
        fun line() = m.line(m.current!!)!!
        val start = line()
        // Linker äußerer Rand: der Finger zieht nach rechts, das obere Ende folgt.
        drag(v, v.width * 0.5f, v.height * 0.2f, v.width * 0.7f, v.height * 0.2f)
        val fine = line()
        assertTrue(fine.a.x > start.a.x)
        assertEquals(start.a.y, fine.a.y, 0.0)
        assertEquals(start.b, fine.b)

        ui { m.setCurrent(start) }
        val scale = minOf(v.width.toFloat() / w, v.height.toFloat() / h)
        val x = ((v.width - w * scale) / 2 + start.a.x * scale).toFloat()
        val y = v.height - 22 * v.resources.displayMetrics.density
        drag(v, x, y, x + v.width * 0.2f, y)
        val coarse = line()
        assertTrue(coarse.a.x - start.a.x > 2 * (fine.a.x - start.a.x))
        assertEquals(coarse.a.x - start.a.x, coarse.b.x - start.b.x, 0.001)

        ui { m.setCurrent(start) }
        ui { a.findViewById<View>(R.id.plus).performClick() }
        // Außen verbreitert „+“ den Rand nach außen, links also zum Bildrand.
        assertTrue(line().a.x < start.a.x)
        ui { a.finish() }
    }

    @Test fun tilesAskForTheElementBeforeFiling() {
        prefs.design = Designs.TILES.key
        val name = add(listOf(3.0, 3.0, 3.0, 3.0), null, Color.GRAY, file = false)
        val a = open<CardActivity>(name)
        waitFor("Messung") { a.measurement?.done == true }
        ui { a.findViewById<View>(R.id.save).performClick() }
        // Es gibt keine Rückseite, deshalb fragt die App danach; hier zählt nur die Vorderseite.
        tapDialogItem(2)
        waitFor("Ergebnis") { a.showingResult }
        ui { a.findViewById<View>(R.id.result_save).performClick() }
        SystemClock.sleep(500)
        assertFalse(store.finished().any { it.name == name })
        assertNull(store.find(name, false).state.element)
        val automation = instrumentation.uiAutomation
        waitFor("Elementauswahl") { automation.rootInActiveWindow?.findAccessibilityNodeInfosByText("Pflanze")?.isNotEmpty() == true }
        automation.rootInActiveWindow.findAccessibilityNodeInfosByText("Pflanze").first { it.isClickable }.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK)
        waitFor("Ablegen") { a.cardName == null }
        assertEquals(Element.PLANT, store.find(name, true).state.element)
    }

    private fun tapDialogItem(index: Int) {
        val label = context.getString(listOf(R.string.back_shoot, R.string.back_pick, R.string.back_none)[index])
        val automation = instrumentation.uiAutomation
        fun node() = automation.rootInActiveWindow?.findAccessibilityNodeInfosByText(label)?.firstOrNull()
        waitFor("Dialog") { node() != null }
        var n = node()
        while (n != null && !n.isClickable) n = n.parent
        n!!.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK)
    }
}
