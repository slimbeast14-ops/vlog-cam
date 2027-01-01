package com.vlogcam.thumbs

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
class RenderTest {
    private val ctx = RuntimeEnvironment.getApplication()
    private val fonts = Fonts(ctx)
    private val halves = Bitmap.createBitmap(1280, 720, Bitmap.Config.ARGB_8888).also {
        val c = Canvas(it); c.drawColor(Color.BLACK); c.drawRect(640f, 0f, 1280f, 720f, Paint().apply { color = Color.WHITE })
    }
    private fun render(d: Doc) = Renderer(fonts::get) { halves }.compose(d)
    private val red = Background(Fill.SOLID, Color.RED)
    private val plain = TextLayer(1, "I", font = "ArchivoBlack", size = 400f, color = Color.WHITE, outline = 0, shadow = false)

    @Test fun solidAndGradient() {
        assertEquals(Color.RED, render(Doc(red, emptyList())).getPixel(5, 5))
        val g = render(Doc(Background(Fill.GRADIENT, Color.BLACK, Color.WHITE, 90), emptyList()))
        assertTrue(Color.red(g.getPixel(600, 3)) < 8); assertTrue(Color.red(g.getPixel(600, 716)) > 247)
    }

    @Test fun blurSoftensThePhotoButNotTheEdgesOfTheFrame() {
        val b = Background(Fill.PHOTO, photo = "x")
        fun at(blur: Int, x: Int) = Color.red(render(Doc(b.copy(blur = blur), emptyList())).getPixel(x, 360))
        assertEquals(0, at(0, 630)); assertEquals(255, at(0, 650))
        for (blur in listOf(1, 10, 40, 80)) {
            assertTrue("blur $blur", at(blur, 639) in 60..195)
            assertEquals(0, at(blur, 2)); assertTrue(at(blur, 1277) >= 254)
        }
        assertTrue(at(80, 600) > at(20, 600))
    }

    @Test fun darkenAndTint() {
        val d = render(Doc(red.copy(darken = 50), emptyList())).getPixel(5, 5)
        assertTrue(abs(Color.red(d) - 127) <= 2)
        val t = render(Doc(red.copy(tint = Color.BLUE, tintStrength = 50), emptyList())).getPixel(5, 5)
        assertTrue(Color.blue(t) in 125..130)
    }

    @Test fun textOutlineAndShadowAreWhereTheyShouldBe() {
        val out = render(Doc(red, listOf(plain)))
        assertEquals(Color.WHITE, out.getPixel(640, 360))
        val w = (0 until 1280).filter { out.getPixel(it, 360) == Color.WHITE }
        val right = w.last()
        assertEquals(Color.RED, out.getPixel(right + 6, 360))
        val lined = render(Doc(red, listOf(plain.copy(outline = 20, outlineColor = Color.BLUE))))
        assertEquals(Color.BLUE, lined.getPixel(right + 10, 360)); assertEquals(Color.RED, lined.getPixel(right + 26, 360))
        // A hard shadow to the right stays to the right on screen, even when the text is turned over.
        for (turn in listOf(0f, 180f)) {
            val s = render(Doc(red, listOf(plain.copy(rotation = turn, shadow = true, shadowDistance = 60, shadowAngle = 0, shadowSoftness = 0, shadowOpacity = 100, shadowColor = Color.BLACK))))
            assertEquals("turn $turn", Color.BLACK, s.getPixel(right + 30, 360))
            assertEquals("turn $turn", Color.RED, s.getPixel(w.first() - 30, 360))
        }
    }

    @Test fun softShadowLinesUpWithTheLetters() {
        val s = render(Doc(Background(Fill.SOLID, Color.WHITE), listOf(plain.copy(color = Color.RED, shadow = true, shadowDistance = 0, shadowSoftness = 40, shadowOpacity = 100, shadowColor = Color.BLACK))))
        val row = (0 until 1280).filter { s.getPixel(it, 360) == Color.RED }
        val l = Color.green(s.getPixel(row.first() - 20, 360)); val r = Color.green(s.getPixel(row.last() + 20, 360))
        assertTrue("$l $r", l < 250 && abs(l - r) < 8)
    }

    @Test fun everyFontIsRealAndHugeTextWorks() {
        val looks = fonts.bundled.keys.map { id ->
            assertNotEquals(id, Typeface.DEFAULT_BOLD, fonts.get(id))
            val pic = render(Doc(red, listOf(plain.copy(text = "Thumb", font = id, size = 200f))))
            IntArray(1280 * 720).also { pic.getPixels(it, 0, 1280, 0, 0, 1280, 720) }.contentHashCode()
        }
        assertEquals(looks.size, looks.toSet().size)
        render(Doc(red, listOf(plain.copy(text = "A very long line of words that runs off both sides\nand another\n", size = 500f, outline = 40, shadow = true, shadowSoftness = 80, shadowDistance = 80))))
        render(Doc(red, listOf(plain.copy(text = " "), plain.copy(id = 2, text = ""))))
    }

    @Test fun savedFileStaysUnderTwoMegabytes() {
        val noise = Bitmap.createBitmap(1280, 720, Bitmap.Config.ARGB_8888)
        val r = java.util.Random(1)
        noise.setPixels(IntArray(1280 * 720) { r.nextInt() or (255 shl 24) }, 0, 1280, 0, 0, 1280, 720)
        val bytes = Store.encode(noise)
        assertTrue("${bytes.size}", bytes.size <= Store.MAX_BYTES)
        val back = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        assertEquals(1280, back.width); assertEquals(720, back.height)
    }

    @Test fun sample() {
        val dir = File(System.getProperty("shots") ?: return).apply { mkdirs() }
        fun out(n: String, d: Doc) = File(dir, "$n.png").outputStream().use { render(d).compress(Bitmap.CompressFormat.PNG, 100, it) }
        out("render_default", Doc())
        out("render_fonts", Doc(Background(), fonts.bundled.keys.mapIndexed { i, f ->
            TextLayer(i, fonts.label(f), f, 78f, if (i % 2 == 0) 320f else 960f, 70f + i / 2 * 115f, if (i == 3) -8f else 0f, SWATCHES[i % 3 * 2], caps = false)
        }))
    }
}
