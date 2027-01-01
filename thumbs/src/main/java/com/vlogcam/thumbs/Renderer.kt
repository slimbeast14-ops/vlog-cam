package com.vlogcam.thumbs

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Draws a thumbnail. The editor and the saved file both come from here, from the same
 * full-size bitmaps, so what you see is what gets saved.
 */
class Renderer(private val fontOf: (String) -> Typeface, private val photoOf: (String) -> Bitmap?) {

    /** [boxW] x [boxH] is the text itself, without the room left for outline and shadow. */
    private class Sprite(val key: TextLayer, val bitmap: Bitmap, val scale: Float, val boxW: Float, val boxH: Float)

    private val smooth = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val sprites = HashMap<Int, Sprite>()
    private var photoName: String? = null
    private var photo: Bitmap? = null
    private var blurKey: Background? = null
    private var blurred: Bitmap? = null

    fun compose(doc: Doc): Bitmap {
        val out = Bitmap.createBitmap(THUMB_W, THUMB_H, Bitmap.Config.ARGB_8888)
        draw(Canvas(out), doc)
        return out
    }

    fun draw(c: Canvas, doc: Doc) {
        c.save()
        c.clipRect(0f, 0f, THUMB_W.toFloat(), THUMB_H.toFloat())
        drawBackground(c, doc.background)
        doc.layers.forEach { drawLayer(c, it) }
        c.restore()
        sprites.keys.retainAll(doc.layers.map { it.id }.toSet())
    }

    // ---- background ----

    private fun drawBackground(c: Canvas, b: Background) {
        val w = THUMB_W.toFloat(); val h = THUMB_H.toFloat()
        val img = if (b.fill == Fill.PHOTO) photo(b.photo) else null
        if (img != null) {
            if (b.blur == 0) c.drawBitmap(img, photoMatrix(b, img), smooth)
            else c.drawBitmap(blurredPhoto(b, img), null, RectF(0f, 0f, w, h), smooth)
        } else if (b.fill == Fill.SOLID) {
            c.drawColor(b.color1)
        } else {
            val a = Math.toRadians(b.angle.toDouble())
            val dx = cos(a).toFloat(); val dy = sin(a).toFloat()
            val half = (abs(dx) * w + abs(dy) * h) / 2
            val p = Paint(Paint.DITHER_FLAG)
            p.shader = LinearGradient(w / 2 - dx * half, h / 2 - dy * half, w / 2 + dx * half, h / 2 + dy * half,
                b.color1, b.color2, Shader.TileMode.CLAMP)
            c.drawRect(0f, 0f, w, h, p)
        }
        if (b.tintStrength > 0) c.drawColor(alpha(b.tint, b.tintStrength))
        if (b.darken > 0) c.drawColor(alpha(Color.BLACK, b.darken))
    }

    private fun photo(name: String?): Bitmap? {
        if (name == null) return null
        if (name != photoName) { photo = photoOf(name); photoName = name; blurKey = null }
        return photo
    }

    fun photoSize(b: Background): Pair<Int, Int>? = photo(b.photo)?.let { it.width to it.height }

    private fun photoMatrix(b: Background, img: Bitmap) = Matrix().apply {
        val s = coverScale(img.width, img.height) * b.zoom
        setTranslate(-img.width / 2f, -img.height / 2f)
        postScale(s, s)
        postTranslate(THUMB_W / 2f + b.panX, THUMB_H / 2f + b.panY)
    }

    private fun blurredPhoto(b: Background, img: Bitmap): Bitmap {
        val key = Background(photo = b.photo, zoom = b.zoom, panX = b.panX, panY = b.panY, blur = b.blur)
        blurred?.let { if (key == blurKey) return it }
        // Work on a smaller copy when the blur is strong: same look, much faster.
        val sigma = b.blur / 2f
        var shrink = 1
        while (shrink < 8 && sigma / (shrink * 2) >= 3f) shrink *= 2
        var bmp = Bitmap.createBitmap(THUMB_W, THUMB_H, Bitmap.Config.ARGB_8888)
        Canvas(bmp).drawBitmap(img, photoMatrix(b, img), smooth)
        var s = shrink
        while (s > 1) { bmp = Bitmap.createScaledBitmap(bmp, bmp.width / 2, bmp.height / 2, true); s /= 2 }
        boxBlur(bmp, max(1, (sigma / shrink).roundToInt()))
        blurred = bmp; blurKey = key
        return bmp
    }

    // ---- text ----

    private fun drawLayer(c: Canvas, l: TextLayer) {
        if (l.text.isBlank()) return
        val s = sprite(l)
        c.save()
        c.translate(l.x, l.y)
        c.rotate(l.rotation)
        c.scale(1 / s.scale, 1 / s.scale)
        c.drawBitmap(s.bitmap, -s.bitmap.width / 2f, -s.bitmap.height / 2f, smooth)
        c.restore()
    }

    /** Size of the text box, for the selection frame and for touch. */
    fun box(l: TextLayer): Pair<Float, Float> {
        if (l.text.isBlank()) return l.size to l.size
        val s = sprite(l)
        return s.boxW to s.boxH
    }

    private fun sprite(l: TextLayer): Sprite {
        // Moving and turning reuse the same picture of the text. The shadow keeps its
        // direction on screen, so it only depends on rotation when there is one to see.
        val key = l.copy(x = 0f, y = 0f, rotation = if (l.shadow && l.shadowDistance > 0) l.rotation else 0f)
        sprites[l.id]?.let { if (it.key == key) return it }
        return render(key).also { sprites[l.id] = it }
    }

