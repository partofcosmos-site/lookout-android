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
 * Opt-in Top Micro-Dot Controller Overlay.
 *
 * IMPORTANT (Android 12-17 & Samsung One UI):
 * TYPE_APPLICATION_OVERLAY windows placed inside the StatusBar vertical strip (y < statusBarHeight
 * via FLAG_LAYOUT_IN_SCREEN) have their touches intercepted by SystemUI's StatusBar InputWindow.
 * By omitting FLAG_LAYOUT_IN_SCREEN / FLAG_LAYOUT_NO_LIMITS, Gravity.TOP + y=2dp hugs the exact
 * bottom lip of the status bar / camera cutout while receiving 100% of taps and drags natively.
 */
class TopDotOverlayController(private val context: Context) {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val wm = context.getSystemService(WindowManager::class.java)
    private var rootView: LinearLayout? = null
    private var pillContainer: LinearLayout? = null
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
        pillContainer = null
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
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val savedX = prefs.getInt(KEY_OFFSET_X, 0)
        val savedY = prefs.getInt(KEY_OFFSET_Y, dp(2f))

        val outer = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(10f), dp(4f), dp(10f), dp(8f))
            isClickable = true
            isFocusable = false
        }

        val pill = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = pillBg(Color.parseColor("#F2080B10"), Color.parseColor("#55FFFFFF"))
            setPadding(dp(9f), dp(5f), dp(9f), dp(5f))
            elevation = dp(12f).toFloat()
        }
        pillContainer = pill

        val dot = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(8f), dp(8f))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#EC3750"))
            }
        }
        dotView = dot
        pill.addView(dot)

        val timerText = TextView(context).apply {
            setTextColor(Color.parseColor("#F5F5F8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            typeface = Typeface.MONOSPACE
            setPadding(dp(6f), 0, dp(2f), 0)
            visibility = View.GONE
        }
        compactTimerView = timerText
        pill.addView(timerText)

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

        fun makeChip(label: String, bgHex: String, fgHex: String, onClick: () -> Unit): TextView {
            return TextView(context).apply {
                text = label
                setTextColor(Color.parseColor(fgHex))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(null, Typeface.BOLD)
                background = pillBg(Color.parseColor(bgHex), Color.parseColor("#33FFFFFF"))
                setPadding(dp(11f), dp(6f), dp(11f), dp(6f))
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

        val pauseBtn = makeChip("Pause", "#222834", "#F5F5F8") {
            when (lastState.status) {
                SessionLifecycleStatus.ACTIVE -> LookoutCaptureService.sendCommand(context, LookoutCaptureService.ACTION_PAUSE)
                SessionLifecycleStatus.PAUSED -> LookoutCaptureService.sendCommand(context, LookoutCaptureService.ACTION_RESUME)
                else -> openStudio()
            }
        }
        pauseResumeBtn = pauseBtn
        controls.addView(pauseBtn)

        val stopChip = makeChip("Stop", "#EC3750", "#FFFFFF") {
            LookoutCaptureService.sendCommand(context, LookoutCaptureService.ACTION_STOP)
            setExpanded(false)
        }
        stopBtn = stopChip
        controls.addView(stopChip)

        val openChip = makeChip("Studio", "#172130", "#7DD3FC") {
            openStudio()
            setExpanded(false)
        }
        controls.addView(openChip)

        val hideChip = makeChip("\u00D7", "#1C1F26", "#9CA3AF") {
            setExpanded(false)
        }
        controls.addView(hideChip)

        expandedRow = controls
        pill.addView(controls)
        outer.addView(pill)

        var downRawX = 0f
        var downRawY = 0f
        var startX = savedX
        var startY = savedY
        var moved = false

        outer.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_OUTSIDE -> {
                    if (isExpanded) setExpanded(false)
                    true
                }
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startX = layoutParams?.x ?: 0
                    startY = layoutParams?.y ?: dp(2f)
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - downRawX).toInt()
                    val dy = (event.rawY - downRawY).toInt()
                    if (abs(dx) > dp(8f) || abs(dy) > dp(8f)) {
                        moved = true
                        layoutParams?.let { lp ->
                            lp.x = (startX + dx).coerceIn(-dp(170f), dp(170f))
                            lp.y = (startY + dy).coerceIn(dp(0f), dp(220f))
                            runCatching { wm.updateViewLayout(outer, lp) }
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (moved) {
                        layoutParams?.let { lp ->
                            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                                .edit()
                                .putInt(KEY_OFFSET_X, lp.x)
                                .putInt(KEY_OFFSET_Y, lp.y)
                                .apply()
                        }
                    } else {
                        setExpanded(!isExpanded)
                    }
                    true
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

        // Omit FLAG_LAYOUT_IN_SCREEN & FLAG_LAYOUT_NO_LIMITS so y=0 begins strictly below the
        // SystemUI StatusBar touch-intercept zone -> 100% reliable tap & drag delivery on Android 12-17!
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            x = savedX
            y = savedY
        }

        runCatching {
            wm.addView(outer, lp)
            rootView = outer
            layoutParams = lp
        }
    }

    private fun setExpanded(expanded: Boolean) {
        isExpanded = expanded
        expandedRow?.visibility = if (expanded) View.VISIBLE else View.GONE
        val pill = pillContainer ?: return
        val outer = rootView ?: return
        val lp = layoutParams ?: return
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (expanded) {
            pill.setPadding(dp(12f), dp(8f), dp(8f), dp(8f))
            compactTimerView?.visibility = View.GONE
            lp.x = 0
            lp.y = prefs.getInt(KEY_OFFSET_Y, dp(2f)).coerceAtLeast(dp(6f))
            runCatching { wm.updateViewLayout(outer, lp) }
            scheduleAutoCollapse()
        } else {
            mainHandler.removeCallbacks(autoCollapseRunnable)
            pill.setPadding(dp(9f), dp(5f), dp(9f), dp(5f))
            lp.x = prefs.getInt(KEY_OFFSET_X, 0)
            lp.y = prefs.getInt(KEY_OFFSET_Y, dp(2f))
            runCatching { wm.updateViewLayout(outer, lp) }
        }
        renderState(lastState)
    }

    private fun scheduleAutoCollapse() {
        mainHandler.removeCallbacks(autoCollapseRunnable)
        mainHandler.postDelayed(autoCollapseRunnable, 6_000L)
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
                active -> "$timeStr \u00B7 ${state.screenshotCount}f"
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
        private const val KEY_OFFSET_Y = "top_dot_offset_y"

        fun isEnabled(context: Context): Boolean =
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_ENABLED, false)

        fun setEnabled(context: Context, enabled: Boolean) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_ENABLED, enabled).apply()
        }
    }
}
