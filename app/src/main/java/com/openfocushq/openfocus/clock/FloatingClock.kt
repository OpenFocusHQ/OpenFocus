package com.openfocushq.openfocus.clock

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import com.openfocushq.openfocus.MainActivity
import com.openfocushq.openfocus.R
import kotlin.math.abs

/**
 * A small draggable bubble showing the running timer or stopwatch over other apps. Tap it to open
 * that panel, tap × to close it. It closes by itself when the timer or stopwatch is reset.
 * Needs the "display over other apps" permission. All calls must be on the main thread.
 */
class FloatingClock(private val context: Context, private val clock: ClockManager) {
    private val _showing = MutableStateFlow<ClockTool?>(null)
    val showing: StateFlow<ClockTool?> = _showing.asStateFlow()

    private var root: View? = null
    private var text: TextView? = null
    private val handler = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            update()
            handler.postDelayed(this, TICK_MS)
        }
    }

    private val windowManager: WindowManager get() = context.getSystemService(WindowManager::class.java)

    fun canShow(): Boolean = Settings.canDrawOverlays(context)

    /** Shows the bubble for [tool]; false if the overlay permission is missing. */
    fun show(tool: ClockTool): Boolean {
        if (!canShow()) return false
        hide()
        val view = build(tool)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(16)
            y = dp(160)
        }
        if (runCatching { windowManager.addView(view, params) }.isFailure) return false
        root = view
        _showing.value = tool
        handler.post(tick)
        return true
    }

    fun hide() {
        handler.removeCallbacks(tick)
        root?.let { v -> runCatching { windowManager.removeViewImmediate(v) } }
        root = null
        text = null
        _showing.value = null
    }

    fun hideIf(tool: ClockTool) {
        if (_showing.value == tool) hide()
    }

    private fun update() {
        val now = System.currentTimeMillis()
        val s = clock.value
        val label = when (_showing.value) {
            ClockTool.TIMER -> if (s.timer.idle) return hide() else formatDuration(s.timer.remaining(now) + 999)
            ClockTool.STOPWATCH -> if (s.stopwatch.idle) return hide() else formatDuration(s.stopwatch.elapsed(now), hundredths = true)
            else -> return hide()
        }
        text?.text = label
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun build(tool: ClockTool): View {
        val layout = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(8), dp(6), dp(8))
            background = GradientDrawable().apply {
                cornerRadius = dp(24).toFloat()
                setColor(Color.argb(0xE6, 0x1E, 0x1B, 0x2E))
            }
            elevation = dp(6).toFloat()
        }
        val label = TextView(context).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            fontFeatureSettings = "tnum"
            contentDescription = context.getString(if (tool == ClockTool.TIMER) R.string.clock_timer else R.string.clock_stopwatch)
        }
        val close = ImageView(context).apply {
            setImageResource(android.R.drawable.ic_menu_close_clear_cancel)
            setColorFilter(Color.WHITE)
            setPadding(dp(6), dp(6), dp(6), dp(6))
            contentDescription = context.getString(R.string.clock_close_floating)
            setOnClickListener { hide() }
        }
        layout.addView(label)
        layout.addView(close, LinearLayout.LayoutParams(dp(36), dp(36)).apply { marginStart = dp(4) })
        text = label

        // Drag anywhere to move; a tap without movement opens the app on that panel.
        val slop = ViewConfiguration.get(context).scaledTouchSlop
        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0; var moved = false
        layout.setOnTouchListener { v, e ->
            val params = v.layoutParams as? WindowManager.LayoutParams ?: return@setOnTouchListener false
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY; startX = params.x; startY = params.y; moved = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX; val dy = e.rawY - downY
                    if (moved || abs(dx) > slop || abs(dy) > slop) {
                        moved = true
                        params.x = startX + dx.toInt(); params.y = startY + dy.toInt()
                        runCatching { windowManager.updateViewLayout(v, params) }
                    }
                }
                MotionEvent.ACTION_UP -> if (!moved) open(tool)
            }
            true
        }
        return layout
    }

    private fun open(tool: ClockTool) {
        context.startActivity(
            Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_ROUTE, tool.route)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        )
    }

    private fun dp(v: Int): Int = (v * context.resources.displayMetrics.density).toInt()

    private companion object {
        const val TICK_MS = 50L
    }
}