    private fun render(l: TextLayer): Sprite {
        val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
        p.typeface = fontOf(l.font)
        p.textSize = l.size
        val lines = l.shown.split('\n')
        val fm = p.fontMetrics
        val lineH = (fm.descent - fm.ascent) * 0.92f
        val widths = lines.map { p.measureText(it) }
        val boxW = max(widths.max(), l.size * 0.3f)
        val boxH = lineH * (lines.size - 1) + (fm.descent - fm.ascent)
        val shadowRoom = if (l.shadow) l.shadowDistance + l.shadowSoftness * 2f else 0f
        val pad = l.outline + shadowRoom + l.size * 0.2f + 4f
        val fullW = boxW + pad * 2; val fullH = boxH + pad * 2
        val k = minOf(1f, MAX_SPRITE / max(fullW, fullH))

        val shape = Bitmap.createBitmap(max(1, (fullW * k).toInt()), max(1, (fullH * k).toInt()), Bitmap.Config.ARGB_8888)
        val c = Canvas(shape)
        c.scale(k, k)
        fun lines(paint: Paint) = lines.forEachIndexed { i, line ->
            val x = pad + (boxW - widths[i]) * l.align / 2f
            c.drawText(line, x, pad - fm.ascent + lineH * i, paint)
        }
        if (l.outline > 0) {
            p.style = Paint.Style.FILL_AND_STROKE
            p.strokeWidth = l.outline * 2f
            p.strokeJoin = Paint.Join.ROUND
            p.color = l.outlineColor
            lines(p)
        }
        p.style = Paint.Style.FILL
        p.color = l.color
        lines(p)
        if (!l.shadow || l.shadowOpacity == 0) return Sprite(l, shape, k, boxW, boxH)

        // The shadow is cast by outline and letters together, as one shape.
        val out = Bitmap.createBitmap(shape.width, shape.height, Bitmap.Config.ARGB_8888)
        val oc = Canvas(out)
        val half = if (l.shadowSoftness >= 8) 2 else 1
        val small = if (half == 1) shape else Bitmap.createScaledBitmap(shape, max(1, shape.width / 2), max(1, shape.height / 2), true)
        val blur = Paint()
        if (l.shadowSoftness > 0) blur.maskFilter = BlurMaskFilter(l.shadowSoftness * k / half, BlurMaskFilter.Blur.NORMAL)
        val off = IntArray(2)
        val cast = small.extractAlpha(blur, off)
        val a = Math.toRadians((l.shadowAngle - l.rotation).toDouble())
        val dx = cos(a).toFloat() * l.shadowDistance * k; val dy = sin(a).toFloat() * l.shadowDistance * k
        smooth.color = alpha(l.shadowColor, l.shadowOpacity)
        val left = off[0] * half + dx; val top = off[1] * half + dy
        oc.drawBitmap(cast, null, RectF(left, top, left + cast.width * half, top + cast.height * half), smooth)
        smooth.color = Color.BLACK
        oc.drawBitmap(shape, 0f, 0f, null)
        return Sprite(l, out, k, boxW, boxH)
    }

    companion object {
        private const val MAX_SPRITE = 2800f

        fun coverScale(w: Int, h: Int) = max(THUMB_W / w.toFloat(), THUMB_H / h.toFloat())

        /** Keeps the photo covering the whole thumbnail. */
        fun clampPan(b: Background, size: Pair<Int, Int>): Background {
            val s = coverScale(size.first, size.second) * b.zoom
            val mx = max(0f, (size.first * s - THUMB_W) / 2); val my = max(0f, (size.second * s - THUMB_H) / 2)
            return b.copy(panX = b.panX.coerceIn(-mx, mx), panY = b.panY.coerceIn(-my, my))
        }

        fun alpha(color: Int, percent: Int) =
            Color.argb((percent * 255 / 100f).roundToInt().coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))

        /** Three box blurs in a row look like a true Gaussian blur. */
        fun boxBlur(bmp: Bitmap, r: Int) {
            val w = bmp.width; val h = bmp.height
            val a = IntArray(w * h); val b = IntArray(w * h)
            bmp.getPixels(a, 0, w, 0, 0, w, h)
            repeat(3) { pass(a, b, w, h, r); pass(b, a, h, w, r) }
            bmp.setPixels(a, 0, w, 0, 0, w, h)
        }

        /** Blurs every row of [src] and writes it to [dst] turned on its side. */
        private fun pass(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int) {
            val n = 2 * r + 1
            for (y in 0 until h) {
                val row = y * w
                var sr = 0; var sg = 0; var sb = 0
                for (i in -r..r) {
                    val p = src[row + i.coerceIn(0, w - 1)]
                    sr += p shr 16 and 255; sg += p shr 8 and 255; sb += p and 255
                }
                for (x in 0 until w) {
                    dst[x * h + y] = (255 shl 24) or ((sr / n) shl 16) or ((sg / n) shl 8) or (sb / n)
                    val add = src[row + minOf(x + r + 1, w - 1)]; val sub = src[row + maxOf(x - r, 0)]
                    sr += (add shr 16 and 255) - (sub shr 16 and 255)
                    sg += (add shr 8 and 255) - (sub shr 8 and 255)
                    sb += (add and 255) - (sub and 255)
                }
            }
        }
    }
}
