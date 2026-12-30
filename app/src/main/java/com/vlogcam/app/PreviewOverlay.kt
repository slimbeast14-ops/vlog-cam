package com.vlogcam.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.max

/**
 * Small draggable window that floats over other apps and shows what the camera sees.
 * Its shape matches the recording (16:9 or 4:3), and it re-lays itself out whenever
 * the screen rotates (for example when you open a full-screen video while recording).
 */
class PreviewOverlay(
    private val ctx: Context,
    private val wm: WindowManager,
    private val front: Boolean,
    private val bufferW: Int,   // camera preview size, long side
    private val bufferH: Int,   // camera preview size, short side
    shapeText: String,
    private val onStop: () -> Unit,
    private val onHide: () -> Unit,
    private val onTexture: (SurfaceTexture?) -> Unit
) {
    private val density = ctx.resources.displayMetrics.density
    private fun dp(v: Int) = (v * density).toInt()

    private val dm = ctx.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
    private val root = FrameLayout(ctx)
    private val texture = TextureView(ctx)
    private val timeText = TextView(ctx)
    private val shapeChip = TextView(ctx)
    private val micText = TextView(ctx)
    private val levelBar = LevelBar(ctx)
    private lateinit var lp: WindowManager.LayoutParams
    private var added = false
    private var viewW = 0
    private var viewH = 0
    private var rotation = Surface.ROTATION_0
    private var shape = shapeText

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) {}
        override fun onDisplayRemoved(displayId: Int) {}
        override fun onDisplayChanged(displayId: Int) {
            if (displayId != Display.DEFAULT_DISPLAY || !added) return
            val r = dm.getDisplay(Display.DEFAULT_DISPLAY)?.rotation ?: return
            if (r != rotation) {
                rotation = r
                applyLayout()
            }
        }
    }

    private class LevelBar(c: Context) : View(c) {
        var level = 0
        private val p = Paint()
        override fun onDraw(canvas: Canvas) {
            p.color = Color.argb(140, 0, 0, 0)
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), p)
            p.color = when {
                level > 85 -> Color.RED
                level > 65 -> Color.YELLOW
                else -> Color.GREEN
            }
            canvas.drawRect(0f, 0f, width * level / 100f, height.toFloat(), p)
        }
    }

    private fun styleChip(t: TextView, size: Float) {
        t.setTextColor(Color.WHITE)
        t.textSize = size
        t.setBackgroundColor(Color.argb(150, 0, 0, 0))
        t.setPadding(dp(5), dp(2), dp(5), dp(2))
    }

    fun show() {
        rotation = dm.getDisplay(Display.DEFAULT_DISPLAY)?.rotation ?: Surface.ROTATION_0
        computeSize()

        root.addView(texture, FrameLayout.LayoutParams(viewW, viewH))
        if (front) texture.scaleX = -1f

        val topLeft = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        styleChip(timeText, 12f)
        timeText.text = "● 00:00"
        styleChip(shapeChip, 9f)
        shapeChip.text = shape
        topLeft.addView(timeText, LinearLayout.LayoutParams(-2, -2))
        topLeft.addView(shapeChip, LinearLayout.LayoutParams(-2, -2))
        root.addView(topLeft, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START))

        val buttons = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val stop = TextView(ctx).apply {
            styleChip(this, 12f)
            text = "■ Stop"
            setBackgroundColor(Color.argb(200, 200, 30, 30))
            setOnClickListener { onStop() }
        }
        val hide = TextView(ctx).apply {
            styleChip(this, 12f)
            text = "Hide"
            setOnClickListener { onHide() }
        }
        buttons.addView(stop, LinearLayout.LayoutParams(-2, -2))
        buttons.addView(hide, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(4) })
        root.addView(buttons, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END))

        val bottom = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        styleChip(micText, 10f)
        micText.maxLines = 2
        bottom.addView(micText, LinearLayout.LayoutParams(-1, -2))
        bottom.addView(levelBar, LinearLayout.LayoutParams(-1, dp(6)))
        root.addView(bottom, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))

        texture.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                configureTransform()
                onTexture(st)
            }

            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {
                configureTransform()
            }

            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                onTexture(null)
                return true
            }

            override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
        }

        lp = WindowManager.LayoutParams(
            viewW, viewH,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(16)
            y = dp(120)
        }

        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        root.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY; startX = lp.x; startY = lp.y
                }
                MotionEvent.ACTION_MOVE -> {
                    lp.x = startX + (e.rawX - downX).toInt()
                    lp.y = startY + (e.rawY - downY).toInt()
                    try { wm.updateViewLayout(root, lp) } catch (_: Exception) {}
                }
            }
            true
        }

        wm.addView(root, lp)
        added = true
        dm.registerDisplayListener(displayListener, Handler(Looper.getMainLooper()))
    }

    /** Tall box when the screen is upright, wide box when the screen is sideways; same shape as the recording. */
    private fun computeSize() {
        val sideways = rotation == Surface.ROTATION_90 || rotation == Surface.ROTATION_270
        val long = dp(220)
        val short = long * bufferH / bufferW
        viewW = if (sideways) long else short
        viewH = if (sideways) short else long
    }

    private fun applyLayout() {
        computeSize()
        texture.layoutParams = FrameLayout.LayoutParams(viewW, viewH)
        lp.width = viewW
        lp.height = viewH
        val screen = if (Build.VERSION.SDK_INT >= 30) wm.currentWindowMetrics.bounds
        else ctx.resources.displayMetrics.let { Rect(0, 0, it.widthPixels, it.heightPixels) }
        lp.x = lp.x.coerceIn(0, max(0, screen.width() - viewW))
        lp.y = lp.y.coerceIn(0, max(0, screen.height() - viewH))
        try { wm.updateViewLayout(root, lp) } catch (_: Exception) {}
        configureTransform()
    }

    /** Turns the camera picture upright for the current screen rotation. */
    private fun configureTransform() {
        val matrix = Matrix()
        val cx = viewW / 2f
        val cy = viewH / 2f
        when (rotation) {
            Surface.ROTATION_90, Surface.ROTATION_270 -> {
                val viewRect = RectF(0f, 0f, viewW.toFloat(), viewH.toFloat())
                val bufferRect = RectF(0f, 0f, bufferH.toFloat(), bufferW.toFloat())
                bufferRect.offset(cx - bufferRect.centerX(), cy - bufferRect.centerY())
                matrix.setRectToRect(viewRect, bufferRect, Matrix.ScaleToFit.FILL)
                val scale = max(viewH.toFloat() / bufferH, viewW.toFloat() / bufferW)
                matrix.postScale(scale, scale, cx, cy)
                matrix.postRotate(90f * (rotation - 2), cx, cy)
            }
            Surface.ROTATION_180 -> matrix.postRotate(180f, cx, cy)
        }
        texture.setTransform(matrix)
    }

    fun setStatus(
        time: String, mic: String, level: Int, warning: Boolean,
        shapeText: String, holdOk: Boolean, landscape: Boolean, silent: Boolean
    ) {
        if (silent) {
            timeText.text = "● $time  ⚠ NO SOUND"
            timeText.setBackgroundColor(Color.argb(230, 210, 30, 30))
        } else {
            timeText.text = "● $time"
            timeText.setBackgroundColor(Color.argb(150, 0, 0, 0))
        }
        micText.text = mic
        micText.setTextColor(if (warning) Color.rgb(255, 120, 120) else Color.WHITE)
        levelBar.level = level
        levelBar.invalidate()
        shape = shapeText
        if (holdOk) {
            shapeChip.text = shapeText
            shapeChip.setBackgroundColor(Color.argb(150, 0, 0, 0))
        } else {
            shapeChip.text = if (landscape) "⚠ hold sideways" else "⚠ hold upright"
            shapeChip.setBackgroundColor(Color.argb(210, 200, 120, 0))
        }
    }

    fun remove() {
        if (!added) return
        added = false
        try { dm.unregisterDisplayListener(displayListener) } catch (_: Exception) {}
        try { wm.removeViewImmediate(root) } catch (_: Exception) {}
    }
}
