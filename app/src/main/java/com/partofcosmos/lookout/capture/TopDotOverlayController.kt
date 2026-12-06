package com.partofcosmos.lookout.capture

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.ActivityOptions
import android.app.PendingIntent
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
import android.util.Log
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
 * Samsung Screen Recorder-style Compact Floating Recording Toolbar.
 *
 * Placed strictly below the SystemUI StatusBar touch-intercept zone (omitting
 * FLAG_LAYOUT_IN_SCREEN and FLAG_LAYOUT_NO_LIMITS) so 100% of taps and drags
 * work reliably on Android 12-17 / One UI without ever getting hijacked by the
 * status bar or camera cutout.
 */
class TopDotOverlayController private constructor(private val context: Context) {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val wm = context.getSystemService(WindowManager::class.java)
    private var rootView: LinearLayout? = null
    private var pillContainer: LinearLayout? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var pulseAnim: ObjectAnimator? = null

    private var dotView: View? = null
    private var compactTimerView: TextView? = null
    private var expandedRow: LinearLayout? = null
    private var expandedTimerView: TextView? = null
    private var pauseResumeBtn: TextView? = null
    private var stopBtn: TextView? = null

    private var isExpanded = false
    private var userManuallyCollapsed = false
    private var lastLifecycle: SessionLifecycleStatus = SessionLifecycleStatus.IDLE
    private var lastState: RecorderUiState = LookoutCaptureService.state.value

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
            val nowRecording = state.status == SessionLifecycleStatus.ACTIVE || state.status == SessionLifecycleStatus.PAUSED
            val wasRecording = lastLifecycle == SessionLifecycleStatus.ACTIVE || lastLifecycle == SessionLifecycleStatus.PAUSED
            if (nowRecording && !wasRecording) {
                userManuallyCollapsed = false
                setExpanded(true)
            } else if (!nowRecording && wasRecording) {
                userManuallyCollapsed = false
                setExpanded(false)
            }
            lastLifecycle = state.status
            renderState(state)
        }
    }

    fun hide() {
        mainHandler.post { hideInternal() }
    }

    private fun hideInternal() {
        pulseAnim?.cancel()
        pulseAnim = null
        rootView?.let { v ->
            runCatching { wm.removeView(v) }
        }
        rootView = null
        pillContainer = null
        layoutParams = null
        dotView = null
        compactTimerView = null
        expandedRow = null
        expandedTimerView = null
        pauseResumeBtn = null
        stopBtn = null
        isExpanded = false
        userManuallyCollapsed = false
        lastLifecycle = SessionLifecycleStatus.IDLE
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
        val savedY = prefs.getInt(KEY_OFFSET_Y, dp(6f)).coerceAtLeast(dp(4f))

        val outer = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(8f), dp(4f), dp(8f), dp(6f))
            isClickable = false
            isFocusable = false
        }

        val pill = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = pillBg(Color.parseColor("#EB12141B"), Color.parseColor("#38FFFFFF"))
            setPadding(dp(11f), dp(6f), dp(11f), dp(6f))
            elevation = dp(10f).toFloat()
            isClickable = false
            isFocusable = false
        }
        pillContainer = pill

        // Dedicated drag & expand/collapse handle so child action chips never fight outer touch handling
        val dragHandle = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = false
            minimumHeight = dp(32f)
            setPadding(dp(2f), dp(2f), dp(4f), dp(2f))
        }

        val dot = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(9f), dp(9f))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#EC3750"))
            }
        }
        dotView = dot
        dragHandle.addView(dot)

        val timerText = TextView(context).apply {
            setTextColor(Color.parseColor("#F3F4F6"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.MONOSPACE
            setPadding(dp(7f), 0, dp(2f), 0)
            visibility = View.GONE
        }
        compactTimerView = timerText
        dragHandle.addView(timerText)

        val expandedTimer = TextView(context).apply {
            setTextColor(Color.parseColor("#F3F4F6"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.MONOSPACE
            setPadding(dp(7f), 0, dp(4f), 0)
            visibility = View.GONE
        }
        expandedTimerView = expandedTimer
        dragHandle.addView(expandedTimer)

        pill.addView(dragHandle)

        val controls = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            setPadding(dp(4f), 0, 0, 0)
        }

        fun makeActionChip(
            label: String,
            bgHex: String,
            fgHex: String,
            marginEndDp: Float = 6f,
            onClick: () -> Unit
        ): TextView {
            return TextView(context).apply {
                text = label
                setTextColor(Color.parseColor(fgHex))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTypeface(null, Typeface.BOLD)
                gravity = Gravity.CENTER
                minHeight = dp(32f)
                isClickable = true
                isFocusable = false
                background = pillBg(Color.parseColor(bgHex), Color.parseColor("#24FFFFFF"))
                setPadding(dp(11f), dp(5f), dp(11f), dp(5f))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(marginEndDp) }
                setOnTouchListener { v, ev ->
                    when (ev.action) {
                        MotionEvent.ACTION_DOWN -> v.alpha = 0.6f
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> v.alpha = 1f
                    }
                    false
                }
                setOnClickListener {
                    Log.d(TAG, "Clicked chip='$text' status=${lastState.status}")
                    onClick()
                }
            }
        }

        val pauseBtn = makeActionChip("\u23F8", "#232734", "#F3F4F6") {
            when (lastState.status) {
                SessionLifecycleStatus.ACTIVE -> {
                    Log.d(TAG, "Clicked Pause -> sending ACTION_PAUSE")
                    LookoutCaptureService.sendCommand(context, LookoutCaptureService.ACTION_PAUSE)
                }
                SessionLifecycleStatus.PAUSED -> {
                    Log.d(TAG, "Clicked Resume -> sending ACTION_RESUME")
                    LookoutCaptureService.sendCommand(context, LookoutCaptureService.ACTION_RESUME)
                }
                else -> {
                    Log.d(TAG, "Clicked Rec -> collapsing & launching start_record")
                    setExpanded(false)
                    openStudio(OVERLAY_ACTION_START_RECORD)
                }
            }
        }
        pauseResumeBtn = pauseBtn
        controls.addView(pauseBtn)

        val stopChip = makeActionChip("\u23F9", "#EC3750", "#FFFFFF") {
            Log.d(TAG, "Clicked Stop -> sending ACTION_STOP")
            LookoutCaptureService.sendCommand(context, LookoutCaptureService.ACTION_STOP)
            setExpanded(false)
        }
        stopBtn = stopChip
        controls.addView(stopChip)

        val openChip = makeActionChip("App", "#1E2433", "#93C5FD") {
            Log.d(TAG, "Clicked App -> collapsing & launching open_app")
            setExpanded(false)
            openStudio(OVERLAY_ACTION_OPEN_APP)
        }
        controls.addView(openChip)

        val collapseChip = makeActionChip("\u2039", "#1B1E28", "#9CA3AF", marginEndDp = 0f) {
            Log.d(TAG, "Clicked Collapse")
            userManuallyCollapsed = true
            setExpanded(false)
        }
        controls.addView(collapseChip)

        expandedRow = controls
        pill.addView(controls)
        outer.addView(pill)

        var downRawX = 0f
        var downRawY = 0f
        var startX = savedX
        var startY = savedY
        var moved = false

        dragHandle.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startX = layoutParams?.x ?: 0
                    startY = layoutParams?.y ?: dp(6f)
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - downRawX).toInt()
                    val dy = (event.rawY - downRawY).toInt()
                    if (abs(dx) > dp(8f) || abs(dy) > dp(8f)) {
                        moved = true
                        layoutParams?.let { lp ->
                            lp.x = (startX + dx).coerceIn(-dp(180f), dp(180f))
                            lp.y = (startY + dy).coerceIn(dp(4f), dp(420f))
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
                        val nextExpanded = !isExpanded
                        Log.d(TAG, "Clicked dragHandle -> setExpanded($nextExpanded)")
                        userManuallyCollapsed = !nextExpanded
                        setExpanded(nextExpanded)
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

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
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
            Log.d(TAG, "Attached floating bar overlay at x=$savedX y=$savedY")
        }.onFailure { err ->
            Log.e(TAG, "Failed to attach floating bar overlay", err)
        }
    }

    private fun setExpanded(expanded: Boolean) {
        isExpanded = expanded
        expandedRow?.visibility = if (expanded) View.VISIBLE else View.GONE
        expandedTimerView?.visibility = if (expanded) View.VISIBLE else View.GONE
        val pill = pillContainer ?: return
        val outer = rootView ?: return
        val lp = layoutParams ?: return
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (expanded) {
            pill.setPadding(dp(12f), dp(6f), dp(8f), dp(6f))
            compactTimerView?.visibility = View.GONE
            lp.x = 0
            lp.y = prefs.getInt(KEY_OFFSET_Y, dp(6f)).coerceAtLeast(dp(6f))
            runCatching { wm.updateViewLayout(outer, lp) }
        } else {
            pill.setPadding(dp(10f), dp(6f), dp(10f), dp(6f))
            lp.x = prefs.getInt(KEY_OFFSET_X, 0)
            lp.y = prefs.getInt(KEY_OFFSET_Y, dp(6f)).coerceAtLeast(dp(4f))
            runCatching { wm.updateViewLayout(outer, lp) }
        }
        renderState(lastState)
    }

    private fun renderState(state: RecorderUiState) {
        val active = state.status == SessionLifecycleStatus.ACTIVE
        val paused = state.status == SessionLifecycleStatus.PAUSED
        val dotColor = when {
            active -> Color.parseColor("#EC3750")
            paused -> Color.parseColor("#F59E0B")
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
            expandedTimerView?.visibility = View.GONE
            if (active || paused) {
                compactTimerView?.text = timeStr
                compactTimerView?.visibility = View.VISIBLE
            } else {
                compactTimerView?.visibility = View.GONE
            }
        } else {
            compactTimerView?.visibility = View.GONE
            expandedTimerView?.visibility = View.VISIBLE
            expandedTimerView?.text = when {
                active -> timeStr
                paused -> "PAUSED"
                else -> "Lookout"
            }
            pauseResumeBtn?.text = when {
                active -> "\u23F8"
                paused -> "\u25B6"
                else -> "Rec"
            }
            stopBtn?.visibility = if (active || paused) View.VISIBLE else View.GONE
        }
    }

    private fun openStudio(action: String = OVERLAY_ACTION_OPEN_APP) {
        Log.d(TAG, "openStudio action=$action sdk=${Build.VERSION.SDK_INT}")
        val intent = Intent(context, MainActivity::class.java).apply {
            putExtra(EXTRA_OVERLAY_ACTION, action)
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            )
        }
        val requestCode = if (action == OVERLAY_ACTION_START_RECORD) 4101 else 4102
        val pi = PendingIntent.getActivity(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val sent = runCatching {
            if (Build.VERSION.SDK_INT >= 36) {
                val options = ActivityOptions.makeBasic()
                    .setPendingIntentBackgroundActivityStartMode(
                        ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_ALWAYS
                    )
                pi.send(context, 0, null, null, null, null, options.toBundle())
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                @Suppress("DEPRECATION")
                val options = ActivityOptions.makeBasic()
                    .setPendingIntentBackgroundActivityStartMode(
                        ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
                    )
                pi.send(context, 0, null, null, null, null, options.toBundle())
            } else {
                pi.send()
            }
            Log.d(TAG, "PendingIntent.send succeeded for action=$action")
            true
        }.onFailure { err ->
            Log.w(TAG, "PendingIntent.send failed for action=$action, falling back to startActivity", err)
        }.getOrDefault(false)

        if (!sent) {
            runCatching {
                context.startActivity(intent)
                Log.d(TAG, "Fallback startActivity succeeded for action=$action")
            }.onFailure { err ->
                Log.e(TAG, "Fallback startActivity failed for action=$action", err)
            }
        }
    }

    companion object {
        private const val TAG = "LookoutOverlay"
        const val EXTRA_OVERLAY_ACTION = "com.partofcosmos.lookout.EXTRA_OVERLAY_ACTION"
        const val OVERLAY_ACTION_START_RECORD = "start_record"
        const val OVERLAY_ACTION_OPEN_APP = "open_app"

        @Volatile
        private var instance: TopDotOverlayController? = null

        fun getInstance(context: Context): TopDotOverlayController =
            instance ?: synchronized(this) {
                instance ?: TopDotOverlayController(context.applicationContext).also { instance = it }
            }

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
