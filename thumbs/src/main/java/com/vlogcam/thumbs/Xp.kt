package com.vlogcam.thumbs

import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView

/** The Windows XP look, in the same colors as the Style Brief Builder web app. */
class Xp(val ctx: Context) {
    companion object {
        val BLUE = Color.parseColor("#245EDB")
        val BLUE_LIGHT = Color.parseColor("#3A93FF")
        val BLUE_DARK = Color.parseColor("#1A4EC2")
        val FACE = Color.parseColor("#ECE9D8")
        val INK = Color.parseColor("#1A1A1A")
        val EDGE = Color.parseColor("#003C74")
        val FIELD_EDGE = Color.parseColor("#7F9DB9")
        val SELECT = Color.parseColor("#316AC5")
        private val TAB_TOP = Color.parseColor("#E68B2C")
        private val LINE = Color.parseColor("#919B9C")
        private val down = GradientDrawable.Orientation.TOP_BOTTOM
    }

    private val density = ctx.resources.displayMetrics.density
    fun dp(v: Float) = (v * density + 0.5f).toInt()
    fun dp(v: Int) = dp(v.toFloat())

    val font: Typeface = Typeface.createFromAsset(ctx.assets, "ui/DejaVuSansCondensed.ttf")
    val bold: Typeface = Typeface.createFromAsset(ctx.assets, "ui/DejaVuSansCondensed-Bold.ttf")

    // ---- drawables ----

    fun box(vararg colors: Int, edge: Int? = null, radius: Float = 0f, edgeWidth: Float = 1f) = GradientDrawable().apply {
        orientation = down
        setColors(if (colors.size == 1) intArrayOf(colors[0], colors[0]) else colors)
        cornerRadius = radius * density
        if (edge != null) setStroke(maxOf(1, dp(edgeWidth)), edge)
    }

    private fun states(normal: Drawable, pressed: Drawable, on: Drawable? = null, off: Drawable? = null) = StateListDrawable().apply {
        off?.let { addState(intArrayOf(-android.R.attr.state_enabled), it) }
        addState(intArrayOf(android.R.attr.state_pressed), pressed)
        on?.let { addState(intArrayOf(android.R.attr.state_selected), it) }
        addState(intArrayOf(), normal)
    }

    private fun buttonBg() = states(
        normal = box(Color.WHITE, Color.parseColor("#F3F1E6"), Color.parseColor("#DBD6C6"), edge = EDGE, radius = 3f),
        pressed = box(Color.parseColor("#D6D0C0"), Color.parseColor("#ECE9D8"), edge = EDGE, radius = 3f),
        on = box(BLUE_LIGHT, BLUE, BLUE_DARK, edge = Color.parseColor("#0A2F8A"), radius = 3f),
        off = box(Color.parseColor("#F5F4EA"), edge = Color.parseColor("#C9C7BA"), radius = 3f),
    )

    fun field() = box(Color.WHITE, edge = FIELD_EDGE)

    // ---- small parts ----

    fun label(s: String, size: Float = 13f, b: Boolean = false, color: Int = INK) = TextView(ctx).apply {
        text = s; textSize = size; typeface = if (b) bold else font; setTextColor(color); includeFontPadding = false
    }

