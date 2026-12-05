package com.partofcosmos.lookout.capture

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ImageFormat
import android.graphics.PixelFormat
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import com.partofcosmos.lookout.BuildConfig
import com.partofcosmos.lookout.MainActivity
import com.partofcosmos.lookout.protocol.CaptureMode
import com.partofcosmos.lookout.protocol.CapturedFrame
import com.partofcosmos.lookout.protocol.LookoutApiClient
import com.partofcosmos.lookout.protocol.SessionConflictException
import com.partofcosmos.lookout.protocol.SessionLifecycleStatus
import com.partofcosmos.lookout.protocol.SessionTimerRatchet
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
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
import kotlin.coroutines.resume
import kotlin.math.max
import kotlin.math.roundToInt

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
    val recentFrames: List<ByteArray> = emptyList(),
    val compiledVideoUrl: String? = null,
    val redirectUrl: String? = null,
    val isLocalMode: Boolean = false,
    val isCompilingPollActive: Boolean = false,
    val skippedBlankFrames: Int = 0
)

class LookoutCaptureService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val api = LookoutApiClient(
        clientInfo = "Lookout Android/${BuildConfig.VERSION_NAME} (Android ${Build.VERSION.RELEASE})"
    )
    private val ratchet = SessionTimerRatchet()

    private var mediaProjection: MediaProjection? = null
    private var mediaProjectionCallback: MediaProjection.Callback? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null

    private var cameraThread: HandlerThread? = null
    private var cameraHandler: Handler? = null
    private var activeCameraId: String? = null
    private var activeMode: CaptureMode = CaptureMode.SCREEN

    private var wakeLock: PowerManager.WakeLock? = null
    private val lifecycleMutex = Mutex()
    private var loopJob: Job? = null
    private var tickerJob: Job? = null
    private var activeToken: String? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START_SCREEN -> {
                val token = intent.getStringExtra(EXTRA_TOKEN) ?: return START_NOT_STICKY
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                val data = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(EXTRA_RESULT_DATA)
                }
                if (data == null) return START_NOT_STICKY
                startForegroundCompat("Recording full screen • 00:00", isCamera = false, isPaused = false)
                startScreenSession(token, resultCode, data)
            }
            ACTION_START_CAMERA -> {
                val token = intent.getStringExtra(EXTRA_TOKEN) ?: return START_NOT_STICKY
                val useFront = intent.getBooleanExtra(EXTRA_USE_FRONT_CAMERA, false)
                startForegroundCompat("Recording camera • 00:00", isCamera = true, isPaused = false)
                startCameraSession(token, useFront)
            }
            ACTION_PAUSE -> scope.launch { pauseActiveSession() }
            ACTION_RESUME -> scope.launch { resumeActiveSession() }
            ACTION_STOP -> scope.launch { stopActiveSession() }
        }
        return START_STICKY
    }

    private fun startForegroundCompat(text: String, isCamera: Boolean, isPaused: Boolean) {
        val nm = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Lookout Capture",
            NotificationManager.IMPORTANCE_LOW
        )
        nm.createNotificationChannel(channel)
        val notification = buildNotification(text, isPaused)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val fgsType = if (isCamera) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
            } else {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            }
            startForeground(NOTIFICATION_ID, notification, fgsType)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateNotification(text: String, isPaused: Boolean) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIFICATION_ID, buildNotification(text, isPaused))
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
        val togglePending = PendingIntent.getService(
            this,
            1,
            Intent(this, LookoutCaptureService::class.java).apply { action = toggleAction },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val stopPending = PendingIntent.getService(
            this,
            2,
            Intent(this, LookoutCaptureService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Lookout")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent)
            .addAction(0, toggleLabel, togglePending)
            .addAction(0, "Stop", stopPending)
            .build()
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

    private fun resetStateIfNewToken(token: String, mode: CaptureMode) {
        val isNew = activeToken != null && activeToken != token
        val isLocal = LookoutApiClient.isLocalToken(token)
        if (isNew || _state.value.token != token) {
            ratchet.reset()
            _state.update {
                RecorderUiState(
                    token = token,
                    mode = mode,
                    status = SessionLifecycleStatus.ACTIVE,
                    isLocalMode = isLocal
                )
            }
        }
    }

    /**
     * Computes full physical screen dimensions (edge-to-edge including status & navigation bars)
     * and scales proportionally by max long edge (1280px) so portrait & landscape mobile screens
     * are never cropped or squashed.
     */
    private fun computeFullScreenCaptureSize(): Pair<Int, Int> {
        val (rawW, rawH) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val wm = getSystemService(WindowManager::class.java)
            val bounds = wm.maximumWindowMetrics.bounds
            bounds.width() to bounds.height()
        } else {
            val dm = resources.displayMetrics
            dm.widthPixels to dm.heightPixels
        }
        return scaleByLongEdge(rawW, rawH, MAX_CAPTURE_LONG_EDGE)
    }

    private fun startScreenSession(token: String, resultCode: Int, data: Intent) {
        teardownCaptureResources()
        resetStateIfNewToken(token, CaptureMode.SCREEN)
        activeToken = token
        activeMode = CaptureMode.SCREEN

        val mpm = getSystemService(MediaProjectionManager::class.java)
        val projection = mpm.getMediaProjection(resultCode, data)
        if (projection == null) {
            _state.update { it.copy(lastError = "Failed to acquire MediaProjection session.") }
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }
        mediaProjection = projection

        val cb = object : MediaProjection.Callback() {
            override fun onStop() {
                scope.launch {
                    if (_state.value.status == SessionLifecycleStatus.ACTIVE) {
                        _state.update { it.copy(lastError = "Screen projection stopped by system.") }
                        pauseActiveSession()
                    }
                }
            }
        }
        mediaProjectionCallback = cb
        projection.registerCallback(cb, Handler(Looper.getMainLooper()))

        val (targetW, targetH) = computeFullScreenCaptureSize()
        val densityDpi = resources.displayMetrics.densityDpi

        imageReader = ImageReader.newInstance(targetW, targetH, PixelFormat.RGBA_8888, 3)
        virtualDisplay = projection.createVirtualDisplay(
            "LookoutFullScreen",
            targetW,
            targetH,
            densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            imageReader?.surface,
            null,
            null
        )

        acquireWakeLock()
        ratchet.startTicking()
        _state.update {
            it.copy(
                token = token,
                mode = CaptureMode.SCREEN,
                status = SessionLifecycleStatus.ACTIVE,
                isLocalMode = LookoutApiClient.isLocalToken(token),
                isCompilingPollActive = false,
                lastError = null
            )
        }
        startTicker()
        startCaptureLoop(token, initialWarmupMs = 450L)
    }

    private fun startCameraSession(token: String, useFront: Boolean) {
        teardownCaptureResources()
        resetStateIfNewToken(token, CaptureMode.CAMERA)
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
            _state.update { it.copy(lastError = "No camera found on this device.") }
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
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
                isCompilingPollActive = false,
                lastError = null
            )
        }
        startTicker()
        startCaptureLoop(token, initialWarmupMs = 200L)
    }

    private fun startTicker() {
        tickerJob?.cancel()
        tickerJob = scope.launch {
            while (isActive) {
                val secs = ratchet.getDisplaySeconds()
                val nextIso = _state.value.nextExpectedAtIso
                val remaining = if (nextIso != null && _state.value.status == SessionLifecycleStatus.ACTIVE) {
                    (LookoutApiClient.computeDelayMs(nextIso) / 1000L).toInt().coerceIn(0, 60)
                } else 0
                _state.update { it.copy(displaySeconds = secs, nextCaptureRemainingSec = remaining) }
                delay(1_000L)
            }
        }
    }

    private fun persistLocalFrame(token: String, frameIndex: Int, jpegBytes: ByteArray): String? {
        return runCatching {
            val sessionsRoot = File(cacheDir, "local_sessions").apply { mkdirs() }
            val latestFile = File(sessionsRoot, "latest_frame.jpg")
            latestFile.writeBytes(jpegBytes)
            if (LookoutApiClient.isLocalToken(token)) {
                val dir = File(sessionsRoot, token).apply { mkdirs() }
                val f = File(dir, "frame_%04d.jpg".format(frameIndex))
                f.writeBytes(jpegBytes)
                f.absolutePath
            } else {
                latestFile.absolutePath
            }
        }.getOrNull()
    }

    private fun startCaptureLoop(token: String, initialWarmupMs: Long = 400L) {
        loopJob?.cancel()
        val isLocal = LookoutApiClient.isLocalToken(token)
        loopJob = scope.launch {
            if (initialWarmupMs > 0L) delay(initialWarmupMs)
            while (isActive) {
                try {
                    val frame = grabValidFrameWithRetry()
                    if (frame != null) {
                        val t0 = System.currentTimeMillis()
                        val newCount = _state.value.screenshotCount + 1
                        val savedPath = persistLocalFrame(token, newCount, frame.jpegBytes)

                        if (isLocal) {
                            val latencyMs = (System.currentTimeMillis() - t0).coerceAtLeast(1L)
                            val displaySecs = ratchet.getDisplaySeconds()
                            val nextIso = Instant.now().plusMillis(LOCAL_CADENCE_MS).toString()
                            _state.update { cur ->
                                val updatedStrip = (listOf(frame.jpegBytes) + cur.recentFrames).take(MAX_FILMSTRIP_FRAMES)
                                cur.copy(
                                    status = SessionLifecycleStatus.ACTIVE,
                                    trackedSeconds = displaySecs,
                                    displaySeconds = displaySecs,
                                    screenshotCount = newCount,
                                    lastCaptureIso = frame.capturedAtIso,
                                    nextExpectedAtIso = nextIso,
                                    lastUploadLatencyMs = latencyMs,
                                    latestPreviewJpeg = frame.jpegBytes,
                                    latestFrameWidth = frame.width,
                                    latestFrameHeight = frame.height,
                                    latestFramePath = savedPath,
                                    recentFrames = updatedStrip,
                                    lastError = null
                                )
                            }
                            updateNotification(
                                "Local Studio • ${SessionTimerRatchet.formatDuration(displaySecs)} • $newCount frames",
                                isPaused = false
                            )
                            delay(LOCAL_CADENCE_MS)
                        } else {
                            val confirm = api.uploadFrameEndToEnd(token, frame, isFinal = false)
                            val latencyMs = (System.currentTimeMillis() - t0).coerceAtLeast(1L)
                            ratchet.onServerTrackedSeconds(confirm.trackedSeconds)
                            val displaySecs = ratchet.getDisplaySeconds()
                            _state.update { cur ->
                                val updatedStrip = (listOf(frame.jpegBytes) + cur.recentFrames).take(MAX_FILMSTRIP_FRAMES)
                                cur.copy(
                                    status = SessionLifecycleStatus.ACTIVE,
                                    trackedSeconds = confirm.trackedSeconds,
                                    displaySeconds = displaySecs,
                                    screenshotCount = newCount,
                                    lastCaptureIso = frame.capturedAtIso,
                                    nextExpectedAtIso = confirm.nextExpectedAt,
                                    lastUploadLatencyMs = latencyMs,
                                    latestPreviewJpeg = frame.jpegBytes,
                                    latestFrameWidth = frame.width,
                                    latestFrameHeight = frame.height,
                                    latestFramePath = savedPath,
                                    recentFrames = updatedStrip,
                                    lastError = null
                                )
                            }
                            val modeTag = if (activeMode == CaptureMode.CAMERA) "Camera" else "Screen"
                            updateNotification(
                                "$modeTag • ${SessionTimerRatchet.formatDuration(displaySecs)} • $newCount captures",
                                isPaused = false
                            )
                            val waitMs = LookoutApiClient.computeDelayMs(confirm.nextExpectedAt)
                            delay(waitMs)
                        }
                    } else {
                        delay(1_500L)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: SessionConflictException) {
                    val isPausedConflict = e.message?.contains("paused", ignoreCase = true) == true
                    if (isPausedConflict && _state.value.status == SessionLifecycleStatus.ACTIVE && isActive) {
                        val resumed = runCatching { api.resumeSession(token) }.isSuccess
                        if (resumed) {
                            _state.update { it.copy(lastError = null) }
                            delay(500L)
                            continue
                        }
                    }
                    ratchet.onSessionInactive()
                    releaseWakeLock()
                    _state.update {
                        it.copy(
                            status = SessionLifecycleStatus.PAUSED,
                            nextCaptureRemainingSec = 0,
                            lastError = e.message
                        )
                    }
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

    /**
     * Retries up to 3 times if the virtual display surface returns a blank/black frame,
     * preventing black thumbnails from entering the filmstrip or cloud timelapse.
     */
    private suspend fun grabValidFrameWithRetry(): CapturedFrame? {
        repeat(3) { attempt ->
            val frame = when (activeMode) {
                CaptureMode.SCREEN -> grabScreenFrame()
                CaptureMode.CAMERA -> grabCamera2Frame()
            }
            if (frame != null) return frame
            if (attempt < 2) delay(300L)
        }
        return null
    }

    private fun grabScreenFrame(): CapturedFrame? {
        val reader = imageReader ?: return null
        val image = reader.acquireLatestImage() ?: return null
        return try {
            val plane = image.planes[0]
            val buffer = plane.buffer
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            val rowPadding = rowStride - pixelStride * image.width
            val bitmap = Bitmap.createBitmap(
                image.width + rowPadding / pixelStride,
                image.height,
                Bitmap.Config.ARGB_8888
            )
            bitmap.copyPixelsFromBuffer(buffer)
            val cropped = Bitmap.createBitmap(bitmap, 0, 0, image.width, image.height)
            bitmap.recycle()

            if (isBlankBitmap(cropped)) {
                cropped.recycle()
                _state.update { it.copy(skippedBlankFrames = it.skippedBlankFrames + 1) }
                return null
            }

            val out = ByteArrayOutputStream()
            cropped.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
            val w = cropped.width
            val h = cropped.height
            cropped.recycle()

            CapturedFrame(
                jpegBytes = out.toByteArray(),
                width = w,
                height = h,
                capturedAtIso = Instant.now().toString()
            )
        } finally {
            image.close()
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
                var openedDevice: CameraDevice? = null

                fun finish(result: CapturedFrame?) {
                    try { openedDevice?.close() } catch (_: Throwable) {}
                    try { jpegReader.close() } catch (_: Throwable) {}
                    if (cont.isActive) cont.resume(result)
                }

                jpegReader.setOnImageAvailableListener({ reader ->
                    val img = reader.acquireLatestImage() ?: return@setOnImageAvailableListener
                    try {
                        val buf = img.planes[0].buffer
                        val bytes = ByteArray(buf.remaining())
                        buf.get(bytes)
                        finish(
                            CapturedFrame(
                                jpegBytes = bytes,
                                width = img.width,
                                height = img.height,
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
                    try { openedDevice?.close() } catch (_: Throwable) {}
                    try { jpegReader.close() } catch (_: Throwable) {}
                }

                try {
                    cm.openCamera(camId, object : CameraDevice.StateCallback() {
                        override fun onOpened(camera: CameraDevice) {
                            openedDevice = camera
                            try {
                                @Suppress("DEPRECATION")
                                camera.createCaptureSession(
                                    listOf(jpegReader.surface),
                                    object : CameraCaptureSession.StateCallback() {
                                        override fun onConfigured(session: CameraCaptureSession) {
                                            try {
                                                val req = camera.createCaptureRequest(
                                                    CameraDevice.TEMPLATE_STILL_CAPTURE
                                                ).apply {
                                                    addTarget(jpegReader.surface)
                                                    set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                                                    set(CaptureRequest.JPEG_QUALITY, JPEG_QUALITY.toByte())
                                                }.build()
                                                session.capture(req, null, handler)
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

    private suspend fun pauseActiveSession() = lifecycleMutex.withLock {
        val token = activeToken ?: return
        val isLocal = LookoutApiClient.isLocalToken(token)
        loopJob?.cancelAndJoin()
        loopJob = null
        releaseWakeLock()
        try {
            if (isLocal) {
                ratchet.onSessionInactive()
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
                updateNotification("Local Paused • ${SessionTimerRatchet.formatDuration(secs)}", isPaused = true)
            } else {
                grabValidFrameWithRetry()?.let { frame ->
                    runCatching {
                        val flushed = api.uploadFrameEndToEnd(token, frame, isFinal = true)
                        ratchet.onServerTrackedSeconds(flushed.trackedSeconds)
                    }
                }
                val info = api.pauseSession(token)
                ratchet.onSessionInactive(info.trackedSeconds)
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
                updateNotification("Paused • ${SessionTimerRatchet.formatDuration(secs)}", isPaused = true)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            _state.update { it.copy(lastError = t.message) }
        }
    }

    private suspend fun resumeActiveSession() = lifecycleMutex.withLock {
        val token = activeToken ?: return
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
                updateNotification("Local Studio • ${SessionTimerRatchet.formatDuration(secs)}", isPaused = false)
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
                updateNotification("Recording • ${SessionTimerRatchet.formatDuration(secs)}", isPaused = false)
                startCaptureLoop(token, initialWarmupMs = 250L)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            _state.update { it.copy(lastError = t.message) }
        }
    }

    private suspend fun stopActiveSession() = lifecycleMutex.withLock {
        val token = activeToken ?: return
        val isLocal = LookoutApiClient.isLocalToken(token)
        loopJob?.cancelAndJoin()
        loopJob = null
        tickerJob?.cancelAndJoin()
        tickerJob = null
        releaseWakeLock()
        try {
            if (isLocal) {
                grabValidFrameWithRetry()?.let { frame ->
                    val newCount = _state.value.screenshotCount + 1
                    val savedPath = persistLocalFrame(token, newCount, frame.jpegBytes)
                    _state.update { cur ->
                        cur.copy(
                            screenshotCount = newCount,
                            latestPreviewJpeg = frame.jpegBytes,
                            latestFrameWidth = frame.width,
                            latestFrameHeight = frame.height,
                            latestFramePath = savedPath,
                            recentFrames = (listOf(frame.jpegBytes) + cur.recentFrames).take(MAX_FILMSTRIP_FRAMES)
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
                        isCompilingPollActive = false,
                        lastError = null
                    )
                }
                teardownCaptureResources()
            } else {
                grabValidFrameWithRetry()?.let { frame ->
                    runCatching { api.uploadFrameEndToEnd(token, frame, isFinal = true) }
                }
                val stopInfo = api.stopSession(token)
                ratchet.onSessionInactive(stopInfo.trackedSeconds)
                _state.update {
                    it.copy(
                        status = stopInfo.status,
                        trackedSeconds = maxOf(it.trackedSeconds, stopInfo.trackedSeconds),
                        displaySeconds = ratchet.getDisplaySeconds(),
                        nextCaptureRemainingSec = 0,
                        compiledVideoUrl = stopInfo.videoUrl ?: it.compiledVideoUrl,
                        redirectUrl = stopInfo.redirectUrl ?: it.redirectUrl,
                        isCompilingPollActive = stopInfo.status != SessionLifecycleStatus.COMPLETE &&
                            stopInfo.status != SessionLifecycleStatus.FAILED,
                        lastError = null
                    )
                }
                teardownCaptureResources()
                updateNotification("Compiling timelapse...", isPaused = true)

                var latest = stopInfo
                repeat(30) {
                    if (latest.status == SessionLifecycleStatus.COMPLETE || latest.status == SessionLifecycleStatus.FAILED) {
                        return@repeat
                    }
                    delay(2_500L)
                    latest = runCatching { api.getSessionStatus(token) }.getOrDefault(latest)
                    val videoUrl = latest.videoUrl
                        ?: if (latest.status == SessionLifecycleStatus.COMPLETE) {
                            runCatching { api.getVideoUrl(token) }.getOrNull()
                        } else null
                    _state.update {
                        it.copy(
                            status = latest.status,
                            trackedSeconds = maxOf(it.trackedSeconds, latest.trackedSeconds),
                            displaySeconds = maxOf(it.displaySeconds, latest.trackedSeconds),
                            compiledVideoUrl = videoUrl ?: it.compiledVideoUrl,
                            redirectUrl = latest.redirectUrl ?: it.redirectUrl,
                            isCompilingPollActive = latest.status != SessionLifecycleStatus.COMPLETE &&
                                latest.status != SessionLifecycleStatus.FAILED
                        )
                    }
                }
                _state.update { it.copy(isCompilingPollActive = false) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            _state.update { it.copy(isCompilingPollActive = false, lastError = t.message) }
        } finally {
            teardownCaptureResources()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun teardownCaptureResources() {
        releaseWakeLock()
        virtualDisplay?.release()
        virtualDisplay = null
        imageReader?.close()
        imageReader = null
        mediaProjectionCallback?.let { cb ->
            try { mediaProjection?.unregisterCallback(cb) } catch (_: Throwable) {}
        }
        mediaProjectionCallback = null
        mediaProjection?.stop()
        mediaProjection = null
        cameraThread?.quitSafely()
        cameraThread = null
        cameraHandler = null
        activeCameraId = null
    }

    override fun onDestroy() {
        teardownCaptureResources()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "lookout_capture_channel"
        private const val NOTIFICATION_ID = 4042
        private const val MAX_FILMSTRIP_FRAMES = 12
        private const val MAX_CAPTURE_LONG_EDGE = 1280
        private const val JPEG_QUALITY = 80
        private const val LOCAL_CADENCE_MS = 10_000L

        const val ACTION_START_SCREEN = "com.partofcosmos.lookout.START_SCREEN"
        const val ACTION_START_CAMERA = "com.partofcosmos.lookout.START_CAMERA"
        const val ACTION_PAUSE = "com.partofcosmos.lookout.PAUSE"
        const val ACTION_RESUME = "com.partofcosmos.lookout.RESUME"
        const val ACTION_STOP = "com.partofcosmos.lookout.STOP"

        const val EXTRA_TOKEN = "extra_token"
        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_RESULT_DATA = "extra_result_data"
        const val EXTRA_USE_FRONT_CAMERA = "extra_use_front_camera"

        private val _state = MutableStateFlow(RecorderUiState())
        val state: StateFlow<RecorderUiState> = _state.asStateFlow()

        /** Pure dimension scaler preserving full portrait/landscape aspect ratio with even bounds. */
        fun scaleByLongEdge(rawW: Int, rawH: Int, maxLongEdge: Int = MAX_CAPTURE_LONG_EDGE): Pair<Int, Int> {
            val w = rawW.coerceAtLeast(320)
            val h = rawH.coerceAtLeast(320)
            val longEdge = max(w, h)
            val scale = if (longEdge > maxLongEdge) maxLongEdge.toFloat() / longEdge.toFloat() else 1f
            val targetW = ((w * scale).roundToInt() and 1.inv()).coerceAtLeast(320)
            val targetH = ((h * scale).roundToInt() and 1.inv()).coerceAtLeast(320)
            return targetW to targetH
        }

        /** Pure luma detector: returns true when average luma < 6 (pure black/blank surface). */
        fun isBlankLumaSamples(samples: IntArray): Boolean {
            if (samples.isEmpty()) return true
            var total = 0L
            for (v in samples) total += v.coerceIn(0, 255)
            return (total / samples.size) < 6L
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

        fun updateFromExternalSession(token: String, info: com.partofcosmos.lookout.protocol.SessionInfo) {
            _state.update {
                it.copy(
                    token = token,
                    status = info.status,
                    trackedSeconds = info.trackedSeconds,
                    displaySeconds = maxOf(it.displaySeconds, info.trackedSeconds),
                    screenshotCount = maxOf(it.screenshotCount, info.screenshotCount),
                    compiledVideoUrl = info.videoUrl ?: it.compiledVideoUrl,
                    redirectUrl = info.redirectUrl ?: it.redirectUrl,
                    isLocalMode = LookoutApiClient.isLocalToken(token),
                    lastError = null
                )
            }
        }

        fun sendCommand(context: Context, action: String) {
            val intent = Intent(context, LookoutCaptureService::class.java).apply {
                this.action = action
            }
            context.startService(intent)
        }
    }
}
