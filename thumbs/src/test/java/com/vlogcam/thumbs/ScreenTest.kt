package com.vlogcam.thumbs

import android.app.Dialog
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import java.io.File

/** Uses the real screen: taps buttons, drags on the thumbnail, and takes pictures of it. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-420dpi")
class ScreenTest {
    private lateinit var control: ActivityController<MainActivity>
    private lateinit var app: MainActivity
    private val root get() = app.window.decorView

    @Before fun open() { control = Robolectric.buildActivity(MainActivity::class.java).setup(); app = control.get(); idle() }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()
    private fun all(v: View): List<View> = listOf(v) + ((v as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { all(g.getChildAt(it)) } } ?: emptyList())
    private fun find(s: String, top: View = root) = all(top).firstOrNull { ((it as? TextView)?.text?.toString() == s || it.contentDescription == s) && it.hasOnClickListeners() } ?: throw AssertionError("no button '$s'")
    private fun tap(s: String, top: View = root) { assertTrue(find(s, top).performClick()); idle() }
    private val canvas get() = all(root).first { it is CanvasView } as CanvasView

    private fun touch(action: Int, t: Long, vararg p: Pair<Float, Float>) {
        val k = canvas.width / 1280f
        val props = p.indices.map { i -> MotionEvent.PointerProperties().apply { id = i; toolType = MotionEvent.TOOL_TYPE_FINGER } }.toTypedArray()
        val at = p.map { (x, y) -> MotionEvent.PointerCoords().apply { this.x = x * k; this.y = y * k; pressure = 1f; size = 1f } }.toTypedArray()
        canvas.dispatchTouchEvent(MotionEvent.obtain(t, t, action, p.size, props, at, 0, 0, 1f, 1f, 0, 0, 0, 0)); idle()
    }
    private fun drag(x0: Float, y0: Float, x1: Float, y1: Float) {
        val t = SystemClock.uptimeMillis() + 5000
        touch(MotionEvent.ACTION_DOWN, t, x0 to y0)
        for (i in 0..10) touch(MotionEvent.ACTION_MOVE, t + i, x0 + (x1 - x0) * i / 10 to y0 + (y1 - y0) * i / 10)
        touch(MotionEvent.ACTION_UP, t + 12, x1 to y1)
    }

    private fun shot(name: String, v: View = root) {
        val dir = File(System.getProperty("shots") ?: return).apply { mkdirs() }
        idle()
        val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        v.draw(Canvas(b))
        File(dir, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun photo(): String {
        val b = Bitmap.createBitmap(1600, 1200, Bitmap.Config.ARGB_8888); val c = Canvas(b); val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(0f, 0f, 0f, 1200f, Color.parseColor("#FFB36B"), Color.parseColor("#5B3A8C"), Shader.TileMode.CLAMP); c.drawPaint(p); p.shader = null
        for (i in 0..30) { p.color = Color.rgb(40 + i * 6, 60, 120 - i * 3); c.drawRect(i * 55f, 1200f - (i * 137 % 500) - 200, i * 55f + 45, 1200f, p) }
        return Store(app).addPhoto(b)
    }

    @Test fun textTabsAndUndo() {
        shot("01_text")
        listOf("Font", "Color", "Outline", "Shadow").forEachIndexed { i, n -> tap(n); shot("0${i + 2}_${n.lowercase()}") }
        tap("Hard"); assertEquals(0, app.doc.layers[0].shadowSoftness)
        tap("Color"); tap("Color #FFD21F"); assertEquals(Color.parseColor("#FFD21F"), app.doc.layers[0].color)
        tap("Font"); tap("Bangers"); assertEquals("Bangers", app.doc.layers[0].font)
        repeat(3) { tap("Undo") }
        assertEquals(Doc(), app.doc)
        tap("Redo"); assertEquals(0, app.doc.layers[0].shadowSoftness)
    }

    @Test fun typingAddingCopyingDeleting() {
        val f = all(root).first { it is EditText } as EditText
        f.setText("Day one"); idle(); assertEquals("DAY ONE", app.doc.layers[0].shown)
        tap("+ Text"); assertEquals(2, app.doc.layers.size); assertEquals(app.doc.layers[1].id, app.selected)
        tap("Copy"); assertEquals(3, app.doc.layers.map { it.id }.toSet().size)
        tap("Delete"); tap("Delete"); tap("Delete"); assertTrue(app.doc.layers.isEmpty()); assertNull(app.selected)
        tap("New"); assertEquals(1, app.doc.layers.size)
    }

    @Test fun movingPinchingAndTheHandle() {
        drag(640f, 360f, 640f, 200f)
        assertEquals(200f, app.doc.layers[0].y, 35f) // the first few pixels decide tap or drag
        assertEquals(640f, app.doc.layers[0].x, 0.1f)
        tap("Undo"); assertEquals(Doc(), app.doc)
        val t = SystemClock.uptimeMillis() + 9000
        touch(MotionEvent.ACTION_DOWN, t, 540f to 360f)
        touch(MotionEvent.ACTION_POINTER_DOWN or (1 shl 8), t + 1, 540f to 360f, 740f to 360f)
        touch(MotionEvent.ACTION_MOVE, t + 2, 640f to 210f, 640f to 510f)
        touch(MotionEvent.ACTION_POINTER_UP or (1 shl 8), t + 3, 640f to 210f, 640f to 510f)
        touch(MotionEvent.ACTION_MOVE, t + 4, 640f to 210f)
        touch(MotionEvent.ACTION_UP, t + 5, 640f to 210f)
        val l = app.doc.layers[0]
        assertEquals(255f, l.size, 1f); assertEquals(90f, l.rotation, 0.5f); assertEquals(640f, l.x, 1f); assertEquals(360f, l.y, 1f)
        tap("Undo"); assertEquals(Doc(), app.doc)
        // A tap on the empty part selects the background; a tap on the text selects it again.
        drag(20f, 20f, 20f, 20f); assertNull(app.selected); find("Fill")
        drag(640f, 360f, 640f, 360f); assertEquals(1, app.selected)
        assertEquals(Doc(), app.doc)
    }

    @Test fun photoBackground() {
        val name = photo()
        tap("Background")
        shot("07_fill_gradient")
        app.edit(null) { it.copy(background = it.background.copy(fill = Fill.PHOTO, photo = name, blur = 24, darken = 15), layers = listOf(
            TextLayer(1, "I tried\nWindows XP", size = 165f, color = Color.parseColor("#FFD21F"), y = 300f, rotation = -4f),
            TextLayer(2, "in 2027", "PermanentMarker", 110f, y = 610f, caps = false))) }
        app.seal(); idle()
        shot("08_fill_photo")
        drag(40f, 300f, 40f, 500f); assertTrue(app.doc.background.panY > 100)
        tap("Effects"); shot("09_effects")
        tap("Preview"); shot("10_preview", ShadowDialog.getLatestDialog().window!!.decorView)
        control.pause().stop()
        assertEquals(app.doc, Store(app).load())
        assertEquals(1, File(app.filesDir, "photos").listFiles()!!.size)
    }

    @Test fun colorWindowAndEyedropper() {
        tap("Color"); tap("More colors…")
        val d: Dialog = ShadowDialog.getLatestDialog()
        val w = d.window!!.decorView
        shot("11_color", w)
        val hex = all(w).first { it is EditText } as EditText
        hex.requestFocus(); hex.setText("12ab34"); idle(); tap("OK", w)
        assertFalse(d.isShowing)
        assertTrue(kotlin.math.abs(Color.green(app.doc.layers[0].color) - 0xAB) <= 1)
        tap("Background"); tap("One color"); tap("Color #F5331E"); drag(640f, 360f, 640f, 360f)
        tap("From picture"); drag(20f, 20f, 30f, 30f)
        assertEquals(Color.parseColor("#F5331E"), app.doc.layers[0].color)
    }

    @Test fun savingAndStartMenu() {
        tap("start"); shot("14_start", shadowOf(RuntimeEnvironment.getApplication()).latestPopupWindow.contentView)
        tap("Save")
        for (i in 0..50) { Thread.sleep(50); idle(); if (runCatching { find("OK", ShadowDialog.getLatestDialog().window!!.decorView) }.isSuccess) break }
        shot("12_saved", ShadowDialog.getLatestDialog().window!!.decorView)
        tap("OK", ShadowDialog.getLatestDialog().window!!.decorView)
    }

    @Test fun aSliderCanBeUndone() {
        val size = all(root).first { it.contentDescription == "Size" } as android.widget.SeekBar
        assertFalse(find("Undo").isEnabled)
        val t = SystemClock.uptimeMillis()
        for ((a, x) in listOf(MotionEvent.ACTION_DOWN to 0.5f, MotionEvent.ACTION_MOVE to 0.7f, MotionEvent.ACTION_MOVE to 0.9f, MotionEvent.ACTION_UP to 0.9f))
            size.dispatchTouchEvent(MotionEvent.obtain(t, t, a, size.width * x, 20f, 0))
        idle(); assertTrue(app.doc.layers[0].size > 400)
        assertTrue(find("Undo").isEnabled); tap("Undo"); assertEquals(Doc(), app.doc)
    }

    @Test fun titleButtons() {
        tap("Maximize"); shot("13_maximized"); tap("Maximize")
        tap("Close"); assertTrue(app.isFinishing)
    }

    @Test fun rubbishIsNotAFont() {
        val f = File(app.cacheDir, "x.ttf").apply { writeText("hello this is not a font") }
        assertNull(Fonts(app).import(android.net.Uri.fromFile(f)))
        val real = File(app.cacheDir, "My Font.ttf").apply { outputStream().use { o -> app.assets.open("fonts/Bangers.ttf").use { it.copyTo(o) } } }
        shadowOf(app.contentResolver).registerInputStream(android.net.Uri.fromFile(real), real.inputStream())
        assertNotNull(Fonts(app).import(android.net.Uri.fromFile(real)))
    }

    @Config(qualifiers = "w360dp-h640dp-320dpi")
    @Test fun smallPhone() {
        shot("20_small_text"); tap("Shadow"); shot("21_small_shadow"); tap("Background"); shot("22_small_fill")
    }
}
