package com.partofcosmos.lookout.capture

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import com.partofcosmos.lookout.MainActivity
import com.partofcosmos.lookout.protocol.SessionLifecycleStatus
import com.partofcosmos.lookout.protocol.SessionTimerRatchet
import kotlin.math.abs

/**
 * Opt-in Dynamic-Island / Top Status-Bar Micro-Dot Controller Overlay.
 *
 * - Collapsed: ultra-minimal pulsing dot (and micro timer when recording) pinned at the very top
 *   near the camera cutout. Draggable horizontally; remembers preferred X offset.
 * - Expanded (1 tap): sleek obsidian glass mini-controller with Pause/Resume, Stop, and Open Studio.
 *   Auto-collapses on outside touch or after 5s of inactivity so it never gets in the way.
 */
class TopDotOverlayController(private val context: Context) {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val wm = context.getSystemService(WindowManager::class.java)
    private var rootView: LinearLayout? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var pulseAnim: ObjectAnimator? = null

    private var dotView: View? = null
    private var compactTimerView: TextView? = null
    private var expandedRow: LinearLayout? = null
    private var expandedStatusView: TextView? = null
    private var pauseResumeBtn: TextView? = null
    private var stopBtn: TextView? = null

    private var isExpanded = false
    private var lastState: RecorderUiState = LookoutCaptureService.state.value

    private val autoCollapseRunnable = Runnable {
        if (isExpanded) setExpanded(false)
    }

    fun showOrUpdate(state: RecorderUiState) {
        lastState = state
        mainHandler.post {
            if (!isEnabled(context) || !Settings.canDrawOverlays(context)) {
                hideInternal()
                return@post
            }
            if (rootView == null) {
                attachView()
            }
            renderState(state)
        }
    }

    fun hide() {
        mainHandler.post { hideInternal() }
    }

    private fun hideInternal() {
        mainHandler.removeCallbacks(autoCollapseRunnable)
        pulseAnim?.cancel()
        pulseAnim = null
        rootView?.let { v ->
            runCatching { wm.removeView(v) }
        }
        rootView = null
        layoutParams = null
        isExpanded = false
    }

    private fun dp(value: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, context.resources.displayMetrics).toInt()

