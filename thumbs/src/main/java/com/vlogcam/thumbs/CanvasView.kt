package com.vlogcam.thumbs

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

/**
 * The thumbnail you touch. One finger moves, two fingers resize and turn, the corner
 * handle does the same with one finger. With the background selected, the photo moves.
 */
@SuppressLint("ViewConstructor")
class CanvasView(ctx: Context, private val renderer: Renderer, private val host: Host) : View(ctx) {

    interface Host {
        val doc: Doc
        val selected: Int? // null means the background
        fun select(id: Int?)
        fun edit(key: String?, change: (Doc) -> Doc)
        fun seal()
        fun editText()
    }

    private val density = resources.displayMetrics.density
    private val k get() = min(width / THUMB_W.toFloat(), height / THUMB_H.toFloat())
    private val left get() = (width - THUMB_W * k) / 2
    private val top get() = (height - THUMB_H * k) / 2

    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG)

    /** While set, touching the thumbnail picks a color instead of moving things. */
    private var onPick: ((Int) -> Unit)? = null
    private var pickFrom: Bitmap? = null
    private var pickX = 0f
    private var pickY = 0f
    private var picking = false

    val isPicking get() = onPick != null

    fun startPicking(onPicked: (Int) -> Unit) {
        pickFrom = renderer.compose(host.doc); onPick = onPicked; picking = false
        invalidate()
    }

    fun stopPicking() { onPick = null; pickFrom = null; picking = false; invalidate() }

    override fun onMeasure(wSpec: Int, hSpec: Int) {
        val w = MeasureSpec.getSize(wSpec)
        val ideal = w * THUMB_H / THUMB_W
        setMeasuredDimension(w, resolveSize(ideal, hSpec))
    }

    override fun onDraw(c: Canvas) {
        c.save()
        c.translate(left, top); c.scale(k, k)
        renderer.draw(c, host.doc)
        if (onPick == null) host.doc.layer(host.selected)?.let { drawSelection(c, it) }
        if (picking) drawPicker(c)
        c.restore()
    }

    private fun drawSelection(c: Canvas, l: TextLayer) {
        val (w, h) = renderer.box(l)
        val px = density / k // one dp, in thumbnail pixels
        if (guideX) guide(c, THUMB_W / 2f, 0f, THUMB_W / 2f, THUMB_H.toFloat(), px)
        if (guideY) guide(c, 0f, THUMB_H / 2f, THUMB_W.toFloat(), THUMB_H / 2f, px)
        c.save(); c.translate(l.x, l.y); c.rotate(l.rotation)
        line.pathEffect = null; line.strokeWidth = 2.5f * px; line.color = Color.WHITE
        c.drawRect(-w / 2, -h / 2, w / 2, h / 2, line)
        line.pathEffect = DashPathEffect(floatArrayOf(5 * px, 4 * px), 0f); line.strokeWidth = 1.5f * px; line.color = Xp.BLUE
        c.drawRect(-w / 2, -h / 2, w / 2, h / 2, line)
        line.pathEffect = null
        c.restore()
        val (hx, hy) = handle(l)
        dot.color = Color.WHITE; c.drawCircle(hx, hy, 8 * px, dot)
        dot.color = Xp.BLUE; c.drawCircle(hx, hy, 6 * px, dot)
    }

    private fun guide(c: Canvas, x0: Float, y0: Float, x1: Float, y1: Float, px: Float) {
        line.pathEffect = null; line.strokeWidth = px; line.color = Color.parseColor("#FF3DD5")
        c.drawLine(x0, y0, x1, y1, line)
    }

    /** Corner handle, kept inside the thumbnail so it can always be reached. */
    private fun handle(l: TextLayer): Pair<Float, Float> {
        val (w, h) = renderer.box(l)
        val a = Math.toRadians(l.rotation.toDouble())
        val x = l.x + (w / 2 * cos(a) - h / 2 * sin(a)).toFloat()
        val y = l.y + (w / 2 * sin(a) + h / 2 * cos(a)).toFloat()
        val m = 9 * density / k
        return x.coerceIn(m, THUMB_W - m) to y.coerceIn(m, THUMB_H - m)
    }

    private fun drawPicker(c: Canvas) {
        val px = density / k
        val r = 26 * px
        val cy = if (pickY > r * 3) pickY - r * 2 else pickY + r * 2
        val cx = pickX.coerceIn(r, THUMB_W - r)
        dot.color = Color.WHITE; c.drawCircle(cx, cy, r, dot)
        dot.color = sample(); c.drawCircle(cx, cy, r - 3 * px, dot)
        line.pathEffect = null; line.strokeWidth = 2 * px; line.color = Color.WHITE; c.drawCircle(pickX, pickY, 5 * px, line)
        line.strokeWidth = px; line.color = Color.BLACK; c.drawCircle(pickX, pickY, 6.5f * px, line)
    }

    private fun sample() = pickFrom!!.getPixel(pickX.toInt().coerceIn(0, THUMB_W - 1), pickY.toInt().coerceIn(0, THUMB_H - 1)) or (255 shl 24)

    // ---- touch ----

    private enum class Mode { NONE, MOVE, HANDLE }

    private var mode = Mode.NONE
    private var moved = false
    private var tapOnEmpty = false
    private var startLayer: TextLayer? = null
    private var startBg: Background? = null
    private var ax = 0f; private var ay = 0f // where the fingers started, in thumbnail pixels
    private var span = 0f; private var turn = 0f
    private var guideX = false; private var guideY = false

    private val taps = GestureDetector(ctx, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDoubleTapEvent(e: MotionEvent): Boolean {
            // Wait until the touch is fully handled, or the keyboard would close again.
            if (e.actionMasked == MotionEvent.ACTION_UP && !moved && hit(tx(e.x), ty(e.y)) != null) post { host.editText() }
            return true
        }
    })

    private fun tx(x: Float) = (x - left) / k
    private fun ty(y: Float) = (y - top) / k

    private fun hit(x: Float, y: Float): TextLayer? {
        val slop = 8 * density / k
        fun inside(l: TextLayer): Boolean {
            val (w, h) = renderer.box(l)
            val a = Math.toRadians(-l.rotation.toDouble()); val dx = x - l.x; val dy = y - l.y
            val lx = (dx * cos(a) - dy * sin(a)).toFloat(); val ly = (dx * sin(a) + dy * cos(a)).toFloat()
            return abs(lx) <= w / 2 + slop && abs(ly) <= h / 2 + slop
        }
        host.doc.layer(host.selected)?.let { if (inside(it)) return it }
        return host.doc.layers.lastOrNull { inside(it) }
    }

    /** Remembers finger positions, skipping [lifted], so a second finger never makes things jump. */
    private fun baseline(e: MotionEvent, lifted: Int = -1) {
        startLayer = host.doc.layer(host.selected); startBg = host.doc.background
        val p = (0 until e.pointerCount).filter { it != lifted }.take(2)
        if (p.isEmpty()) return
        ax = p.map { tx(e.getX(it)) }.average().toFloat(); ay = p.map { ty(e.getY(it)) }.average().toFloat()
        span = 0f
        if (p.size == 2) {
            val dx = tx(e.getX(p[1])) - tx(e.getX(p[0])); val dy = ty(e.getY(p[1])) - ty(e.getY(p[0]))
            span = hypot(dx, dy); turn = atan2(dy, dx)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (onPick != null) return pickTouch(e)
        taps.onTouchEvent(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent.requestDisallowInterceptTouchEvent(true)
                val x = tx(e.x); val y = ty(e.y)
                moved = false; tapOnEmpty = false; mode = Mode.MOVE
                val current = host.doc.layer(host.selected)
                val onHandle = current?.let { val (hx, hy) = handle(it); hypot(x - hx, y - hy) < 22 * density / k } ?: false
                if (onHandle) mode = Mode.HANDLE
                else {
                    val target = hit(x, y)
                    if (target == null) tapOnEmpty = true else if (target.id != host.selected) host.select(target.id)
                }
                baseline(e)
            }
            MotionEvent.ACTION_POINTER_DOWN -> { mode = Mode.MOVE; moved = true; baseline(e) }
            MotionEvent.ACTION_POINTER_UP -> baseline(e, e.actionIndex)
            MotionEvent.ACTION_MOVE -> move(e)
            MotionEvent.ACTION_UP -> {
                if (!moved && tapOnEmpty) host.select(null)
                finish()
            }
            MotionEvent.ACTION_CANCEL -> finish()
        }
        return true
    }

    private fun finish() {
        mode = Mode.NONE; guideX = false; guideY = false
        host.seal(); invalidate()
    }

    private fun move(e: MotionEvent) {
        if (mode == Mode.NONE) return
        val two = e.pointerCount >= 2 && span > 0
        val x = if (two) (tx(e.getX(0)) + tx(e.getX(1))) / 2 else tx(e.x)
        val y = if (two) (ty(e.getY(0)) + ty(e.getY(1))) / 2 else ty(e.y)
        if (!moved) {
            if (hypot(x - ax, y - ay) < 6 * density / k) return
            moved = true; ax = x; ay = y
            if (mode == Mode.HANDLE) baseline(e)
        }
        var grow = 1f; var rot = 0f
        if (two) {
            val dx = tx(e.getX(1)) - tx(e.getX(0)); val dy = ty(e.getY(1)) - ty(e.getY(0))
            grow = hypot(dx, dy) / span; rot = Math.toDegrees((atan2(dy, dx) - turn).toDouble()).toFloat()
        }
        val l = startLayer
        if (l == null) {
            val b = startBg ?: return
            val size = renderer.photoSize(b) ?: return
            if (b.fill != Fill.PHOTO) return
            val zoom = (b.zoom * grow).coerceIn(1f, 5f); val g = zoom / b.zoom
            // Grow around the fingers, not around the middle.
            val fx = ax - THUMB_W / 2f; val fy = ay - THUMB_H / 2f
            val next = b.copy(zoom = zoom, panX = fx + (b.panX - fx) * g + (x - ax), panY = fy + (b.panY - fy) * g + (y - ay))
            host.edit("drag") { it.copy(background = Renderer.clampPan(next, size)) }
            return
        }
        if (mode == Mode.HANDLE) {
            val d0 = hypot(ax - l.x, ay - l.y).coerceAtLeast(1f)
            grow = hypot(x - l.x, y - l.y) / d0
            rot = Math.toDegrees((atan2(y - l.y, x - l.x) - atan2(ay - l.y, ax - l.x)).toDouble()).toFloat()
        }
        var nx = l.x; var ny = l.y
        if (mode == Mode.MOVE) {
            nx = (l.x + x - ax).coerceIn(0f, THUMB_W.toFloat()); ny = (l.y + y - ay).coerceIn(0f, THUMB_H.toFloat())
        }
        val snap = 5 * density / k
        guideX = mode == Mode.MOVE && abs(nx - THUMB_W / 2f) < snap; if (guideX) nx = THUMB_W / 2f
        guideY = mode == Mode.MOVE && abs(ny - THUMB_H / 2f) < snap; if (guideY) ny = THUMB_H / 2f
        val next = l.copy(x = nx, y = ny, size = (l.size * grow).coerceIn(MIN_SIZE, MAX_SIZE), rotation = if (rot == 0f) l.rotation else tidyAngle(l.rotation + rot))
        host.edit("drag") { d -> d.copy(layers = d.layers.map { if (it.id == l.id) next else it }) }
    }

    private fun pickTouch(e: MotionEvent): Boolean {
        pickX = tx(e.x).coerceIn(0f, THUMB_W - 1f); pickY = ty(e.y).coerceIn(0f, THUMB_H - 1f)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> { picking = true; invalidate() }
            MotionEvent.ACTION_UP -> { val color = sample(); val done = onPick; stopPicking(); done?.invoke(color) }
            MotionEvent.ACTION_CANCEL -> { picking = false; invalidate() }
        }
        return true
    }

    companion object {
        const val MIN_SIZE = 30f
        const val MAX_SIZE = 500f

        /** -180..180, and level when it is nearly level. */
        fun tidyAngle(a: Float): Float {
            var r = a % 360f
            if (r > 180) r -= 360 else if (r < -180) r += 360
            return if (abs(r) < 3f) 0f else r
        }
    }
}