    fun button(s: String, icon: Int? = null, primary: Boolean = false, onClick: (View) -> Unit) = label(s, b = primary).apply {
        background = buttonBg()
        setTextColor(ColorStateList(
            arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf(android.R.attr.state_selected), intArrayOf()),
            intArrayOf(Color.parseColor("#A1A192"), Color.WHITE, INK)))
        gravity = Gravity.CENTER
        minHeight = dp(42); setPadding(dp(10), dp(4), dp(10), dp(4))
        if (icon != null) {
            val d = ctx.getDrawable(icon)!!.mutate(); d.setBounds(0, 0, dp(20), dp(20))
            setCompoundDrawablesRelative(d, null, null, null); compoundDrawablePadding = dp(6)
        }
        asButton(onClick)
    }

    /** Toolbar button: a picture with a small caption, flat until it is pressed. */
    fun tool(caption: String, icon: Int, onClick: (View) -> Unit) = label(caption, 11f).apply {
        val d = ctx.getDrawable(icon)!!.mutate(); d.setBounds(0, 0, dp(22), dp(22))
        setCompoundDrawables(null, d, null, null); compoundDrawablePadding = dp(1)
        gravity = Gravity.CENTER
        background = states(ColorDrawable(Color.TRANSPARENT), box(Color.parseColor("#C1D2EE"), edge = SELECT, radius = 3f))
        setPadding(0, dp(4), 0, dp(4))
        asButton(onClick)
    }

    private fun View.asButton(onClick: (View) -> Unit) {
        isClickable = true; isFocusable = true
        accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: android.view.accessibility.AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = "android.widget.Button"
            }
        }
        setOnClickListener(onClick)
    }

    fun row(vararg views: View, weights: Boolean = false, gap: Int = 6) = LinearLayout(ctx).apply {
        gravity = Gravity.CENTER_VERTICAL
        views.forEachIndexed { i, v ->
            addView(v, LinearLayout.LayoutParams(if (weights) 0 else -2, -2, if (weights) 1f else 0f).apply { if (i > 0) marginStart = dp(gap) })
        }
    }

    fun column(pad: Int = 0) = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(pad), dp(pad), dp(pad), dp(pad))
    }

    fun LinearLayout.put(v: View, top: Int = 0) =
        addView(v, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(top) })

    fun checkbox(s: String, checked: Boolean, onChange: (Boolean) -> Unit) = CheckBox(ctx).apply {
        text = s; textSize = 13f; typeface = font; setTextColor(INK)
        buttonDrawable = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_checked), CheckMark(true))
            addState(intArrayOf(), CheckMark(false))
        }
        background = null
        minHeight = dp(42); setPadding(dp(8), 0, 0, 0)
        isChecked = checked
        setOnCheckedChangeListener { _, on -> onChange(on) }
    }

    /** A label, the current value, and an XP trackbar below them. */
    fun slider(
        name: String, min: Int, max: Int, value: Int, unit: String = "",
        onStop: () -> Unit, onChange: (Int) -> Unit,
    ): LinearLayout {
        val shown = label("$value$unit", b = true)
        val bar = SeekBar(ctx).apply {
            this.min = min; this.max = max; progress = value
            contentDescription = name
            background = null; splitTrack = false
            progressDrawable = Groove(); thumb = Thumb(); thumbOffset = 0
            setPadding(dp(2), dp(4), dp(2), dp(4)); minimumHeight = dp(34)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) {
                    shown.text = "$p$unit"
                    if (fromUser) onChange(p)
                }
                override fun onStartTrackingTouch(s: SeekBar) {}
                override fun onStopTrackingTouch(s: SeekBar) = onStop()
            })
        }
        return column().apply {
            addView(LinearLayout(ctx).apply {
                addView(label(name), LinearLayout.LayoutParams(0, -2, 1f)); addView(shown)
            })
            addView(bar, LinearLayout.LayoutParams(-1, dp(34)))
        }
    }

    /** XP group box: a rounded line with its title sitting on it. */
    fun group(title: String, content: View) = FrameLayout(ctx).apply {
        addView(content.apply { setPadding(dp(10), dp(14), dp(10), dp(10)); background = box(Color.TRANSPARENT, edge = Color.parseColor("#D0D0BF"), radius = 4f) },
            FrameLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        addView(label(title, color = Color.parseColor("#0046D5")).apply { setBackgroundColor(Color.parseColor("#FBFBF8")); setPadding(dp(4), 0, dp(4), 0) },
            FrameLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
    }

    fun tab(name: String, active: Boolean, onClick: () -> Unit) = label(name, 12.5f).apply {
        gravity = Gravity.CENTER; maxLines = 1
        background = TabShape(active)
        isSelected = active
        asButton { onClick() }
    }

    // ---- windows ----

    /** One of the three square buttons on the right of a title bar. */
    private fun titleButton(kind: Int, desc: String, onClick: () -> Unit) = View(ctx).apply {
        background = InsetDrawable(TitleGlyph(kind), dp(3))
        contentDescription = desc
        asButton { onClick() }
    }

    class Win(val frame: LinearLayout, val title: TextView, val titleBar: View, val body: LinearLayout)

    fun window(title: String, onMin: (() -> Unit)? = null, onMax: (() -> Unit)? = null, onClose: (() -> Unit)? = null): Win {
        val t = label(title, 14f, b = true, color = Color.WHITE).apply {
            setShadowLayer(1f, density, density, Color.parseColor("#0A246A"))
            isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END
        }
        val bar = LinearLayout(ctx).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), 0, dp(1), 0)
            background = GradientDrawable(down, intArrayOf(BLUE_LIGHT, BLUE, BLUE, BLUE_DARK)).apply {
                val r = 7 * density; cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
            }
            addView(t, LinearLayout.LayoutParams(0, -2, 1f))
            val size = LinearLayout.LayoutParams(dp(32), dp(32))
            onMin?.let { addView(titleButton(0, "Minimize", it), size) }
            onMax?.let { addView(titleButton(1, "Maximize", it), size) }
            onClose?.let { addView(titleButton(2, "Close", it), size) }
        }
        val body = column().apply { setBackgroundColor(FACE) }
        val frame = column().apply {
            background = GradientDrawable().apply {
                setColor(BLUE); val r = 8 * density; cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
            }
            setPadding(dp(3), dp(1), dp(3), dp(3)); elevation = dp(6).toFloat()
            addView(bar, LinearLayout.LayoutParams(-1, dp(33)))
            addView(body, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        return Win(frame, t, bar, body)
    }

    /** A dialog in an XP window. [build] fills the body and can close it. */
    fun dialog(title: String, scroll: Boolean = true, build: LinearLayout.(Dialog) -> Unit): Dialog {
        val d = Dialog(ctx)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val w = window(title, onClose = { d.cancel() })
        val content = column(12)
        content.isFocusableInTouchMode = true // so a text box does not open the keyboard by itself
        content.build(d)
        w.body.addView(if (scroll) ScrollView(ctx).apply { addView(content) } else content)
        w.body.layoutParams = LinearLayout.LayoutParams(-1, -2)
        d.setContentView(w.frame, ViewGroup.LayoutParams(-1, -2))
        d.window?.apply {
            setBackgroundDrawable(InsetDrawable(ColorDrawable(Color.TRANSPARENT), dp(10)))
            setLayout(-1, -2)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        return d
    }

    fun message(title: String, text: String, vararg buttons: Pair<String, () -> Unit>): Dialog = dialog(title) { d ->
        put(label(text, 14f).apply { setLineSpacing(dp(3).toFloat(), 1f) })
        val all = if (buttons.isEmpty()) arrayOf("OK" to {}) else buttons
        put(row(*all.map { (name, action) -> button(name) { d.dismiss(); action() } }.toTypedArray(), weights = true), 16)
    }.also { it.show() }

    // ---- custom drawing ----

    private abstract class Shape : Drawable() {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(f: ColorFilter?) {}
        @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    private inner class Groove : Shape() {
        override fun draw(c: Canvas) {
            val b = bounds; val y = b.exactCenterY(); val h = 2 * density
            p.style = Paint.Style.FILL; p.color = Color.parseColor("#F4F3EE")
            c.drawRect(b.left.toFloat(), y - h, b.right.toFloat(), y + h, p)
            p.style = Paint.Style.STROKE; p.strokeWidth = density; p.color = Color.parseColor("#9D9C99")
            c.drawRect(b.left.toFloat(), y - h, b.right.toFloat(), y + h, p)
        }
    }

    private inner class Thumb : Shape() {
        override fun getIntrinsicWidth() = dp(16)
        override fun getIntrinsicHeight() = dp(26)
        override fun draw(c: Canvas) {
            val b = bounds; val s = density
            val l = b.left + s; val r = b.right - s; val t = b.top + s; val bot = b.bottom - s; val shoulder = bot - 7 * s
            val path = Path().apply { moveTo(l, t); lineTo(r, t); lineTo(r, shoulder); lineTo(b.exactCenterX(), bot); lineTo(l, shoulder); close() }
            p.style = Paint.Style.FILL; p.color = Color.parseColor("#F7F6F1"); c.drawPath(path, p)
            p.color = Color.parseColor("#3DB838"); c.drawRect(l, t, r, t + 3.5f * s, p)
            p.style = Paint.Style.STROKE; p.strokeWidth = s; p.color = Color.parseColor("#778892"); p.strokeJoin = Paint.Join.ROUND
            c.drawPath(path, p)
        }
    }

    private inner class CheckMark(val on: Boolean) : Shape() {
        override fun getIntrinsicWidth() = dp(20)
        override fun getIntrinsicHeight() = dp(20)
        override fun draw(c: Canvas) {
            val s = density; val x = bounds.left + 1.5f * s; val y = bounds.top + 1.5f * s; val e = 17 * s
            p.style = Paint.Style.FILL; p.shader = LinearGradient(x, y, x + e, y + e, Color.parseColor("#DCDCD7"), Color.WHITE, Shader.TileMode.CLAMP)
            c.drawRect(x, y, x + e, y + e, p); p.shader = null
            p.style = Paint.Style.STROKE; p.strokeWidth = s; p.color = Color.parseColor("#1C5180"); c.drawRect(x, y, x + e, y + e, p)
            if (on) {
                p.strokeWidth = 3 * s; p.color = Color.parseColor("#21A121")
                c.drawPath(Path().apply { moveTo(x + 4 * s, y + 8.5f * s); lineTo(x + 7.3f * s, y + 12 * s); lineTo(x + 13 * s, y + 4.5f * s) }, p)
            }
        }
    }

    private inner class TabShape(val active: Boolean) : Shape() {
        override fun draw(c: Canvas) {
            val b = bounds; val s = density; val r = 4 * s
            val t = b.top + if (active) s else 4 * s
            val l = b.left + 0.5f * s; val rr = b.right - 0.5f * s; val bot = b.bottom.toFloat()
            val path = Path().apply { addRoundRect(l, t, rr, bot + r, floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f), Path.Direction.CW) }
            c.save(); c.clipRect(b)
            p.style = Paint.Style.FILL
            p.shader = if (active) null else LinearGradient(0f, t, 0f, bot, Color.WHITE, Color.parseColor("#E6E3D3"), Shader.TileMode.CLAMP)
            p.color = Color.parseColor("#FBFBF8"); c.drawPath(path, p); p.shader = null
            p.style = Paint.Style.STROKE; p.strokeWidth = s; p.color = LINE; c.drawPath(path, p)
            if (active) {
                p.style = Paint.Style.FILL; p.color = TAB_TOP
                c.save(); c.clipPath(path); c.drawRect(l, t, rr, t + 3 * s, p); c.restore()
            } else c.drawLine(b.left.toFloat(), bot - s / 2, b.right.toFloat(), bot - s / 2, p)
            c.restore()
        }
    }

    private inner class TitleGlyph(val kind: Int) : Shape() {
        override fun isStateful() = true
        override fun onStateChange(state: IntArray): Boolean { invalidateSelf(); return true }
        override fun draw(c: Canvas) {
            val b = bounds; val s = density; val r = 3 * s
            val pressed = android.R.attr.state_pressed in state
            val cols = if (kind == 2) listOf("#E8785A", "#C8391B") else listOf("#4D8EF5", "#1F50C8")
            p.style = Paint.Style.FILL
            p.shader = LinearGradient(0f, b.top.toFloat(), 0f, b.bottom.toFloat(), Color.parseColor(cols[if (pressed) 1 else 0]), Color.parseColor(cols[1]), Shader.TileMode.CLAMP)
            val h = s / 2
            c.drawRoundRect(b.left + h, b.top + h, b.right - h, b.bottom - h, r, r, p); p.shader = null
            p.style = Paint.Style.STROKE; p.strokeWidth = s; p.color = Color.WHITE
            c.drawRoundRect(b.left + h, b.top + h, b.right - h, b.bottom - h, r, r, p)
            val m = 7.5f * s; val l = b.left + m; val t = b.top + m; val rr = b.right - m; val bot = b.bottom - m
            when (kind) {
                0 -> { p.strokeWidth = 3 * s; c.drawLine(l, bot, l + 7 * s, bot, p) }
                1 -> { p.strokeWidth = 1.5f * s; c.drawRect(l, t, rr, bot, p); p.strokeWidth = 3 * s; c.drawLine(l, t + s, rr, t + s, p) }
                else -> { p.strokeWidth = 2.5f * s; p.strokeCap = Paint.Cap.ROUND; c.drawLine(l, t, rr, bot, p); c.drawLine(rr, t, l, bot, p) }
            }
        }
    }

    /** Blue sky over a green hill. */
    fun desktop(): Drawable = object : Shape() {
        override fun draw(c: Canvas) {
            val w = bounds.width().toFloat(); val h = bounds.height().toFloat()
            p.shader = LinearGradient(0f, 0f, 0f, h, intArrayOf(Color.parseColor("#2F7DE0"), Color.parseColor("#8CC4F5"), Color.parseColor("#CFE8FB")), floatArrayOf(0f, 0.7f, 1f), Shader.TileMode.CLAMP)
            c.drawRect(0f, 0f, w, h, p)
            p.shader = LinearGradient(0f, h * 0.78f, 0f, h, Color.parseColor("#6CBF4E"), Color.parseColor("#3F8F2E"), Shader.TileMode.CLAMP)
            c.drawOval(-w * 0.6f, h * 0.8f, w * 1.3f, h * 1.3f, p)
            p.shader = null
        }
    }

    // ---- taskbar ----

    fun startButton(onClick: (View) -> Unit) = TextView(ctx).apply {
        text = "start"; textSize = 19f; setTypeface(bold, Typeface.BOLD_ITALIC); setTextColor(Color.WHITE)
        setShadowLayer(2f, density, density, Color.BLACK); includeFontPadding = false
        gravity = Gravity.CENTER; setPadding(dp(14), 0, dp(20), dp(2))
        fun shape(vararg c: String) = GradientDrawable(down, c.map { Color.parseColor(it) }.toIntArray()).apply {
            val r = 14 * density; cornerRadii = floatArrayOf(0f, 0f, r, r, r, r, 0f, 0f)
        }
        background = states(shape("#6FD45A", "#3C9A2A", "#3C9A2A", "#2F8420"), shape("#2F8420", "#3C9A2A"))
        asButton(onClick)
    }

    fun taskButton(s: String, active: Boolean, onClick: () -> Unit) = label(s, 12.5f, b = active, color = Color.WHITE).apply {
        isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END; maxWidth = dp(130); minWidth = dp(64)
        gravity = Gravity.CENTER; setPadding(dp(10), 0, dp(10), 0)
        background = if (active) box(Color.parseColor("#1A3F9A"), Color.parseColor("#1F4CC0"), edge = Color.parseColor("#0A2F8A"), radius = 3f)
        else states(box(Color.parseColor("#5A97F5"), Color.parseColor("#3A7BE8"), Color.parseColor("#2A5FC9"), edge = Color.parseColor("#0A2F8A"), radius = 3f), box(Color.parseColor("#1A3F9A"), radius = 3f))
        isSelected = active
        asButton { onClick() }
    }

    fun taskbarBg() = GradientDrawable(down, intArrayOf(Color.parseColor("#3168D5"), BLUE, BLUE, Color.parseColor("#1D4FC4")))

    fun menuItem(s: String, icon: Int, onClick: () -> Unit) = label(s, 14f).apply {
        val d = ctx.getDrawable(icon)!!.mutate(); d.setBounds(0, 0, dp(24), dp(24))
        setCompoundDrawablesRelative(d, null, null, null); compoundDrawablePadding = dp(12)
        gravity = Gravity.CENTER_VERTICAL; setPadding(dp(12), 0, dp(16), 0); minHeight = dp(46)
        setTextColor(ColorStateList(arrayOf(intArrayOf(android.R.attr.state_pressed), intArrayOf()), intArrayOf(Color.WHITE, INK)))
        background = states(ColorDrawable(Color.TRANSPARENT), ColorDrawable(SELECT))
        asButton { onClick() }
    }
}
