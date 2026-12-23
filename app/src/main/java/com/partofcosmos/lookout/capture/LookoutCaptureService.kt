package com.partofcosmos.lookout.capture

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.ComponentCallbacks2
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.PixelFormat
import android.graphics.Rect
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.service.quicksettings.TileService
import android.util.Log
import android.view.Surface
import android.view.WindowManager
import android.view.Display
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.partofcosmos.lookout.BuildConfig
import com.partofcosmos.lookout.MainActivity
import com.partofcosmos.lookout.R
import com.partofcosmos.lookout.protocol.CaptureMode
import com.partofcosmos.lookout.protocol.CapturedFrame
import com.partofcosmos.lookout.protocol.HackatimeClient
import com.partofcosmos.lookout.protocol.LookoutApiClient
import com.partofcosmos.lookout.protocol.SessionConflictException
import com.partofcosmos.lookout.protocol.SessionLifecycleStatus
import com.partofcosmos.lookout.protocol.SessionTimerRatchet
import com.partofcosmos.lookout.shizuku.ShizukuCaptureManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.Instant
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.math.max
import kotlin.math.roundToInt

enum class CaptureHealth {
    CAPTURING,
    STATIC_HOLD,
    APP_HIDDEN,
    UPLOADING,
    STALE_CAPTURE,
    SOURCE_LOSS
}

data class RecorderUiState(
    val token: String = "",
    val mode: CaptureMode = CaptureMode.SCREEN,
    val status: SessionLifecycleStatus = SessionLifecycleStatus.IDLE,
    val displaySeconds: Int = 0,
    val trackedSeconds: Int = 0,
    val screenshotCount: Int = 0,
    val lastCaptureIso: String? = null,
    val nextExpectedAtIso: String? = null,
    val nextCaptureRemainingSec: Int = 0,
    val lastUploadLatencyMs: Long? = null,
    val lastError: String? = null,
    val latestPreviewJpeg: ByteArray? = null,
    val latestFrameWidth: Int = 0,
    val latestFrameHeight: Int = 0,
    val latestFramePath: String? = null,
    val localMp4Path: String? = null,
    val encodedDurationSec: Float = 0f,
    val encodedFps: Int = 0,
    val orientationLabel: String = "PORTRAIT",
    val recentFrames: List<ByteArray> = emptyList(),
    val compiledVideoUrl: String? = null,
    val redirectUrl: String? = null,
    val panelUrl: String? = null,
    val isLocalMode: Boolean = false,
    val clipsMode: Boolean = false,
    val clipBufferCount: Int = 0,
    val localIntervalSec: Int = 5,
    val isCompilingPollActive: Boolean = false,
    val skippedBlankFrames: Int = 0,
    val editHoldUntil: String? = null,
    val captureHealth: CaptureHealth = CaptureHealth.CAPTURING,
    val isSingleAppMode: Boolean = false,
    val staleCaptureBanner: String? = null
)

