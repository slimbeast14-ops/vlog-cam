package com.vlogcam.thumbs

import android.app.Dialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Shader
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputFilter
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import java.util.concurrent.Executors

val SWATCHES: List<Int> = listOf(
    "#FFFFFF", "#000000", "#FFD21F", "#FF8A00", "#F5331E", "#FF3D9A", "#8B3DFF", "#245EDB",
    "#D9DEE8", "#5E6A80", "#FFF59D", "#7A1A08", "#00E5FF", "#1FA37A", "#3FD12E", "#0B1E5B",
).map(Color::parseColor)

/** XP's "Edit Colors" window: a color field, a hue bar and a hex code. */
fun colorDialog(xp: Xp, start: Int, onOk: (Int) -> Unit): Dialog = xp.dialog("Edit Colors") { d ->
    val ctx = xp.ctx
    val hsv = FloatArray(3).also { Color.colorToHSV(start, it) }
    val chip = View(ctx)
    val hex = EditText(ctx)
    var typing = false
    val field = ColorField(ctx, hsv)
    val hue = SeekBar(ctx)
    fun show() {
        val c = Color.HSVToColor(hsv)
        chip.background = xp.box(c, edge = Xp.FIELD_EDGE)
        if (!typing) hex.setText(String.format("%06X", c and 0xFFFFFF))
        field.invalidate()
    }
    field.onChange = { hex.clearFocus(); show() }
    val pad = xp.dp(13)
    hue.apply {
        max = 359; progress = hsv[0].toInt(); background = null; splitTrack = false
        contentDescription = "Hue"
        setPadding(pad, xp.dp(6), pad, xp.dp(6))
        progressDrawable = android.graphics.drawable.GradientDrawable(
            android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
            (0..6).map { Color.HSVToColor(floatArrayOf(it * 60f % 360, 1f, 1f)) }.toIntArray()).apply { setSize(-1, xp.dp(18)) }
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) { if (fromUser) { hsv[0] = p.toFloat(); hex.clearFocus(); show() } }
            override fun onStartTrackingTouch(s: SeekBar) {}
            override fun onStopTrackingTouch(s: SeekBar) {}
        })
    }
    hex.apply {
        background = xp.field(); typeface = xp.font; textSize = 15f; isSingleLine = true
        setTextColor(Xp.INK); setPadding(xp.dp(8), 0, xp.dp(8), 0)
        contentDescription = "Hex color code"
        inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        filters = arrayOf(InputFilter { s, a, b, _, _, _ -> s.subSequence(a, b).filter { it in "0123456789abcdefABCDEF" } }, InputFilter.LengthFilter(6))
        addTextChangedListener(onText { t ->
            if (hex.hasFocus() && t.length == 6) {
                Color.colorToHSV(Color.parseColor("#$t"), hsv)
                typing = true; hue.progress = hsv[0].toInt(); show(); typing = false
            }
        })
    }
    with(xp) {
        addView(field, LinearLayout.LayoutParams(-1, dp(190)))
        addView(hue, LinearLayout.LayoutParams(-1, dp(40)).apply { topMargin = dp(8) })
        addView(LinearLayout(ctx).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(chip, LinearLayout.LayoutParams(dp(64), dp(42)))
            addView(label("Code  #"), LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(14); marginEnd = dp(4) })
            addView(hex, LinearLayout.LayoutParams(0, dp(42), 1f))
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        put(row(button("OK", primary = true) { d.dismiss(); onOk(Color.HSVToColor(hsv)) }, button("Cancel") { d.cancel() }, weights = true), 14)
    }
    show()
}

fun onText(f: (String) -> Unit) = object : TextWatcher {
    override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
    override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
    override fun afterTextChanged(s: Editable) = f(s.toString())
}

private class ColorField(ctx: Context, private val hsv: FloatArray) : View(ctx) {
    var onChange: () -> Unit = {}
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    init { contentDescription = "Color strength and brightness" }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat(); val s = resources.displayMetrics.density
        p.style = Paint.Style.FILL
        p.shader = LinearGradient(0f, 0f, w, 0f, Color.WHITE, Color.HSVToColor(floatArrayOf(hsv[0], 1f, 1f)), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, h, p)
        p.shader = LinearGradient(0f, 0f, 0f, h, Color.TRANSPARENT, Color.BLACK, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, h, p); p.shader = null
        val x = hsv[1] * w; val y = (1 - hsv[2]) * h
        p.style = Paint.Style.STROKE
        p.strokeWidth = 4 * s; p.color = Color.BLACK; c.drawCircle(x, y, 9 * s, p)
        p.strokeWidth = 2 * s; p.color = Color.WHITE; c.drawCircle(x, y, 9 * s, p)
    }

    @android.annotation.SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        parent.requestDisallowInterceptTouchEvent(true)
        hsv[1] = (e.x / width).coerceIn(0f, 1f); hsv[2] = 1 - (e.y / height).coerceIn(0f, 1f)
        onChange()
        return true
    }
}