    private fun pillBg(fillColor: Int, strokeColor: Int, radiusDp: Float = 999f): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setColor(fillColor)
            setStroke(dp(1f).coerceAtLeast(1), strokeColor)
        }
    }

    private fun attachView() {
        val savedX = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getInt(KEY_OFFSET_X, 0)

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = pillBg(Color.parseColor("#E60A0D12"), Color.parseColor("#44FFFFFF"))
            setPadding(dp(7f), dp(4f), dp(7f), dp(4f))
            elevation = dp(10f).toFloat()
        }

        // Tiny pulsing status dot (always visible)
        val dot = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(8f), dp(8f))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#EC3750"))
            }
        }
        dotView = dot
        container.addView(dot)

        // Compact timer text (visible when recording/paused in collapsed mode)
        val timerText = TextView(context).apply {
            setTextColor(Color.parseColor("#F5F5F8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            typeface = Typeface.MONOSPACE
            setPadding(dp(5f), 0, dp(2f), 0)
            visibility = View.GONE
        }
        compactTimerView = timerText
        container.addView(timerText)

        // Expandable mini-controller strip (hidden until tapped)
        val controls = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            setPadding(dp(8f), 0, dp(2f), 0)
        }

        val statusTv = TextView(context).apply {
            setTextColor(Color.parseColor("#E5E7EB"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.MONOSPACE
            setPadding(0, 0, dp(8f), 0)
        }
        expandedStatusView = statusTv
        controls.addView(statusTv)

        fun makeActionChip(label: String, bgHex: String, fgHex: String, onClick: () -> Unit): TextView {
            return TextView(context).apply {
                text = label
                setTextColor(Color.parseColor(fgHex))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setTypeface(null, Typeface.BOLD)
                background = pillBg(Color.parseColor(bgHex), Color.parseColor("#33FFFFFF"))
                setPadding(dp(10f), dp(5f), dp(10f), dp(5f))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(6f) }
                setOnClickListener {
                    onClick()
                    scheduleAutoCollapse()
                }
            }
        }

        val pauseBtn = makeActionChip("Pause", "#262B36", "#F5F5F8") {
            val s = lastState.status
            when (s) {
                SessionLifecycleStatus.ACTIVE -> LookoutCaptureService.sendCommand(context, LookoutCaptureService.ACTION_PAUSE)
                SessionLifecycleStatus.PAUSED -> LookoutCaptureService.sendCommand(context, LookoutCaptureService.ACTION_RESUME)
                else -> openStudio()
            }
        }
        pauseResumeBtn = pauseBtn
        controls.addView(pauseBtn)

        val stopChip = makeActionChip("Stop", "#EC3750", "#FFFFFF") {
            LookoutCaptureService.sendCommand(context, LookoutCaptureService.ACTION_STOP)
            setExpanded(false)
        }
        stopBtn = stopChip
        controls.addView(stopChip)

        val openChip = makeActionChip("Studio", "#1B2230", "#7DD3FC") {
            openStudio()
            setExpanded(false)
        }
        controls.addView(openChip)

        expandedRow = controls
        container.addView(controls)

        // Touch handling: tap to toggle expand, drag horizontally to reposition along top edge, outside tap collapses
        var downRawX = 0f
        var startOffsetX = savedX
        var moved = false

        container.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_OUTSIDE -> {
                    if (isExpanded) setExpanded(false)
                    true
                }
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    startOffsetX = layoutParams?.x ?: 0
                    moved = false
                    false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - downRawX).toInt()
                    if (abs(dx) > dp(6f)) {
                        moved = true
                        layoutParams?.let { lp ->
                            lp.x = (startOffsetX + dx).coerceIn(-dp(160f), dp(160f))
                            runCatching { wm.updateViewLayout(container, lp) }
                        }
                        true
                    } else false
                }
                MotionEvent.ACTION_UP -> {
                    if (moved) {
                        layoutParams?.let { lp ->
                            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                                .edit().putInt(KEY_OFFSET_X, lp.x).apply()
                        }
                        true
                    } else {
                        setExpanded(!isExpanded)
                        true
                    }
                }
                else -> false
            }
        }

        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            x = savedX
            y = dp(6f)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        runCatching {
            wm.addView(container, lp)
            rootView = container
            layoutParams = lp
        }
    }

    private fun setExpanded(expanded: Boolean) {
        isExpanded = expanded
        expandedRow?.visibility = if (expanded) View.VISIBLE else View.GONE
        val container = rootView ?: return
        if (expanded) {
            container.setPadding(dp(12f), dp(7f), dp(10f), dp(7f))
            compactTimerView?.visibility = View.GONE
            scheduleAutoCollapse()
        } else {
            mainHandler.removeCallbacks(autoCollapseRunnable)
            container.setPadding(dp(7f), dp(4f), dp(7f), dp(4f))
        }
        renderState(lastState)
    }

    private fun scheduleAutoCollapse() {
        mainHandler.removeCallbacks(autoCollapseRunnable)
        mainHandler.postDelayed(autoCollapseRunnable, 5_000L)
    }

    private fun renderState(state: RecorderUiState) {
        val active = state.status == SessionLifecycleStatus.ACTIVE
        val paused = state.status == SessionLifecycleStatus.PAUSED
        val dotColor = when {
            active -> Color.parseColor("#EC3750")
            paused -> Color.parseColor("#FF8C37")
            else -> Color.parseColor("#22C55E")
        }

        (dotView?.background as? GradientDrawable)?.setColor(dotColor)

        if (active) {
            if (pulseAnim == null) {
                pulseAnim = ObjectAnimator.ofFloat(dotView, View.ALPHA, 1f, 0.25f).apply {
                    duration = 800L
                    repeatMode = ValueAnimator.REVERSE
                    repeatCount = ValueAnimator.INFINITE
                    start()
                }
            }
        } else {
            pulseAnim?.cancel()
            pulseAnim = null
            dotView?.alpha = 1f
        }

        val timeStr = SessionTimerRatchet.formatDuration(state.displaySeconds)
        if (!isExpanded) {
            if (active || paused) {
                compactTimerView?.text = timeStr
                compactTimerView?.visibility = View.VISIBLE
            } else {
                compactTimerView?.visibility = View.GONE
            }
        } else {
            compactTimerView?.visibility = View.GONE
            expandedStatusView?.text = when {
                active -> "$timeStr • ${state.screenshotCount}f"
                paused -> "PAUSED $timeStr"
                else -> "LOOKOUT"
            }
            pauseResumeBtn?.text = when {
                active -> "Pause"
                paused -> "Resume"
                else -> "Record"
            }
            stopBtn?.visibility = if (active || paused) View.VISIBLE else View.GONE
        }
    }

    private fun openStudio() {
        val intent = Intent(context, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        runCatching { context.startActivity(intent) }
    }

    companion object {
        private const val PREFS_NAME = "lookout_overlay_prefs"
        private const val KEY_ENABLED = "top_dot_enabled"
        private const val KEY_OFFSET_X = "top_dot_offset_x"

        fun isEnabled(context: Context): Boolean =
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_ENABLED, false)

        fun setEnabled(context: Context, enabled: Boolean) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_ENABLED, enabled).apply()
        }
    }
}