class LookoutCaptureService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val api = LookoutApiClient(
        clientInfo = "Lookout Android/${BuildConfig.VERSION_NAME} (Android ${Build.VERSION.RELEASE})"
    )
    private val ratchet = SessionTimerRatchet()
    private val hackatimeClient = HackatimeClient()

    private val captureLock = Any()
    private var mediaProjection: MediaProjection? = null
    private var mediaProjectionCallback: MediaProjection.Callback? = null
    @Volatile private var usingShizukuMirror: Boolean = false
    @Volatile private var isCapturedContentVisible: Boolean = true
    @Volatile private var isSingleAppMode: Boolean = false
    @Volatile private var lastValidScreenFrame: CapturedFrame? = null
    @Volatile private var lastConfirmedAtMs: Long = 0L
    @Volatile private var lastSlotAtMs: Long = 0L
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var displayListener: DisplayManager.DisplayListener? = null
    @Volatile private var currentCaptureW: Int = 0
    @Volatile private var currentCaptureH: Int = 0
    private var currentCaptureDpi: Int = 0
    private var reusableCaptureBitmap: Bitmap? = null
    private var reusableCropBitmap: Bitmap? = null
    private var captureCropCanvas: Canvas? = null
    private val captureCropRect = Rect()
    private val captureJpegStream = ByteArrayOutputStream(192 * 1024)
    private val shizukuJpegStream = ByteArrayOutputStream(192 * 1024)
    @Volatile private var isInForeground: Boolean = false
    @Volatile private var lastTopDotSignature: String? = null

    private var cameraThread: HandlerThread? = null
    private var cameraHandler: Handler? = null
    private var activeCameraId: String? = null
    private var activeMode: CaptureMode = CaptureMode.SCREEN
    private var localCadenceMs: Long = 5_000L
    private val clipBuffer = mutableListOf<CapturedFrame>()
    private var clipFrameIntervalMs: Long = computeClipCadenceMs(60_000L)
    private var consecutiveClipFailures: Int = 0
    private var clipsLatchedOff: Boolean = false

    private var wakeLock: PowerManager.WakeLock? = null
    private val lifecycleMutex = Mutex()
    private val transitionEpoch = AtomicLong(0L)
    @Volatile private var pendingServerPauseCoalesced: Boolean = false
    private val lifecycleChannel = Channel<LifecycleCmd>(Channel.UNLIMITED)
    private var loopJob: Job? = null
    private var tickerJob: Job? = null
    private var compilePollJob: Job? = null
    @Volatile private var activeToken: String? = null
    private var topDotOverlay: TopDotOverlayController? = null

    private sealed class LifecycleCmd {
        data class Pause(
            val token: String,
            val epoch: Long,
            val snapshotFrame: CapturedFrame?,
            val fromSourceLoss: Boolean
        ) : LifecycleCmd()
        data class Resume(
            val token: String,
            val epoch: Long,
            val alreadyOptimistic: Boolean
        ) : LifecycleCmd()
        data class Stop(
            val token: String,
            val epoch: Long,
            val openEditHold: Boolean,
            val wasPaused: Boolean,
            val snapshotFrame: CapturedFrame?
        ) : LifecycleCmd()
        data class Discard(val epoch: Long) : LifecycleCmd()
    }

    override fun onCreate() {
        super.onCreate()
        activeInstance = this
        startLifecycleActor()
    }

    private fun startLifecycleActor() {
        scope.launch {
            for (cmd in lifecycleChannel) {
                runCatching {
                    when (cmd) {
                        is LifecycleCmd.Pause -> processPauseSync(cmd)
                        is LifecycleCmd.Resume -> processResumeSync(cmd)
                        is LifecycleCmd.Stop -> stopActiveSession(
                            openEditHold = cmd.openEditHold,
                            wasPaused = cmd.wasPaused,
                            snapshotFrame = cmd.snapshotFrame
                        )
                        is LifecycleCmd.Discard -> discardActiveSession()
                    }
                }.onFailure { err ->
                    if (err is CancellationException) throw err
                    Log.w(TAG, "Lifecycle actor error for $cmd", err)
                }
            }
        }
    }

    internal fun dispatchInstantLifecycleCommand(action: String): Boolean {
        val token = activeToken ?: return false
        val isLocal = LookoutApiClient.isLocalToken(token)
        when (action) {
            ACTION_PAUSE -> {
                if (_state.value.status != SessionLifecycleStatus.ACTIVE) return true
                val epoch = transitionEpoch.incrementAndGet()
                pendingServerPauseCoalesced = false
                ratchet.onSessionInactive(dropInterpolatedRemainder = false)
                tickerJob?.cancel()
                tickerJob = null
                loopJob?.cancel()
                releaseWakeLock()
                val snapshot = lastValidScreenFrame
                val secs = ratchet.getDisplaySeconds()
                _state.update {
                    it.copy(
                        status = SessionLifecycleStatus.PAUSED,
                        trackedSeconds = if (isLocal) secs else it.trackedSeconds,
                        displaySeconds = secs,
                        nextCaptureRemainingSec = 0,
                        lastError = null
                    )
                }
                notifyQuickSettingsTile()
                val label = if (isLocal) "Local Paused" else "Paused"
                updateNotification("$label · ${SessionTimerRatchet.formatDuration(secs)}", isPaused = true)
                syncTopDotIfChanged(_state.value, force = true)
                lifecycleChannel.trySend(LifecycleCmd.Pause(token, epoch, snapshot, fromSourceLoss = false))
                return true
            }
            ACTION_RESUME -> {
                if (_state.value.status != SessionLifecycleStatus.PAUSED) return true
                isUiHidden = false
                val epoch = transitionEpoch.incrementAndGet()
                val sourceReady = activeMode == CaptureMode.CAMERA || usingShizukuMirror || mediaProjection != null
                if (sourceReady) {
                    acquireWakeLock()
                    ratchet.startTicking()
                    val secs = ratchet.getDisplaySeconds()
                    _state.update {
                        it.copy(
                            status = SessionLifecycleStatus.ACTIVE,
                            displaySeconds = secs,
                            lastError = null
                        )
                    }
                    notifyQuickSettingsTile()
                    val label = if (isLocal) "Local Studio" else "Recording"
                    updateNotification("$label · ${SessionTimerRatchet.formatDuration(secs)}", isPaused = false)
                    syncTopDotIfChanged(_state.value, force = true)
                }
                lifecycleChannel.trySend(LifecycleCmd.Resume(token, epoch, alreadyOptimistic = sourceReady))
                return true
            }
            ACTION_STOP, ACTION_STOP_AND_EDIT -> {
                val curStatus = _state.value.status
                if (curStatus == SessionLifecycleStatus.COMPILING ||
                    curStatus == SessionLifecycleStatus.COMPLETE ||
                    curStatus == SessionLifecycleStatus.STOPPED
                ) return true
                val wasPaused = curStatus == SessionLifecycleStatus.PAUSED
                val epoch = transitionEpoch.incrementAndGet()
                clearLmkRecoveryCheckpoint()
                ratchet.beginHold()
                tickerJob?.cancel()
                tickerJob = null
                loopJob?.cancel()
                val snapshot = lastValidScreenFrame
                _state.update {
                    it.copy(
                        status = SessionLifecycleStatus.COMPILING,
                        nextCaptureRemainingSec = 0
                    )
                }
                notifyQuickSettingsTile()
                updateNotification("Finalizing timelapse...", isPaused = true)
                syncTopDotIfChanged(_state.value, force = true)
                lifecycleChannel.trySend(
                    LifecycleCmd.Stop(
                        token = token,
                        epoch = epoch,
                        openEditHold = (action == ACTION_STOP_AND_EDIT),
                        wasPaused = wasPaused,
                        snapshotFrame = snapshot
                    )
                )
                return true
            }
            ACTION_DISCARD -> {
                val epoch = transitionEpoch.incrementAndGet()
                clearLmkRecoveryCheckpoint()
                tickerJob?.cancel()
                tickerJob = null
                loopJob?.cancel()
                lifecycleChannel.trySend(LifecycleCmd.Discard(epoch))
                return true
            }
            else -> return false
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        topDotOverlay?.reclampForDisplayChange()
        if (activeMode == CaptureMode.SCREEN && (virtualDisplay != null || usingShizukuMirror)) {
            scope.launch { syncVirtualDisplayOrientationIfNeeded() }
        }
    }

    private fun saveLmkRecoveryCheckpoint(
        token: String,
        intervalSec: Int,
        mode: CaptureMode = activeMode,
        screenshotCount: Int = _state.value.screenshotCount,
        trackedSeconds: Int = _state.value.trackedSeconds,
        clipsMode: Boolean = _state.value.clipsMode,
        useShizuku: Boolean = usingShizukuMirror,
        commitSync: Boolean = false
    ) {
        runCatching {
            val editor = getSharedPreferences(PREFS_LMK_RECOVERY, MODE_PRIVATE).edit()
                .putString(KEY_LMK_TOKEN, token)
                .putInt(KEY_LMK_INTERVAL, intervalSec)
                .putString(KEY_LMK_MODE, mode.name)
                .putInt(KEY_LMK_SCREENSHOT_COUNT, screenshotCount)
                .putInt(KEY_LMK_TRACKED_SECONDS, trackedSeconds)
                .putBoolean(KEY_LMK_CLIPS_MODE, clipsMode)
                .putBoolean(KEY_LMK_SHIZUKU, useShizuku)
            if (commitSync) editor.commit() else editor.apply()
        }
    }

    private fun clearLmkRecoveryCheckpoint() {
        runCatching {
            getSharedPreferences(PREFS_LMK_RECOVERY, MODE_PRIVATE).edit()
                .remove(KEY_LMK_TOKEN)
                .remove(KEY_LMK_INTERVAL)
                .remove(KEY_LMK_MODE)
                .remove(KEY_LMK_SCREENSHOT_COUNT)
                .remove(KEY_LMK_TRACKED_SECONDS)
                .remove(KEY_LMK_CLIPS_MODE)
                .remove(KEY_LMK_SHIZUKU)
                .apply()
        }
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        Log.w(TAG, "Foreground service timeout (startId=$startId, fgsType=$fgsType) - stopping cleanly")
        clearLmkRecoveryCheckpoint()
        val hasActive = activeToken != null
        if (hasActive) {
            scope.launch {
                runCatching { stopActiveSession(openEditHold = false) }
            }
        } else {
            runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
            isInForeground = false
            stopSelf(startId)
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            isUiHidden = true
            val clearPreview = level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND
            _state.update { cur ->
                if (cur.recentFrames.isNotEmpty() || (clearPreview && cur.latestPreviewJpeg != null)) {
                    cur.copy(
                        recentFrames = emptyList(),
                        latestPreviewJpeg = if (clearPreview) null else cur.latestPreviewJpeg
                    )
                } else cur
            }
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        isUiHidden = true
        _state.update { it.copy(recentFrames = emptyList(), latestPreviewJpeg = null) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null) {
            // Auto-recover seamlessly only if Android lmkd killed a Shizuku screen session
            val prefs = getSharedPreferences(PREFS_LMK_RECOVERY, MODE_PRIVATE)
            val savedToken = prefs.getString(KEY_LMK_TOKEN, null)
            val savedMode = prefs.getString(KEY_LMK_MODE, null)
            val savedShizuku = prefs.getBoolean(KEY_LMK_SHIZUKU, false)
            val savedInterval = prefs.getInt(KEY_LMK_INTERVAL, 5).coerceIn(2, 60)
            val savedCount = prefs.getInt(KEY_LMK_SCREENSHOT_COUNT, 0).coerceAtLeast(0)
            val savedTracked = prefs.getInt(KEY_LMK_TRACKED_SECONDS, 0).coerceAtLeast(0)
            val savedClipsMode = if (prefs.contains(KEY_LMK_CLIPS_MODE)) {
                prefs.getBoolean(KEY_LMK_CLIPS_MODE, false)
            } else null
            val canAutoRecoverShizuku = !savedToken.isNullOrBlank() &&
                savedMode == CaptureMode.SCREEN.name &&
                savedShizuku &&
                ShizukuCaptureManager.isAvailableAndGranted()
            if (canAutoRecoverShizuku) {
                isUiHidden = true
                localCadenceMs = savedInterval * 1000L
                val fgsOk = startForegroundCompat(
                    "Auto-recovered (low RAM) \u00B7 Shizuku",
                    isCamera = false,
                    isPaused = false,
                    useDataSync = true
                )
                if (fgsOk) {
                    scope.launch {
                        startShizukuScreenSession(
                            token = savedToken!!,
                            intervalSec = savedInterval,
                            restoredCount = savedCount,
                            restoredTrackedSeconds = savedTracked,
                            restoredClipsMode = savedClipsMode
                        )
                    }
                    return START_STICKY
                }
            }
            clearLmkRecoveryCheckpoint()
            stopSelf()
            return START_NOT_STICKY
        }
        val startedAsFgs = intent.getBooleanExtra(EXTRA_STARTED_AS_FGS, false)
        fun ensureForegroundIfStartedAsFgs(label: String = "Updating Lookout session...", force: Boolean = false) {
            if ((startedAsFgs || force) && !isInForeground) {
                startForegroundCompat(
                    text = label,
                    isCamera = false,
                    isPaused = _state.value.status == SessionLifecycleStatus.PAUSED,
                    useDataSync = true
                )
            }
        }
        fun abortInvalidStartIntent(): Int {
            ensureForegroundIfStartedAsFgs("Lookout", force = true)
            stopForeground(STOP_FOREGROUND_REMOVE)
            isInForeground = false
            stopSelf()
            return START_NOT_STICKY
        }

        when (intent.action) {
            ACTION_START_SCREEN -> {
                val token = intent.getStringExtra(EXTRA_TOKEN) ?: return abortInvalidStartIntent()
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                val intervalSec = intent.getIntExtra(EXTRA_LOCAL_INTERVAL_SEC, 5).coerceIn(2, 60)
                isUiHidden = false
                localCadenceMs = intervalSec * 1000L
                val data = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(EXTRA_RESULT_DATA)
                }
                if (data == null) return abortInvalidStartIntent()
                saveLmkRecoveryCheckpoint(token, intervalSec, mode = CaptureMode.SCREEN, useShizuku = false)
                startForegroundCompat("Recording full screen \u00B7 00:00", isCamera = false, isPaused = false)
                scope.launch { startScreenSession(token, resultCode, data, intervalSec) }
                return START_STICKY
            }
            ACTION_START_SCREEN_SHIZUKU -> {
                val token = intent.getStringExtra(EXTRA_TOKEN) ?: return abortInvalidStartIntent()
                val intervalSec = intent.getIntExtra(EXTRA_LOCAL_INTERVAL_SEC, 5).coerceIn(2, 60)
                isUiHidden = false
                localCadenceMs = intervalSec * 1000L
                saveLmkRecoveryCheckpoint(token, intervalSec, mode = CaptureMode.SCREEN, useShizuku = true)
                startForegroundCompat("Recording via Shizuku \u00B7 00:00", isCamera = false, isPaused = false, useDataSync = true)
                scope.launch { startShizukuScreenSession(token, intervalSec) }
                return START_STICKY
            }
            ACTION_START_CAMERA -> {
                val token = intent.getStringExtra(EXTRA_TOKEN) ?: return abortInvalidStartIntent()
                val useFront = intent.getBooleanExtra(EXTRA_USE_FRONT_CAMERA, false)
                val intervalSec = intent.getIntExtra(EXTRA_LOCAL_INTERVAL_SEC, 5).coerceIn(2, 60)
                isUiHidden = false
                localCadenceMs = intervalSec * 1000L
                saveLmkRecoveryCheckpoint(token, intervalSec, mode = CaptureMode.CAMERA, useShizuku = false)
                startForegroundCompat("Recording camera \u00B7 00:00", isCamera = true, isPaused = false)
                scope.launch { startCameraSession(token, useFront, intervalSec) }
                return START_STICKY
            }
            ACTION_PAUSE -> {
                ensureForegroundIfStartedAsFgs("Pausing session...")
                if (!dispatchInstantLifecycleCommand(ACTION_PAUSE)) {
                    scope.launch { pauseActiveSession() }
                }
            }
            ACTION_RESUME -> {
                ensureForegroundIfStartedAsFgs("Resuming session...")
                isUiHidden = false
                if (!dispatchInstantLifecycleCommand(ACTION_RESUME)) {
                    scope.launch { resumeActiveSession() }
                }
            }
            ACTION_STOP -> {
                ensureForegroundIfStartedAsFgs("Stopping session...")
                clearLmkRecoveryCheckpoint()
                if (!dispatchInstantLifecycleCommand(ACTION_STOP)) {
                    scope.launch { stopActiveSession(openEditHold = false) }
                }
                return START_NOT_STICKY
            }
            ACTION_STOP_AND_EDIT -> {
                ensureForegroundIfStartedAsFgs("Stopping session...")
                clearLmkRecoveryCheckpoint()
                if (!dispatchInstantLifecycleCommand(ACTION_STOP_AND_EDIT)) {
                    scope.launch { stopActiveSession(openEditHold = true) }
                }
                return START_NOT_STICKY
            }
            ACTION_DISCARD -> {
                ensureForegroundIfStartedAsFgs("Discarding session...")
                clearLmkRecoveryCheckpoint()
                if (!dispatchInstantLifecycleCommand(ACTION_DISCARD)) {
                    scope.launch { discardActiveSession() }
                }
                return START_NOT_STICKY
            }
            ACTION_SYNC_TOP_DOT -> {
                ensureForegroundIfStartedAsFgs("Syncing Lookout overlay...")
                isUiHidden = false
                syncTopDotIfChanged(_state.value, force = true)
                if (startedAsFgs && activeToken == null) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    isInForeground = false
                    stopSelf()
                    return START_NOT_STICKY
                }
            }
            else -> {
                if (startedAsFgs) {
                    ensureForegroundIfStartedAsFgs("Lookout")
                    if (activeToken == null) {
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        isInForeground = false
                        stopSelf()
                        return START_NOT_STICKY
                    }
                }
            }
        }
        return if (_state.value.status == SessionLifecycleStatus.ACTIVE || _state.value.status == SessionLifecycleStatus.PAUSED) {
            START_STICKY
        } else {
            START_NOT_STICKY
        }
    }

    private fun notifyQuickSettingsTile() {
        runCatching {
            TileService.requestListeningState(
                this,
                ComponentName(this, LookoutTileService::class.java)
            )
        }
    }

    private fun startForegroundCompat(text: String, isCamera: Boolean, isPaused: Boolean, useDataSync: Boolean = false): Boolean {
        val nm = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Lookout Live Capture",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            setSound(null, null)
            enableVibration(false)
            setShowBadge(false)
        }
        nm.createNotificationChannel(channel)
        val notification = buildNotification(text, isPaused)
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val fgsType = when {
                    isCamera -> ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
                    useDataSync -> ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                    else -> ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                }
                startForeground(NOTIFICATION_ID, notification, fgsType)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            isInForeground = true
            true
        } catch (t: Throwable) {
            Log.w(TAG, "startForeground failed (camera=$isCamera, dataSync=$useDataSync): ${t.message}", t)
            isInForeground = false
            false
        }
    }

    private fun updateNotification(text: String, isPaused: Boolean) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIFICATION_ID, buildNotification(text, isPaused))
        syncTopDotIfChanged(_state.value)
    }

    private fun syncTopDotIfChanged(state: RecorderUiState, force: Boolean = false) {
        if (!TopDotOverlayController.isEnabled(this)) return
        val sig = "${state.status}|${state.displaySeconds}|${state.screenshotCount}|${state.captureHealth}|${state.staleCaptureBanner}"
        if (!force && sig == lastTopDotSignature) return
        lastTopDotSignature = sig
        scope.launch(Dispatchers.Main.immediate) {
            runCatching { ensureTopDot().showOrUpdate(state) }
        }
    }

    private fun buildNotification(text: String, isPaused: Boolean): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val toggleAction = if (isPaused) ACTION_RESUME else ACTION_PAUSE
        val toggleLabel = if (isPaused) "Resume" else "Pause"
        val toggleIntent = Intent(this, LookoutCaptureService::class.java).apply {
            action = toggleAction
            putExtra(EXTRA_STARTED_AS_FGS, true)
        }
        val stopIntent = Intent(this, LookoutCaptureService::class.java).apply {
            action = ACTION_STOP
            putExtra(EXTRA_STARTED_AS_FGS, true)
        }
        val togglePending = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            PendingIntent.getForegroundService(
                this,
                1,
                toggleIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
        } else {
            PendingIntent.getService(
                this,
                1,
                toggleIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
        }

        val stopPending = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            PendingIntent.getForegroundService(
                this,
                2,
                stopIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
        } else {
            PendingIntent.getService(
                this,
                2,
                stopIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
        }

        val cur = _state.value
        val shortChip = if (isPaused) {
            "PAUSED"
        } else {
            SessionTimerRatchet.formatDuration(cur.displaySeconds)
        }
        val liveExtras = Bundle().apply {
            putBoolean("android.requestPromotedOngoing", true)
            putCharSequence("android.shortCriticalText", shortChip)
        }
        val cycleMax = if (cur.isLocalMode) cur.localIntervalSec.coerceAtLeast(2) else 60
        val cycleProgress = if (cur.nextCaptureRemainingSec <= 0) {
            0
        } else {
            (cycleMax - cur.nextCaptureRemainingSec).coerceIn(0, cycleMax)
        }

        if (Build.VERSION.SDK_INT >= 36) {
            val api36Notif = runCatching {
                val nb = Notification.Builder(this, CHANNEL_ID)
                    .setContentTitle(if (isPaused) "Lookout \u00B7 Paused" else "Lookout \u00B7 Live")
                    .setContentText(text)
                    .setSmallIcon(R.drawable.ic_qs_lookout)
                    .setColor(0xFFEC3750.toInt())
                    .setOngoing(true)
                    .setOnlyAlertOnce(true)
                    .setCategory(Notification.CATEGORY_PROGRESS)
                    .setVisibility(Notification.VISIBILITY_PUBLIC)
                    .setShortCriticalText(shortChip)
                    .addExtras(liveExtras)
                    .setStyle(
                        Notification.ProgressStyle()
                            .setProgress(cycleProgress)
                            .setProgressSegments(
                                listOf(
                                    Notification.ProgressStyle.Segment(cycleMax)
                                        .setColor(if (isPaused) 0xFFF59E0B.toInt() else 0xFFEC3750.toInt())
                                )
                            )
                    )
                    .setContentIntent(openIntent)
                    .addAction(Notification.Action.Builder(null, toggleLabel, togglePending).build())
                    .addAction(Notification.Action.Builder(null, "Stop", stopPending).build())
                if (!isPaused) {
                    nb.setShowWhen(true).setUsesChronometer(true).setWhen(System.currentTimeMillis() - (cur.displaySeconds * 1_000L))
                } else {
                    nb.setShowWhen(false).setUsesChronometer(false)
                }
                nb.build()
            }.onFailure { err ->
                Log.w(TAG, "API 36 ProgressStyle notification failed, falling back to NotificationCompat", err)
            }.getOrNull()
            if (api36Notif != null) return api36Notif
        }

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(if (isPaused) "Lookout \u00B7 Paused" else "Lookout \u00B7 Live")
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_qs_lookout)
            .setColor(0xFFEC3750.toInt())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .addExtras(liveExtras)
            .setContentIntent(openIntent)
            .addAction(0, toggleLabel, togglePending)
            .addAction(0, "Stop", stopPending)

        if (!isPaused) {
            val baseMs = System.currentTimeMillis() - (cur.displaySeconds * 1_000L)
            builder.setShowWhen(true).setUsesChronometer(true).setWhen(baseMs)
        } else {
            builder.setShowWhen(false).setUsesChronometer(false)
        }
        return builder.build()
    }

    @SuppressLint("WakelockTimeout")
    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(PowerManager::class.java)
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "LookoutAndroid:TimelapseCapture").apply {
            setReferenceCounted(false)
            acquire(8 * 60 * 60 * 1000L)
        }
    }

    private fun releaseWakeLock() {
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: Throwable) {}
        wakeLock = null
    }

    private fun resetStateIfNewToken(token: String, mode: CaptureMode, intervalSec: Int) {
        val isNew = activeToken != token
        val isLocal = LookoutApiClient.isLocalToken(token)
        val existing = _state.value
        val wasTerminal = existing.status in setOf(
            SessionLifecycleStatus.COMPLETE,
            SessionLifecycleStatus.STOPPED,
            SessionLifecycleStatus.FAILED
        )
        if (isNew || existing.token != token || wasTerminal) {
            val preserveMeta = existing.token == token && !wasTerminal
            ratchet.reset()
            ratchet.configure(intervalSeconds = if (isLocal) intervalSec else 60, unboundedLocal = isLocal)
            clipBuffer.clear()
            consecutiveClipFailures = 0
            clipsLatchedOff = false
            isSingleAppMode = false
            lastValidScreenFrame = null
            lastConfirmedAtMs = System.currentTimeMillis()
            lastSlotAtMs = 0L
            clipFrameIntervalMs = computeClipCadenceMs(60_000L)
            _state.update {
                RecorderUiState(
                    token = token,
                    mode = mode,
                    status = SessionLifecycleStatus.ACTIVE,
                    isLocalMode = isLocal,
                    clipsMode = if (preserveMeta) existing.clipsMode else !isLocal,
                    localIntervalSec = intervalSec,
                    panelUrl = if (preserveMeta) existing.panelUrl else null,
                    redirectUrl = if (preserveMeta) existing.redirectUrl else null
                )
            }
            notifyQuickSettingsTile()
        } else {
            ratchet.configure(intervalSeconds = if (isLocal) intervalSec else 60, unboundedLocal = isLocal)
        }
        if (HackatimeClient.isEnabled(applicationContext) && HackatimeClient.isLoopbackProxyEnabled(applicationContext)) {
            WakaTimeLoopbackProxy.start(applicationContext, scope, hackatimeClient)
        }
    }

    private fun computeFullScreenCaptureSize(): Pair<Int, Int> {
        val defaultDisplay = getSystemService(DisplayManager::class.java)
            ?.getDisplay(Display.DEFAULT_DISPLAY)
        val (rawW, rawH) = if (defaultDisplay != null) {
            val mode = defaultDisplay.mode
            val rot = defaultDisplay.rotation
            val isRotated = rot == Surface.ROTATION_90 || rot == Surface.ROTATION_270
            val physW = mode.physicalWidth
            val physH = mode.physicalHeight
            if (physW > 0 && physH > 0) {
                if (isRotated) physH to physW else physW to physH
            } else {
                val dm = resources.displayMetrics
                dm.widthPixels to dm.heightPixels
            }
        } else {
            val dm = resources.displayMetrics
            dm.widthPixels to dm.heightPixels
        }
        return scaleByLongEdge(rawW, rawH, MAX_CAPTURE_LONG_EDGE)
    }

    /**
     * Dynamically resizes VirtualDisplay + ImageReader whenever the device rotates
     * between portrait and landscape mid-session, with thread-safe captureLock isolation.
     */
    private fun syncVirtualDisplayOrientationIfNeeded(): Boolean {
        if (!shouldSyncFullScreenOrientation(isSingleAppMode)) return false
        val (newW, newH) = computeFullScreenCaptureSize()
        val newDpi = resources.displayMetrics.densityDpi
        if (newW == currentCaptureW && newH == currentCaptureH) return false

        if (usingShizukuMirror) {
            val unchanged = synchronized(captureLock) {
                newW == currentCaptureW && newH == currentCaptureH
            }
            if (unchanged) return false
            // Never hold captureLock while calling ShizukuCaptureManager.resizeMirror (acquires mirrorLock)
            ShizukuCaptureManager.resizeMirror(newW, newH, newDpi) ?: return false
            synchronized(captureLock) {
                currentCaptureW = newW
                currentCaptureH = newH
                currentCaptureDpi = newDpi
            }
            _state.update {
                it.copy(orientationLabel = if (newW > newH) "LANDSCAPE" else "PORTRAIT")
            }
            return true
        }

        val vd = virtualDisplay ?: return false

        synchronized(captureLock) {
            if (newW == currentCaptureW && newH == currentCaptureH) return false
            val oldReader = imageReader
            val newReader = ImageReader.newInstance(newW, newH, PixelFormat.RGBA_8888, 2)
            runCatching {
                vd.surface = null
                vd.resize(newW, newH, newDpi)
                vd.surface = newReader.surface
                imageReader = newReader
                currentCaptureW = newW
                currentCaptureH = newH
                currentCaptureDpi = newDpi
                oldReader?.close()
                _state.update {
                    it.copy(orientationLabel = if (newW > newH) "LANDSCAPE" else "PORTRAIT")
                }
            }.onFailure {
                runCatching { newReader.close() }
                return false
            }
        }
        return true
    }

    private fun registerDisplayRotationListener() {
        val dm = getSystemService(DisplayManager::class.java)
        val listener = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) {}
            override fun onDisplayRemoved(displayId: Int) {}
            override fun onDisplayChanged(displayId: Int) {
                if (displayId == Display.DEFAULT_DISPLAY) {
                    topDotOverlay?.reclampForDisplayChange()
                    if (activeMode == CaptureMode.SCREEN) {
                        scope.launch { syncVirtualDisplayOrientationIfNeeded() }
                    }
                }
            }
        }
        displayListener = listener
        dm.registerDisplayListener(listener, Handler(Looper.getMainLooper()))
    }

    private fun unregisterDisplayRotationListener() {
        displayListener?.let { l ->
            runCatching { getSystemService(DisplayManager::class.java).unregisterDisplayListener(l) }
        }
        displayListener = null
    }

    private fun failStartLocked(message: String) {
        activeToken = null
        teardownCaptureResources(releaseWakeLock = true)
        _state.update {
            it.copy(
                status = SessionLifecycleStatus.FAILED,
                nextCaptureRemainingSec = 0,
                isCompilingPollActive = false,
                lastError = message
            )
        }
        notifyQuickSettingsTile()
        syncTopDotIfChanged(_state.value, force = true)
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        isInForeground = false
        stopSelf()
    }

    private suspend fun startScreenSession(token: String, resultCode: Int, data: Intent, intervalSec: Int) = lifecycleMutex.withLock {
        compilePollJob?.cancel()
        compilePollJob = null
        loopJob?.cancelAndJoin()
        loopJob = null
        teardownCaptureResources()
        resetStateIfNewToken(token, CaptureMode.SCREEN, intervalSec)
        activeToken = token
        activeMode = CaptureMode.SCREEN

        val mpm = getSystemService(MediaProjectionManager::class.java)
        val projection = runCatching { mpm.getMediaProjection(resultCode, data) }
            .onFailure { Log.e(TAG, "getMediaProjection failed: ${it.message}", it) }
            .getOrNull()
        if (projection == null) {
            failStartLocked("Failed to acquire MediaProjection session. Tap Record to grant screen capture again.")
            return@withLock
        }
        mediaProjection = projection
        isCapturedContentVisible = true

        val cb = object : MediaProjection.Callback() {
            override fun onCapturedContentResize(width: Int, height: Int) {
                if (width <= 0 || height <= 0) return
                isSingleAppMode = true
                val (newW, newH) = scaleByLongEdge(width, height)
                synchronized(captureLock) {
                    val vd = virtualDisplay ?: return
                    if (newW == currentCaptureW && newH == currentCaptureH) return
                    val oldReader = imageReader
                    val newReader = ImageReader.newInstance(newW, newH, PixelFormat.RGBA_8888, 2)
                    runCatching {
                        vd.surface = null
                        vd.resize(newW, newH, currentCaptureDpi.coerceAtLeast(160))
                        vd.surface = newReader.surface
                        imageReader = newReader
                        currentCaptureW = newW
                        currentCaptureH = newH
                        runCatching { oldReader?.close() }
                    }.onFailure {
                        runCatching { newReader.close() }
                    }
                }
                _state.update {
                    it.copy(
                        orientationLabel = if (newW > newH) "LANDSCAPE" else "PORTRAIT",
                        isSingleAppMode = true
                    )
                }
            }

            override fun onCapturedContentVisibilityChanged(isVisible: Boolean) {
                isCapturedContentVisible = isVisible
                _state.update { cur ->
                    cur.copy(
                        captureHealth = if (!isVisible) CaptureHealth.APP_HIDDEN else CaptureHealth.CAPTURING,
                        staleCaptureBanner = if (!isVisible) "App hidden \u00B7 waiting for app to return" else null
                    )
                }
                if (!isVisible && _state.value.status == SessionLifecycleStatus.ACTIVE) {
                    updateNotification(
                        "App hidden \u00B7 waiting \u00B7 ${SessionTimerRatchet.formatDuration(_state.value.displaySeconds)}",
                        isPaused = false
                    )
                }
            }

            override fun onStop() {
                scope.launch {
                    var shouldPauseOnSourceLoss = false
                    lifecycleMutex.withLock {
                        if (mediaProjection !== projection) return@withLock
                        // Release expired MediaProjection token and VirtualDisplay immediately
                        lastValidScreenFrame = null
                        isSingleAppMode = false
                        synchronized(captureLock) {
                            runCatching { virtualDisplay?.release() }
                            virtualDisplay = null
                            runCatching { imageReader?.close() }
                            imageReader = null
                        }
                        mediaProjectionCallback?.let { oldCb ->
                            try { mediaProjection?.unregisterCallback(oldCb) } catch (_: Throwable) {}
                        }
                        mediaProjectionCallback = null
                        mediaProjection = null
                        if (_state.value.status == SessionLifecycleStatus.ACTIVE) {
                            // v3.5.0: Concurrent recorder resilience - if Samsung/system screen recorder
                            // preempts MediaProjection, seamlessly fail over to Shizuku UID 2000 mirror
                            // without pausing or dropping the active Lookout session.
                            if (tryFailoverToShizukuMirror()) {
                                val secs = ratchet.getDisplaySeconds()
                                updateNotification(
                                    "Shizuku Failover \u00B7 ${SessionTimerRatchet.formatDuration(secs)} \u00B7 concurrent recorder safe",
                                    isPaused = false
                                )
                                return@withLock
                            }
                            ratchet.onSourceLoss()
                            _state.update {
                                it.copy(
                                    captureHealth = CaptureHealth.SOURCE_LOSS,
                                    staleCaptureBanner = "Screen projection preempted by another recorder"
                                )
                            }
                            shouldPauseOnSourceLoss = true
                        }
                    }
                    if (shouldPauseOnSourceLoss) {
                        pauseActiveSession(fromSourceLoss = true)
                        _state.update {
                            it.copy(
                                captureHealth = CaptureHealth.SOURCE_LOSS,
                                lastError = "Screen projection preempted by another recorder. Start Shizuku & tap Resume, or tap Record to re-grant."
                            )
                        }
                    }
                }
            }
        }
        mediaProjectionCallback = cb
        projection.registerCallback(cb, Handler(Looper.getMainLooper()))

        val (targetW, targetH) = computeFullScreenCaptureSize()
        val densityDpi = resources.displayMetrics.densityDpi

        val vdCreated = synchronized(captureLock) {
            currentCaptureW = targetW
            currentCaptureH = targetH
            currentCaptureDpi = densityDpi
            val reader = ImageReader.newInstance(targetW, targetH, PixelFormat.RGBA_8888, 2)
            imageReader = reader
            val created = runCatching {
                projection.createVirtualDisplay(
                    "LookoutFullScreen",
                    targetW,
                    targetH,
                    densityDpi,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    reader.surface,
                    null,
                    null
                )
            }.onFailure { Log.e(TAG, "createVirtualDisplay failed: ${it.message}", it) }.getOrNull()
            virtualDisplay = created
            created != null
        }
        if (!vdCreated) {
            failStartLocked("Failed to create screen VirtualDisplay. Tap Record to re-grant screen capture.")
            return@withLock
        }
        registerDisplayRotationListener()

        acquireWakeLock()
        ratchet.startTicking()
        _state.update {
            it.copy(
                token = token,
                mode = CaptureMode.SCREEN,
                status = SessionLifecycleStatus.ACTIVE,
                isLocalMode = LookoutApiClient.isLocalToken(token),
                localIntervalSec = intervalSec,
                orientationLabel = if (targetW > targetH) "LANDSCAPE" else "PORTRAIT",
                isCompilingPollActive = false,
                lastError = null
            )
        }
        notifyQuickSettingsTile()
        startTicker()
        startCaptureLoop(token, initialWarmupMs = 450L)
    }

    /**
     * v3.5.0: Seamless failover from MediaProjection to Shizuku UID 2000 mirror
     * when Android revokes MediaProjection due to a concurrent native screen recorder.
     */
    private suspend fun tryFailoverToShizukuMirror(): Boolean {
        if (!ShizukuCaptureManager.ensureBound()) return false
        var waitedMs = 0L
        while (!ShizukuCaptureManager.isAlive() && waitedMs < 2000L) {
            delay(100L)
            waitedMs += 100L
        }
        if (!ShizukuCaptureManager.isAlive()) return false
        val (targetW, targetH) = computeFullScreenCaptureSize()
        ShizukuCaptureManager.startMirror(targetW, targetH) ?: return false
        usingShizukuMirror = true
        isSingleAppMode = false
        isCapturedContentVisible = true
        synchronized(captureLock) {
            currentCaptureW = targetW
            currentCaptureH = targetH
            currentCaptureDpi = resources.displayMetrics.densityDpi
        }
        if (displayListener == null) {
            registerDisplayRotationListener()
        }
        _state.update {
            it.copy(
                orientationLabel = if (targetW > targetH) "LANDSCAPE" else "PORTRAIT",
                isSingleAppMode = false,
                captureHealth = CaptureHealth.CAPTURING,
                staleCaptureBanner = "Shizuku failover active \u00B7 concurrent recorder safe",
                lastError = null
            )
        }
        return true
    }

    private suspend fun startShizukuScreenSession(
        token: String,
        intervalSec: Int,
        restoredCount: Int = 0,
        restoredTrackedSeconds: Int = 0,
        restoredClipsMode: Boolean? = null
    ) = lifecycleMutex.withLock {
        compilePollJob?.cancel()
        compilePollJob = null
        loopJob?.cancelAndJoin()
        loopJob = null
        teardownCaptureResources()
        resetStateIfNewToken(token, CaptureMode.SCREEN, intervalSec)
        if (restoredCount > 0 || restoredTrackedSeconds > 0 || restoredClipsMode != null) {
            ratchet.restoreBaseSeconds(restoredTrackedSeconds)
            _state.update {
                it.copy(
                    screenshotCount = maxOf(it.screenshotCount, restoredCount),
                    trackedSeconds = maxOf(it.trackedSeconds, restoredTrackedSeconds),
                    displaySeconds = maxOf(it.displaySeconds, restoredTrackedSeconds),
                    clipsMode = restoredClipsMode ?: it.clipsMode
                )
            }
        }
        activeToken = token
        activeMode = CaptureMode.SCREEN

        if (!ShizukuCaptureManager.ensureBound()) {
            failStartLocked("Shizuku service unavailable. Re-grant Shizuku or use standard Screen capture.")
            return@withLock
        }
        var waitedMs = 0L
        while (!ShizukuCaptureManager.isAlive() && waitedMs < 2500L) {
            delay(100L)
            waitedMs += 100L
        }
        val (targetW, targetH) = computeFullScreenCaptureSize()
        val reader = ShizukuCaptureManager.startMirror(targetW, targetH)
        if (reader == null) {
            failStartLocked("Shizuku mirror failed to start. Try standard Screen capture.")
            return@withLock
        }
        usingShizukuMirror = true
        synchronized(captureLock) {
            currentCaptureW = targetW
            currentCaptureH = targetH
            currentCaptureDpi = resources.displayMetrics.densityDpi
        }
        registerDisplayRotationListener()
        acquireWakeLock()
        ratchet.startTicking()
        _state.update {
            it.copy(
                token = token,
                mode = CaptureMode.SCREEN,
                status = SessionLifecycleStatus.ACTIVE,
                isLocalMode = LookoutApiClient.isLocalToken(token),
                localIntervalSec = intervalSec,
                orientationLabel = if (targetW > targetH) "LANDSCAPE" else "PORTRAIT",
                isCompilingPollActive = false,
                lastError = null
            )
        }
        notifyQuickSettingsTile()
        startTicker()
        startCaptureLoop(token, initialWarmupMs = 350L)
    }

    private suspend fun startCameraSession(token: String, useFront: Boolean, intervalSec: Int) = lifecycleMutex.withLock {
        compilePollJob?.cancel()
        compilePollJob = null
        loopJob?.cancelAndJoin()
        loopJob = null
        teardownCaptureResources()
        resetStateIfNewToken(token, CaptureMode.CAMERA, intervalSec)
        activeToken = token
        activeMode = CaptureMode.CAMERA

        val cm = getSystemService(CameraManager::class.java)
        val desiredFacing = if (useFront) {
            CameraCharacteristics.LENS_FACING_FRONT
        } else {
            CameraCharacteristics.LENS_FACING_BACK
        }
        activeCameraId = cm.cameraIdList.firstOrNull { id ->
            cm.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING) == desiredFacing
        } ?: cm.cameraIdList.firstOrNull()

        if (activeCameraId == null) {
            failStartLocked("No camera found on this device.")
            return@withLock
        }

        val thread = HandlerThread("LookoutCamera2").apply { start() }
        cameraThread = thread
        cameraHandler = Handler(thread.looper)

        acquireWakeLock()
        ratchet.startTicking()
        _state.update {
            it.copy(
                token = token,
                mode = CaptureMode.CAMERA,
                status = SessionLifecycleStatus.ACTIVE,
                isLocalMode = LookoutApiClient.isLocalToken(token),
                localIntervalSec = intervalSec,
                isCompilingPollActive = false,
                lastError = null
            )
        }
        notifyQuickSettingsTile()
        startTicker()
        startCaptureLoop(token, initialWarmupMs = 200L)
    }

    private fun startTicker() {
        tickerJob?.cancel()
        tickerJob = scope.launch {
            while (isActive) {
                val secs = ratchet.getDisplaySeconds()
                val cur = _state.value
                val nextIso = cur.nextExpectedAtIso
                val remaining = if (nextIso != null && cur.status == SessionLifecycleStatus.ACTIVE) {
                    (LookoutApiClient.computeDelayMs(nextIso) / 1000L).toInt().coerceIn(0, 60)
                } else 0
                val nowMs = System.currentTimeMillis()
                val staleAgeSec = if (!cur.isLocalMode && cur.status == SessionLifecycleStatus.ACTIVE && lastConfirmedAtMs > 0L) {
                    (nowMs - lastConfirmedAtMs) / 1_000L
                } else 0L
                val isStale = staleAgeSec >= STALE_CAPTURE_SECS
                val newHealth = when {
                    cur.status != SessionLifecycleStatus.ACTIVE -> cur.captureHealth
                    !isCapturedContentVisible && activeMode == CaptureMode.SCREEN && !usingShizukuMirror -> CaptureHealth.APP_HIDDEN
                    isStale -> CaptureHealth.STALE_CAPTURE
                    else -> cur.captureHealth
                }
                val newBanner = when (newHealth) {
                    CaptureHealth.APP_HIDDEN -> "App hidden \u00B7 waiting for app to return"
                    CaptureHealth.STALE_CAPTURE -> "No confirmed capture for ${staleAgeSec / 60}m \u00B7 check app visibility or network"
                    else -> null
                }
                _state.update {
                    it.copy(
                        displaySeconds = secs,
                        nextCaptureRemainingSec = remaining,
                        captureHealth = newHealth,
                        staleCaptureBanner = newBanner
                    )
                }
                if (isStale && staleAgeSec % 15L == 0L) {
                    updateNotification(
                        if (newHealth == CaptureHealth.APP_HIDDEN) {
                            "App hidden \u00B7 waiting \u00B7 ${SessionTimerRatchet.formatDuration(secs)}"
                        } else {
                            "Capture stalled (${staleAgeSec / 60}m) \u00B7 check connection"
                        },
                        isPaused = false
                    )
                }
                syncTopDotIfChanged(_state.value)
                delay(1_000L)
            }
        }
    }

    private fun sessionDirFor(token: String): File =
        SessionStorage.sessionDirFor(applicationContext, token)

    /** Persists frames durably in filesDir/sessions/<token>/ with atomic session.json checkpoints. */
    private fun persistFrameToDisk(token: String, frameIndex: Int, jpegBytes: ByteArray): String? {
        return runCatching {
            val dir = sessionDirFor(token)
            val f = SessionStorage.writeFrameAtomic(dir, frameIndex, jpegBytes)
            val cur = _state.value
            SessionStorage.writeCheckpointAtomic(
                dir,
                SessionCheckpoint(
                    token = token,
                    isLocalMode = cur.isLocalMode,
                    clipsMode = cur.clipsMode,
                    localIntervalSec = cur.localIntervalSec,
                    status = cur.status,
                    trackedSeconds = cur.trackedSeconds,
                    displaySeconds = cur.displaySeconds,
                    screenshotCount = frameIndex,
                    panelUrl = cur.panelUrl,
                    redirectUrl = cur.redirectUrl,
                    localMp4Path = cur.localMp4Path
                )
            )
            saveLmkRecoveryCheckpoint(
                token = token,
                intervalSec = cur.localIntervalSec,
                mode = activeMode,
                screenshotCount = frameIndex,
                trackedSeconds = maxOf(cur.trackedSeconds, cur.displaySeconds),
                clipsMode = cur.clipsMode,
                commitSync = false
            )
            f.absolutePath
        }.getOrNull()
    }

    private fun startCaptureLoop(token: String, initialWarmupMs: Long = 400L) {
        loopJob?.cancel()
        val isLocal = LookoutApiClient.isLocalToken(token)
        var conflictRetries = 0
        var seedUploaded = false // Official hackclub/lookout clears streakAnchorAt on POST /resume -> always re-seed
        lastConfirmedAtMs = System.currentTimeMillis()
        loopJob = scope.launch {
            if (initialWarmupMs > 0L) delay(initialWarmupMs)
            while (isActive) {
                try {
                    if (_state.value.status == SessionLifecycleStatus.ACTIVE) {
                        launch { runCatching { HackatimeTracker.tickHeartbeatIfDue(applicationContext, hackatimeClient) } }
                    }
                    val rawFrame = grabValidFrameWithRetry()
                    val frame = rawFrame?.copy(
                        capturedAtIso = if (isLocal) rawFrame.capturedAtIso else api.clockOffset.serverNowIso()
                    )
                    if (frame != null) {
                        val t0 = System.currentTimeMillis()
                        val newCount = _state.value.screenshotCount + 1
                        val savedPath = persistFrameToDisk(token, newCount, frame.jpegBytes)

                        if (isLocal) {
                            val latencyMs = (System.currentTimeMillis() - t0).coerceAtLeast(1L)
                            val displaySecs = ratchet.commitLocalProgress()
                            val nextIso = Instant.now().plusMillis(localCadenceMs).toString()
                            _state.update { cur ->
                                val updatedStrip = if (isUiHidden) emptyList() else (listOf(frame.jpegBytes) + cur.recentFrames).take(MAX_FILMSTRIP_FRAMES)
                                cur.copy(
                                    status = SessionLifecycleStatus.ACTIVE,
                                    trackedSeconds = displaySecs,
                                    displaySeconds = displaySecs,
                                    screenshotCount = newCount,
                                    lastCaptureIso = frame.capturedAtIso,
                                    nextExpectedAtIso = nextIso,
                                    lastUploadLatencyMs = latencyMs,
                                    latestPreviewJpeg = if (isUiHidden) null else frame.jpegBytes,
                                    latestFrameWidth = frame.width,
                                    latestFrameHeight = frame.height,
                                    latestFramePath = savedPath,
                                    recentFrames = updatedStrip,
                                    lastError = null
                                )
                            }
                            updateNotification(
                                "Local Studio \u00B7 ${SessionTimerRatchet.formatDuration(displaySecs)} \u00B7 $newCount frames",
                                isPaused = false
                            )
                            delay(localCadenceMs)
                        } else if (!seedUploaded) {
                            _state.update { it.copy(captureHealth = CaptureHealth.UPLOADING) }
                            val confirm = api.uploadFrameEndToEnd(token, frame, isFinal = false)
                            seedUploaded = true
                            conflictRetries = 0
                            val confirmedNowMs = System.currentTimeMillis()
                            lastConfirmedAtMs = confirmedNowMs
                            lastSlotAtMs = confirmedNowMs
                            val latencyMs = (confirmedNowMs - t0).coerceAtLeast(1L)
                            ratchet.onServerTrackedSeconds(confirm.trackedSeconds)
                            val displaySecs = ratchet.getDisplaySeconds()
                            _state.update { cur ->
                                val updatedStrip = if (isUiHidden) emptyList() else (listOf(frame.jpegBytes) + cur.recentFrames).take(MAX_FILMSTRIP_FRAMES)
                                cur.copy(
                                    status = SessionLifecycleStatus.ACTIVE,
                                    trackedSeconds = confirm.trackedSeconds,
                                    displaySeconds = displaySecs,
                                    screenshotCount = newCount,
                                    lastCaptureIso = frame.capturedAtIso,
                                    nextExpectedAtIso = confirm.nextExpectedAt,
                                    lastUploadLatencyMs = latencyMs,
                                    latestPreviewJpeg = if (isUiHidden) null else frame.jpegBytes,
                                    latestFrameWidth = frame.width,
                                    latestFrameHeight = frame.height,
                                    latestFramePath = savedPath,
                                    recentFrames = updatedStrip,
                                    captureHealth = CaptureHealth.CAPTURING,
                                    staleCaptureBanner = null,
                                    lastError = null
                                )
                            }
                            val modeTag = if (activeMode == CaptureMode.CAMERA) "Camera" else "Screen"
                            val clipBadge = if (_state.value.clipsMode && !clipsLatchedOff) "Clips 6fpm" else modeTag
                            updateNotification(
                                "$clipBadge \u00B7 ${SessionTimerRatchet.formatDuration(displaySecs)} \u00B7 $newCount frames",
                                isPaused = false
                            )
                            val useClips = _state.value.clipsMode && !clipsLatchedOff
                            val waitTotal = computeNextCaptureDelayMs(
                                nextExpectedAtIso = confirm.nextExpectedAt,
                                lastSlotAtMs = lastSlotAtMs,
                                intervalMs = 60_000L,
                                nowMs = api.clockOffset.serverNowMs()
                            )
                            if (useClips) {
                                clipFrameIntervalMs = computeClipCadenceMs(waitTotal)
                                val windowDuration = (CLIPS_BATCH_SIZE - 1) * clipFrameIntervalMs
                                val initialGap = (waitTotal - windowDuration - ENCODE_UPLOAD_HEADROOM_MS)
                                    .coerceIn(1_000L, clipFrameIntervalMs)
                                delay(initialGap)
                            } else {
                                delay(waitTotal)
                            }
                        } else if (_state.value.clipsMode && !clipsLatchedOff) {
                            clipBuffer.add(frame)
                            val curCount = clipBuffer.size
                            val displaySecsNow = ratchet.getDisplaySeconds()
                            _state.update { cur ->
                                val updatedStrip = if (isUiHidden) emptyList() else (listOf(frame.jpegBytes) + cur.recentFrames).take(MAX_FILMSTRIP_FRAMES)
                                cur.copy(
                                    status = SessionLifecycleStatus.ACTIVE,
                                    displaySeconds = displaySecsNow,
                                    screenshotCount = newCount,
                                    clipBufferCount = curCount,
                                    lastCaptureIso = frame.capturedAtIso,
                                    latestPreviewJpeg = if (isUiHidden) null else frame.jpegBytes,
                                    latestFrameWidth = frame.width,
                                    latestFrameHeight = frame.height,
                                    latestFramePath = savedPath,
                                    recentFrames = updatedStrip,
                                    lastError = null
                                )
                            }
                            if (curCount < CLIPS_BATCH_SIZE) {
                                val elapsed = (System.currentTimeMillis() - t0).coerceAtLeast(0L)
                                delay((clipFrameIntervalMs - elapsed).coerceAtLeast(1_000L))
                            } else {
                                val serverNow = api.clockOffset.serverNowMs()
                                val freshBatch = clipBuffer.filter { isWithinBacklogAge(it.capturedAtIso, serverNow) }
                                val batch = if (freshBatch.isNotEmpty()) freshBatch else listOf(clipBuffer.last())
                                clipBuffer.clear()
                                _state.update { it.copy(captureHealth = CaptureHealth.UPLOADING) }
                                val tmpMp4 = File(sessionDirFor(token), "clip_tmp.mp4")
                                val encoded = LocalTimelapseEncoder.encodeClipToMp4(batch, tmpMp4, fps = batch.size.coerceAtLeast(1))
                                val (confirm, usedClip) = api.uploadClipWithJpegFallback(
                                    token = token,
                                    clip = encoded,
                                    fallbackFrame = batch.last(),
                                    isFinal = false
                                )
                                conflictRetries = 0
                                if (usedClip) {
                                    consecutiveClipFailures = 0
                                } else {
                                    consecutiveClipFailures++
                                    if (consecutiveClipFailures >= 3) clipsLatchedOff = true
                                }
                                val confirmedNowMs = System.currentTimeMillis()
                                lastConfirmedAtMs = confirmedNowMs
                                lastSlotAtMs = confirmedNowMs
                                val latencyMs = (confirmedNowMs - t0).coerceAtLeast(1L)
                                ratchet.onServerTrackedSeconds(confirm.trackedSeconds)
                                val displaySecs = ratchet.getDisplaySeconds()
                                _state.update { cur ->
                                    cur.copy(
                                        trackedSeconds = confirm.trackedSeconds,
                                        displaySeconds = displaySecs,
                                        clipBufferCount = 0,
                                        nextExpectedAtIso = confirm.nextExpectedAt,
                                        lastUploadLatencyMs = latencyMs,
                                        captureHealth = CaptureHealth.CAPTURING,
                                        staleCaptureBanner = null,
                                        lastError = null
                                    )
                                }
                                updateNotification(
                                    "Clips 6fpm \u00B7 ${SessionTimerRatchet.formatDuration(displaySecs)} \u00B7 $newCount frames",
                                    isPaused = false
                                )
                                val waitTotal = computeNextCaptureDelayMs(
                                    nextExpectedAtIso = confirm.nextExpectedAt,
                                    lastSlotAtMs = lastSlotAtMs,
                                    intervalMs = 60_000L,
                                    nowMs = api.clockOffset.serverNowMs()
                                )
                                clipFrameIntervalMs = computeClipCadenceMs(waitTotal)
                                val windowDuration = (CLIPS_BATCH_SIZE - 1) * clipFrameIntervalMs
                                val initialGap = (waitTotal - windowDuration - ENCODE_UPLOAD_HEADROOM_MS)
                                    .coerceIn(1_000L, clipFrameIntervalMs)
                                delay(initialGap)
                            }
                        } else {
                            _state.update { it.copy(captureHealth = CaptureHealth.UPLOADING) }
                            val confirm = api.uploadFrameEndToEnd(token, frame, isFinal = false)
                            conflictRetries = 0
                            val confirmedNowMs = System.currentTimeMillis()
                            lastConfirmedAtMs = confirmedNowMs
                            lastSlotAtMs = confirmedNowMs
                            val latencyMs = (confirmedNowMs - t0).coerceAtLeast(1L)
                            ratchet.onServerTrackedSeconds(confirm.trackedSeconds)
                            val displaySecs = ratchet.getDisplaySeconds()
                            _state.update { cur ->
                                val updatedStrip = if (isUiHidden) emptyList() else (listOf(frame.jpegBytes) + cur.recentFrames).take(MAX_FILMSTRIP_FRAMES)
                                cur.copy(
                                    status = SessionLifecycleStatus.ACTIVE,
                                    trackedSeconds = confirm.trackedSeconds,
                                    displaySeconds = displaySecs,
                                    screenshotCount = newCount,
                                    lastCaptureIso = frame.capturedAtIso,
                                    nextExpectedAtIso = confirm.nextExpectedAt,
                                    lastUploadLatencyMs = latencyMs,
                                    latestPreviewJpeg = if (isUiHidden) null else frame.jpegBytes,
                                    latestFrameWidth = frame.width,
                                    latestFrameHeight = frame.height,
                                    latestFramePath = savedPath,
                                    recentFrames = updatedStrip,
                                    captureHealth = CaptureHealth.CAPTURING,
                                    staleCaptureBanner = null,
                                    lastError = null
                                )
                            }
                            val modeTag = if (activeMode == CaptureMode.CAMERA) "Camera" else "Screen"
                            updateNotification(
                                "$modeTag \u00B7 ${SessionTimerRatchet.formatDuration(displaySecs)} \u00B7 $newCount captures",
                                isPaused = false
                            )
                            delay(
                                computeNextCaptureDelayMs(
                                    nextExpectedAtIso = confirm.nextExpectedAt,
                                    lastSlotAtMs = lastSlotAtMs,
                                    intervalMs = 60_000L,
                                    nowMs = api.clockOffset.serverNowMs()
                                )
                            )
                        }
                    } else {
                        delay(1_200L)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: SessionConflictException) {
                    val serverInfo = runCatching { api.getSessionStatus(token) }.getOrNull()
                    if (serverInfo != null) {
                        ratchet.onServerTrackedSeconds(serverInfo.trackedSeconds)
                    }
                    val serverStatus = serverInfo?.status
                    val isPausedConflict = serverStatus == SessionLifecycleStatus.PAUSED || e.message?.contains("paused", ignoreCase = true) == true
                    if (isPausedConflict && conflictRetries < 3 && _state.value.status == SessionLifecycleStatus.ACTIVE && isActive) {
                        conflictRetries++
                        val resumed = runCatching { api.resumeSession(token) }.isSuccess
                        if (resumed) {
                            _state.update { it.copy(lastError = null) }
                            delay(500L)
                            continue
                        }
                    } else if (serverStatus == SessionLifecycleStatus.ACTIVE && conflictRetries < 3 && _state.value.status == SessionLifecycleStatus.ACTIVE && isActive) {
                        conflictRetries++
                        _state.update { it.copy(lastError = null) }
                        delay(4_000L)
                        continue
                    }
                    tickerJob?.cancel()
                    tickerJob = null
                    ratchet.onSessionInactive()
                    releaseWakeLock()
                    _state.update {
                        it.copy(
                            status = SessionLifecycleStatus.PAUSED,
                            nextCaptureRemainingSec = 0,
                            lastError = e.message
                        )
                    }
                    notifyQuickSettingsTile()
                    updateNotification("Paused (server conflict)", isPaused = true)
                    break
                } catch (t: Throwable) {
                    if (!isActive) break
                    _state.update { it.copy(lastError = t.message ?: "Capture error") }
                    delay(4_000L)
                }
            }
        }
    }

    private suspend fun grabValidFrameWithRetry(): CapturedFrame? {
        if (activeMode == CaptureMode.SCREEN && usingShizukuMirror && !ShizukuCaptureManager.isAlive()) {
            if (tryFailoverToShizukuMirror()) {
                delay(250L)
            }
        }
        if (activeMode == CaptureMode.SCREEN &&
            shouldSyncFullScreenOrientation(isSingleAppMode) &&
            syncVirtualDisplayOrientationIfNeeded()
        ) {
            delay(350L) // Let rotated surface render before capture
        }
        repeat(3) { attempt ->
            val frame = when (activeMode) {
                CaptureMode.SCREEN -> grabScreenFrame()
                CaptureMode.CAMERA -> grabCamera2Frame()
            }
            if (frame != null) {
                if (activeMode == CaptureMode.SCREEN) {
                    lastValidScreenFrame = frame
                }
                _state.update { it.copy(captureHealth = CaptureHealth.CAPTURING) }
                return frame
            }
            if (attempt < 2) delay(300L)
        }
        if (activeMode == CaptureMode.SCREEN) {
            if (usingShizukuMirror) {
                if (!ShizukuCaptureManager.isAlive()) {
                    if (tryFailoverToShizukuMirror()) {
                        delay(250L)
                        grabScreenFrame()?.let { fresh ->
                            lastValidScreenFrame = fresh
                            _state.update { it.copy(captureHealth = CaptureHealth.CAPTURING) }
                            return fresh
                        }
                    }
                    return null
                }
                val (resolved, health) = resolveScreenFrameWithLkg(
                    freshFrame = null,
                    lastKnownGood = lastValidScreenFrame,
                    isContentVisible = true,
                    nowIso = Instant.now().toString()
                )
                _state.update { it.copy(captureHealth = health) }
                return resolved
            } else {
                val (resolved, health) = resolveScreenFrameWithLkg(
                    freshFrame = null,
                    lastKnownGood = lastValidScreenFrame,
                    isContentVisible = isCapturedContentVisible,
                    nowIso = Instant.now().toString()
                )
                _state.update { it.copy(captureHealth = health) }
                return resolved
            }
        }
        return null
    }

    private fun obtainReusableCaptureBitmapLocked(width: Int, height: Int): Bitmap {
        val existing = reusableCaptureBitmap
        if (existing != null && !existing.isRecycled && existing.width == width && existing.height == height) {
            return existing
        }
        if (existing != null && !existing.isRecycled) {
            runCatching { existing.recycle() }
        }
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also {
            reusableCaptureBitmap = it
        }
    }

    private fun obtainReusableCropBitmapLocked(width: Int, height: Int): Bitmap {
        val existing = reusableCropBitmap
        if (existing != null && !existing.isRecycled && existing.width == width && existing.height == height) {
            return existing
        }
        if (existing != null && !existing.isRecycled) {
            runCatching { existing.recycle() }
        }
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also {
            reusableCropBitmap = it
            captureCropCanvas = Canvas(it)
        }
    }

    private fun grabScreenFrame(): CapturedFrame? {
        if (usingShizukuMirror) {
            // withLatestBitmap already serializes under ShizukuCaptureManager.mirrorLock;
            // never acquire captureLock here to avoid AB-BA deadlock with rotation resize.
            return ShizukuCaptureManager.withLatestBitmap { bmp ->
                if (isBlankBitmap(bmp)) {
                    _state.update { it.copy(skippedBlankFrames = it.skippedBlankFrames + 1) }
                    null
                } else {
                    shizukuJpegStream.reset()
                    bmp.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, shizukuJpegStream)
                    CapturedFrame(
                        jpegBytes = shizukuJpegStream.toByteArray(),
                        width = bmp.width,
                        height = bmp.height,
                        capturedAtIso = Instant.now().toString()
                    )
                }
            }
        }
        if (!isCapturedContentVisible) {
            return null
        }
        return synchronized(captureLock) {
            val reader = imageReader ?: return null
            val image = runCatching { reader.acquireLatestImage() }.getOrNull() ?: return null
            try {
                val plane = image.planes[0]
                val buffer = plane.buffer
                val pixelStride = plane.pixelStride
                val rowStride = plane.rowStride
                val rowPadding = rowStride - pixelStride * image.width
                val paddedW = image.width + rowPadding / pixelStride
                val full = obtainReusableCaptureBitmapLocked(paddedW, image.height)
                full.copyPixelsFromBuffer(buffer)
                val target = if (rowPadding == 0) {
                    full
                } else {
                    val cropped = obtainReusableCropBitmapLocked(image.width, image.height)
                    captureCropRect.set(0, 0, image.width, image.height)
                    val canvas = captureCropCanvas ?: Canvas(cropped).also { captureCropCanvas = it }
                    canvas.drawBitmap(full, captureCropRect, captureCropRect, null)
                    cropped
                }

                if (isBlankBitmap(target)) {
                    _state.update { it.copy(skippedBlankFrames = it.skippedBlankFrames + 1) }
                    return null
                }

                captureJpegStream.reset()
                target.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, captureJpegStream)
                val w = target.width
                val h = target.height

                CapturedFrame(
                    jpegBytes = captureJpegStream.toByteArray(),
                    width = w,
                    height = h,
                    capturedAtIso = Instant.now().toString()
                )
            } finally {
                runCatching { image.close() }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun grabCamera2Frame(): CapturedFrame? {
        val camId = activeCameraId ?: return null
        val handler = cameraHandler ?: return null
        val cm = getSystemService(CameraManager::class.java)

        val characteristics = cm.getCameraCharacteristics(camId)
        val map = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        val sizes = map?.getOutputSizes(ImageFormat.JPEG).orEmpty()
        val chosen = sizes
            .filter { max(it.width, it.height) <= 1600 }
            .maxByOrNull { it.width * it.height }
            ?: sizes.minByOrNull { it.width * it.height }
            ?: return null

        return withTimeoutOrNull(12_000L) {
            suspendCancellableCoroutine { cont ->
                val jpegReader = ImageReader.newInstance(chosen.width, chosen.height, ImageFormat.JPEG, 2)
                val warmupReader = ImageReader.newInstance(320, 240, ImageFormat.YUV_420_888, 2)
                warmupReader.setOnImageAvailableListener({ r ->
                    runCatching { r.acquireLatestImage()?.close() }
                }, handler)
                var openedDevice: CameraDevice? = null
                var fallbackRunnable: Runnable? = null
                val finished = AtomicBoolean(false)

                fun finish(result: CapturedFrame?) {
                    if (!finished.compareAndSet(false, true)) return
                    fallbackRunnable?.let { handler.removeCallbacks(it) }
                    fallbackRunnable = null
                    try { openedDevice?.close() } catch (_: Throwable) {}
                    try { warmupReader.close() } catch (_: Throwable) {}
                    try { jpegReader.close() } catch (_: Throwable) {}
                    if (cont.isActive) cont.resume(result)
                }

                jpegReader.setOnImageAvailableListener({ reader ->
                    val img = reader.acquireLatestImage() ?: return@setOnImageAvailableListener
                    try {
                        val buf = img.planes[0].buffer
                        val rawBytes = ByteArray(buf.remaining())
                        buf.get(rawBytes)
                        val sensorOrient = characteristics.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
                        val isFront = characteristics.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_FRONT
                        val displayRotDeg = currentDisplayRotationDegrees()
                        val rotDeg = computeCameraRotationDegrees(sensorOrient, displayRotDeg, isFront)
                        val oriented = normalizeCameraJpeg(rawBytes, rotDeg, mirrorHorizontal = isFront)
                        finish(
                            CapturedFrame(
                                jpegBytes = oriented.first,
                                width = oriented.second,
                                height = oriented.third,
                                capturedAtIso = Instant.now().toString()
                            )
                        )
                    } catch (_: Throwable) {
                        finish(null)
                    } finally {
                        img.close()
                    }
                }, handler)

                cont.invokeOnCancellation {
                    if (finished.compareAndSet(false, true)) {
                        fallbackRunnable?.let { handler.removeCallbacks(it) }
                        fallbackRunnable = null
                        try { openedDevice?.close() } catch (_: Throwable) {}
                        try { warmupReader.close() } catch (_: Throwable) {}
                        try { jpegReader.close() } catch (_: Throwable) {}
                    }
                }

                try {
                    cm.openCamera(camId, object : CameraDevice.StateCallback() {
                        override fun onOpened(camera: CameraDevice) {
                            if (!cont.isActive) {
                                runCatching { camera.close() }
                                return
                            }
                            openedDevice = camera
                            try {
                                @Suppress("DEPRECATION")
                                camera.createCaptureSession(
                                    listOf(warmupReader.surface, jpegReader.surface),
                                    object : CameraCaptureSession.StateCallback() {
                                        override fun onConfigured(session: CameraCaptureSession) {
                                            try {
                                                var stillFired = false
                                                var warmupFrames = 0
                                                fun fireStill() {
                                                    if (stillFired) return
                                                    stillFired = true
                                                    runCatching { session.stopRepeating() }
                                                    val stillReq = camera.createCaptureRequest(
                                                        CameraDevice.TEMPLATE_STILL_CAPTURE
                                                    ).apply {
                                                        addTarget(jpegReader.surface)
                                                        set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
                                                        set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                                                        set(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_AUTO)
                                                        set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                                                        set(CaptureRequest.JPEG_QUALITY, JPEG_QUALITY.toByte())
                                                    }.build()
                                                    session.capture(stillReq, null, handler)
                                                }

                                                val previewReq = camera.createCaptureRequest(
                                                    CameraDevice.TEMPLATE_PREVIEW
                                                ).apply {
                                                    addTarget(warmupReader.surface)
                                                    set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
                                                    set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                                                    set(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_AUTO)
                                                    set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                                                }.build()

                                                session.setRepeatingRequest(
                                                    previewReq,
                                                    object : CameraCaptureSession.CaptureCallback() {
                                                        override fun onCaptureCompleted(
                                                            s: CameraCaptureSession,
                                                            request: CaptureRequest,
                                                            result: TotalCaptureResult
                                                        ) {
                                                            if (stillFired) return
                                                            warmupFrames++
                                                            val ae = result.get(CaptureResult.CONTROL_AE_STATE)
                                                            val aeReady = ae == CaptureResult.CONTROL_AE_STATE_CONVERGED ||
                                                                ae == CaptureResult.CONTROL_AE_STATE_LOCKED ||
                                                                ae == CaptureResult.CONTROL_AE_STATE_FLASH_REQUIRED
                                                            if ((aeReady && warmupFrames >= 3) || warmupFrames >= 10) {
                                                                try { fireStill() } catch (_: Throwable) { finish(null) }
                                                            }
                                                        }
                                                    },
                                                    handler
                                                )
                                                val fallback = Runnable {
                                                    if (!stillFired && !finished.get()) {
                                                        try { fireStill() } catch (_: Throwable) { finish(null) }
                                                    }
                                                }
                                                fallbackRunnable = fallback
                                                handler.postDelayed(fallback, 750L)
                                            } catch (_: Throwable) {
                                                finish(null)
                                            }
                                        }

                                        override fun onConfigureFailed(session: CameraCaptureSession) {
                                            finish(null)
                                        }
                                    },
                                    handler
                                )
                            } catch (_: Throwable) {
                                finish(null)
                            }
                        }

                        override fun onDisconnected(camera: CameraDevice) {
                            finish(null)
                        }

                        override fun onError(camera: CameraDevice, error: Int) {
                            finish(null)
                        }
                    }, handler)
                } catch (_: Throwable) {
                    finish(null)
                }
            }
        }
    }

    private suspend fun processPauseSync(cmd: LifecycleCmd.Pause) = lifecycleMutex.withLock {
        val token = cmd.token
        val isLocal = LookoutApiClient.isLocalToken(token)
        loopJob?.cancelAndJoin()
        loopJob = null
        tickerJob?.cancelAndJoin()
        tickerJob = null
        if (isLocal) return@withLock

        // Rapid Pause -> Resume coalescing: if user already resumed on the same token,
        // skip both /pause and /resume so the server stays seamlessly ACTIVE (zero 409s).
        if (transitionEpoch.get() != cmd.epoch && _state.value.status == SessionLifecycleStatus.ACTIVE && activeToken == token) {
            pendingServerPauseCoalesced = true
            return@withLock
        }

        try {
            if (!cmd.fromSourceLoss && cmd.snapshotFrame != null && transitionEpoch.get() == cmd.epoch) {
                withTimeoutOrNull(4_000L) {
                    runCatching {
                        val flushed = api.uploadFrameEndToEnd(token, cmd.snapshotFrame, isFinal = true)
                        ratchet.onServerTrackedSeconds(flushed.trackedSeconds)
                    }
                }
            }
            if (transitionEpoch.get() != cmd.epoch && _state.value.status == SessionLifecycleStatus.ACTIVE && activeToken == token) {
                pendingServerPauseCoalesced = true
                return@withLock
            }
            val info = try {
                api.pauseSession(token)
            } catch (ce: SessionConflictException) {
                val statusInfo = runCatching { api.getSessionStatus(token) }.getOrNull()
                if (statusInfo?.status == SessionLifecycleStatus.PAUSED) {
                    statusInfo!!
                } else {
                    throw ce
                }
            }
            ratchet.onServerTrackedSeconds(info.trackedSeconds)
            if (transitionEpoch.get() == cmd.epoch) {
                val secs = ratchet.getDisplaySeconds()
                _state.update {
                    it.copy(
                        trackedSeconds = maxOf(it.trackedSeconds, info.trackedSeconds),
                        displaySeconds = secs,
                        lastError = null
                    )
                }
                updateNotification("Paused · ${SessionTimerRatchet.formatDuration(secs)}", isPaused = true)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            if (transitionEpoch.get() == cmd.epoch) {
                val secs = ratchet.getDisplaySeconds()
                _state.update { it.copy(displaySeconds = secs, lastError = t.message) }
                updateNotification("Paused (offline) · ${SessionTimerRatchet.formatDuration(secs)}", isPaused = true)
            }
        }
    }

    private suspend fun processResumeSync(cmd: LifecycleCmd.Resume) = lifecycleMutex.withLock {
        if (transitionEpoch.get() != cmd.epoch) return@withLock
        val token = activeToken ?: return@withLock
        if (token != cmd.token) return@withLock

        if (activeMode == CaptureMode.SCREEN && !usingShizukuMirror && mediaProjection == null) {
            if (!tryFailoverToShizukuMirror()) {
                _state.update {
                    it.copy(
                        status = SessionLifecycleStatus.PAUSED,
                        lastError = "Screen projection expired. Enable Shizuku and tap Resume, or tap Record to re-grant."
                    )
                }
                notifyQuickSettingsTile()
                return@withLock
            }
        }

        val isLocal = LookoutApiClient.isLocalToken(token)
        val coalesced = pendingServerPauseCoalesced
        pendingServerPauseCoalesced = false

        try {
            if (!isLocal && !coalesced) {
                val info = try {
                    api.resumeSession(token)
                } catch (ce: SessionConflictException) {
                    val statusInfo = runCatching { api.getSessionStatus(token) }.getOrNull()
                    if (statusInfo?.status == SessionLifecycleStatus.ACTIVE) {
                        statusInfo!!
                    } else {
                        throw ce
                    }
                }
                ratchet.onServerTrackedSeconds(info.trackedSeconds)
                if (transitionEpoch.get() == cmd.epoch) {
                    _state.update { it.copy(trackedSeconds = maxOf(it.trackedSeconds, info.trackedSeconds), lastError = null) }
                }
            }
            if (transitionEpoch.get() != cmd.epoch) return@withLock
            if (!cmd.alreadyOptimistic) {
                acquireWakeLock()
                ratchet.startTicking()
                val secs = ratchet.getDisplaySeconds()
                _state.update {
                    it.copy(
                        status = SessionLifecycleStatus.ACTIVE,
                        displaySeconds = secs,
                        lastError = null
                    )
                }
                notifyQuickSettingsTile()
                val label = if (isLocal) "Local Studio" else "Recording"
                updateNotification("$label · ${SessionTimerRatchet.formatDuration(secs)}", isPaused = false)
                syncTopDotIfChanged(_state.value, force = true)
            }
            startTicker()
            startCaptureLoop(token, initialWarmupMs = 200L)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            if (transitionEpoch.get() == cmd.epoch) {
                releaseWakeLock()
                ratchet.onSessionInactive(dropInterpolatedRemainder = false)
                val secs = ratchet.getDisplaySeconds()
                _state.update {
                    it.copy(
                        status = SessionLifecycleStatus.PAUSED,
                        displaySeconds = secs,
                        lastError = t.message
                    )
                }
                notifyQuickSettingsTile()
                updateNotification("Paused · ${SessionTimerRatchet.formatDuration(secs)}", isPaused = true)
                syncTopDotIfChanged(_state.value, force = true)
            }
        }
    }

    private suspend fun pauseActiveSession(fromSourceLoss: Boolean = false) = lifecycleMutex.withLock {
        val token = activeToken ?: run {
            if (isInForeground) {
                stopForeground(STOP_FOREGROUND_REMOVE)
                isInForeground = false
                stopSelf()
            }
            return@withLock
        }
        val isLocal = LookoutApiClient.isLocalToken(token)
        ratchet.beginHold()
        loopJob?.cancelAndJoin()
        loopJob = null
        tickerJob?.cancelAndJoin()
        tickerJob = null
        releaseWakeLock()
        try {
            if (isLocal) {
                ratchet.onSessionInactive(dropInterpolatedRemainder = fromSourceLoss)
                val secs = ratchet.getDisplaySeconds()
                _state.update {
                    it.copy(
                        status = SessionLifecycleStatus.PAUSED,
                        trackedSeconds = secs,
                        displaySeconds = secs,
                        nextCaptureRemainingSec = 0,
                        lastError = null
                    )
                }
                notifyQuickSettingsTile()
                updateNotification("Local Paused \u00B7 ${SessionTimerRatchet.formatDuration(secs)}", isPaused = true)
            } else {
                if (!fromSourceLoss) {
                    withTimeoutOrNull(FLUSH_BUDGET_MS) {
                        grabValidFrameWithRetry()?.let { frame ->
                            runCatching {
                                val flushed = api.uploadFrameEndToEnd(token, frame, isFinal = true)
                                ratchet.onServerTrackedSeconds(flushed.trackedSeconds)
                            }
                        }
                    }
                }
                val info = api.pauseSession(token)
                ratchet.onSessionInactive(
                    finalServerTracked = info.trackedSeconds,
                    dropInterpolatedRemainder = fromSourceLoss
                )
                val secs = ratchet.getDisplaySeconds()
                _state.update {
                    it.copy(
                        status = SessionLifecycleStatus.PAUSED,
                        trackedSeconds = maxOf(it.trackedSeconds, info.trackedSeconds),
                        displaySeconds = secs,
                        nextCaptureRemainingSec = 0,
                        lastError = null
                    )
                }
                notifyQuickSettingsTile()
                updateNotification("Paused \u00B7 ${SessionTimerRatchet.formatDuration(secs)}", isPaused = true)
            }
        } catch (e: CancellationException) {
            ratchet.releaseHold()
            throw e
        } catch (t: Throwable) {
            ratchet.onSessionInactive(dropInterpolatedRemainder = fromSourceLoss)
            val secs = ratchet.getDisplaySeconds()
            _state.update {
                it.copy(
                    status = SessionLifecycleStatus.PAUSED,
                    displaySeconds = secs,
                    nextCaptureRemainingSec = 0,
                    lastError = t.message
                )
            }
            notifyQuickSettingsTile()
            updateNotification("Paused (offline) \u00B7 ${SessionTimerRatchet.formatDuration(secs)}", isPaused = true)
        }
    }

    private suspend fun resumeActiveSession() = lifecycleMutex.withLock {
        val token = activeToken ?: run {
            if (isInForeground) {
                stopForeground(STOP_FOREGROUND_REMOVE)
                isInForeground = false
                stopSelf()
            }
            return@withLock
        }
        if (activeMode == CaptureMode.SCREEN && !usingShizukuMirror && mediaProjection == null) {
            // v3.5.0: Auto-recover revoked MediaProjection via Shizuku UID 2000 mirror if available
            if (!tryFailoverToShizukuMirror()) {
                _state.update {
                    it.copy(lastError = "Screen projection expired. Enable Shizuku and tap Resume, or tap Record to re-grant.")
                }
                return
            }
        }
        val isLocal = LookoutApiClient.isLocalToken(token)
        try {
            if (isLocal) {
                acquireWakeLock()
                ratchet.startTicking()
                val secs = ratchet.getDisplaySeconds()
                _state.update {
                    it.copy(
                        status = SessionLifecycleStatus.ACTIVE,
                        displaySeconds = secs,
                        lastError = null
                    )
                }
                notifyQuickSettingsTile()
                updateNotification("Local Studio \u00B7 ${SessionTimerRatchet.formatDuration(secs)}", isPaused = false)
                startTicker()
                startCaptureLoop(token, initialWarmupMs = 200L)
            } else {
                val info = api.resumeSession(token)
                acquireWakeLock()
                ratchet.onServerTrackedSeconds(info.trackedSeconds)
                ratchet.startTicking()
                val secs = ratchet.getDisplaySeconds()
                _state.update {
                    it.copy(
                        status = SessionLifecycleStatus.ACTIVE,
                        trackedSeconds = maxOf(it.trackedSeconds, info.trackedSeconds),
                        displaySeconds = secs,
                        lastError = null
                    )
                }
                notifyQuickSettingsTile()
                updateNotification("Recording \u00B7 ${SessionTimerRatchet.formatDuration(secs)}", isPaused = false)
                startTicker()
                startCaptureLoop(token, initialWarmupMs = 250L)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            _state.update { it.copy(lastError = t.message) }
        }
    }

    private suspend fun stopActiveSession(openEditHold: Boolean = false, wasPaused: Boolean = false, snapshotFrame: CapturedFrame? = null) {
        var cloudPollToken: String? = null
        var cloudPollInitial: com.partofcosmos.lookout.protocol.SessionInfo? = null

        lifecycleMutex.withLock {
            val token = activeToken ?: run {
                if (isInForeground) {
                    runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
                    isInForeground = false
                    stopSelf()
                }
                return@withLock
            }
            val isLocal = LookoutApiClient.isLocalToken(token)
            ratchet.beginHold()
            loopJob?.cancelAndJoin()
            loopJob = null
            tickerJob?.cancelAndJoin()
            tickerJob = null
            clipBuffer.clear()
            _state.update {
                it.copy(
                    status = SessionLifecycleStatus.COMPILING,
                    nextCaptureRemainingSec = 0
                )
            }
            notifyQuickSettingsTile()
            syncTopDotIfChanged(_state.value, force = true)
            try {
                // Skip grabbing a new frame when already paused (prevents post-pause capture & 409s)
                if (!wasPaused) {
                    withTimeoutOrNull(4_000L) {
                        val frame = snapshotFrame ?: grabValidFrameWithRetry()
                        frame?.let { f ->
                            val newCount = _state.value.screenshotCount + 1
                            val savedPath = persistFrameToDisk(token, newCount, f.jpegBytes)
                            _state.update { cur ->
                                cur.copy(
                                    screenshotCount = newCount,
                                    latestPreviewJpeg = if (isUiHidden) null else f.jpegBytes,
                                    latestFrameWidth = f.width,
                                    latestFrameHeight = f.height,
                                    latestFramePath = savedPath,
                                    recentFrames = if (isUiHidden) emptyList() else (listOf(f.jpegBytes) + cur.recentFrames).take(MAX_FILMSTRIP_FRAMES)
                                )
                            }
                            if (!isLocal) {
                                runCatching { api.uploadFrameEndToEnd(token, f, isFinal = true) }
                            }
                        }
                    }
                }

                teardownCaptureResources(releaseWakeLock = false)

                updateNotification("Finalizing timelapse...", isPaused = true)
                if (isLocal) {
                    val encoded = runCatching {
                        LocalTimelapseEncoder.encodeSessionToMp4(sessionDirFor(token))
                    }.getOrNull()
                    if (encoded != null) {
                        _state.update {
                            it.copy(
                                localMp4Path = encoded.mp4File.absolutePath,
                                encodedDurationSec = encoded.durationSec,
                                encodedFps = encoded.fps
                            )
                        }
                    }
                    ratchet.onSessionInactive()
                    val secs = ratchet.getDisplaySeconds()
                    _state.update {
                        it.copy(
                            status = SessionLifecycleStatus.COMPLETE,
                            trackedSeconds = secs,
                            displaySeconds = secs,
                            nextCaptureRemainingSec = 0,
                            compiledVideoUrl = encoded?.mp4File?.absolutePath,
                            isCompilingPollActive = false,
                            lastError = null
                        )
                    }
                    notifyQuickSettingsTile()
                } else {
                    // Run local MP4 stitch and cloud /stop in parallel to halve Stop-to-Ready wait
                    val (encoded, stopInfo) = coroutineScope {
                        val encDeferred = async(Dispatchers.IO) {
                            runCatching { LocalTimelapseEncoder.encodeSessionToMp4(sessionDirFor(token)) }.getOrNull()
                        }
                        val stopDeferred = async(Dispatchers.IO) {
                            api.stopSession(token, edit = openEditHold)
                        }
                        val sInfo = stopDeferred.await()
                        val enc = encDeferred.await()
                        enc to sInfo
                    }
                    if (encoded != null) {
                        _state.update {
                            it.copy(
                                localMp4Path = encoded.mp4File.absolutePath,
                                encodedDurationSec = encoded.durationSec,
                                encodedFps = encoded.fps
                            )
                        }
                    }
                    ratchet.onSessionInactive(stopInfo.trackedSeconds)
                    val holdingForEdit = openEditHold && !stopInfo.editHoldUntil.isNullOrBlank()
                    val needsPoll = !holdingForEdit &&
                        stopInfo.status != SessionLifecycleStatus.COMPLETE &&
                        stopInfo.status != SessionLifecycleStatus.FAILED
                    _state.update {
                        it.copy(
                            status = stopInfo.status,
                            trackedSeconds = maxOf(it.trackedSeconds, stopInfo.trackedSeconds),
                            displaySeconds = ratchet.getDisplaySeconds(),
                            nextCaptureRemainingSec = 0,
                            compiledVideoUrl = stopInfo.videoUrl ?: it.compiledVideoUrl,
                            redirectUrl = stopInfo.redirectUrl ?: it.redirectUrl,
                            panelUrl = stopInfo.panelUrl ?: it.panelUrl,
                            editHoldUntil = stopInfo.editHoldUntil,
                            isCompilingPollActive = needsPoll,
                            lastError = null
                        )
                    }
                    notifyQuickSettingsTile()
                    if (needsPoll) {
                        cloudPollToken = token
                        cloudPollInitial = stopInfo
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                ratchet.onSessionInactive()
                _state.update { cur ->
                    cur.copy(
                        status = if (!cur.localMp4Path.isNullOrBlank()) {
                            SessionLifecycleStatus.STOPPED
                        } else {
                            SessionLifecycleStatus.FAILED
                        },
                        nextCaptureRemainingSec = 0,
                        isCompilingPollActive = false,
                        lastError = t.message
                    )
                }
            } finally {
                activeToken = null
                clipBuffer.clear()
                teardownCaptureResources(releaseWakeLock = cloudPollToken == null)
                if (cloudPollToken == null) {
                    releaseWakeLock()
                    notifyQuickSettingsTile()
                    syncTopDotIfChanged(_state.value, force = true)
                    runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
                    isInForeground = false
                    stopSelf()
                }
            }
        }

        // Run cloud compile poll OUTSIDE lifecycleMutex so starting a new session is never blocked for 75s
        val pollTok = cloudPollToken ?: return
        val initialStopInfo = cloudPollInitial ?: return
        compilePollJob?.cancel()
        compilePollJob = scope.launch {
            try {
                updateNotification("Compiling cloud timelapse...", isPaused = true)
                var latest = initialStopInfo
                repeat(30) {
                    if (!isActive || activeToken != null) return@launch
                    if (latest.status == SessionLifecycleStatus.COMPLETE || latest.status == SessionLifecycleStatus.FAILED) {
                        return@repeat
                    }
                    delay(2_500L)
                    if (!isActive || activeToken != null) return@launch
                    latest = runCatching { api.getSessionStatus(pollTok) }.getOrDefault(latest)
                    val videoUrl = latest.videoUrl
                        ?: if (latest.status == SessionLifecycleStatus.COMPLETE) {
                            runCatching { api.getVideoUrl(pollTok) }.getOrNull()
                        } else null
                    if (activeToken == null) {
                        _state.update {
                            it.copy(
                                status = latest.status,
                                trackedSeconds = maxOf(it.trackedSeconds, latest.trackedSeconds),
                                displaySeconds = maxOf(it.displaySeconds, latest.trackedSeconds),
                                compiledVideoUrl = videoUrl ?: it.compiledVideoUrl,
                                redirectUrl = latest.redirectUrl ?: it.redirectUrl,
                                panelUrl = latest.panelUrl ?: it.panelUrl,
                                isCompilingPollActive = latest.status != SessionLifecycleStatus.COMPLETE &&
                                    latest.status != SessionLifecycleStatus.FAILED
                            )
                        }
                        notifyQuickSettingsTile()
                    }
                }
                if (activeToken == null) {
                    _state.update { it.copy(isCompilingPollActive = false) }
                }
            } finally {
                if (activeToken == null) {
                    releaseWakeLock()
                    notifyQuickSettingsTile()
                    syncTopDotIfChanged(_state.value, force = true)
                    runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
                    isInForeground = false
                    stopSelf()
                }
            }
        }
    }

    private fun teardownCaptureResources(releaseWakeLock: Boolean = true) {
        unregisterDisplayRotationListener()
        if (releaseWakeLock) {
            releaseWakeLock()
        }
        clipBuffer.clear()
        lastValidScreenFrame = null
        isSingleAppMode = false
        if (usingShizukuMirror) {
            ShizukuCaptureManager.stopMirror()
            usingShizukuMirror = false
        }
        shizukuJpegStream.reset()
        synchronized(captureLock) {
            runCatching { virtualDisplay?.release() }
            virtualDisplay = null
            runCatching { imageReader?.close() }
            imageReader = null
            captureCropCanvas = null
            reusableCropBitmap?.let { if (!it.isRecycled) runCatching { it.recycle() } }
            reusableCropBitmap = null
            reusableCaptureBitmap?.let { if (!it.isRecycled) runCatching { it.recycle() } }
            reusableCaptureBitmap = null
            captureJpegStream.reset()
            currentCaptureW = 0
            currentCaptureH = 0
        }
        mediaProjectionCallback?.let { cb ->
            try { mediaProjection?.unregisterCallback(cb) } catch (_: Throwable) {}
        }
        mediaProjectionCallback = null
        runCatching { mediaProjection?.stop() }
        mediaProjection = null
        cameraThread?.quitSafely()
        cameraThread = null
        cameraHandler = null
        activeCameraId = null
    }

    private fun ensureTopDot(): TopDotOverlayController {
        return TopDotOverlayController.getInstance(applicationContext).also { topDotOverlay = it }
    }

    private suspend fun discardActiveSession() = lifecycleMutex.withLock {
        val tok = activeToken ?: _state.value.token
        compilePollJob?.cancel()
        compilePollJob = null
        loopJob?.cancelAndJoin()
        loopJob = null
        tickerJob?.cancel()
        tickerJob = null
        clipBuffer.clear()
        releaseWakeLock()
        teardownCaptureResources()
        if (tok.isNotBlank()) {
            if (!LookoutApiClient.isLocalToken(tok)) {
                runCatching { api.stopSession(tok) }
            }
            SessionStorage.deleteSessionDir(applicationContext, tok)
        }
        ratchet.reset()
        activeToken = null
        _state.value = RecorderUiState()
        syncTopDotIfChanged(_state.value, force = true)
        notifyQuickSettingsTile()
        stopForeground(STOP_FOREGROUND_REMOVE)
        isInForeground = false
        stopSelf()
    }

    override fun onDestroy() {
        WakaTimeLoopbackProxy.stop()
        runCatching {
            val overlay = TopDotOverlayController.getInstance(applicationContext)
            val enabled = TopDotOverlayController.isEnabled(applicationContext)
            val onlyWhileRecording = TopDotOverlayController.loadConfig(applicationContext).onlyWhileRecording
            if (!enabled || onlyWhileRecording) {
                overlay.hide()
            } else {
                overlay.showOrUpdate(_state.value)
            }
        }
        lastTopDotSignature = null
        isInForeground = false
        notifyQuickSettingsTile()
        teardownCaptureResources(releaseWakeLock = true)
        if (activeInstance === this) activeInstance = null
        lifecycleChannel.close()
        scope.cancel()
        super.onDestroy()
    }

    private fun currentDisplayRotationDegrees(): Int {
        val rot = runCatching {
            getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)?.rotation
        }.getOrNull() ?: Surface.ROTATION_0
        return when (rot) {
            Surface.ROTATION_90 -> 90
            Surface.ROTATION_180 -> 180
            Surface.ROTATION_270 -> 270
            else -> 0
        }
    }

    private fun normalizeCameraJpeg(
        rawBytes: ByteArray,
        rotationDegrees: Int,
        mirrorHorizontal: Boolean
    ): Triple<ByteArray, Int, Int> {
        val decoded = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size)
            ?: return Triple(rawBytes, 0, 0)
        var rotated: Bitmap? = null
        return try {
            if (rotationDegrees == 0 && !mirrorHorizontal) {
                Triple(rawBytes, decoded.width, decoded.height)
            } else {
                val matrix = Matrix().apply {
                    if (rotationDegrees != 0) postRotate(rotationDegrees.toFloat())
                    if (mirrorHorizontal) postScale(-1f, 1f)
                }
                rotated = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
                val out = ByteArrayOutputStream(192 * 1024)
                rotated.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
                Triple(out.toByteArray(), rotated.width, rotated.height)
            }
        } finally {
            if (rotated != null && rotated !== decoded && !rotated.isRecycled) {
                runCatching { rotated.recycle() }
            }
            if (!decoded.isRecycled) {
                runCatching { decoded.recycle() }
            }
        }
    }

    companion object {
        fun computeCameraRotationDegrees(
            sensorOrientation: Int,
            displayRotationDegrees: Int,
            isFrontCamera: Boolean
        ): Int {
            val s = ((sensorOrientation % 360) + 360) % 360
            val d = ((displayRotationDegrees % 360) + 360) % 360
            return if (isFrontCamera) {
                (s + d) % 360
            } else {
                (s - d + 360) % 360
            }
        }
        private const val CHANNEL_ID = "lookout_capture_channel"
        private const val NOTIFICATION_ID = 4042
        private const val MAX_FILMSTRIP_FRAMES = 6
        private const val PREFS_LMK_RECOVERY = "lookout_lmk_recovery"
        private const val KEY_LMK_TOKEN = "active_token"
        private const val KEY_LMK_INTERVAL = "interval_sec"
        private const val KEY_LMK_MODE = "capture_mode"
        private const val KEY_LMK_SCREENSHOT_COUNT = "screenshot_count"
        private const val TAG = "LookoutCaptureService"
        private const val KEY_LMK_TRACKED_SECONDS = "tracked_seconds"
        private const val KEY_LMK_CLIPS_MODE = "clips_mode"
        private const val KEY_LMK_SHIZUKU = "use_shizuku"
        private const val MAX_CAPTURE_LONG_EDGE = 1280
        private const val JPEG_QUALITY = 80

        const val ACTION_START_SCREEN = "com.partofcosmos.lookout.START_SCREEN"
        const val ACTION_START_SCREEN_SHIZUKU = "com.partofcosmos.lookout.START_SCREEN_SHIZUKU"
        const val ACTION_START_CAMERA = "com.partofcosmos.lookout.START_CAMERA"
        const val ACTION_PAUSE = "com.partofcosmos.lookout.PAUSE"
        const val ACTION_RESUME = "com.partofcosmos.lookout.RESUME"
        const val ACTION_STOP = "com.partofcosmos.lookout.STOP"
        const val ACTION_STOP_AND_EDIT = "com.partofcosmos.lookout.STOP_AND_EDIT"
        const val ACTION_SYNC_TOP_DOT = "com.partofcosmos.lookout.SYNC_TOP_DOT"

        const val EXTRA_TOKEN = "extra_token"
        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_RESULT_DATA = "extra_result_data"
        const val EXTRA_USE_FRONT_CAMERA = "extra_use_front_camera"
        const val EXTRA_LOCAL_INTERVAL_SEC = "extra_local_interval_sec"
        const val EXTRA_STARTED_AS_FGS = "extra_started_as_fgs"

        @Volatile
        private var isUiHidden: Boolean = false

        fun setUiForeground(inForeground: Boolean) {
            isUiHidden = !inForeground
        }

        private val _state = MutableStateFlow(RecorderUiState())
        val state: StateFlow<RecorderUiState> = _state.asStateFlow()

        fun scaleByLongEdge(rawW: Int, rawH: Int, maxLongEdge: Int = MAX_CAPTURE_LONG_EDGE): Pair<Int, Int> {
            val w = rawW.coerceAtLeast(320)
            val h = rawH.coerceAtLeast(320)
            val longEdge = max(w, h)
            val scale = if (longEdge > maxLongEdge) maxLongEdge.toFloat() / longEdge.toFloat() else 1f
            val targetW = ((w * scale).roundToInt() and 1.inv()).coerceAtLeast(320)
            val targetH = ((h * scale).roundToInt() and 1.inv()).coerceAtLeast(320)
            return targetW to targetH
        }

        fun isBlankLumaSamples(samples: IntArray): Boolean {
            if (samples.isEmpty()) return true
            var total = 0L
            var minVal = 255
            var maxVal = 0
            for (v in samples) {
                val clamped = v.coerceIn(0, 255)
                total += clamped
                if (clamped < minVal) minVal = clamped
                if (clamped > maxVal) maxVal = clamped
            }
            val avg = total / samples.size
            val spread = maxVal - minVal
            return avg < 2L || (avg < 5L && spread < 4)
        }

        private fun isBlankBitmap(bitmap: Bitmap): Boolean {
            val w = bitmap.width
            val h = bitmap.height
            if (w <= 0 || h <= 0) return true
            val grid = 12
            val samples = IntArray(grid * grid)
            var idx = 0
            for (gy in 0 until grid) {
                val py = ((gy + 0.5f) * h / grid).toInt().coerceIn(0, h - 1)
                for (gx in 0 until grid) {
                    val px = ((gx + 0.5f) * w / grid).toInt().coerceIn(0, w - 1)
                    val pixel = bitmap.getPixel(px, py)
                    val r = Color.red(pixel)
                    val g = Color.green(pixel)
                    val b = Color.blue(pixel)
                    samples[idx++] = (r * 30 + g * 59 + b * 11) / 100
                }
            }
            return isBlankLumaSamples(samples)
        }

        private const val CLIPS_BATCH_SIZE = 6
        const val STALE_CAPTURE_SECS = 180L
        const val FLUSH_BUDGET_MS = 12_000L
        const val BACKLOG_MAX_AGE_MS = 4 * 60_000L
        const val ENCODE_UPLOAD_HEADROOM_MS = 5_000L
        const val ACTION_DISCARD = "com.partofcosmos.lookout.ACTION_DISCARD"

        fun shouldSyncFullScreenOrientation(isSingleAppMode: Boolean): Boolean = !isSingleAppMode

        fun resolveScreenFrameWithLkg(
            freshFrame: CapturedFrame?,
            lastKnownGood: CapturedFrame?,
            isContentVisible: Boolean,
            nowIso: String
        ): Pair<CapturedFrame?, CaptureHealth> {
            if (!isContentVisible) return null to CaptureHealth.APP_HIDDEN
            if (freshFrame != null) return freshFrame to CaptureHealth.CAPTURING
            if (lastKnownGood != null) {
                return lastKnownGood.copy(capturedAtIso = nowIso) to CaptureHealth.STATIC_HOLD
            }
            return null to CaptureHealth.CAPTURING
        }

        fun computeClipCadenceMs(
            waitTotalMs: Long,
            batchSize: Int = CLIPS_BATCH_SIZE,
            encodeUploadHeadroomMs: Long = ENCODE_UPLOAD_HEADROOM_MS
        ): Long {
            val safeBatch = batchSize.coerceAtLeast(1)
            val budget = (waitTotalMs - encodeUploadHeadroomMs).coerceAtLeast(safeBatch * 5_000L)
            return (budget / safeBatch).coerceIn(5_000L, 9_200L)
        }

        fun computeNextCaptureDelayMs(
            nextExpectedAtIso: String?,
            lastSlotAtMs: Long,
            intervalMs: Long = 60_000L,
            nowMs: Long = System.currentTimeMillis()
        ): Long {
            if (nextExpectedAtIso.isNullOrBlank()) return intervalMs
            val targetMs = runCatching { Instant.parse(nextExpectedAtIso).toEpochMilli() }.getOrNull()
                ?: return intervalMs
            // Official hackclub/lookout stale-target guard: ignore nextExpectedAt if <= lastSlot + interval/2
            if (lastSlotAtMs > 0L && targetMs <= lastSlotAtMs + intervalMs / 2L) {
                return intervalMs
            }
            return (targetMs - nowMs).coerceAtLeast(1_000L)
        }

        fun isWithinBacklogAge(
            capturedAtIso: String,
            nowMs: Long = System.currentTimeMillis(),
            maxAgeMs: Long = BACKLOG_MAX_AGE_MS
        ): Boolean {
            val capMs = runCatching { Instant.parse(capturedAtIso).toEpochMilli() }.getOrNull() ?: return true
            return (nowMs - capMs) <= maxAgeMs
        }

        fun updateFromExternalSession(token: String, info: com.partofcosmos.lookout.protocol.SessionInfo) {
            _state.update { cur ->
                val isDifferent = cur.token.isNotBlank() && cur.token != token
                val wasTerminal = cur.status in setOf(
                    SessionLifecycleStatus.COMPLETE,
                    SessionLifecycleStatus.STOPPED,
                    SessionLifecycleStatus.FAILED
                )
                val incomingFresh = info.status in setOf(
                    SessionLifecycleStatus.IDLE,
                    SessionLifecycleStatus.PENDING,
                    SessionLifecycleStatus.ACTIVE
                )
                if (isDifferent || (wasTerminal && incomingFresh)) {
                    RecorderUiState(
                        token = token,
                        status = info.status,
                        trackedSeconds = info.trackedSeconds,
                        displaySeconds = info.trackedSeconds,
                        screenshotCount = info.screenshotCount,
                        compiledVideoUrl = info.videoUrl,
                        redirectUrl = info.redirectUrl,
                        panelUrl = info.panelUrl,
                        isLocalMode = LookoutApiClient.isLocalToken(token),
                        clipsMode = info.clips,
                        lastError = null
                    )
                } else {
                    cur.copy(
                        token = token,
                        status = info.status,
                        trackedSeconds = info.trackedSeconds,
                        displaySeconds = maxOf(cur.displaySeconds, info.trackedSeconds),
                        screenshotCount = maxOf(cur.screenshotCount, info.screenshotCount),
                        compiledVideoUrl = info.videoUrl ?: cur.compiledVideoUrl,
                        redirectUrl = info.redirectUrl ?: cur.redirectUrl,
                        panelUrl = info.panelUrl ?: cur.panelUrl,
                        isLocalMode = LookoutApiClient.isLocalToken(token),
                        clipsMode = info.clips || cur.clipsMode,
                        lastError = null
                    )
                }
            }
        }

        @Volatile
        private var activeInstance: LookoutCaptureService? = null

        fun clearPublishedSessionFrames(context: Context, token: String, publishedUrl: String?) {
            val appCtx = context.applicationContext
            CoroutineScope(Dispatchers.IO).launch {
                runCatching { SessionStorage.deleteFramesOnly(appCtx, token) }
            }
            _state.update { cur ->
                if (cur.token == token) {
                    cur.copy(
                        latestPreviewJpeg = null,
                        latestFramePath = null,
                        recentFrames = emptyList(),
                        redirectUrl = publishedUrl ?: cur.redirectUrl
                    )
                } else cur
            }
        }

        fun updateLocalMp4Path(path: String) {
            _state.update { cur ->
                cur.copy(
                    localMp4Path = path,
                    compiledVideoUrl = if (cur.isLocalMode) path else cur.compiledVideoUrl
                )
            }
        }

        fun clearSession(context: Context? = null) {
            _state.value = RecorderUiState()
            if (context != null) {
                runCatching {
                    if (TopDotOverlayController.isEnabled(context)) {
                        TopDotOverlayController.getInstance(context.applicationContext).showOrUpdate(_state.value)
                    }
                }
            }
        }

        fun sendCommand(context: Context, action: String) {
            val live = activeInstance
            if (live != null && live.dispatchInstantLifecycleCommand(action)) {
                return
            }
            val intent = Intent(context, LookoutCaptureService::class.java).apply {
                this.action = action
            }
            runCatching {
                context.startService(intent)
            }.onFailure {
                intent.putExtra(EXTRA_STARTED_AS_FGS, true)
                runCatching { ContextCompat.startForegroundService(context, intent) }
            }
        }
    }
}
