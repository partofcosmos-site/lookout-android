package com.partofcosmos.lookout.capture

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.CornerPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.transition.AutoTransition
import android.transition.TransitionManager
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.Display
import android.view.MotionEvent
import android.view.Surface
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.partofcosmos.lookout.MainActivity
import com.partofcosmos.lookout.protocol.SessionLifecycleStatus
import com.partofcosmos.lookout.protocol.SessionTimerRatchet
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min

enum class OverlayTheme(val label: String) {
    OBSIDIAN("Obsidian"),
    FROSTED("Frosted"),
    LIGHT_GLASS("Light"),
    CRIMSON_DARK("Crimson");

    companion object {
        fun fromName(name: String?): OverlayTheme =
            entries.firstOrNull { it.name == name } ?: OBSIDIAN
    }
}

enum class OverlaySize(val label: String, val scale: Float) {
    COMPACT("Compact", 0.86f),
    DEFAULT("Default", 1.0f),
    LARGE("Large", 1.16f);

    companion object {
        fun fromName(name: String?): OverlaySize =
            entries.firstOrNull { it.name == name } ?: DEFAULT
    }
}

data class OverlayConfig(
    val theme: OverlayTheme = OverlayTheme.OBSIDIAN,
    val size: OverlaySize = OverlaySize.DEFAULT,
    val opacityPct: Int = 100,
    val onlyWhileRecording: Boolean = false,
    val autoCollapseSec: Int = 0
)

enum class OverlayIconType {
    RECORD,
    PAUSE,
    PLAY,
    STOP,
    APP,
    COLLAPSE
}

/**
 * Custom anti-aliased vector Canvas icon button for the Floating Recording Bar.
 * Draws razor-sharp geometric symbols without relying on platform Unicode glyphs.
 */
class OverlayIconView(
    context: Context,
    private var iconType: OverlayIconType,
    private var iconColor: Int
) : View(context) {

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val playPath = Path()
    private val chevronPath = Path()
    private val rectF = RectF()

    fun updateIcon(type: OverlayIconType, color: Int) {
        if (iconType != type || iconColor != color) {
            iconType = type
            iconColor = color
            invalidate()
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val cx = w * 0.5f
        val cy = h * 0.5f
        val u = min(w, h)

        when (iconType) {
            OverlayIconType.RECORD -> {
                val crimson = Color.parseColor("#E5484D")
                strokePaint.color = crimson
                strokePaint.strokeWidth = u * 0.068f
                canvas.drawCircle(cx, cy, u * 0.27f, strokePaint)
                fillPaint.color = crimson
                fillPaint.pathEffect = null
                canvas.drawCircle(cx, cy, u * 0.165f, fillPaint)
            }

            OverlayIconType.PAUSE -> {
                fillPaint.color = iconColor
                fillPaint.pathEffect = null
                val barW = u * 0.115f
                val barH = u * 0.36f
                val gap = u * 0.095f
                val r = barW * 0.45f
                val top = cy - barH * 0.5f
                val bottom = cy + barH * 0.5f
                rectF.set(cx - gap * 0.5f - barW, top, cx - gap * 0.5f, bottom)
                canvas.drawRoundRect(rectF, r, r, fillPaint)
                rectF.set(cx + gap * 0.5f, top, cx + gap * 0.5f + barW, bottom)
                canvas.drawRoundRect(rectF, r, r, fillPaint)
            }

            OverlayIconType.PLAY -> {
                fillPaint.color = iconColor
                fillPaint.pathEffect = CornerPathEffect(u * 0.045f)
                val halfH = u * 0.195f
                val left = cx - u * 0.12f
                val right = cx + u * 0.185f
                playPath.reset()
                playPath.moveTo(left, cy - halfH)
                playPath.lineTo(right, cy)
                playPath.lineTo(left, cy + halfH)
                playPath.close()
                canvas.drawPath(playPath, fillPaint)
                fillPaint.pathEffect = null
            }

            OverlayIconType.STOP -> {
                fillPaint.color = iconColor
                fillPaint.pathEffect = null
                val half = u * 0.165f
                val r = u * 0.065f
                rectF.set(cx - half, cy - half, cx + half, cy + half)
                canvas.drawRoundRect(rectF, r, r, fillPaint)
            }

            OverlayIconType.APP -> {
                fillPaint.color = iconColor
                fillPaint.pathEffect = null
                val cell = u * 0.135f
                val gap = u * 0.075f
                val r = cell * 0.34f
                val startX = cx - cell - gap * 0.5f
                val startY = cy - cell - gap * 0.5f
                for (row in 0..1) {
                    for (col in 0..1) {
                        val l = startX + col * (cell + gap)
                        val t = startY + row * (cell + gap)
                        rectF.set(l, t, l + cell, t + cell)
                        canvas.drawRoundRect(rectF, r, r, fillPaint)
                    }
                }
            }

            OverlayIconType.COLLAPSE -> {
                strokePaint.color = iconColor
                strokePaint.strokeWidth = u * 0.072f
                val armX = u * 0.095f
                val armY = u * 0.17f
                chevronPath.reset()
                chevronPath.moveTo(cx + armX * 0.7f, cy - armY)
                chevronPath.lineTo(cx - armX * 1.1f, cy)
                chevronPath.lineTo(cx + armX * 0.7f, cy + armY)
                canvas.drawPath(chevronPath, strokePaint)
            }
        }
    }
}

private class DismissCircleView(context: Context) : View(context) {
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = Color.WHITE
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val cx = w * 0.5f
        val cy = h * 0.5f
        val u = min(w, h)
        strokePaint.strokeWidth = u * 0.055f
        val arm = u * 0.16f
        canvas.drawLine(cx - arm, cy - arm, cx + arm, cy + arm, strokePaint)
        canvas.drawLine(cx + arm, cy - arm, cx - arm, cy + arm, strokePaint)
    }
}

