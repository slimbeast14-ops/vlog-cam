package com.vlogcam.thumbs

import android.app.Activity
import android.app.Dialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.TextClock

import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.doOnNextLayout
import java.util.concurrent.Executors

class MainActivity : Activity(), CanvasView.Host {

    private lateinit var xp: Xp
    private lateinit var store: Store
    private lateinit var fonts: Fonts
    private lateinit var history: History
    private lateinit var renderer: Renderer
    private val work = Executors.newSingleThreadExecutor()
    private val ui = Handler(Looper.getMainLooper())

    private lateinit var canvas: CanvasView
    private lateinit var canvasWin: Xp.Win
    private lateinit var panelWin: Xp.Win
    private lateinit var toolbar: View
    private lateinit var undoBtn: View
    private lateinit var redoBtn: View
    private lateinit var tabs: LinearLayout
    private lateinit var panel: ScrollView
    private lateinit var taskbar: LinearLayout
    private lateinit var tasks: LinearLayout
    private var textField: EditText? = null
    private var typing = false
    private var textTab = "Text"
    private var bgTab = "Fill"
    private var shownTab = ""

    override val doc get() = history.doc
    override var selected: Int? = null
        private set

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        xp = Xp(this); store = Store(this); fonts = Fonts(this)
        history = History(store.load())
        renderer = Renderer(fonts::get, store::loadPhoto)
        selected = doc.layers.firstOrNull()?.id
        setContentView(buildScreen())
        refresh()
    }

    override fun onStop() {
        super.onStop()
        store.save(doc)
    }

    override fun onDestroy() {
        work.shutdown()
        super.onDestroy()
    }

    // ---- screen ----

    private fun buildScreen(): View = with(xp) {
        canvas = CanvasView(this@MainActivity, renderer, this@MainActivity)
        canvas.contentDescription = "Your thumbnail. Drag to move, pinch to resize."

        canvasWin = window("Untitled - Thumbnail Maker",
            onMin = { moveTaskToBack(true) },
            onMax = { panelWin.frame.visibility = if (panelWin.frame.visibility == View.VISIBLE) View.INVISIBLE else View.VISIBLE },
            onClose = { finish() })
        undoBtn = tool("Undo", R.drawable.ic_undo) { history.undo(); afterJump() }
        redoBtn = tool("Redo", R.drawable.ic_redo) { history.redo(); afterJump() }
        toolbar = row(
            tool("New", R.drawable.ic_new) { newThumbnail() }, undoBtn, redoBtn,
            tool("Preview", R.drawable.ic_preview) { preview() },
            tool("Save", R.drawable.ic_save) { saveToGallery() }, weights = true, gap = 0,
        ).apply { setPadding(dp(2), dp(2), dp(2), dp(2)) }
        canvasWin.body.layoutParams = LinearLayout.LayoutParams(-1, -2)
        canvasWin.body.addView(toolbar, LinearLayout.LayoutParams(-1, -2))
        canvasWin.body.addView(FrameLayout(this@MainActivity).apply {
            setBackgroundColor(Color.parseColor("#7F7F7F")); addView(canvas, FrameLayout.LayoutParams(-1, -2))
        }, LinearLayout.LayoutParams(-1, -2))

        panelWin = window("")
        tabs = LinearLayout(this@MainActivity)
        panel = ScrollView(this@MainActivity).apply { background = box(Color.parseColor("#FBFBF8")); isFillViewport = true }
        panelWin.body.setPadding(dp(4), dp(4), dp(4), dp(4))
        panelWin.body.addView(tabs, LinearLayout.LayoutParams(-1, dp(40)))
        panelWin.body.addView(panel, LinearLayout.LayoutParams(-1, 0, 1f))

        tasks = LinearLayout(this@MainActivity).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(6), 0, dp(6), 0) }
        taskbar = LinearLayout(this@MainActivity).apply {
            background = taskbarBg(); gravity = Gravity.CENTER_VERTICAL
            addView(startButton { startMenu(it) }, LinearLayout.LayoutParams(-2, -1))
            addView(HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false; isFillViewport = true; addView(tasks, FrameLayout.LayoutParams(-2, -1)) },
                LinearLayout.LayoutParams(0, -1, 1f))
            addView(TextClock(context).apply {
                typeface = font; textSize = 12f; setTextColor(Color.WHITE); gravity = Gravity.CENTER; setPadding(dp(10), 0, dp(10), 0)
                background = box(Color.parseColor("#18A0EE"), Color.parseColor("#0E7FD6"))
            }, LinearLayout.LayoutParams(-2, -1))
        }

        val root = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.VERTICAL; background = desktop()
            // Lets a tap outside the text box take the focus away from it.
            isFocusableInTouchMode = true
            val side = dp(5)
            addView(canvasWin.frame, LinearLayout.LayoutParams(-1, -2).apply { setMargins(side, dp(6), side, 0) })
            addView(panelWin.frame, LinearLayout.LayoutParams(-1, 0, 1f).apply { setMargins(side, dp(7), side, dp(7)) })
            addView(taskbar, LinearLayout.LayoutParams(-1, dp(44)))
        }
        // The screen is laid out again whenever the keyboard opens or closes.
        root.viewTreeObserver.addOnGlobalLayoutListener {
            val now = ViewCompat.getRootWindowInsets(root)?.isVisible(WindowInsetsCompat.Type.ime()) == true
            if (now != typing) {
                typing = now
                // While typing, give the space to the thumbnail and the text box.
                val show = if (now) View.GONE else View.VISIBLE
                toolbar.visibility = show; taskbar.visibility = show; panelWin.titleBar.visibility = show
                if (!now) { textField?.clearFocus(); history.seal() }
            }
        }
        root
    }

    private fun refresh(): Unit {
        if (canvas.isPicking) stopPicking()
        refreshUndo(); refreshTasks(); refreshPanel()
        canvas.invalidate()
    }

    private fun refreshUndo() {
        undoBtn.isEnabled = history.canUndo; undoBtn.alpha = if (history.canUndo) 1f else 0.35f
        redoBtn.isEnabled = history.canRedo; redoBtn.alpha = if (history.canRedo) 1f else 0.35f
    }

    private fun name(l: TextLayer) = l.shown.replace('\n', ' ').trim().ifEmpty { "Empty text" }

    private fun refreshTasks(): Unit = with(xp) {
        tasks.removeAllViews()
        fun add(v: View) = tasks.addView(v, LinearLayout.LayoutParams(-2, dp(36)).apply { marginEnd = dp(5) })
        add(taskButton("+ Text", false) { addText() })
        add(taskButton("Background", selected == null) { select(null) })
        doc.layers.forEach { l -> add(taskButton(name(l), l.id == selected) { select(l.id) }) }
        // Keep the button of the selected item in view.
        tasks.doOnNextLayout {
            tasks.post {
                (0 until tasks.childCount).map(tasks::getChildAt).firstOrNull { it.isSelected }?.let {
                    it.requestRectangleOnScreen(android.graphics.Rect(0, 0, it.width, it.height))
                }
            }
        }
    }

    private fun refreshPanel(): Unit = with(xp) {
        val layer = doc.layer(selected)
        val names = if (layer != null) listOf("Text", "Font", "Color", "Outline", "Shadow") else listOf("Fill", "Effects")
        val current = if (layer != null) textTab else bgTab
        panelWin.title.text = if (layer != null) "Text Properties" else "Background Properties"
        tabs.removeAllViews()
        names.forEach { n ->
            tabs.addView(tab(n, n == current) { history.seal(); if (layer != null) textTab = n else bgTab = n; refreshPanel() }, LinearLayout.LayoutParams(0, -1, 1f))
        }
        val scroll = if (shownTab == current) panel.scrollY else 0
        shownTab = current
        if (textField?.hasFocus() == true)
            getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(panel.windowToken, 0)
        textField = null
        val content = column(12)
        when (current) {
            "Text" -> textPanel(content, layer!!)
            "Font" -> fontPanel(content, layer!!)
            "Color" -> colorRows(content, "Text color", layer!!.color) { c -> editLayer(null) { it.copy(color = c) } }
            "Outline" -> outlinePanel(content, layer!!)
            "Shadow" -> shadowPanel(content, layer!!)
            "Fill" -> fillPanel(content)
            "Effects" -> effectsPanel(content)
        }
        panel.removeAllViews(); panel.addView(content)
        panel.post { panel.scrollTo(0, scroll) }
        Unit
    }

    // ---- editing ----

    override fun select(id: Int?) {
        if (id == selected) return
        history.seal(); selected = id; refresh()
    }

    override fun edit(key: String?, change: (Doc) -> Doc) {
        history.edit(key, change)
        refreshUndo()
        canvas.invalidate()
    }

    /** End of a touch on the thumbnail. */
    override fun seal() { history.seal(); refresh() }

    private fun editLayer(key: String?, change: (TextLayer) -> TextLayer) {
        val id = selected
        edit(key) { d -> d.copy(layers = d.layers.map { if (it.id == id) change(it) else it }) }
        if (key == null) refresh()
    }

    private fun editBg(key: String?, change: (Background) -> Background) {
        edit(key) { it.copy(background = change(it.background)) }
        if (key == null) refresh()
    }

    private fun afterJump() {
        if (doc.layer(selected) == null) selected = null
        refresh()
    }

    private fun newThumbnail() {
        edit(null) { Doc() }
        selected = doc.layers.first().id; textTab = "Text"
        refresh()
    }

    private fun addText() {
        val like = doc.layer(selected) ?: doc.layers.lastOrNull() ?: TextLayer(0, "")
        val id = doc.nextId()
        // Put it where there is room: below the middle first, then above.
        val y = listOf(0.8f, 0.2f, 0.5f).map { it * THUMB_H }.firstOrNull { y -> doc.layers.none { kotlin.math.abs(it.y - y) < 110 } } ?: (THUMB_H * 0.5f)
        edit(null) { it.copy(layers = it.layers + like.copy(id = id, text = "New text", size = 110f, x = THUMB_W / 2f, y = y, rotation = 0f)) }
        selected = id; textTab = "Text"
        refresh()
    }

    override fun editText() {
        if (selected == null) return
        if (textTab != "Text") { textTab = "Text"; refreshPanel() }
        val f = textField ?: return
        f.requestFocus(); f.setSelection(f.text.length)
        getSystemService(InputMethodManager::class.java).showSoftInput(f, InputMethodManager.SHOW_IMPLICIT)
    }

    // ---- text tabs ----

    private fun Xp.textPanel(p: LinearLayout, l: TextLayer) {
        val field = EditText(this@MainActivity).apply {
            setText(l.text); background = field(); typeface = font; textSize = 17f; setTextColor(Xp.INK)
            setPadding(dp(10), dp(9), dp(10), dp(9)); minLines = 1; maxLines = 3; gravity = Gravity.TOP
            hint = "Type your words here"; setHintTextColor(Color.parseColor("#8A8A80"))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            addTextChangedListener(onText { t -> editLayer("text") { it.copy(text = t) }; refreshTasks() })
        }
        textField = field
        p.put(field)
        val aligns = listOf("Left", "Center", "Right").mapIndexed { i, n ->
            button(n) { editLayer(null) { it.copy(align = i) } }.apply { isSelected = l.align == i }
        }
        p.put(row(*aligns.toTypedArray(), weights = true), 10)
        p.put(checkbox("ALL CAPITALS", l.caps) { on -> editLayer(null) { it.copy(caps = on) } }, 4)
        p.put(slider("Size", CanvasView.MIN_SIZE.toInt(), CanvasView.MAX_SIZE.toInt(), l.size.toInt(), onStop = history::seal) { v -> editLayer("size") { it.copy(size = v.toFloat()) } }, 6)
        p.put(slider("Turn", -180, 180, l.rotation.toInt(), "°", history::seal) { v -> editLayer("turn") { it.copy(rotation = CanvasView.tidyAngle(v.toFloat())) } }, 6)
        p.put(row(
            button("Copy") {
                val id = doc.nextId()
                edit(null) { it.copy(layers = it.layers + l.copy(id = id, text = doc.layer(l.id)!!.text, y = (l.y + 90).coerceAtMost(THUMB_H.toFloat()))) }
                selected = id; refresh()
            },
            button("To front") { edit(null) { d -> d.copy(layers = d.layers.sortedBy { it.id == l.id }) }; refresh() },
            button("Delete") {
                edit(null) { d -> d.copy(layers = d.layers.filter { it.id != l.id }) }
                selected = doc.layers.lastOrNull()?.id; refresh()
            }, weights = true), 8)
    }

    private fun Xp.fontPanel(p: LinearLayout, l: TextLayer) {
        p.put(button("Add your own font…", R.drawable.ic_text) { pick(PICK_FONT) })
        val list = column().apply { background = field(); setPadding(dp(1), dp(1), dp(1), dp(1)) }
        (fonts.imported() + fonts.bundled.keys).forEach { id ->
            val on = id == l.font
            list.addView(label(fonts.label(id), 23f, color = if (on) Color.WHITE else Xp.INK).apply {
                typeface = fonts.get(id); gravity = Gravity.CENTER_VERTICAL; includeFontPadding = true
                isSingleLine = true; setPadding(dp(12), 0, dp(12), 0)
                if (on) setBackgroundColor(Xp.SELECT)
                isSelected = on
                setOnClickListener { editLayer(null) { it.copy(font = id) } }
            }, LinearLayout.LayoutParams(-1, dp(50)))
        }
        p.put(list, 10)
    }

    private fun Xp.outlinePanel(p: LinearLayout, l: TextLayer) {
        p.put(slider("Thickness", 0, 40, l.outline, onStop = history::seal) { v -> editLayer("outline") { it.copy(outline = v) } })
        colorRows(p, "Outline color", l.outlineColor, 8) { c -> editLayer(null) { it.copy(outlineColor = c, outline = if (it.outline == 0) 10 else it.outline) } }
    }

    private fun Xp.shadowPanel(p: LinearLayout, l: TextLayer) {
        p.put(checkbox("Drop shadow", l.shadow) { on -> editLayer(null) { it.copy(shadow = on) } })
        if (!l.shadow) return
        p.put(row(
            button("Soft") { editLayer(null) { it.copy(shadowDistance = 12, shadowSoftness = 14, shadowOpacity = 70) } },
            button("Hard") { editLayer(null) { it.copy(shadowDistance = 16, shadowSoftness = 0, shadowOpacity = 100) } },
            button("Glow") { editLayer(null) { it.copy(shadowDistance = 0, shadowSoftness = 40, shadowOpacity = 100) } },
            weights = true), 4)
        p.put(slider("Distance", 0, 80, l.shadowDistance, onStop = history::seal) { v -> editLayer("sd") { it.copy(shadowDistance = v) } }, 12)
        p.put(slider("Softness", 0, 80, l.shadowSoftness, onStop = history::seal) { v -> editLayer("ss") { it.copy(shadowSoftness = v) } }, 6)
        p.put(slider("Strength", 0, 100, l.shadowOpacity, "%", history::seal) { v -> editLayer("so") { it.copy(shadowOpacity = v) } }, 6)
        p.put(slider("Direction", 0, 359, l.shadowAngle, "°", history::seal) { v -> editLayer("sa") { it.copy(shadowAngle = v) } }, 6)
        colorRows(p, "Shadow color", l.shadowColor, 8) { c -> editLayer(null) { it.copy(shadowColor = c) } }
    }

    // ---- background tabs ----

    private fun Xp.fillPanel(p: LinearLayout) {
        val b = doc.background
        p.put(row(button("Picture…", R.drawable.ic_picture) { pick(PICK_PHOTO) }, button("Video frame…", R.drawable.ic_video) { pick(PICK_VIDEO) }, weights = true))
        val kinds = listOf(Fill.PHOTO to "Photo", Fill.SOLID to "One color", Fill.GRADIENT to "Two colors").map { (f, n) ->
            button(n) { editBg(null) { it.copy(fill = f) } }.apply { isSelected = b.fill == f; isEnabled = f != Fill.PHOTO || b.photo != null }
        }
        p.put(row(*kinds.toTypedArray(), weights = true), 10)
        when (b.fill) {
            Fill.PHOTO -> {
                p.put(slider("Zoom", 100, 500, (b.zoom * 100).toInt(), "%", history::seal) { v ->
                    editBg("zoom") { o ->
                        val z = v / 100f
                        val n = o.copy(zoom = z, panX = o.panX * z / o.zoom, panY = o.panY * z / o.zoom)
                        renderer.photoSize(n)?.let { Renderer.clampPan(n, it) } ?: n
                    }
                }, 14)
                p.put(label("Drag the photo on the thumbnail to move it. Pinch to zoom.", 12f).apply { setLineSpacing(dp(2).toFloat(), 1f) }, 4)
            }
            Fill.SOLID -> colorRows(p, "Color", b.color1, 12) { c -> editBg(null) { it.copy(color1 = c) } }
            Fill.GRADIENT -> {
                colorRows(p, "First color", b.color1, 12) { c -> editBg(null) { it.copy(color1 = c) } }
                colorRows(p, "Second color", b.color2, 12) { c -> editBg(null) { it.copy(color2 = c) } }
                p.put(slider("Direction", 0, 359, b.angle, "°", history::seal) { v -> editBg("angle") { it.copy(angle = v) } }, 12)
            }
        }
    }

    private fun Xp.effectsPanel(p: LinearLayout) {
        val b = doc.background
        if (b.fill == Fill.PHOTO)
            p.put(slider("Blur", 0, 80, b.blur, onStop = history::seal) { v -> editBg("blur") { it.copy(blur = v) } })
        else
            p.put(label("Blur works on a photo or a video frame. Choose one on the Fill tab.", 12.5f).apply { setLineSpacing(dp(2).toFloat(), 1f) })
        p.put(slider("Darken", 0, 90, b.darken, "%", history::seal) { v -> editBg("darken") { it.copy(darken = v) } }, 10)
        p.put(slider("Color tint", 0, 90, b.tintStrength, "%", history::seal) { v -> editBg("tint") { it.copy(tintStrength = v) } }, 6)
        colorRows(p, "Tint color", b.tint, 8) { c -> editBg(null) { it.copy(tint = c, tintStrength = if (it.tintStrength == 0) 40 else it.tintStrength) } }
    }

    private fun Xp.colorRows(p: LinearLayout, title: String, current: Int, top: Int = 0, onColor: (Int) -> Unit) {
        val box = column()
        SWATCHES.chunked(8).forEachIndexed { r, colors ->
            box.addView(LinearLayout(this@MainActivity).apply {
                colors.forEachIndexed { i, c ->
                    addView(View(context).apply {
                        background = if (c == current) android.graphics.drawable.LayerDrawable(arrayOf(box(c, edge = Xp.BLUE, edgeWidth = 3f), android.graphics.drawable.InsetDrawable(box(Color.TRANSPARENT, edge = Color.WHITE), dp(3))))
                        else box(c, edge = Color.parseColor("#808080"))
                        contentDescription = String.format("Color #%06X", c and 0xFFFFFF)
                        isSelected = c == current
                        setOnClickListener { onColor(c) }
                    }, LinearLayout.LayoutParams(0, dp(36), 1f).apply { if (i > 0) marginStart = dp(5) })
                }
            }, LinearLayout.LayoutParams(-1, -2).apply { if (r > 0) topMargin = dp(5) })
        }
        val more = button("More colors…") { colorDialog(this, current, onColor).show() }
        val chip = android.graphics.drawable.InsetDrawable(box(current, edge = Color.parseColor("#808080")), 0).apply { setBounds(0, 0, dp(20), dp(20)) }
        more.setCompoundDrawablesRelative(chip, null, null, null); more.compoundDrawablePadding = dp(6)
        box.put(row(more, button("From picture", R.drawable.ic_dropper) { pickColor(onColor) }, weights = true), 8)
        p.put(group(title, box), top)
    }

    /** Eyedropper: the next touch on the thumbnail chooses the color. */
    private fun pickColor(onColor: (Int) -> Unit) {
        val old = canvasWin.title.text
        canvasWin.title.text = "Touch the thumbnail to pick a color"
        canvas.startPicking { c -> canvasWin.title.text = old; onColor(c) }
        stopPicking = { canvas.stopPicking(); canvasWin.title.text = old }
    }

    private var stopPicking: () -> Unit = {}

    // ---- start menu, preview, save ----

    private fun startMenu(anchor: View): Unit = with(xp) {
        val menu = column().apply { background = box(Color.WHITE, edge = Xp.BLUE, edgeWidth = 2f, radius = 6f); setPadding(dp(2), dp(2), dp(2), dp(2)) }
        val popup = PopupWindow(menu, dp(260), -2, true).apply { elevation = dp(8).toFloat() }
        menu.addView(label("Thumbnail Maker", 17f, b = true, color = Color.WHITE).apply {
            background = box(Xp.BLUE_LIGHT, Xp.BLUE, Xp.BLUE_DARK); gravity = Gravity.CENTER_VERTICAL; setPadding(dp(14), 0, 0, 0)
            setShadowLayer(2f, 2f, 2f, Color.BLACK)
        }, LinearLayout.LayoutParams(-1, dp(50)))
        fun item(s: String, icon: Int, go: () -> Unit) = menu.addView(menuItem(s, icon) { popup.dismiss(); go() }, LinearLayout.LayoutParams(-1, -2))
        fun line() = menu.addView(View(this@MainActivity).apply { setBackgroundColor(Color.parseColor("#D6D3C4")) }, LinearLayout.LayoutParams(-1, dp(1)).apply { setMargins(dp(10), dp(3), dp(10), dp(3)) })
        item("New thumbnail", R.drawable.ic_new) { newThumbnail() }
        item("Picture background", R.drawable.ic_picture) { pick(PICK_PHOTO) }
        item("Video frame background", R.drawable.ic_video) { pick(PICK_VIDEO) }
        item("Add text", R.drawable.ic_text) { addText() }
        line()
        item("Preview", R.drawable.ic_preview) { preview() }
        item("Save to gallery", R.drawable.ic_save) { saveToGallery() }
        line()
        item("Turn off", R.drawable.ic_exit) { finish() }
        popup.showAtLocation(anchor, Gravity.BOTTOM or Gravity.START, 0, window.decorView.height - IntArray(2).also { anchor.getLocationInWindow(it) }[1])
    }

    private fun preview() { history.seal(); previewDialog(xp, renderer.compose(doc)).show() }

    private fun saveToGallery() {
        history.seal()
        val bmp = renderer.compose(doc)
        background("Saving…", { store.saveToGallery(bmp) }, "The thumbnail could not be saved.") { uri ->
            xp.message("Saved", "Your thumbnail is in the gallery, in the album Thumbnails.",
                "Share" to {
                    val send = Intent(Intent.ACTION_SEND).setType("image/jpeg").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    send.clipData = android.content.ClipData.newRawUri(null, uri)
                    startActivity(Intent.createChooser(send, "Share thumbnail"))
                }, "OK" to {})
        }
    }

    /** Runs slow work off the screen thread, with an XP "please wait" window. */
    private fun <T> background(title: String, job: () -> T, failed: String, done: (T) -> Unit) {
        val wait: Dialog = xp.dialog(title) { with(xp) { put(label("Please wait…", 14f)) } }.apply { setCancelable(false); show() }
        work.execute {
            val r = runCatching(job)
            ui.post {
                if (isDestroyed) return@post
                wait.dismiss()
                r.onSuccess(done).onFailure { xp.message("Thumbnail Maker", failed + (it.message?.let { m -> "\n\n$m" } ?: "")) }
            }
        }
    }

    // ---- pickers ----

    private fun pick(code: Int) {
        val open = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
        val intent = when (code) {
            PICK_PHOTO -> if (Build.VERSION.SDK_INT >= 33) Intent(MediaStore.ACTION_PICK_IMAGES).setType("image/*") else open.setType("image/*")
            // Opens straight in the folder where Vlog Cam saves its videos.
            PICK_VIDEO -> open.setType("video/*").putExtra(DocumentsContract.EXTRA_INITIAL_URI,
                DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Movies/VlogCam"))
            else -> open.setType("*/*")
        }
        try {
            @Suppress("DEPRECATION") startActivityForResult(intent, code)
        } catch (e: ActivityNotFoundException) {
            xp.message("Thumbnail Maker", "This phone has no app for choosing files.")
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(code: Int, result: Int, data: Intent?) {
        val uri = data?.data
        if (result != RESULT_OK || uri == null) return
        when (code) {
            PICK_PHOTO -> background("Opening…", { store.importPhoto(uri) }, "This picture can't be opened.") { usePhoto(it) }
            PICK_VIDEO -> FrameDialog(xp, uri) { f -> background("Opening…", { store.addPhoto(f) }, "The frame could not be used.") { usePhoto(it) } }.open()
            PICK_FONT -> background("Adding font…", { fonts.import(uri) }, "This font can't be added.") { id ->
                if (id == null) xp.message("Thumbnail Maker", "That file is not a font. Choose a .ttf or .otf file.")
                else if (selected != null) editLayer(null) { it.copy(font = id) } else refresh()
            }
        }
    }

    private fun usePhoto(name: String) {
        edit(null) { it.copy(background = it.background.copy(fill = Fill.PHOTO, photo = name, zoom = 1f, panX = 0f, panY = 0f)) }
        selected = null; bgTab = "Fill"
        refresh()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (canvas.isPicking) { stopPicking(); return }
        @Suppress("DEPRECATION") super.onBackPressed()
    }

    private companion object {
        const val PICK_PHOTO = 1
        const val PICK_VIDEO = 2
        const val PICK_FONT = 3
    }
}