/** Shows the thumbnail the way people meet it: small, in a list, with the length on top. */
fun previewDialog(xp: Xp, bmp: Bitmap): Dialog = xp.dialog("Preview") { d ->
    val ctx = xp.ctx
    fun thumb(w: Int, h: Int) = FrameLayout(ctx).apply {
        addView(ImageView(ctx).apply { setImageBitmap(bmp); scaleType = ImageView.ScaleType.FIT_XY; contentDescription = "Your thumbnail" }, FrameLayout.LayoutParams(-1, -1))
        addView(xp.label("12:34", 11f, color = Color.WHITE).apply {
            background = xp.box(Color.parseColor("#CC000000"), radius = 4f); setPadding(xp.dp(4), xp.dp(2), xp.dp(4), xp.dp(2))
        }, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END).apply { setMargins(0, 0, xp.dp(5), xp.dp(5)) })
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, o: Outline) = o.setRoundRect(0, 0, v.width, v.height, xp.dp(8).toFloat())
        }
        clipToOutline = true
        layoutParams = LinearLayout.LayoutParams(w, h)
    }
    fun bar(w: Int) = View(ctx).apply { background = xp.box(Color.parseColor("#D9DCE2"), radius = 3f); layoutParams = LinearLayout.LayoutParams(w, xp.dp(10)).apply { topMargin = xp.dp(7) } }
    with(xp) {
        val page = column(10).apply { background = field() }
        val wide = ctx.resources.displayMetrics.widthPixels - dp(20 + 6 + 24 + 20)
        page.put(label("In the home feed", 12f))
        page.addView(thumb(wide, wide * 9 / 16).apply { (layoutParams as LinearLayout.LayoutParams).topMargin = dp(6) })
        listOf("Next to another video" to 160, "In search on a small phone" to 120).forEach { (name, w) ->
            page.put(label(name, 12f), 14)
            page.addView(LinearLayout(ctx).apply {
                addView(thumb(dp(w), dp(w) * 9 / 16))
                addView(column().apply { addView(bar(dp(120))); addView(bar(dp(90))); addView(bar(dp(60))) },
                    LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(10) })
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        }
        put(page)
        put(label("The video length covers the bottom right corner, so keep words out of it.", 12f).apply { setLineSpacing(dp(2).toFloat(), 1f) }, 10)
        put(button("OK", primary = true) { d.dismiss() }, 10)
    }
}

/** Picks one frame out of a video. */
class FrameDialog(private val xp: Xp, private val uri: Uri, private val onFrame: (Bitmap) -> Unit) {
    private val work = Executors.newSingleThreadExecutor()
    private val ui = Handler(Looper.getMainLooper())
    private val video = MediaMetadataRetriever()
    private val image = ImageView(xp.ctx)
    private val status = xp.label("Opening the video…", 12f)
    private var length = 0L // milliseconds
    private var at = 0L
    private var ticket = 0
    private lateinit var use: View
    private lateinit var bar: SeekBar

    private val dialog = xp.dialog("Choose a Frame") { d ->
        image.setBackgroundColor(Color.BLACK); image.contentDescription = "Video frame"
        addView(image, LinearLayout.LayoutParams(-1, xp.dp(220)))
        with(xp) {
            val s = slider("Drag to find the moment", 0, 1000, 0, onStop = { show(exact = true) }) { at = length * it / 1000; show(exact = false) }
            bar = s.getChildAt(1) as SeekBar
            ((s.getChildAt(0) as LinearLayout).getChildAt(1)).visibility = View.GONE
            put(s, 10)
            put(status, 2)
            put(row(button("−1 s") { step(-1000) }, button("−0.1") { step(-100) }, button("+0.1") { step(100) }, button("+1 s") { step(1000) }, weights = true), 8)
            use = button("Use this frame", primary = true) { finish() }.apply { isEnabled = false }
            put(row(use, button("Cancel") { d.cancel() }, weights = true), 12)
        }
    }

    fun open() {
        dialog.setOnDismissListener { ticket++; work.execute { video.release() }; work.shutdown() }
        dialog.show()
        work.execute {
            val ms = try {
                video.setDataSource(xp.ctx, uri)
                video.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            } catch (e: Exception) { -1L }
            ui.post {
                if (ms < 0) status.text = "This video can't be opened. Try another one."
                else { length = ms; at = ms / 10; bar.progress = 100; show(exact = true) }
            }
        }
    }

    private fun step(ms: Long) {
        if (length == 0L) return
        at = (at + ms).coerceIn(0, length); bar.progress = (at * 1000 / length).toInt(); show(exact = true)
    }

    /** Dragging shows the nearest quick frame; letting go shows the exact one. */
    private fun show(exact: Boolean) {
        val mine = ++ticket; val time = at
        status.text = clock(time) + " of " + clock(length)
        work.execute {
            if (mine != ticket) return@execute
            val f = frame(time, exact, 960)
            ui.post {
                if (mine != ticket) return@post
                if (f != null) { image.setImageBitmap(f); use.isEnabled = true }
                else if (exact) status.text = "There is no picture at this moment. Try another one."
            }
        }
    }

    private fun finish() {
        use.isEnabled = false; status.text = "Getting the frame…"
        val time = at; val mine = ++ticket
        work.execute {
            val f = frame(time, true, Store.MAX_PHOTO.toInt())
            ui.post {
                if (mine != ticket) return@post
                if (f == null) { status.text = "There is no picture at this moment. Try another one." }
                else { dialog.dismiss(); onFrame(f) }
            }
        }
    }

    private fun frame(ms: Long, exact: Boolean, size: Int): Bitmap? = try {
        video.getScaledFrameAtTime(ms * 1000,
            if (exact) MediaMetadataRetriever.OPTION_CLOSEST else MediaMetadataRetriever.OPTION_CLOSEST_SYNC, size, size)
    } catch (e: Exception) { null }

    private fun clock(ms: Long) = String.format("%d:%02d.%d", ms / 60000, ms / 1000 % 60, ms / 100 % 10)
}