private data class OverlayThemeStyle(
    val pillFill: Int,
    val pillBorder: Int,
    val textPrimary: Int,
    val textSecondary: Int,
    val btnFill: Int,
    val btnBorder: Int,
    val iconPrimary: Int,
    val iconApp: Int,
    val iconCollapse: Int,
    val useBlurBehind: Boolean
)

/**
 * Iconic Dynamic Island / Samsung One UI-grade Floating Recording Bar.
 *
 * Placed strictly below the SystemUI StatusBar touch-intercept zone (omitting
 * FLAG_LAYOUT_IN_SCREEN and FLAG_LAYOUT_NO_LIMITS) so 100% of taps and drags
 * work reliably on Android 12-17 / One UI without ever getting hijacked by the
 * status bar or camera cutout.
 */
class TopDotOverlayController private constructor(private val context: Context) {
    private var lastActionTapMs: Long = 0L
    private var cachedEnabled: Boolean = true
    private var configLoadedOnce: Boolean = false

    private val mainHandler = Handler(Looper.getMainLooper())
    private val wm = context.getSystemService(WindowManager::class.java)
    private var rootView: LinearLayout? = null
    private var pillContainer: LinearLayout? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var pulseAnim: ObjectAnimator? = null

    private var dismissContainerView: FrameLayout? = null
    private var dismissCircleView: DismissCircleView? = null
    private var inDismissZone = false

    private var dotView: View? = null
    private var compactTimerView: TextView? = null
    private var expandedRow: LinearLayout? = null
    private var expandedTimerView: TextView? = null
    private var pauseResumeBtn: OverlayIconView? = null
    private var stopBtn: OverlayIconView? = null

