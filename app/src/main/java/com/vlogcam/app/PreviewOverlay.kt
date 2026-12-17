package com.vlogcam.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.hardware.display.DisplayManager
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

/** Small draggable window that floats over other apps and shows what the camera sees. */
class PreviewOverlay(
    private val ctx: Context,
    private val wm: WindowManager,
    private val front: Boolean,
    private val bufferW: Int,
    private val bufferH: Int,
    private val onStop: () -> Unit,
    private val onHide: () -> Unit,
    private val onTexture: (SurfaceTexture?) -> Unit
) {
    private val density = ctx.resources.displayMetrics.density
    private fun dp(v: Int) = (v * density).toInt()

    private val root = FrameLayout(ctx)
    private val texture = TextureView(ctx)
    private val timeText = TextView(ctx)
    private val micText = TextView(ctx)
    private val levelBar = LevelBar(ctx)
    private lateinit var lp: WindowManager.LayoutParams
    private var added = false
    private var viewW = 0
    private var viewH = 0
    private var rotation = Surface.ROTATION_0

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

    private fun chip(text: String, size: Float = 12f): TextView = TextView(ctx).apply {
        this.text = text
        setTextColor(Color.WHITE)
        textSize = size
        setBackgroundColor(Color.argb(150, 0, 0, 0))
        setPadding(dp(6), dp(3), dp(6), dp(3))
    }

    fun show() {
        val dm = ctx.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        rotation = dm.getDisplay(Display.DEFAULT_DISPLAY).rotation
        val landscape = rotation == Surface.ROTATION_90 || rotation == Surface.ROTATION_270
        viewW = dp(if (landscape) 220 else 124)
        viewH = dp(if (landscape) 124 else 220)

        root.addView(texture, FrameLayout.LayoutParams(viewW, viewH))
        if (front) texture.scaleX = -1f // mirror the selfie view only on screen

        timeText.apply {
            setTextColor(Color.WHITE)
            textSize = 12f
            setBackgroundColor(Color.argb(150, 0, 0, 0))
            setPadding(dp(6), dp(3), dp(6), dp(3))
            text = "● 00:00"
        }
        root.addView(timeText, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START))

        val buttons = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        val hide = chip("Hide", 12f).apply { setOnClickListener { onHide() } }
        val stop = chip("■ Stop", 12f).apply {
            setBackgroundColor(Color.argb(200, 200, 30, 30))
            setOnClickListener { onStop() }
        }
        buttons.addView(hide)
        buttons.addView(stop)
        root.addView(buttons, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END))

        val bottom = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        micText.apply {
            setTextColor(Color.WHITE)
            textSize = 10f
            setBackgroundColor(Color.argb(150, 0, 0, 0))
            setPadding(dp(4), dp(1), dp(4), dp(1))
            maxLines = 2
            text = ""
        }
        bottom.addView(micText, LinearLayout.LayoutParams(-1, -2))
        bottom.addView(levelBar, LinearLayout.LayoutParams(-1, dp(6)))
        root.addView(bottom, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))

        texture.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                configureTransform()
                onTexture(st)
            }

            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {}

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
    }

    /** Turns the sideways camera picture upright when the screen is rotated. */
    private fun configureTransform() {
        if (rotation != Surface.ROTATION_90 && rotation != Surface.ROTATION_270) return
        val matrix = Matrix()
        val viewRect = RectF(0f, 0f, viewW.toFloat(), viewH.toFloat())
        val bufferRect = RectF(0f, 0f, bufferH.toFloat(), bufferW.toFloat())
        val cx = viewRect.centerX()
        val cy = viewRect.centerY()
        bufferRect.offset(cx - bufferRect.centerX(), cy - bufferRect.centerY())
        matrix.setRectToRect(viewRect, bufferRect, Matrix.ScaleToFit.FILL)
        val scale = max(viewH.toFloat() / bufferH, viewW.toFloat() / bufferW)
        matrix.postScale(scale, scale, cx, cy)
        matrix.postRotate(90f * (rotation - 2), cx, cy)
        texture.setTransform(matrix)
    }

    fun setStatus(time: String, mic: String, level: Int, warning: Boolean) {
        timeText.text = "● $time"
        micText.text = mic
        micText.setTextColor(if (warning) Color.rgb(255, 120, 120) else Color.WHITE)
        levelBar.level = level
        levelBar.invalidate()
    }

    fun remove() {
        if (!added) return
        added = false
        try { wm.removeViewImmediate(root) } catch (_: Exception) {}
    }
}