    private var isExpanded = false
    private var userManuallyCollapsed = false
    private var lastLifecycle: SessionLifecycleStatus = SessionLifecycleStatus.IDLE
    @Volatile
    private var lastState: RecorderUiState = LookoutCaptureService.state.value
    private var currentConfig: OverlayConfig = loadConfig(context)
    private var cachedThemeStyle: OverlayThemeStyle? = null
    private var lastAttachFailureMs: Long = 0L

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }

    init {
        _overlayVisibleState.value = isEnabled(context)
    }

    private val autoCollapseRunnable = Runnable {
        if (isExpanded && rootView != null) {
            Log.d(TAG, "Auto-collapsing floating bar after ${currentConfig.autoCollapseSec}s")
            setExpanded(false, animate = true)
        }
    }

    fun showOrUpdate(state: RecorderUiState) {
        lastState = state
        runOnMain {
            val latest = lastState
            if (!configLoadedOnce) {
                currentConfig = loadConfig(context)
                cachedEnabled = isEnabled(context)
                configLoadedOnce = true
            }
            if (!cachedEnabled || (rootView == null && !Settings.canDrawOverlays(context))) {
                hideInternal()
                return@runOnMain
            }
            val nowRecording = latest.status == SessionLifecycleStatus.ACTIVE ||
                latest.status == SessionLifecycleStatus.PAUSED
            if (currentConfig.onlyWhileRecording && !nowRecording) {
                lastLifecycle = latest.status
                hideInternal()
                return@runOnMain
            }
            if (rootView == null) {
                attachView()
                if (rootView == null) return@runOnMain
            }
            val wasRecording = lastLifecycle == SessionLifecycleStatus.ACTIVE ||
                lastLifecycle == SessionLifecycleStatus.PAUSED
            if (nowRecording && !wasRecording) {
                userManuallyCollapsed = false
                setExpanded(true, animate = true)
            } else if (!nowRecording && wasRecording) {
                userManuallyCollapsed = false
                setExpanded(false, animate = true)
            }
            lastLifecycle = latest.status
            renderState(latest)
        }
    }

    fun applyConfig(context: Context, config: OverlayConfig) {
        currentConfig = config
        cachedEnabled = isEnabled(context)
        configLoadedOnce = true
        saveConfig(context, config)
        runOnMain {
            currentConfig = config
            if (!isEnabled(context) || !Settings.canDrawOverlays(context)) {
                hideInternal()
                return@runOnMain
            }
            val nowRecording = lastState.status == SessionLifecycleStatus.ACTIVE ||
                lastState.status == SessionLifecycleStatus.PAUSED
            if (config.onlyWhileRecording && !nowRecording) {
                hideInternal()
                return@runOnMain
            }
            val wasExpanded = isExpanded
            if (rootView != null) {
                hideInternal(preserveLifecycle = true)
            }
            attachView()
            setExpanded(wasExpanded, animate = false)
            renderState(lastState)
        }
    }

    fun resetPosition(context: Context) {
        val defaultY = dp(6f)
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_OFFSET_X, 0)
            .putInt(KEY_OFFSET_Y, defaultY)
            .apply()
        runOnMain {
            val outer = rootView ?: return@runOnMain
            val lp = layoutParams ?: return@runOnMain
            lp.x = 0
            lp.y = defaultY
            runCatching { wm.updateViewLayout(outer, lp) }
            Log.d(TAG, "Reset floating bar position to x=0 y=$defaultY")
        }
    }

    fun reclampForDisplayChange() {
        runOnMain {
            val outer = rootView ?: return@runOnMain
            val lp = layoutParams ?: return@runOnMain
            val maxHalfX = maxHalfOffsetX(outer.width)
            val maxY = maxOffsetY(outer.height)
            val clampedX = lp.x.coerceIn(-maxHalfX, maxHalfX)
            val clampedY = lp.y.coerceIn(dp(4f), maxY)
            if (clampedX != lp.x || clampedY != lp.y) {
                lp.x = clampedX
                lp.y = clampedY
                runCatching { wm.updateViewLayout(outer, lp) }
            }
        }
    }

    fun hide() {
        runOnMain { hideInternal() }
    }

    private fun hideInternal(preserveLifecycle: Boolean = false) {
        cancelAutoCollapse()
        hideDismissTarget()
        pulseAnim?.cancel()
        pulseAnim = null
        dotView?.animate()?.cancel()
        pillContainer?.animate()?.cancel()
        rootView?.let { v ->
            v.animate().cancel()
            if (v.isAttachedToWindow) {
                runCatching { wm.removeViewImmediate(v) }
                    .onFailure { runCatching { wm.removeView(v) } }
            } else {
                runCatching { wm.removeView(v) }
            }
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
        cachedThemeStyle = null
        isExpanded = false
        if (!preserveLifecycle) {
            userManuallyCollapsed = false
            lastLifecycle = SessionLifecycleStatus.IDLE
        }
    }

    private fun cancelAutoCollapse() {
        mainHandler.removeCallbacks(autoCollapseRunnable)
    }

    private fun scheduleAutoCollapseIfNeeded() {
        cancelAutoCollapse()
        val sec = currentConfig.autoCollapseSec
        if (isExpanded && sec > 0) {
            mainHandler.postDelayed(autoCollapseRunnable, sec * 1000L)
        }
    }

    private fun dp(value: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, context.resources.displayMetrics).toInt()

    private fun sdp(value: Float): Int = dp(value * currentConfig.size.scale).coerceAtLeast(1)

    private fun overlayWindowType(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

    private fun currentDisplaySize(): Pair<Int, Int> {
        val display = context.getSystemService(DisplayManager::class.java)
            ?.getDisplay(Display.DEFAULT_DISPLAY)
        if (display != null) {
            val mode = display.mode
            val rot = display.rotation
            val swapped = rot == Surface.ROTATION_90 || rot == Surface.ROTATION_270
            val w = if (swapped) mode.physicalHeight else mode.physicalWidth
            val h = if (swapped) mode.physicalWidth else mode.physicalHeight
            if (w > 0 && h > 0) return w to h
        }
        val dm = context.resources.displayMetrics
        return dm.widthPixels to dm.heightPixels
    }

    private fun maxHalfOffsetX(viewWidth: Int): Int {
        val (screenW, _) = currentDisplaySize()
        val halfW = if (viewWidth > 0) viewWidth / 2 else dp(36f)
        return (screenW / 2 - halfW - dp(4f)).coerceAtLeast(0)
    }

    private fun maxOffsetY(viewHeight: Int): Int {
        val (_, screenH) = currentDisplaySize()
        val h = if (viewHeight > 0) viewHeight else dp(48f)
        return (screenH - h - dp(24f)).coerceAtLeast(dp(200f))
    }

    private fun performConfirmHaptic(view: View) {
        val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            HapticFeedbackConstants.CONFIRM
        } else {
            HapticFeedbackConstants.LONG_PRESS
        }
        view.performHapticFeedback(code)
    }

    private fun showDismissTarget() {
        if (dismissContainerView != null) return
        inDismissZone = false

        val circleSize = dp(60f)
        val containerSize = dp(84f)
        val circle = DismissCircleView(context).apply {
            background = circleBg(DISMISS_FILL_IDLE, DISMISS_BORDER)
            elevation = 0f
            layoutParams = FrameLayout.LayoutParams(circleSize, circleSize, Gravity.CENTER)
        }
        val container = FrameLayout(context).apply {
            clipChildren = false
            clipToPadding = false
            alpha = 0f
            addView(circle)
        }

        val lp = WindowManager.LayoutParams(
            containerSize,
            containerSize,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = dp(48f)
        }

        runCatching {
            wm.addView(container, lp)
            dismissContainerView = container
            dismissCircleView = circle
            container.animate().alpha(1f).setDuration(140L).start()
        }.onFailure { err ->
            Log.w(TAG, "Failed to attach dismiss target overlay", err)
        }
    }

    private fun hideDismissTarget() {
        dismissCircleView?.animate()?.cancel()
        dismissContainerView?.let { v ->
            v.animate().cancel()
            runCatching { wm.removeView(v) }
        }
        dismissContainerView = null
        dismissCircleView = null
        inDismissZone = false
    }

    private fun isInsideDismissZone(rawX: Float, rawY: Float): Boolean {
        val circle = dismissCircleView
        val cx: Float
        val cy: Float
        if (circle != null && circle.isLaidOut && circle.width > 0 && circle.height > 0) {
            val loc = IntArray(2)
            circle.getLocationOnScreen(loc)
            cx = loc[0] + circle.width * 0.5f
            cy = loc[1] + circle.height * 0.5f
        } else {
            val (screenW, screenH) = currentDisplaySize()
            cx = screenW * 0.5f
            cy = (screenH - dp(48f) - dp(42f)).toFloat()
        }
        val dist = hypot((rawX - cx).toDouble(), (rawY - cy).toDouble()).toFloat()
        return dist <= dp(72f)
    }

    private fun updateDismissTargetHover(sourceView: View, rawX: Float, rawY: Float) {
        val circle = dismissCircleView ?: return
        val inside = isInsideDismissZone(rawX, rawY)
        if (inside == inDismissZone) return
        inDismissZone = inside
        if (inside) {
            sourceView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            (circle.background as? GradientDrawable)?.setColor(DISMISS_FILL_ACTIVE)
            circle.animate().scaleX(1.18f).scaleY(1.18f).setDuration(120L).start()
        } else {
            (circle.background as? GradientDrawable)?.setColor(DISMISS_FILL_IDLE)
            circle.animate().scaleX(1.0f).scaleY(1.0f).setDuration(120L).start()
        }
    }

    private fun attachDragOrTapListener(
        target: View,
        isButton: Boolean,
        onTap: () -> Unit
    ) {
        val touchSlop = dp(10f)
        var downRawX = 0f
        var downRawY = 0f
        var startX = 0
        var startY = 0
        var moved = false

        fun resetPressState(v: View) {
            if (isButton) {
                v.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(110L).start()
            }
        }

        target.setOnTouchListener { v, event ->
            val outer = rootView ?: return@setOnTouchListener false
            val lp = layoutParams ?: return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startX = lp.x
                    startY = lp.y
                    moved = false
                    if (isButton) {
                        v.animate().scaleX(0.90f).scaleY(0.90f).alpha(0.78f).setDuration(70L).start()
                    }
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - downRawX).toInt()
                    val dy = (event.rawY - downRawY).toInt()
                    if (!moved && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                        moved = true
                        resetPressState(v)
                        cancelAutoCollapse()
                        showDismissTarget()
                    }
                    if (moved) {
                        val maxHalfX = maxHalfOffsetX(outer.width)
                        val maxY = maxOffsetY(outer.height)
                        lp.x = (startX + dx).coerceIn(-maxHalfX, maxHalfX)
                        lp.y = (startY + dy).coerceIn(dp(4f), maxY)
                        runCatching { wm.updateViewLayout(outer, lp) }
                        updateDismissTargetHover(v, event.rawX, event.rawY)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    resetPressState(v)
                    if (moved) {
                        val shouldDismiss = isInsideDismissZone(event.rawX, event.rawY)
                        hideDismissTarget()
                        if (shouldDismiss) {
                            performConfirmHaptic(v)
                            Log.d(TAG, "Dismissed floating bar via bottom drop target")
                            setEnabled(context, false)
                            hideInternal()
                        } else {
                            val maxHalfX = maxHalfOffsetX(outer.width)
                            lp.x = lp.x.coerceIn(-maxHalfX, maxHalfX)
                            lp.y = lp.y.coerceAtLeast(dp(4f))
                            runCatching { wm.updateViewLayout(outer, lp) }
                            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                                .edit()
                                .putInt(KEY_OFFSET_X, lp.x)
                                .putInt(KEY_OFFSET_Y, lp.y)
                                .apply()
                            scheduleAutoCollapseIfNeeded()
                        }
                    } else {
                        v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                        onTap()
                    }
                    moved = false
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    resetPressState(v)
                    if (moved) {
                        hideDismissTarget()
                        scheduleAutoCollapseIfNeeded()
                    }
                    moved = false
                    true
                }
                else -> false
            }
        }
    }

    private fun themeStyle(theme: OverlayTheme): OverlayThemeStyle {
        val blurSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            runCatching { wm.isCrossWindowBlurEnabled }.getOrDefault(false)
        return when (theme) {
            OverlayTheme.OBSIDIAN -> OverlayThemeStyle(
                pillFill = Color.parseColor("#EB0B0B0D"),
                pillBorder = Color.parseColor("#26FFFFFF"),
                textPrimary = Color.parseColor("#F4F4F5"),
                textSecondary = Color.parseColor("#A1A1AA"),
                btnFill = Color.parseColor("#18181B"),
                btnBorder = Color.parseColor("#26FFFFFF"),
                iconPrimary = Color.parseColor("#F4F4F5"),
                iconApp = Color.parseColor("#F4F4F5"),
                iconCollapse = Color.parseColor("#A1A1AA"),
                useBlurBehind = false
            )
            OverlayTheme.FROSTED -> OverlayThemeStyle(
                pillFill = Color.parseColor(if (blurSupported) "#CC0B0B0D" else "#EB0B0B0D"),
                pillBorder = Color.parseColor("#26FFFFFF"),
                textPrimary = Color.parseColor("#F4F4F5"),
                textSecondary = Color.parseColor("#A1A1AA"),
                btnFill = Color.parseColor("#22FFFFFF"),
                btnBorder = Color.parseColor("#26FFFFFF"),
                iconPrimary = Color.parseColor("#F4F4F5"),
                iconApp = Color.parseColor("#F4F4F5"),
                iconCollapse = Color.parseColor("#A1A1AA"),
                useBlurBehind = blurSupported
            )
            OverlayTheme.LIGHT_GLASS -> OverlayThemeStyle(
                pillFill = Color.parseColor("#EBF4F4F5"),
                pillBorder = Color.parseColor("#260B0B0D"),
                textPrimary = Color.parseColor("#0B0B0D"),
                textSecondary = Color.parseColor("#52525B"),
                btnFill = Color.parseColor("#140B0B0D"),
                btnBorder = Color.parseColor("#200B0B0D"),
                iconPrimary = Color.parseColor("#0B0B0D"),
                iconApp = Color.parseColor("#0B0B0D"),
                iconCollapse = Color.parseColor("#52525B"),
                useBlurBehind = blurSupported
            )
            OverlayTheme.CRIMSON_DARK -> OverlayThemeStyle(
                pillFill = Color.parseColor("#EB120A0C"),
                pillBorder = Color.parseColor("#4DE5484D"),
                textPrimary = Color.parseColor("#F4F4F5"),
                textSecondary = Color.parseColor("#A1A1AA"),
                btnFill = Color.parseColor("#221215"),
                btnBorder = Color.parseColor("#3DE5484D"),
                iconPrimary = Color.parseColor("#F4F4F5"),
                iconApp = Color.parseColor("#F4F4F5"),
                iconCollapse = Color.parseColor("#A1A1AA"),
                useBlurBehind = false
            )
        }
    }

    private fun pillBg(fillColor: Int, strokeColor: Int, radiusDp: Float = 999f): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setColor(fillColor)
            setStroke(dp(1f).coerceAtLeast(1), strokeColor)
        }
    }

    private fun circleBg(fillColor: Int, strokeColor: Int): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(fillColor)
            setStroke(dp(1f).coerceAtLeast(1), strokeColor)
        }
    }

    private fun attachView() {
        val nowMs = System.currentTimeMillis()
        if (lastAttachFailureMs > 0L && (nowMs - lastAttachFailureMs) < 10_000L) {
            return
        }
        val style = themeStyle(currentConfig.theme).also { cachedThemeStyle = it }
        val scale = currentConfig.size.scale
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
            background = pillBg(style.pillFill, style.pillBorder)
            setPadding(sdp(11f), sdp(6f), sdp(11f), sdp(6f))
            elevation = 0f
            alpha = (currentConfig.opacityPct.coerceIn(50, 100) / 100f)
            isClickable = false
            isFocusable = false
        }

        // Drag & expand/collapse handle (all buttons also support drag-to-move)
        val dragHandle = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = false
            contentDescription = "Lookout Floating Bar"
            minimumHeight = sdp(32f)
            setPadding(sdp(2f), sdp(2f), sdp(4f), sdp(2f))
        }

        val dotSize = sdp(9f)
        val dot = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dotSize, dotSize)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#E5484D"))
            }
        }
        dragHandle.addView(dot)

        val timerText = TextView(context).apply {
            setTextColor(style.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f * scale)
            typeface = Typeface.MONOSPACE
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                fontFeatureSettings = "tnum"
            }
            includeFontPadding = false
            maxLines = 1
            isSingleLine = true
            setPadding(sdp(7f), 0, sdp(2f), 0)
            visibility = View.GONE
        }
        dragHandle.addView(timerText)

        val expandedTimer = TextView(context).apply {
            setTextColor(style.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f * scale)
            typeface = Typeface.MONOSPACE
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                fontFeatureSettings = "tnum"
            }
            includeFontPadding = false
            maxLines = 1
            isSingleLine = true
            setPadding(sdp(7f), 0, sdp(4f), 0)
            visibility = View.GONE
        }
        dragHandle.addView(expandedTimer)

        pill.addView(dragHandle)

        val controls = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            setPadding(sdp(4f), 0, 0, 0)
        }

        val btnDiameter = sdp(32f)

        fun makeIconButton(
            iconType: OverlayIconType,
            fillColor: Int,
            borderColor: Int,
            iconColor: Int,
            desc: String,
            marginEndDp: Float = 6f,
            onClick: () -> Unit
        ): OverlayIconView {
            return OverlayIconView(context, iconType, iconColor).apply {
                contentDescription = desc
                isClickable = true
                isFocusable = false
                background = circleBg(fillColor, borderColor)
                layoutParams = LinearLayout.LayoutParams(btnDiameter, btnDiameter).apply {
                    marginEnd = if (marginEndDp > 0f) sdp(marginEndDp) else 0
                }
                attachDragOrTapListener(this, isButton = true) {
                    Log.d(TAG, "Clicked icon='$contentDescription' status=${lastState.status}")
                    onClick()
                }
            }
        }

        val pauseBtn = makeIconButton(
            iconType = OverlayIconType.RECORD,
            fillColor = style.btnFill,
            borderColor = style.btnBorder,
            iconColor = style.iconPrimary,
            desc = "Rec"
        ) {
            val nowMs = SystemClock.elapsedRealtime()
            if (nowMs - lastActionTapMs < 150L) return@makeIconButton
            lastActionTapMs = nowMs
            when (lastState.status) {
                SessionLifecycleStatus.ACTIVE -> {
                    Log.d(TAG, "Clicked Pause -> sending ACTION_PAUSE")
                    LookoutCaptureService.sendCommand(context, LookoutCaptureService.ACTION_PAUSE)
                    scheduleAutoCollapseIfNeeded()
                }
                SessionLifecycleStatus.PAUSED -> {
                    Log.d(TAG, "Clicked Resume -> sending ACTION_RESUME")
                    LookoutCaptureService.sendCommand(context, LookoutCaptureService.ACTION_RESUME)
                    scheduleAutoCollapseIfNeeded()
                }
                else -> {
                    Log.d(TAG, "Clicked Rec -> launching start_record then collapsing")
                    openStudio(OVERLAY_ACTION_START_RECORD)
                    setExpanded(false, animate = true)
                }
            }
        }
        controls.addView(pauseBtn)

        val stopButton = makeIconButton(
            iconType = OverlayIconType.STOP,
            fillColor = Color.parseColor("#E5484D"),
            borderColor = Color.parseColor("#26FFFFFF"),
            iconColor = Color.WHITE,
            desc = "Stop"
        ) {
            val nowMs = SystemClock.elapsedRealtime()
            if (nowMs - lastActionTapMs < 150L) return@makeIconButton
            lastActionTapMs = nowMs
            Log.d(TAG, "Clicked Stop -> sending ACTION_STOP")
            LookoutCaptureService.sendCommand(context, LookoutCaptureService.ACTION_STOP)
            setExpanded(false, animate = true)
        }
        controls.addView(stopButton)

        val openButton = makeIconButton(
            iconType = OverlayIconType.APP,
            fillColor = style.btnFill,
            borderColor = style.btnBorder,
            iconColor = style.iconApp,
            desc = "App"
        ) {
            Log.d(TAG, "Clicked App -> launching open_app then collapsing")
            openStudio(OVERLAY_ACTION_OPEN_APP)
            setExpanded(false, animate = true)
        }
        controls.addView(openButton)

        val collapseButton = makeIconButton(
            iconType = OverlayIconType.COLLAPSE,
            fillColor = style.btnFill,
            borderColor = style.btnBorder,
            iconColor = style.iconCollapse,
            desc = "Collapse",
            marginEndDp = 0f
        ) {
            Log.d(TAG, "Clicked Collapse")
            userManuallyCollapsed = true
            setExpanded(false, animate = true)
        }
        controls.addView(collapseButton)

        pill.addView(controls)
        outer.addView(pill)

        attachDragOrTapListener(dragHandle, isButton = false) {
            val nextExpanded = !isExpanded
            Log.d(TAG, "Clicked dragHandle -> setExpanded($nextExpanded)")
            userManuallyCollapsed = !nextExpanded
            setExpanded(nextExpanded, animate = true)
        }

        var flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
        if (style.useBlurBehind && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            flags = flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND
        }

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayWindowType(),
            flags,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            x = savedX
            y = savedY
            if (style.useBlurBehind && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                runCatching { blurBehindRadius = dp(18f) }
            }
        }

        runCatching {
            wm.addView(outer, lp)
            rootView = outer
            pillContainer = pill
            layoutParams = lp
            dotView = dot
            compactTimerView = timerText
            expandedTimerView = expandedTimer
            pauseResumeBtn = pauseBtn
            stopBtn = stopButton
            expandedRow = controls
            lastAttachFailureMs = 0L
            Log.d(TAG, "Attached floating bar overlay theme=${currentConfig.theme} size=${currentConfig.size} opacity=${currentConfig.opacityPct}% at x=$savedX y=$savedY")
        }.onFailure { err ->
            lastAttachFailureMs = System.currentTimeMillis()
            Log.e(TAG, "Failed to attach floating bar overlay", err)
        }
    }

    private fun setExpanded(expanded: Boolean, animate: Boolean = true) {
        val pill = pillContainer ?: return
        val outer = rootView ?: return
        val lp = layoutParams ?: return

        if (animate) {
            runCatching {
                TransitionManager.beginDelayedTransition(
                    pill,
                    AutoTransition().apply {
                        duration = 180L
                        interpolator = DecelerateInterpolator()
                    }
                )
            }
        }

        isExpanded = expanded
        expandedRow?.visibility = if (expanded) View.VISIBLE else View.GONE
        expandedTimerView?.visibility = if (expanded) View.VISIBLE else View.GONE

        if (expanded) {
            pill.setPadding(sdp(12f), sdp(6f), sdp(8f), sdp(6f))
            compactTimerView?.visibility = View.GONE
            scheduleAutoCollapseIfNeeded()
        } else {
            cancelAutoCollapse()
            pill.setPadding(sdp(10f), sdp(6f), sdp(10f), sdp(6f))
        }

        renderState(lastState)

        val (screenW, screenH) = currentDisplaySize()
        outer.measure(
            View.MeasureSpec.makeMeasureSpec(screenW, View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(screenH, View.MeasureSpec.AT_MOST)
        )
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val targetX = if (expanded) lp.x else prefs.getInt(KEY_OFFSET_X, lp.x)
        val maxHalfX = maxHalfOffsetX(outer.measuredWidth)
        lp.x = targetX.coerceIn(-maxHalfX, maxHalfX)
        lp.y = lp.y.coerceAtLeast(dp(4f))
        runCatching { wm.updateViewLayout(outer, lp) }
    }

    private fun renderState(state: RecorderUiState) {
        val style = cachedThemeStyle ?: themeStyle(currentConfig.theme).also { cachedThemeStyle = it }
        val active = state.status == SessionLifecycleStatus.ACTIVE
        val paused = state.status == SessionLifecycleStatus.PAUSED
        val dotColor = when {
            active -> Color.parseColor("#E5484D")
            paused -> Color.parseColor("#E59400")
            else -> Color.parseColor("#30A46C")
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
                compactTimerView?.setTextColor(if (active) style.textPrimary else style.textSecondary)
                compactTimerView?.text = timeStr
                compactTimerView?.visibility = View.VISIBLE
            } else {
                compactTimerView?.visibility = View.GONE
            }
        } else {
            compactTimerView?.visibility = View.GONE
            expandedTimerView?.visibility = View.VISIBLE
            expandedTimerView?.setTextColor(if (active) style.textPrimary else style.textSecondary)
            expandedTimerView?.text = when {
                active -> timeStr
                paused -> "PAUSED"
                else -> "Lookout"
            }
            when {
                active -> {
                    pauseResumeBtn?.updateIcon(OverlayIconType.PAUSE, style.iconPrimary)
                    pauseResumeBtn?.contentDescription = "Pause"
                }
                paused -> {
                    pauseResumeBtn?.updateIcon(OverlayIconType.PLAY, style.iconPrimary)
                    pauseResumeBtn?.contentDescription = "Resume"
                }
                else -> {
                    pauseResumeBtn?.updateIcon(OverlayIconType.RECORD, style.iconPrimary)
                    pauseResumeBtn?.contentDescription = "Rec"
                }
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
        val creatorBundle = if (Build.VERSION.SDK_INT >= 36) {
            runCatching {
                ActivityOptions.makeBasic()
                    .setPendingIntentCreatorBackgroundActivityStartMode(
                        ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_ALWAYS
                    )
                    .toBundle()
            }.getOrNull()
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            runCatching {
                @Suppress("DEPRECATION")
                ActivityOptions.makeBasic()
                    .setPendingIntentCreatorBackgroundActivityStartMode(
                        ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
                    )
                    .toBundle()
            }.getOrNull()
        } else {
            null
        }
        val pi = if (creatorBundle != null) {
            PendingIntent.getActivity(
                context,
                requestCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                creatorBundle
            )
        } else {
            PendingIntent.getActivity(
                context,
                requestCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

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

        private val DISMISS_FILL_IDLE = Color.parseColor("#EB0B0B0D")
        private val DISMISS_FILL_ACTIVE = Color.parseColor("#E5484D")
        private val DISMISS_BORDER = Color.parseColor("#26FFFFFF")

        private val _overlayVisibleState = MutableStateFlow(false)
        val overlayVisibleState: StateFlow<Boolean> = _overlayVisibleState.asStateFlow()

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
        private const val KEY_THEME = "overlay_theme"
        private const val KEY_SIZE = "overlay_size"
        private const val KEY_OPACITY_PCT = "overlay_opacity_pct"
        private const val KEY_ONLY_WHILE_RECORDING = "overlay_only_while_recording"
        private const val KEY_AUTO_COLLAPSE_SEC = "overlay_auto_collapse_sec"

        fun isEnabled(context: Context): Boolean =
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_ENABLED, false)
                .also { _overlayVisibleState.value = it }

        fun setEnabled(context: Context, enabled: Boolean) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_ENABLED, enabled).apply()
            _overlayVisibleState.value = enabled
        }

        fun loadConfig(context: Context): OverlayConfig {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            return OverlayConfig(
                theme = OverlayTheme.fromName(prefs.getString(KEY_THEME, OverlayTheme.OBSIDIAN.name)),
                size = OverlaySize.fromName(prefs.getString(KEY_SIZE, OverlaySize.DEFAULT.name)),
                opacityPct = prefs.getInt(KEY_OPACITY_PCT, 100).coerceIn(50, 100),
                onlyWhileRecording = prefs.getBoolean(KEY_ONLY_WHILE_RECORDING, false),
                autoCollapseSec = prefs.getInt(KEY_AUTO_COLLAPSE_SEC, 0)
            )
        }

        fun saveConfig(context: Context, config: OverlayConfig) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_THEME, config.theme.name)
                .putString(KEY_SIZE, config.size.name)
                .putInt(KEY_OPACITY_PCT, config.opacityPct)
                .putBoolean(KEY_ONLY_WHILE_RECORDING, config.onlyWhileRecording)
                .putInt(KEY_AUTO_COLLAPSE_SEC, config.autoCollapseSec)
                .apply()
        }
    }
}
