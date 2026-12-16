package com.partofcosmos.lookout.ui

import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.view.Surface
import android.view.TextureView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.partofcosmos.lookout.capture.LocalTimelapseEncoder
import com.partofcosmos.lookout.editor.LocalRedactionBox
import com.partofcosmos.lookout.editor.LocalVideoEditorEngine
import com.partofcosmos.lookout.editor.NormalizedCropRect
import com.partofcosmos.lookout.editor.RedactionStyle
import com.partofcosmos.lookout.editor.TimeRangeMs
import com.partofcosmos.lookout.protocol.CompileSessionResponse
import com.partofcosmos.lookout.protocol.CutInterval
import com.partofcosmos.lookout.protocol.LookoutApiClient
import com.partofcosmos.lookout.protocol.MaskRegion
import com.partofcosmos.lookout.protocol.SessionTimerRatchet
import com.partofcosmos.lookout.protocol.SessionUnitsResponse
import com.partofcosmos.lookout.protocol.VideoUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.util.UUID
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

sealed interface VideoEditorTarget {
    data class LocalFile(
        val title: String,
        val file: File,
        val sessionToken: String? = null,
        val panelUrl: String? = null,
        val redirectUrl: String? = null
    ) : VideoEditorTarget

    data class CloudSession(
        val title: String,
        val token: String,
        val panelUrl: String? = null,
        val redirectUrl: String? = null,
        val localFallbackFile: File? = null
    ) : VideoEditorTarget
}

private data class EditorSnapshot(
    val trimStartMs: Long,
    val trimEndMs: Long,
    val cuts: List<TimeRangeMs>,
    val masks: List<LocalRedactionBox>,
    val speed: Float,
    val crop: NormalizedCropRect,
    val rotationDegrees: Int
)

private enum class EditorToolTab(val label: String) {
    TRIM_CUT("Trim & Cut"),
    MASKS("Blur / Mask"),
    CROP_ROTATE("Crop & Rotate"),
    SPEED("Speed")
}

private enum class TimelineDragMode {
    NONE, SCRUB, TRIM_START, TRIM_END
}

private enum class BoxDragHandle {
    NONE, MOVE, TOP_LEFT, TOP_RIGHT, BOTTOM_LEFT, BOTTOM_RIGHT, DRAW_NEW
}

private object StudioTheme {
    val Canvas = Color(0xFF0B0D12)
    val Surface = Color(0xFF141720)
    val SurfaceHigh = Color(0xFF1F2330)
    val Divider = Color(0xFF262A38)
    val InkPrimary = Color(0xFFF3F4F6)
    val InkSecondary = Color(0xFF9AA0B4)
    val InkMuted = Color(0xFF6B7085)
    val Crimson = Color(0xFFEC3750)
    val Mint = Color(0xFF22C55E)
    val Amber = Color(0xFFF59E0B)
    val Sky = Color(0xFF38BDF8)
}

@Composable
fun VideoEditorDialog(
    target: VideoEditorTarget,
    api: LookoutApiClient,
    onLocalExported: (File, Boolean) -> Unit,
    onCloudCompiled: (CompileSessionResponse) -> Unit,
    onPublishToLapse: ((panelUrl: String?, redirectUrl: String?, token: String?) -> Unit)? = null,
    onSwitchToLocalFallback: ((File) -> Unit)? = null,
    onShowMessage: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current

    val isCloud = target is VideoEditorTarget.CloudSession
    val title = when (target) {
        is VideoEditorTarget.LocalFile -> target.title
        is VideoEditorTarget.CloudSession -> target.title
    }

    // Cloud edit-hold state
    var cloudUnits by remember(target) { mutableStateOf<SessionUnitsResponse?>(null) }
    var cloudLoadingMsg by remember(target) {
        mutableStateOf(if (isCloud) "Loading Lookout edit session..." else null)
    }
    var cloudError by remember(target) { mutableStateOf<String?>(null) }
    var cloudTrackedSec by remember(target) { mutableIntStateOf(0) }
    var cloudUncutSec by remember(target) { mutableIntStateOf(0) }
    var cloudHoldActive by remember(target) { mutableStateOf(false) }

    val videoUri: Uri? = when (target) {
        is VideoEditorTarget.LocalFile -> Uri.fromFile(target.file)
        is VideoEditorTarget.CloudSession -> cloudUnits?.originalVideoUrl?.let { Uri.parse(it) }
    }

    // TextureView + MediaPlayer state (zero SurfaceView z-fighting, OnSeekComplete-gated scrubbing)
    var mediaPlayerRef by remember(videoUri) { mutableStateOf<MediaPlayer?>(null) }
    var boundSurfaceRef by remember(videoUri) { mutableStateOf<Surface?>(null) }
    var playerSessionNonce by remember(videoUri) { mutableIntStateOf(0) }
    var shouldAutoPlayOnPrepare by remember(videoUri) { mutableStateOf(true) }
    var wasPlayingBeforePause by remember(videoUri) { mutableStateOf(false) }
    var wasPlayingBeforeScrub by remember(videoUri) { mutableStateOf(false) }
    var playbackError by remember(videoUri) { mutableStateOf<String?>(null) }
    var isPrepared by remember(videoUri) { mutableStateOf(false) }
    var isPlaying by remember(videoUri) { mutableStateOf(false) }
    var isScrubbing by remember(videoUri) { mutableStateOf(false) }
    var seekInFlight by remember(videoUri) { mutableStateOf(false) }
    var boundarySeekInFlight by remember(videoUri) { mutableStateOf(false) }
    var pendingSeekMs by remember(videoUri) { mutableStateOf<Long?>(null) }
    var pendingSeekExact by remember(videoUri) { mutableStateOf(false) }
    var resumeAfterSeek by remember(videoUri) { mutableStateOf(false) }
    var durationMs by remember(videoUri) { mutableLongStateOf(0L) }
    var positionMs by remember(videoUri) { mutableLongStateOf(0L) }
    var resumePositionMs by remember(videoUri) { mutableLongStateOf(0L) }
    var videoAspectRatio by remember(videoUri) { mutableFloatStateOf(0f) }

    // Cached 36x36 checkerboard ShaderBrush for zero-allocation mosaic mask preview
    val mosaicBrush = remember {
        val tile = 36
        val half = tile / 2
        val pixels = IntArray(tile * tile)
        val light = 0x50FFFFFF
        val dark = 0x20000000
        for (y in 0 until tile) {
            val rowParity = if (y < half) 0 else 1
            for (x in 0 until tile) {
                val colParity = if (x < half) 0 else 1
                pixels[y * tile + x] = if ((rowParity + colParity) % 2 == 0) light else dark
            }
        }
        val bmp = Bitmap.createBitmap(tile, tile, Bitmap.Config.ARGB_8888)
        bmp.setPixels(pixels, 0, tile, 0, 0, tile, tile)
        ShaderBrush(ImageShader(bmp.asImageBitmap(), TileMode.Repeated, TileMode.Repeated))
    }

    // Non-destructive edit state + undo/redo stack
    var trimStartMs by remember(target) { mutableLongStateOf(0L) }
    var trimEndMs by remember(target) { mutableLongStateOf(0L) }
    var cutRanges by remember(target) { mutableStateOf<List<TimeRangeMs>>(emptyList()) }
    var pendingCutStartMs by remember(target) { mutableStateOf<Long?>(null) }
    var masks by remember(target) { mutableStateOf<List<LocalRedactionBox>>(emptyList()) }
    var selectedMaskId by remember(target) { mutableStateOf<String?>(null) }
    var speedMultiplier by remember(target) { mutableFloatStateOf(1.0f) }
    var cropRect by remember(target) { mutableStateOf(NormalizedCropRect.FULL) }
    var rotationDegrees by remember(target) { mutableIntStateOf(0) }
    var activeTool by remember(target) { mutableStateOf(EditorToolTab.TRIM_CUT) }

    val undoStack = remember(target) { mutableStateListOf<EditorSnapshot>() }
    val redoStack = remember(target) { mutableStateListOf<EditorSnapshot>() }

    fun pushUndoSnapshot() {
        undoStack.add(
            EditorSnapshot(trimStartMs, trimEndMs, cutRanges, masks, speedMultiplier, cropRect, rotationDegrees)
        )
        if (undoStack.size > 50) undoStack.removeAt(0)
        redoStack.clear()
    }

    fun performUndo() {
        val prev = undoStack.removeLastOrNull() ?: return
        redoStack.add(
            EditorSnapshot(trimStartMs, trimEndMs, cutRanges, masks, speedMultiplier, cropRect, rotationDegrees)
        )
        trimStartMs = prev.trimStartMs
        trimEndMs = prev.trimEndMs
        cutRanges = prev.cuts
        masks = prev.masks
        speedMultiplier = prev.speed
        cropRect = prev.crop
        rotationDegrees = prev.rotationDegrees
    }

    fun performRedo() {
        val next = redoStack.removeLastOrNull() ?: return
        undoStack.add(
            EditorSnapshot(trimStartMs, trimEndMs, cutRanges, masks, speedMultiplier, cropRect, rotationDegrees)
        )
        trimStartMs = next.trimStartMs
        trimEndMs = next.trimEndMs
        cutRanges = next.cuts
        masks = next.masks
        speedMultiplier = next.speed
        cropRect = next.crop
        rotationDegrees = next.rotationDegrees
    }

    fun hasAnyEdits(): Boolean =
        trimStartMs > 0L ||
            (durationMs > 0L && trimEndMs in 1L until durationMs) ||
            cutRanges.isNotEmpty() ||
            masks.isNotEmpty() ||
            abs(speedMultiplier - 1.0f) > 0.01f ||
            !cropRect.isFullFrame ||
            rotationDegrees != 0

    fun resetAllEdits() {
        if (!hasAnyEdits()) return
        pushUndoSnapshot()
        trimStartMs = 0L
        trimEndMs = durationMs
        cutRanges = emptyList()
        pendingCutStartMs = null
        masks = emptyList()
        selectedMaskId = null
        speedMultiplier = 1.0f
        cropRect = NormalizedCropRect.FULL
        rotationDegrees = 0
    }

    fun releasePlayer() {
        runCatching { mediaPlayerRef?.stop() }
        runCatching { mediaPlayerRef?.release() }
        mediaPlayerRef = null
        runCatching { boundSurfaceRef?.release() }
        boundSurfaceRef = null
        isPrepared = false
        isPlaying = false
        seekInFlight = false
        boundarySeekInFlight = false
        pendingSeekMs = null
        pendingSeekExact = false
        resumeAfterSeek = false
        isScrubbing = false
    }

    fun dispatchSeek(mp: MediaPlayer, ms: Long, exact: Boolean, isBoundary: Boolean = false) {
        val safeMs = ms.coerceIn(0L, durationMs.coerceAtLeast(1L))
        seekInFlight = true
        if (isBoundary) boundarySeekInFlight = true
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val useClosest = exact || durationMs <= 60_000L
                val mode = if (useClosest) MediaPlayer.SEEK_CLOSEST else MediaPlayer.SEEK_CLOSEST_SYNC
                mp.seekTo(safeMs, mode)
            } else {
                mp.seekTo(safeMs.toInt())
            }
        }.onFailure {
            seekInFlight = false
            boundarySeekInFlight = false
        }
    }

    fun seekExact(ms: Long, throttleLive: Boolean = false, isBoundary: Boolean = false) {
        val safeMs = ms.coerceIn(0L, durationMs.coerceAtLeast(1L))
        positionMs = safeMs
        resumePositionMs = safeMs
        val mp = mediaPlayerRef ?: return
        if (!isPrepared) return
        if (seekInFlight) {
            pendingSeekMs = safeMs
            pendingSeekExact = pendingSeekExact || !throttleLive
            return
        }
        dispatchSeek(mp, safeMs, exact = !throttleLive, isBoundary = isBoundary)
    }

    fun togglePlayPause() {
        val mp = mediaPlayerRef ?: return
        if (!isPrepared) return
        runCatching {
            if (mp.isPlaying) {
                mp.pause()
                isPlaying = false
                shouldAutoPlayOnPrepare = false
            } else {
                if (positionMs < trimStartMs || positionMs >= (trimEndMs - 50L)) {
                    seekExact(trimStartMs)
                }
                mp.start()
                isPlaying = true
                shouldAutoPlayOnPrepare = true
                if (!isCloud) {
                    runCatching {
                        mp.playbackParams = mp.playbackParams.setSpeed(speedMultiplier.coerceIn(0.25f, 4f))
                    }
                }
            }
        }
    }

    fun nudgeBy(deltaMs: Long) {
        val mp = mediaPlayerRef
        if (mp != null && isPrepared && mp.isPlaying) {
            runCatching { mp.pause() }
            isPlaying = false
        }
        seekExact((positionMs + deltaMs).coerceIn(0L, durationMs.coerceAtLeast(1L)))
    }

    // Apply live playback speed whenever speedMultiplier changes
    LaunchedEffect(speedMultiplier, isPrepared, isPlaying, isCloud) {
        if (isCloud || !isPrepared) return@LaunchedEffect
        val mp = mediaPlayerRef ?: return@LaunchedEffect
        if (isPlaying) {
            runCatching {
                mp.playbackParams = mp.playbackParams.setSpeed(speedMultiplier.coerceIn(0.25f, 4f))
            }
        }
    }

    // Export / compile progress state
    var isExporting by remember(target) { mutableStateOf(false) }
    var exportProgress by remember(target) { mutableIntStateOf(0) }
    var exportStatusText by remember(target) { mutableStateOf("") }

    // Filmstrip thumbnails (10 frames for local MP4)
    val filmstripThumbs = remember(target) { mutableStateListOf<ImageBitmap>() }

    // Load Cloud Lookout /units & maintain 30s edit-hold lease heartbeat
    LaunchedEffect(target) {
        if (target !is VideoEditorTarget.CloudSession) return@LaunchedEffect
        cloudError = null
        var attempts = 0
        while (isActive && attempts < 40) {
            attempts++
            val res = runCatching { api.getSessionUnits(target.token) }
            val unitsResp = res.getOrNull()
            if (unitsResp == null) {
                cloudError = res.exceptionOrNull()?.message ?: "Unable to load Lookout edit session"
                cloudLoadingMsg = null
                return@LaunchedEffect
            }
            cloudUnits = unitsResp
            cloudHoldActive = !unitsResp.editHoldUntil.isNullOrBlank()
            if (unitsResp.editable && !unitsResp.originalVideoUrl.isNullOrBlank()) {
                cloudLoadingMsg = null
                val totalUnits = unitsResp.units.size.coerceAtLeast(1)
                cloudUncutSec = totalUnits * 60
                cloudTrackedSec = cloudUncutSec
                if (unitsResp.masks.isNotEmpty() && masks.isEmpty()) {
                    masks = unitsResp.masks.map { m ->
                        LocalRedactionBox(
                            id = m.id,
                            startMs = (m.startSec * 1000.0).toLong(),
                            endMs = (m.endSec * 1000.0).toLong().coerceAtLeast((m.startSec * 1000.0).toLong() + 500L),
                            left = m.x.toFloat().coerceIn(0f, 0.95f),
                            top = m.y.toFloat().coerceIn(0f, 0.95f),
                            right = (m.x + m.width).toFloat().coerceIn(0.05f, 1f),
                            bottom = (m.y + m.height).toFloat().coerceIn(0.05f, 1f),
                            style = RedactionStyle.PIXELATE
                        )
                    }
                }
                break
            }
            if (unitsResp.editableReason == "preparing" || unitsResp.editableReason == "not_ready") {
                cloudLoadingMsg = "Preparing Lookout preview video (${unitsResp.expectedUnits} units)..."
                delay(2_000L)
            } else {
                cloudError = "Session is not editable (${unitsResp.editableReason ?: "already published"})."
                cloudLoadingMsg = null
                return@LaunchedEffect
            }
        }
        if (cloudUnits?.editable != true && cloudError == null) {
            cloudError = "Timed out waiting for Lookout preview video."
            cloudLoadingMsg = null
        }
    }

    // 30-second edit-hold lease renewal heartbeat for Cloud Lookout sessions
    LaunchedEffect(target, cloudHoldActive) {
        if (target !is VideoEditorTarget.CloudSession || !cloudHoldActive) return@LaunchedEffect
        while (isActive) {
            delay(30_000L)
            val hb = runCatching { api.renewEditHold(target.token) }.getOrNull()
            if (hb != null && !hb.held) {
                cloudHoldActive = false
                break
            }
        }
    }

    DisposableEffect(target) {
        onDispose { filmstripThumbs.clear() }
    }

    // Extract 10 filmstrip frames for local MP4s on background thread
    LaunchedEffect(target) {
        filmstripThumbs.clear()
        if (target !is VideoEditorTarget.LocalFile) return@LaunchedEffect
        withContext(Dispatchers.IO) {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(target.file.absolutePath)
                val dur = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                if (dur > 0L) {
                    val count = 10
                    val frameOption = if (dur <= 30_000L) {
                        MediaMetadataRetriever.OPTION_CLOSEST
                    } else {
                        MediaMetadataRetriever.OPTION_CLOSEST_SYNC
                    }
                    for (i in 0 until count) {
                        if (!isActive) break
                        val timeUs = ((dur * i) / count) * 1000L
                        val bmp = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                            retriever.getScaledFrameAtTime(timeUs, frameOption, 160, 160)
                        } else {
                            val raw = retriever.getFrameAtTime(timeUs, frameOption)
                            if (raw != null && raw.width > 160) {
                                val targetH = ((raw.height.toFloat() / raw.width.toFloat()) * 160f).roundToInt().coerceAtLeast(1)
                                val scaled = Bitmap.createScaledBitmap(raw, 160, targetH, true)
                                if (scaled !== raw) raw.recycle()
                                scaled
                            } else raw
                        }
                        if (bmp != null && isActive) {
                            withContext(Dispatchers.Main) {
                                filmstripThumbs.add(bmp.asImageBitmap())
                            }
                        }
                    }
                }
            } catch (_: Throwable) {
                // Ignore thumbnail decode errors on malformed/short clips
            } finally {
                runCatching { retriever.release() }
            }
        }
    }

    val currentTrimStartMs by rememberUpdatedState(trimStartMs)
    val currentTrimEndMs by rememberUpdatedState(trimEndMs)
    val currentCutRanges by rememberUpdatedState(cutRanges)
    val currentIsScrubbing by rememberUpdatedState(isScrubbing)

    // Live playback tracking + real-time cut-range skipping (runs only while playing, gated against seek storms)
    LaunchedEffect(mediaPlayerRef, isPrepared, isPlaying) {
        while (isPrepared && isPlaying && mediaPlayerRef != null) {
            if (!currentIsScrubbing && !seekInFlight && !boundarySeekInFlight) {
                runCatching {
                    val mp = mediaPlayerRef ?: return@runCatching
                    val pos = mp.currentPosition.toLong()
                    val dur = mp.duration.toLong().coerceAtLeast(1L)
                    if (durationMs <= 0L) {
                        durationMs = dur
                        if (trimEndMs <= 0L) trimEndMs = dur
                    }
                    positionMs = pos
                    resumePositionMs = pos
                    val tStart = currentTrimStartMs
                    val tEnd = currentTrimEndMs
                    if (tEnd > tStart) {
                        if (pos < tStart) {
                            seekExact(tStart, throttleLive = false, isBoundary = true)
                        } else if (pos >= tEnd) {
                            seekExact(tStart, throttleLive = false, isBoundary = true)
                        } else {
                            val activeCut = currentCutRanges.firstOrNull { pos in it.startMs until it.endMs }
                            if (activeCut != null) {
                                val nextPos = activeCut.endMs.coerceAtMost(tEnd)
                                seekExact(if (nextPos >= tEnd) tStart else nextPos, throttleLive = false, isBoundary = true)
                            }
                        }
                    }
                }
            }
            delay(50L)
        }
    }

    DisposableEffect(videoUri) {
        onDispose { releasePlayer() }
    }

    DisposableEffect(lifecycleOwner, videoUri) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> {
                    val active = isPlaying || (runCatching { mediaPlayerRef?.isPlaying == true }.getOrDefault(false))
                    wasPlayingBeforePause = active
                    shouldAutoPlayOnPrepare = active
                    resumePositionMs = positionMs
                    if (active) {
                        runCatching { mediaPlayerRef?.pause() }
                        isPlaying = false
                    }
                }
                Lifecycle.Event.ON_RESUME -> {
                    if (wasPlayingBeforePause && isPrepared) {
                        runCatching { mediaPlayerRef?.start() }
                        isPlaying = true
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val keptSegments = remember(durationMs, trimStartMs, trimEndMs, cutRanges) {
        if (durationMs <= 0L) emptyList()
        else LocalVideoEditorEngine.computeKeptSegments(durationMs, trimStartMs, trimEndMs, cutRanges)
    }
    val editedDurationMs = remember(keptSegments, speedMultiplier) {
        (keptSegments.sumOf { it.durationMs } / speedMultiplier.coerceAtLeast(0.25f)).toLong()
    }

    fun convertToCloudPayloads(units: List<VideoUnit>, totalDurMs: Long): Pair<List<CutInterval>, List<MaskRegion>> {
        if (units.isEmpty() || totalDurMs <= 0L) return emptyList<CutInterval>() to emptyList()
        val unitDurMs = totalDurMs.toDouble() / units.size.toDouble()

        fun msToIso(ms: Long): String {
            val idx = ((ms / unitDurMs).toInt()).coerceIn(0, units.lastIndex)
            return units[idx].capturedAt
        }

        val allCutsMs = buildList {
            if (trimStartMs > 250L) add(TimeRangeMs(0L, trimStartMs))
            addAll(cutRanges)
            if (trimEndMs in 1L until (totalDurMs - 250L)) add(TimeRangeMs(trimEndMs, totalDurMs))
        }

        val cloudCuts = allCutsMs.mapNotNull { r ->
            val startIso = msToIso(r.startMs)
            val endIdx = ((r.endMs / unitDurMs).toInt()).coerceIn(0, units.lastIndex)
            val endInstant = runCatching { Instant.parse(units[endIdx].capturedAt).plusSeconds(1) }.getOrNull()
            val endIso = endInstant?.toString() ?: units[endIdx].capturedAt
            if (endIso > startIso) CutInterval(start = startIso, end = endIso) else null
        }

        val cloudMasks = masks.map { m ->
            val startIso = msToIso(m.startMs)
            val endIso = msToIso(m.endMs)
            MaskRegion(
                id = m.id,
                start = startIso,
                end = endIso,
                startSec = (m.startMs / 1000.0).coerceAtLeast(0.0),
                endSec = (m.endMs / 1000.0).coerceAtLeast((m.startMs / 1000.0) + 0.2),
                x = m.left.toDouble().coerceIn(0.0, 1.0),
                y = m.top.toDouble().coerceIn(0.0, 1.0),
                width = m.width.toDouble().coerceIn(0.01, 1.0 - m.left.toDouble().coerceIn(0.0, 0.99)),
                height = m.height.toDouble().coerceIn(0.01, 1.0 - m.top.toDouble().coerceIn(0.0, 0.99))
            )
        }
        return cloudCuts to cloudMasks
    }

    Dialog(
        onDismissRequest = { if (!isExporting) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(StudioTheme.Canvas)
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            // Compact Top Studio Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(StudioTheme.Surface)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isCloud) "Cloud Editor" else "Video Editor",
                        color = StudioTheme.InkPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val meta = if (durationMs > 0L) {
                        val orig = formatSecMs(durationMs)
                        val edited = formatSecMs(editedDurationMs)
                        val tags = buildString {
                            if (cutRanges.isNotEmpty()) append(" \u00B7 ${cutRanges.size} cut")
                            if (masks.isNotEmpty()) append(" \u00B7 ${masks.size} mask")
                            if (!isCloud && !cropRect.isFullFrame) append(" \u00B7 crop")
                            if (!isCloud && rotationDegrees != 0) append(" \u00B7 ${rotationDegrees}\u00B0")
                            if (!isCloud && abs(speedMultiplier - 1.0f) > 0.01f) append(" \u00B7 ${speedMultiplier}x")
                        }
                        "$orig \u2192 $edited$tags"
                    } else title
                    Text(
                        text = meta,
                        color = StudioTheme.InkSecondary,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(
                        onClick = { performUndo() },
                        enabled = undoStack.isNotEmpty() && !isExporting,
                        contentPadding = PaddingValues(horizontal = 6.dp)
                    ) {
                        Text(
                            "Undo",
                            color = if (undoStack.isNotEmpty()) StudioTheme.InkPrimary else StudioTheme.InkMuted,
                            fontSize = 12.sp
                        )
                    }
                    TextButton(
                        onClick = { performRedo() },
                        enabled = redoStack.isNotEmpty() && !isExporting,
                        contentPadding = PaddingValues(horizontal = 6.dp)
                    ) {
                        Text(
                            "Redo",
                            color = if (redoStack.isNotEmpty()) StudioTheme.InkPrimary else StudioTheme.InkMuted,
                            fontSize = 12.sp
                        )
                    }
                    if (hasAnyEdits()) {
                        TextButton(
                            onClick = { resetAllEdits() },
                            enabled = !isExporting,
                            contentPadding = PaddingValues(horizontal = 6.dp)
                        ) {
                            Text("Reset", color = StudioTheme.Amber, fontSize = 12.sp)
                        }
                    }
                    TextButton(
                        onClick = { if (!isExporting) onDismiss() },
                        contentPadding = PaddingValues(horizontal = 6.dp)
                    ) {
                        Text("Close", color = StudioTheme.InkSecondary, fontSize = 12.sp)
                    }
                }
            }

            HorizontalDivider(thickness = 1.dp, color = StudioTheme.Divider)

            // Full-Bleed Preview Stage (TextureView + Interactive Masks + Interactive Crop + Tap-to-Play)
            BoxWithConstraints(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(Color.Black),
                contentAlignment = Alignment.Center
            ) {
                if (cloudLoadingMsg != null) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.padding(24.dp)
                    ) {
                        CircularProgressIndicator(color = StudioTheme.Crimson, strokeWidth = 2.5.dp)
                        Text(cloudLoadingMsg.orEmpty(), color = StudioTheme.InkPrimary, fontSize = 14.sp)
                        Text(
                            "Lookout is holding publication while you edit",
                            color = StudioTheme.InkSecondary,
                            fontSize = 12.sp
                        )
                    }
                } else if (cloudError != null || playbackError != null) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(24.dp)
                    ) {
                        Text(
                            if (cloudError != null) "Cloud editor unavailable" else "Video playback error",
                            color = StudioTheme.InkPrimary,
                            fontWeight = FontWeight.Bold
                        )
                        Text(cloudError ?: playbackError.orEmpty(), color = StudioTheme.InkSecondary, fontSize = 12.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (target is VideoEditorTarget.CloudSession &&
                                (target.panelUrl != null || target.redirectUrl != null) &&
                                onPublishToLapse != null
                            ) {
                                Button(
                                    onClick = { onPublishToLapse(target.panelUrl, target.redirectUrl, target.token) },
                                    colors = ButtonDefaults.buttonColors(containerColor = StudioTheme.Mint, contentColor = Color.Black)
                                ) { Text("Publish to Lapse", fontWeight = FontWeight.Bold) }
                            }
                            if (target is VideoEditorTarget.CloudSession &&
                                target.localFallbackFile != null &&
                                onSwitchToLocalFallback != null
                            ) {
                                Button(
                                    onClick = { onSwitchToLocalFallback(target.localFallbackFile) },
                                    colors = ButtonDefaults.buttonColors(containerColor = StudioTheme.Crimson, contentColor = Color.White)
                                ) { Text("Edit Local MP4", fontWeight = FontWeight.Bold) }
                            }
                        }
                        Button(
                            onClick = onDismiss,
                            colors = ButtonDefaults.buttonColors(containerColor = StudioTheme.SurfaceHigh)
                        ) { Text("Back", color = StudioTheme.InkPrimary) }
                    }
                } else if (videoUri != null) {
                    val isRotated90 = (rotationDegrees % 180) != 0
                    val effectiveRatio = when {
                        videoAspectRatio <= 0f -> 0f
                        isRotated90 -> 1f / videoAspectRatio
                        else -> videoAspectRatio
                    }
                    val containerRatio = if (maxHeight > 0.dp) maxWidth.value / maxHeight.value else 1f
                    val fittedW = if (effectiveRatio > 0f) {
                        if (effectiveRatio > containerRatio) maxWidth else maxHeight * effectiveRatio
                    } else maxWidth
                    val fittedH = if (effectiveRatio > 0f) {
                        if (effectiveRatio > containerRatio) maxWidth / effectiveRatio else maxHeight
                    } else maxHeight

                    val fittedWPx = with(density) { fittedW.toPx().coerceAtLeast(1f) }
                    val fittedHPx = with(density) { fittedH.toPx().coerceAtLeast(1f) }

                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(width = fittedW, height = fittedH)
                            .clipToBounds()
                            .pointerInput(activeTool, isPrepared) {
                                detectTapGestures(
                                    onTap = {
                                        if (activeTool != EditorToolTab.MASKS && activeTool != EditorToolTab.CROP_ROTATE) {
                                            togglePlayPause()
                                        }
                                    }
                                )
                            }
                    ) {
                        // Hardware TextureView + MediaPlayer (unrotated aspect sizing so 90/270 deg rotation never stretches)
                        key(videoUri, playerSessionNonce) {
                            AndroidView(
                                factory = { ctx ->
                                    TextureView(ctx).apply {
                                        isOpaque = false
                                        surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                                            override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                                                releasePlayer()
                                                val surface = Surface(st)
                                                boundSurfaceRef = surface
                                                val mp = MediaPlayer()
                                                mediaPlayerRef = mp
                                                runCatching {
                                                    mp.setDataSource(ctx, videoUri)
                                                    mp.setSurface(surface)
                                                    mp.isLooping = true
                                                    mp.setOnSeekCompleteListener { completedMp ->
                                                        if (mediaPlayerRef !== completedMp) return@setOnSeekCompleteListener
                                                        val nextMs = pendingSeekMs
                                                        if (nextMs != null) {
                                                            val nextExact = pendingSeekExact
                                                            pendingSeekMs = null
                                                            pendingSeekExact = false
                                                            dispatchSeek(completedMp, nextMs, exact = nextExact, isBoundary = false)
                                                        } else {
                                                            seekInFlight = false
                                                            boundarySeekInFlight = false
                                                            if (resumeAfterSeek) {
                                                                resumeAfterSeek = false
                                                                isScrubbing = false
                                                                if (wasPlayingBeforeScrub && isPrepared) {
                                                                    runCatching { completedMp.start() }
                                                                    isPlaying = true
                                                                }
                                                                wasPlayingBeforeScrub = false
                                                            }
                                                        }
                                                    }
                                                    mp.setOnPreparedListener { prepared ->
                                                        if (mediaPlayerRef !== prepared) return@setOnPreparedListener
                                                        if (prepared.videoWidth > 0 && prepared.videoHeight > 0) {
                                                            videoAspectRatio = prepared.videoWidth.toFloat() / prepared.videoHeight.toFloat()
                                                        }
                                                        val dur = prepared.duration.toLong().coerceAtLeast(1L)
                                                        durationMs = dur
                                                        if (trimEndMs <= 0L) trimEndMs = dur
                                                        isPrepared = true
                                                        playbackError = null
                                                        val restoreMs = resumePositionMs.coerceIn(0L, dur)
                                                        if (restoreMs > 0L) {
                                                            positionMs = restoreMs
                                                            dispatchSeek(prepared, restoreMs, exact = true, isBoundary = false)
                                                        }
                                                        if (shouldAutoPlayOnPrepare && lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                                                            prepared.start()
                                                            isPlaying = true
                                                            if (!isCloud && abs(speedMultiplier - 1.0f) > 0.01f) {
                                                                runCatching {
                                                                    prepared.playbackParams = prepared.playbackParams.setSpeed(speedMultiplier.coerceIn(0.25f, 4f))
                                                                }
                                                            }
                                                        } else {
                                                            isPlaying = false
                                                            wasPlayingBeforePause = shouldAutoPlayOnPrepare
                                                        }
                                                    }
                                                    mp.setOnErrorListener { _, what, extra ->
                                                        playbackError = "MediaPlayer error ($what/$extra)"
                                                        releasePlayer()
                                                        true
                                                    }
                                                    mp.prepareAsync()
                                                }.onFailure { err ->
                                                    playbackError = err.message ?: "Failed to open video"
                                                    releasePlayer()
                                                }
                                            }

                                            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) = Unit

                                            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                                                releasePlayer()
                                                return true
                                            }

                                            override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit
                                        }
                                    }
                                },
                                onRelease = { releasePlayer() },
                                modifier = Modifier
                                    .requiredSize(
                                        width = if (isRotated90) fittedH else fittedW,
                                        height = if (isRotated90) fittedW else fittedH
                                    )
                                    .graphicsLayer {
                                        rotationZ = rotationDegrees.toFloat()
                                    }
                                    .alpha(if (isPrepared && videoAspectRatio > 0f) 1f else 0f)
                            )
                        }

                        // Interactive Redaction/Blur Mask Overlay (4-corner resize + center move + draw-to-create)
                        val activeMasks = masks.filter {
                            positionMs in it.startMs..it.endMs || (activeTool == EditorToolTab.MASKS && it.id == selectedMaskId)
                        }
                        if (activeMasks.isNotEmpty() || activeTool == EditorToolTab.MASKS) {
                            var dragTargetId by remember { mutableStateOf<String?>(null) }
                            var dragHandle by remember { mutableStateOf(BoxDragHandle.NONE) }
                            var drawOrigin by remember { mutableStateOf(Offset.Zero) }
                            val latestMasks by rememberUpdatedState(masks)
                            val latestActiveTool by rememberUpdatedState(activeTool)
                            val latestDurationMs by rememberUpdatedState(durationMs)
                            val latestPositionMs by rememberUpdatedState(positionMs)

                            val interactiveMasks = activeTool == EditorToolTab.MASKS
                            Canvas(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .then(
                                        if (interactiveMasks) {
                                            Modifier.pointerInput(fittedWPx, fittedHPx) {
                                                detectDragGestures(
                                            onDragStart = { startOffset ->
                                                val curMasks = latestMasks
                                                val curDur = latestDurationMs
                                                val curPos = latestPositionMs
                                                val nx = (startOffset.x / fittedWPx).coerceIn(0f, 1f)
                                                val ny = (startOffset.y / fittedHPx).coerceIn(0f, 1f)
                                                val hitRadius = 0.085f
                                                val hit = curMasks.lastOrNull { m ->
                                                    nx in (m.left - hitRadius)..(m.right + hitRadius) &&
                                                        ny in (m.top - hitRadius)..(m.bottom + hitRadius)
                                                }
                                                if (hit != null) {
                                                    pushUndoSnapshot()
                                                    selectedMaskId = hit.id
                                                    dragTargetId = hit.id
                                                    dragHandle = when {
                                                        hypot(nx - hit.left, ny - hit.top) < hitRadius -> BoxDragHandle.TOP_LEFT
                                                        hypot(nx - hit.right, ny - hit.top) < hitRadius -> BoxDragHandle.TOP_RIGHT
                                                        hypot(nx - hit.left, ny - hit.bottom) < hitRadius -> BoxDragHandle.BOTTOM_LEFT
                                                        hypot(nx - hit.right, ny - hit.bottom) < hitRadius -> BoxDragHandle.BOTTOM_RIGHT
                                                        else -> BoxDragHandle.MOVE
                                                    }
                                                } else if (latestActiveTool == EditorToolTab.MASKS && curDur > 0L) {
                                                    // Draw a brand-new blur mask directly where the user drags
                                                    pushUndoSnapshot()
                                                    val s = curPos.coerceIn(0L, (curDur - 500L).coerceAtLeast(0L))
                                                    val e = (s + 3_000L).coerceAtMost(curDur)
                                                    val newId = "mask-${UUID.randomUUID().toString().take(6)}"
                                                    val box = LocalRedactionBox(
                                                        id = newId,
                                                        startMs = s,
                                                        endMs = e,
                                                        left = nx,
                                                        top = ny,
                                                        right = (nx + 0.06f).coerceAtMost(1f),
                                                        bottom = (ny + 0.06f).coerceAtMost(1f),
                                                        style = RedactionStyle.PIXELATE
                                                    )
                                                    masks = curMasks + box
                                                    selectedMaskId = newId
                                                    dragTargetId = newId
                                                    drawOrigin = Offset(nx, ny)
                                                    dragHandle = BoxDragHandle.DRAW_NEW
                                                } else {
                                                    dragTargetId = null
                                                    dragHandle = BoxDragHandle.NONE
                                                }
                                            },
                                            onDrag = { change, dragAmount ->
                                                val id = dragTargetId ?: return@detectDragGestures
                                                change.consume()
                                                val dx = dragAmount.x / fittedWPx
                                                val dy = dragAmount.y / fittedHPx
                                                val curX = (change.position.x / fittedWPx).coerceIn(0f, 1f)
                                                val curY = (change.position.y / fittedHPx).coerceIn(0f, 1f)
                                                masks = latestMasks.map { m ->
                                                    if (m.id != id) m
                                                    else when (dragHandle) {
                                                        BoxDragHandle.DRAW_NEW -> {
                                                            val l = minOf(drawOrigin.x, curX).coerceIn(0f, 0.94f)
                                                            val t = minOf(drawOrigin.y, curY).coerceIn(0f, 0.94f)
                                                            val r = maxOf(drawOrigin.x, curX).coerceIn(l + 0.06f, 1f)
                                                            val b = maxOf(drawOrigin.y, curY).coerceIn(t + 0.06f, 1f)
                                                            m.copy(left = l, top = t, right = r, bottom = b)
                                                        }
                                                        BoxDragHandle.TOP_LEFT -> m.copy(
                                                            left = (m.left + dx).coerceIn(0f, m.right - 0.06f),
                                                            top = (m.top + dy).coerceIn(0f, m.bottom - 0.06f)
                                                        )
                                                        BoxDragHandle.TOP_RIGHT -> m.copy(
                                                            right = (m.right + dx).coerceIn(m.left + 0.06f, 1f),
                                                            top = (m.top + dy).coerceIn(0f, m.bottom - 0.06f)
                                                        )
                                                        BoxDragHandle.BOTTOM_LEFT -> m.copy(
                                                            left = (m.left + dx).coerceIn(0f, m.right - 0.06f),
                                                            bottom = (m.bottom + dy).coerceIn(m.top + 0.06f, 1f)
                                                        )
                                                        BoxDragHandle.BOTTOM_RIGHT -> m.copy(
                                                            right = (m.right + dx).coerceIn(m.left + 0.06f, 1f),
                                                            bottom = (m.bottom + dy).coerceIn(m.top + 0.06f, 1f)
                                                        )
                                                        BoxDragHandle.MOVE -> {
                                                            val w = m.right - m.left
                                                            val h = m.bottom - m.top
                                                            val newL = (m.left + dx).coerceIn(0f, (1f - w).coerceAtLeast(0f))
                                                            val newT = (m.top + dy).coerceIn(0f, (1f - h).coerceAtLeast(0f))
                                                            m.copy(left = newL, top = newT, right = newL + w, bottom = newT + h)
                                                        }
                                                        BoxDragHandle.NONE -> m
                                                    }
                                                }
                                            },
                                            onDragEnd = {
                                                dragTargetId = null
                                                dragHandle = BoxDragHandle.NONE
                                            },
                                            onDragCancel = {
                                                dragTargetId = null
                                                dragHandle = BoxDragHandle.NONE
                                            }
                                        )
                                            }
                                        } else Modifier
                                    )
                            ) {
                                activeMasks.forEach { m ->
                                    val x = m.left * size.width
                                    val y = m.top * size.height
                                    val w = (m.right - m.left) * size.width
                                    val h = (m.bottom - m.top) * size.height
                                    val isSelected = m.id == selectedMaskId
                                    val isCurrentlyActive = positionMs in m.startMs..m.endMs

                                    if (m.style == RedactionStyle.SOLID_BLACK) {
                                        drawRect(
                                            color = if (isCurrentlyActive) Color(0xF0000000) else Color(0x66000000),
                                            topLeft = Offset(x, y),
                                            size = Size(w, h)
                                        )
                                    } else {
                                        drawRect(
                                            color = if (isCurrentlyActive) Color(0xBF11131A) else Color(0x5511131A),
                                            topLeft = Offset(x, y),
                                            size = Size(w, h)
                                        )
                                        drawRect(
                                            brush = mosaicBrush,
                                            topLeft = Offset(x, y),
                                            size = Size(w, h),
                                            alpha = if (isCurrentlyActive) 0.95f else 0.45f
                                        )
                                    }

                                    drawRect(
                                        color = if (isSelected) StudioTheme.Amber else StudioTheme.Crimson,
                                        topLeft = Offset(x, y),
                                        size = Size(w, h),
                                        style = Stroke(
                                            width = if (isSelected) 3f else 1.5f,
                                            pathEffect = if (isSelected) null else PathEffect.dashPathEffect(floatArrayOf(8f, 6f))
                                        )
                                    )
                                    if (isSelected) {
                                        // 4 crisp corner handles
                                        listOf(
                                            Offset(x, y),
                                            Offset(x + w, y),
                                            Offset(x, y + h),
                                            Offset(x + w, y + h)
                                        ).forEach { pt ->
                                            drawCircle(Color.Black, radius = 12f, center = pt)
                                            drawCircle(StudioTheme.Amber, radius = 9f, center = pt)
                                        }
                                    }
                                }
                            }
                        }

                        // Interactive Crop Frame Overlay (when in Crop & Rotate tab or non-full crop active)
                        if (!isCloud && (activeTool == EditorToolTab.CROP_ROTATE || !cropRect.isFullFrame)) {
                            var cropHandle by remember { mutableStateOf(BoxDragHandle.NONE) }
                            val latestCropRect by rememberUpdatedState(cropRect)
                            val interactiveCrop = activeTool == EditorToolTab.CROP_ROTATE
                            Canvas(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .then(
                                        if (interactiveCrop) {
                                            Modifier.pointerInput(fittedWPx, fittedHPx) {
                                                detectDragGestures(
                                                    onDragStart = { start ->
                                                        val cur = latestCropRect
                                                        val nx = (start.x / fittedWPx).coerceIn(0f, 1f)
                                                        val ny = (start.y / fittedHPx).coerceIn(0f, 1f)
                                                        val r = 0.09f
                                                        val handle = when {
                                                            hypot(nx - cur.left, ny - cur.top) < r -> BoxDragHandle.TOP_LEFT
                                                            hypot(nx - cur.right, ny - cur.top) < r -> BoxDragHandle.TOP_RIGHT
                                                            hypot(nx - cur.left, ny - cur.bottom) < r -> BoxDragHandle.BOTTOM_LEFT
                                                            hypot(nx - cur.right, ny - cur.bottom) < r -> BoxDragHandle.BOTTOM_RIGHT
                                                            nx in cur.left..cur.right && ny in cur.top..cur.bottom -> BoxDragHandle.MOVE
                                                            else -> BoxDragHandle.NONE
                                                        }
                                                        cropHandle = handle
                                                        if (handle != BoxDragHandle.NONE) pushUndoSnapshot()
                                                    },
                                                    onDrag = { change, dragAmount ->
                                                        if (cropHandle == BoxDragHandle.NONE) return@detectDragGestures
                                                        change.consume()
                                                        val cur = latestCropRect
                                                        val dx = dragAmount.x / fittedWPx
                                                        val dy = dragAmount.y / fittedHPx
                                                        cropRect = when (cropHandle) {
                                                            BoxDragHandle.TOP_LEFT -> cur.copy(
                                                                left = (cur.left + dx).coerceIn(0f, cur.right - 0.15f),
                                                                top = (cur.top + dy).coerceIn(0f, cur.bottom - 0.15f)
                                                            )
                                                            BoxDragHandle.TOP_RIGHT -> cur.copy(
                                                                right = (cur.right + dx).coerceIn(cur.left + 0.15f, 1f),
                                                                top = (cur.top + dy).coerceIn(0f, cur.bottom - 0.15f)
                                                            )
                                                            BoxDragHandle.BOTTOM_LEFT -> cur.copy(
                                                                left = (cur.left + dx).coerceIn(0f, cur.right - 0.15f),
                                                                bottom = (cur.bottom + dy).coerceIn(cur.top + 0.15f, 1f)
                                                            )
                                                            BoxDragHandle.BOTTOM_RIGHT -> cur.copy(
                                                                right = (cur.right + dx).coerceIn(cur.left + 0.15f, 1f),
                                                                bottom = (cur.bottom + dy).coerceIn(cur.top + 0.15f, 1f)
                                                            )
                                                            BoxDragHandle.MOVE -> {
                                                                val w = cur.right - cur.left
                                                                val h = cur.bottom - cur.top
                                                                val nl = (cur.left + dx).coerceIn(0f, (1f - w).coerceAtLeast(0f))
                                                                val nt = (cur.top + dy).coerceIn(0f, (1f - h).coerceAtLeast(0f))
                                                                cur.copy(left = nl, top = nt, right = nl + w, bottom = nt + h)
                                                            }
                                                            else -> cur
                                                        }
                                                    },
                                                    onDragEnd = { cropHandle = BoxDragHandle.NONE },
                                                    onDragCancel = { cropHandle = BoxDragHandle.NONE }
                                                )
                                            }
                                        } else Modifier
                                    )
                            ) {
                                val cl = cropRect.left * size.width
                                val ct = cropRect.top * size.height
                                val cr = cropRect.right * size.width
                                val cb = cropRect.bottom * size.height
                                val cw = cr - cl
                                val ch = cb - ct
                                val scrim = Color(0xA6000000)

                                // Dim outer cropped-away area
                                if (ct > 0f) drawRect(scrim, Offset.Zero, Size(size.width, ct))
                                if (cb < size.height) drawRect(scrim, Offset(0f, cb), Size(size.width, size.height - cb))
                                if (cl > 0f) drawRect(scrim, Offset(0f, ct), Size(cl, ch))
                                if (cr < size.width) drawRect(scrim, Offset(cr, ct), Size(size.width - cr, ch))

                                // Rule-of-thirds gridlines + crisp crop border
                                if (interactiveCrop) {
                                    val gridColor = Color(0x55FFFFFF)
                                    drawLine(gridColor, Offset(cl + cw / 3f, ct), Offset(cl + cw / 3f, cb), 1f)
                                    drawLine(gridColor, Offset(cl + 2f * cw / 3f, ct), Offset(cl + 2f * cw / 3f, cb), 1f)
                                    drawLine(gridColor, Offset(cl, ct + ch / 3f), Offset(cr, ct + ch / 3f), 1f)
                                    drawLine(gridColor, Offset(cl, ct + 2f * ch / 3f), Offset(cr, ct + 2f * ch / 3f), 1f)
                                }
                                drawRect(
                                    color = if (interactiveCrop) StudioTheme.Sky else Color(0x88FFFFFF),
                                    topLeft = Offset(cl, ct),
                                    size = Size(cw, ch),
                                    style = Stroke(width = if (interactiveCrop) 2.5f else 1.5f)
                                )
                                if (interactiveCrop) {
                                    listOf(Offset(cl, ct), Offset(cr, ct), Offset(cl, cb), Offset(cr, cb)).forEach { pt ->
                                        drawCircle(Color.Black, radius = 12f, center = pt)
                                        drawCircle(StudioTheme.Sky, radius = 9f, center = pt)
                                    }
                                }
                            }
                        }

                        // Subtle Play indicator when paused
                        if (isPrepared && !isPlaying && activeTool != EditorToolTab.MASKS && activeTool != EditorToolTab.CROP_ROTATE) {
                            Surface(
                                shape = CircleShape,
                                color = Color(0x88000000),
                                modifier = Modifier
                                    .align(Alignment.Center)
                                    .size(52.dp)
                                    .clickable { togglePlayPause() }
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = LookoutIcons.Play,
                                        contentDescription = "Play",
                                        tint = Color.White,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                            }
                        }
                    }

                    if (!isPrepared && playbackError == null) {
                        CircularProgressIndicator(color = StudioTheme.Crimson, strokeWidth = 2.5.dp)
                    }
                }
            }

            HorizontalDivider(thickness = 1.dp, color = StudioTheme.Divider)

            // Compact Bottom Studio Dock (Pinned - zero buried CTA!)
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = StudioTheme.Surface
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // Export progress banner
                    if (isExporting) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(exportStatusText, color = StudioTheme.InkPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                Text("$exportProgress%", color = StudioTheme.Mint, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                            }
                            LinearProgressIndicator(
                                progress = { (exportProgress / 100f).coerceIn(0f, 1f) },
                                color = StudioTheme.Mint,
                                trackColor = StudioTheme.SurfaceHigh,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(5.dp)
                                    .clip(RoundedCornerShape(999.dp))
                            )
                        }
                    }

                    if (isPrepared && durationMs > 0L) {
                        // Transport + Precision Frame-Nudge Bar
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = StudioTheme.SurfaceHigh,
                                    modifier = Modifier.clickable { togglePlayPause() }
                                ) {
                                    Icon(
                                        imageVector = if (isPlaying) LookoutIcons.Pause else LookoutIcons.Play,
                                        contentDescription = if (isPlaying) "Pause" else "Play",
                                        tint = StudioTheme.InkPrimary,
                                        modifier = Modifier
                                            .padding(horizontal = 10.dp, vertical = 7.dp)
                                            .size(16.dp)
                                    )
                                }
                                Text(
                                    text = "${formatSecMs(positionMs)} / ${formatSecMs(durationMs)}",
                                    color = StudioTheme.InkPrimary,
                                    fontSize = 12.sp,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Medium
                                )
                            }

                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                                listOf("-1s" to -1000L, "-0.1s" to -100L, "+0.1s" to 100L, "+1s" to 1000L).forEach { (lbl, delta) ->
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = StudioTheme.SurfaceHigh,
                                        modifier = Modifier.clickable { nudgeBy(delta) }
                                    ) {
                                        Text(
                                            text = lbl,
                                            color = StudioTheme.InkSecondary,
                                            fontSize = 11.sp,
                                            fontFamily = FontFamily.Monospace,
                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 5.dp)
                                        )
                                    }
                                }
                            }
                        }

                        // Direct-Manipulation Filmstrip Timeline (drag Mint handles to trim, drag anywhere to live-scrub!)
                        BoxWithConstraints(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(56.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(StudioTheme.SurfaceHigh)
                        ) {
                            val trackWidthPx = with(density) { maxWidth.toPx().coerceAtLeast(1f) }
                            var dragMode by remember { mutableStateOf(TimelineDragMode.NONE) }
                            var wasPlayingBeforeDrag by remember { mutableStateOf(false) }
                            val latestTrimStart by rememberUpdatedState(trimStartMs)
                            val latestTrimEnd by rememberUpdatedState(trimEndMs)
                            val latestPlaying by rememberUpdatedState(isPlaying)
                            val latestPrepared by rememberUpdatedState(isPrepared)
                            val latestPos by rememberUpdatedState(positionMs)

                            if (filmstripThumbs.isNotEmpty()) {
                                Row(modifier = Modifier.fillMaxSize()) {
                                    for (slot in 0 until 10) {
                                        val thumb = filmstripThumbs.getOrNull(slot)
                                        if (thumb != null) {
                                            Image(
                                                bitmap = thumb,
                                                contentDescription = null,
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .fillMaxHeight()
                                            )
                                        } else {
                                            Box(
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .fillMaxHeight()
                                                    .background(StudioTheme.SurfaceHigh)
                                            )
                                        }
                                    }
                                }
                            }

                            Canvas(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .pointerInput(durationMs, trackWidthPx) {
                                        detectTapGestures { offset ->
                                            val targetMs = ((offset.x / trackWidthPx).coerceIn(0f, 1f) * durationMs).toLong()
                                            seekExact(targetMs, throttleLive = false)
                                        }
                                    }
                                    .pointerInput(durationMs, trackWidthPx) {
                                        detectDragGestures(
                                            onDragStart = { start ->
                                                wasPlayingBeforeDrag = latestPlaying
                                                if (latestPlaying) {
                                                    runCatching { mediaPlayerRef?.pause() }
                                                    isPlaying = false
                                                }
                                                isScrubbing = true
                                                val dur = durationMs.toFloat().coerceAtLeast(1f)
                                                val trimLPx = (latestTrimStart / dur) * trackWidthPx
                                                val trimRPx = (latestTrimEnd / dur) * trackWidthPx
                                                val handleHitPx = with(density) { 22.dp.toPx() }
                                                dragMode = when {
                                                    abs(start.x - trimLPx) <= handleHitPx -> {
                                                        pushUndoSnapshot()
                                                        TimelineDragMode.TRIM_START
                                                    }
                                                    abs(start.x - trimRPx) <= handleHitPx -> {
                                                        pushUndoSnapshot()
                                                        TimelineDragMode.TRIM_END
                                                    }
                                                    else -> TimelineDragMode.SCRUB
                                                }
                                                if (dragMode == TimelineDragMode.SCRUB) {
                                                    val ms = ((start.x / trackWidthPx).coerceIn(0f, 1f) * durationMs).toLong()
                                                    seekExact(ms, throttleLive = true)
                                                }
                                            },
                                            onDrag = { change, _ ->
                                                change.consume()
                                                val frac = (change.position.x / trackWidthPx).coerceIn(0f, 1f)
                                                val ms = (frac * durationMs).toLong()
                                                when (dragMode) {
                                                    TimelineDragMode.TRIM_START -> {
                                                        val ns = ms.coerceIn(0L, (latestTrimEnd - 300L).coerceAtLeast(0L))
                                                        trimStartMs = ns
                                                        seekExact(ns, throttleLive = true)
                                                    }
                                                    TimelineDragMode.TRIM_END -> {
                                                        val ne = ms.coerceIn((latestTrimStart + 300L).coerceAtMost(durationMs), durationMs)
                                                        trimEndMs = ne
                                                        seekExact(ne, throttleLive = true)
                                                    }
                                                    TimelineDragMode.SCRUB -> {
                                                        seekExact(ms, throttleLive = true)
                                                    }
                                                    TimelineDragMode.NONE -> Unit
                                                }
                                            },
                                            onDragEnd = {
                                                dragMode = TimelineDragMode.NONE
                                                wasPlayingBeforeScrub = wasPlayingBeforeDrag
                                                resumeAfterSeek = true
                                                seekExact(latestPos, throttleLive = false)
                                                if (!seekInFlight) {
                                                    resumeAfterSeek = false
                                                    isScrubbing = false
                                                    if (wasPlayingBeforeScrub && latestPrepared) {
                                                        runCatching { mediaPlayerRef?.start() }
                                                        isPlaying = true
                                                    }
                                                    wasPlayingBeforeScrub = false
                                                }
                                            },
                                            onDragCancel = {
                                                dragMode = TimelineDragMode.NONE
                                                wasPlayingBeforeScrub = wasPlayingBeforeDrag
                                                resumeAfterSeek = true
                                                seekExact(latestPos, throttleLive = false)
                                                if (!seekInFlight) {
                                                    resumeAfterSeek = false
                                                    isScrubbing = false
                                                    if (wasPlayingBeforeScrub && latestPrepared) {
                                                        runCatching { mediaPlayerRef?.start() }
                                                        isPlaying = true
                                                    }
                                                    wasPlayingBeforeScrub = false
                                                }
                                            }
                                        )
                                    }
                            ) {
                                val dur = durationMs.toFloat().coerceAtLeast(1f)
                                val trimL = (trimStartMs / dur) * size.width
                                val trimR = (trimEndMs / dur) * size.width

                                // Subtle time ticks when no filmstrip thumbnails (cloud preview)
                                if (filmstripThumbs.isEmpty()) {
                                    val ticks = 20
                                    for (i in 1 until ticks) {
                                        val tx = (i / ticks.toFloat()) * size.width
                                        val h = if (i % 5 == 0) 14f else 7f
                                        drawLine(Color(0x44FFFFFF), Offset(tx, 0f), Offset(tx, h), 1.5f)
                                    }
                                }

                                // Dim trimmed ends
                                if (trimL > 0f) drawRect(Color(0xBB000000), Offset.Zero, Size(trimL, size.height))
                                if (trimR < size.width) drawRect(Color(0xBB000000), Offset(trimR, 0f), Size(size.width - trimR, size.height))

                                // Cut-out crimson regions
                                cutRanges.forEach { c ->
                                    val cx = (c.startMs / dur) * size.width
                                    val cw = ((c.endMs - c.startMs) / dur) * size.width
                                    drawRect(Color(0xA6EC3750), Offset(cx, 0f), Size(cw.coerceAtLeast(4f), size.height))
                                }

                                // Pending cut start marker
                                pendingCutStartMs?.let { ps ->
                                    val psx = (ps / dur) * size.width
                                    drawLine(StudioTheme.Crimson, Offset(psx, 0f), Offset(psx, size.height), strokeWidth = 4f)
                                }

                                // Amber mask bars along bottom
                                masks.forEach { m ->
                                    val mx = (m.startMs / dur) * size.width
                                    val mw = ((m.endMs - m.startMs) / dur) * size.width
                                    drawRect(
                                        color = if (m.id == selectedMaskId) Color.White else StudioTheme.Amber,
                                        topLeft = Offset(mx, size.height - 8f),
                                        size = Size(mw.coerceAtLeast(6f), 8f)
                                    )
                                }

                                // Mint trim window top/bottom rails + draggable bracket handles
                                drawLine(StudioTheme.Mint, Offset(trimL, 2f), Offset(trimR, 2f), strokeWidth = 3f)
                                drawLine(StudioTheme.Mint, Offset(trimL, size.height - 2f), Offset(trimR, size.height - 2f), strokeWidth = 3f)
                                val handleW = 12f
                                drawRoundRect(
                                    color = StudioTheme.Mint,
                                    topLeft = Offset((trimL - handleW / 2f).coerceAtLeast(0f), 0f),
                                    size = Size(handleW, size.height),
                                    cornerRadius = CornerRadius(4f, 4f)
                                )
                                drawRoundRect(
                                    color = StudioTheme.Mint,
                                    topLeft = Offset((trimR - handleW / 2f).coerceAtMost(size.width - handleW), 0f),
                                    size = Size(handleW, size.height),
                                    cornerRadius = CornerRadius(4f, 4f)
                                )

                                // Crisp white playhead needle + top cap
                                val px = (positionMs / dur) * size.width
                                drawLine(Color.White, Offset(px, 0f), Offset(px, size.height), strokeWidth = 3f)
                                drawCircle(Color.White, radius = 5f, center = Offset(px, 6f))
                            }
                        }

                        // Tool Selector Tabs
                        val availableTabs = if (isCloud) {
                            listOf(EditorToolTab.TRIM_CUT, EditorToolTab.MASKS)
                        } else {
                            EditorToolTab.entries
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(StudioTheme.SurfaceHigh)
                                .padding(3.dp),
                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            availableTabs.forEach { tab ->
                                val selected = activeTool == tab
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (selected) StudioTheme.Surface else Color.Transparent)
                                        .clickable { activeTool = tab }
                                        .padding(vertical = 7.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = tab.label,
                                        color = if (selected) StudioTheme.InkPrimary else StudioTheme.InkSecondary,
                                        fontSize = 11.sp,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }

                        // Active Tool Controls (Compact - never pushes Export CTA off-screen!)
                        when (activeTool) {
                            EditorToolTab.TRIM_CUT -> {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        // 1-tap Set Trim In
                                        Surface(
                                            shape = RoundedCornerShape(9.dp),
                                            color = StudioTheme.SurfaceHigh,
                                            border = BorderStroke(1.dp, StudioTheme.Mint.copy(alpha = 0.45f)),
                                            modifier = Modifier
                                                .weight(1f)
                                                .clickable {
                                                    pushUndoSnapshot()
                                                    trimStartMs = positionMs.coerceIn(0L, (trimEndMs - 300L).coerceAtLeast(0L))
                                                }
                                        ) {
                                            Box(modifier = Modifier.padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                                                Text("[ Set In", color = StudioTheme.Mint, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                            }
                                        }

                                        // Middle Cut Start / End
                                        val pendingStart = pendingCutStartMs
                                        if (pendingStart == null) {
                                            Surface(
                                                shape = RoundedCornerShape(9.dp),
                                                color = StudioTheme.SurfaceHigh,
                                                border = BorderStroke(1.dp, StudioTheme.Crimson.copy(alpha = 0.5f)),
                                                modifier = Modifier
                                                    .weight(1.3f)
                                                    .clickable { pendingCutStartMs = positionMs }
                                            ) {
                                                Box(modifier = Modifier.padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                                                    Text("Cut Here", color = StudioTheme.InkPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                                }
                                            }
                                        } else {
                                            Surface(
                                                shape = RoundedCornerShape(9.dp),
                                                color = StudioTheme.Crimson,
                                                modifier = Modifier
                                                    .weight(1.3f)
                                                    .clickable {
                                                        val s = minOf(pendingStart, positionMs)
                                                        val e = maxOf(pendingStart, positionMs)
                                                        if (e - s >= 200L) {
                                                            pushUndoSnapshot()
                                                            cutRanges = cutRanges + TimeRangeMs(s, e)
                                                        } else {
                                                            onShowMessage("Move playhead at least 0.2s to mark cut end")
                                                        }
                                                        pendingCutStartMs = null
                                                    }
                                            ) {
                                                Box(modifier = Modifier.padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                                                    Text("End Cut", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                                }
                                            }
                                        }

                                        // 1-tap Set Trim Out
                                        Surface(
                                            shape = RoundedCornerShape(9.dp),
                                            color = StudioTheme.SurfaceHigh,
                                            border = BorderStroke(1.dp, StudioTheme.Mint.copy(alpha = 0.45f)),
                                            modifier = Modifier
                                                .weight(1f)
                                                .clickable {
                                                    pushUndoSnapshot()
                                                    trimEndMs = positionMs.coerceIn((trimStartMs + 300L).coerceAtMost(durationMs), durationMs)
                                                }
                                        ) {
                                            Box(modifier = Modifier.padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                                                Text("Set Out ]", color = StudioTheme.Mint, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                            }
                                        }
                                    }

                                    if (cutRanges.isNotEmpty() || pendingCutStartMs != null) {
                                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            pendingCutStartMs?.let { ps ->
                                                item {
                                                    Surface(
                                                        shape = RoundedCornerShape(999.dp),
                                                        color = StudioTheme.Crimson.copy(alpha = 0.25f),
                                                        modifier = Modifier.clickable { pendingCutStartMs = null }
                                                    ) {
                                                        Text(
                                                            "Cut from ${formatSecMs(ps)}\u2026 (cancel \u00D7)",
                                                            color = Color.White,
                                                            fontSize = 11.sp,
                                                            fontFamily = FontFamily.Monospace,
                                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                                        )
                                                    }
                                                }
                                            }
                                            items(cutRanges) { cut ->
                                                Surface(
                                                    shape = RoundedCornerShape(999.dp),
                                                    color = StudioTheme.Crimson.copy(alpha = 0.18f),
                                                    border = BorderStroke(1.dp, StudioTheme.Crimson.copy(alpha = 0.5f)),
                                                    modifier = Modifier.clickable {
                                                        pushUndoSnapshot()
                                                        cutRanges = cutRanges - cut
                                                    }
                                                ) {
                                                    Text(
                                                        text = "Cut ${formatSecMs(cut.startMs)}\u2013${formatSecMs(cut.endMs)} \u00D7",
                                                        color = StudioTheme.InkPrimary,
                                                        fontSize = 11.sp,
                                                        fontFamily = FontFamily.Monospace,
                                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            EditorToolTab.MASKS -> {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    val selected = masks.firstOrNull { it.id == selectedMaskId }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Surface(
                                            shape = RoundedCornerShape(9.dp),
                                            color = StudioTheme.Amber.copy(alpha = 0.2f),
                                            border = BorderStroke(1.dp, StudioTheme.Amber.copy(alpha = 0.6f)),
                                            modifier = Modifier
                                                .weight(1f)
                                                .clickable {
                                                    pushUndoSnapshot()
                                                    val s = positionMs.coerceIn(0L, (durationMs - 500L).coerceAtLeast(0L))
                                                    val e = (s + 3_000L).coerceAtMost(durationMs)
                                                    val box = LocalRedactionBox(
                                                        id = "mask-${UUID.randomUUID().toString().take(6)}",
                                                        startMs = s,
                                                        endMs = e,
                                                        left = 0.25f,
                                                        top = 0.30f,
                                                        right = 0.75f,
                                                        bottom = 0.50f,
                                                        style = RedactionStyle.PIXELATE
                                                    )
                                                    masks = masks + box
                                                    selectedMaskId = box.id
                                                }
                                        ) {
                                            Box(modifier = Modifier.padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                                                Text("+ Add Mask (or drag on video)", color = StudioTheme.InkPrimary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                            }
                                        }

                                        if (selected != null) {
                                            if (!isCloud) {
                                                Surface(
                                                    shape = RoundedCornerShape(9.dp),
                                                    color = StudioTheme.SurfaceHigh,
                                                    modifier = Modifier.clickable {
                                                        pushUndoSnapshot()
                                                        val nextStyle = if (selected.style == RedactionStyle.PIXELATE) {
                                                            RedactionStyle.SOLID_BLACK
                                                        } else RedactionStyle.PIXELATE
                                                        masks = masks.map { if (it.id == selected.id) it.copy(style = nextStyle) else it }
                                                    }
                                                ) {
                                                    Text(
                                                        selected.style.label,
                                                        color = StudioTheme.Amber,
                                                        fontSize = 11.sp,
                                                        fontWeight = FontWeight.SemiBold,
                                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                                                    )
                                                }
                                            }
                                            Surface(
                                                shape = RoundedCornerShape(9.dp),
                                                color = StudioTheme.Crimson.copy(alpha = 0.2f),
                                                modifier = Modifier.clickable {
                                                    pushUndoSnapshot()
                                                    masks = masks.filterNot { it.id == selected.id }
                                                    selectedMaskId = masks.lastOrNull()?.id
                                                }
                                            ) {
                                                Text(
                                                    "Del",
                                                    color = StudioTheme.Crimson,
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                                                )
                                            }
                                        }
                                    }

                                    if (selected != null) {
                                        var maskSliderSnapshotPushed by remember(selected.id) { mutableStateOf(false) }
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Text(
                                                "${formatSecMs(selected.startMs)}\u2013${formatSecMs(selected.endMs)}",
                                                color = StudioTheme.Amber,
                                                fontSize = 10.sp,
                                                fontFamily = FontFamily.Monospace
                                            )
                                            val maxDur = durationMs.toFloat().coerceAtLeast(1f)
                                            val safeSliderStart = selected.startMs.toFloat().coerceIn(0f, maxDur)
                                            val safeSliderEnd = selected.endMs.toFloat().coerceIn(safeSliderStart, maxDur)
                                            RangeSlider(
                                                value = safeSliderStart..safeSliderEnd,
                                                onValueChange = { r ->
                                                    if (!maskSliderSnapshotPushed) {
                                                        pushUndoSnapshot()
                                                        maskSliderSnapshotPushed = true
                                                    }
                                                    val ns = r.start.toLong().coerceIn(0L, durationMs.coerceAtLeast(0L))
                                                    val ne = r.endInclusive.toLong().coerceAtLeast(ns + 200L).coerceAtMost(durationMs.coerceAtLeast(ns))
                                                    masks = masks.map { if (it.id == selected.id) it.copy(startMs = ns, endMs = ne) else it }
                                                },
                                                onValueChangeFinished = { maskSliderSnapshotPushed = false },
                                                valueRange = 0f..maxDur,
                                                colors = SliderDefaults.colors(
                                                    thumbColor = StudioTheme.Amber,
                                                    activeTrackColor = StudioTheme.Amber,
                                                    inactiveTrackColor = StudioTheme.SurfaceHigh
                                                ),
                                                modifier = Modifier.weight(1f)
                                            )
                                        }
                                    } else if (masks.isNotEmpty()) {
                                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            items(masks) { m ->
                                                Surface(
                                                    shape = RoundedCornerShape(999.dp),
                                                    color = StudioTheme.Amber.copy(alpha = 0.16f),
                                                    modifier = Modifier.clickable {
                                                        selectedMaskId = m.id
                                                        seekExact(m.startMs)
                                                    }
                                                ) {
                                                    Text(
                                                        "Mask ${formatSecMs(m.startMs)}\u2013${formatSecMs(m.endMs)}",
                                                        color = StudioTheme.InkPrimary,
                                                        fontSize = 11.sp,
                                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            EditorToolTab.CROP_ROTATE -> {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    fun applyAspectPreset(targetAspect: Float?) {
                                        pushUndoSnapshot()
                                        val effectiveAspect = when {
                                            videoAspectRatio <= 0f -> 0f
                                            (rotationDegrees % 180) != 0 -> 1f / videoAspectRatio
                                            else -> videoAspectRatio
                                        }
                                        if (targetAspect == null || effectiveAspect <= 0f) {
                                            cropRect = NormalizedCropRect.FULL
                                            return
                                        }
                                        val normRatio = targetAspect / effectiveAspect
                                        if (normRatio < 1f) {
                                            val w = normRatio.coerceIn(0.2f, 1f)
                                            val pad = (1f - w) / 2f
                                            cropRect = NormalizedCropRect(pad, 0f, 1f - pad, 1f)
                                        } else {
                                            val h = (1f / normRatio).coerceIn(0.2f, 1f)
                                            val pad = (1f - h) / 2f
                                            cropRect = NormalizedCropRect(0f, pad, 1f, 1f - pad)
                                        }
                                    }

                                    listOf(
                                        "Full" to null,
                                        "16:9" to (16f / 9f),
                                        "9:16" to (9f / 16f),
                                        "1:1" to 1f
                                    ).forEach { (label, ratio) ->
                                        Surface(
                                            shape = RoundedCornerShape(9.dp),
                                            color = StudioTheme.SurfaceHigh,
                                            modifier = Modifier
                                                .weight(1f)
                                                .clickable { applyAspectPreset(ratio) }
                                        ) {
                                            Box(modifier = Modifier.padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                                                Text(label, color = StudioTheme.InkPrimary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                                            }
                                        }
                                    }

                                    Surface(
                                        shape = RoundedCornerShape(9.dp),
                                        color = StudioTheme.Sky.copy(alpha = 0.2f),
                                        border = BorderStroke(1.dp, StudioTheme.Sky.copy(alpha = 0.6f)),
                                        modifier = Modifier
                                            .weight(1.3f)
                                            .clickable {
                                                pushUndoSnapshot()
                                                rotationDegrees = (rotationDegrees + 90) % 360
                                            }
                                    ) {
                                        Box(modifier = Modifier.padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                                            Text(
                                                if (rotationDegrees == 0) "Rotate 90\u00B0" else "Rot ${rotationDegrees}\u00B0",
                                                color = StudioTheme.Sky,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    }
                                }
                            }

                            EditorToolTab.SPEED -> {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    listOf(0.5f, 1.0f, 2.0f, 4.0f, 8.0f).forEach { spd ->
                                        val active = abs(speedMultiplier - spd) < 0.01f
                                        Surface(
                                            shape = RoundedCornerShape(9.dp),
                                            color = if (active) StudioTheme.Mint else StudioTheme.SurfaceHigh,
                                            modifier = Modifier
                                                .weight(1f)
                                                .clickable {
                                                    pushUndoSnapshot()
                                                    speedMultiplier = spd
                                                }
                                        ) {
                                            Box(
                                                modifier = Modifier.padding(vertical = 8.dp),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Text(
                                                    text = if (spd == 0.5f) "0.5x" else "${spd.roundToInt()}x",
                                                    color = if (active) Color.Black else StudioTheme.InkPrimary,
                                                    fontSize = 12.sp,
                                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        if (isCloud && cloudUncutSec > 0) {
                            Text(
                                text = "Lookout tracked: ${SessionTimerRatchet.formatDuration(cloudTrackedSec)} (uncut ${SessionTimerRatchet.formatDuration(cloudUncutSec)}) \u00B7 ${cloudUnits?.recompilesRemaining ?: 0} edits left",
                                color = StudioTheme.InkMuted,
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }

                        // Pinned Primary Export / Publish CTA Row
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (target is VideoEditorTarget.CloudSession) {
                                Button(
                                    enabled = !isExporting && cloudUnits?.editable == true,
                                    onClick = {
                                        scope.launch {
                                            isExporting = true
                                            exportProgress = 25
                                            exportStatusText = "Saving cuts & pixelation masks to Lookout..."
                                            val units = cloudUnits?.units.orEmpty()
                                            val (cloudCuts, cloudMasks) = convertToCloudPayloads(units, durationMs)
                                            val saveRes = runCatching {
                                                api.putSessionEdits(target.token, cloudCuts, cloudMasks)
                                            }
                                            val saved = saveRes.getOrNull()
                                            if (saved == null) {
                                                isExporting = false
                                                onShowMessage("Failed to save edits: ${saveRes.exceptionOrNull()?.message}")
                                                return@launch
                                            }
                                            cloudTrackedSec = saved.trackedSeconds
                                            exportProgress = 65
                                            exportStatusText = "Compiling & publishing edited timelapse..."
                                            val compRes = runCatching { api.compileSession(target.token) }
                                            isExporting = false
                                            val compiled = compRes.getOrNull()
                                            if (compiled != null) {
                                                exportProgress = 100
                                                onCloudCompiled(compiled)
                                                onDismiss()
                                            } else {
                                                onShowMessage("Compile failed: ${compRes.exceptionOrNull()?.message}")
                                            }
                                        }
                                    },
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = StudioTheme.Mint,
                                        contentColor = Color.Black
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(44.dp)
                                ) {
                                    Text(
                                        text = if (isExporting) "Publishing..." else "Save & Publish to Lapse",
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 13.sp
                                    )
                                }
                            } else if (target is VideoEditorTarget.LocalFile) {
                                fun runLocalExport(shareAfter: Boolean) {
                                    scope.launch {
                                        // Release hardware MediaPlayer decoder BEFORE Media3 Transformer starts (prevents Exynos codec exhaustion)
                                        resumePositionMs = positionMs
                                        shouldAutoPlayOnPrepare = false
                                        releasePlayer()
                                        isExporting = true
                                        exportProgress = 0
                                        exportStatusText = "Rendering edited MP4 (Media3 H.264)..."
                                        val outFile = File(
                                            target.file.parentFile ?: context.filesDir,
                                            "lookout_edited_${System.currentTimeMillis()}.mp4"
                                        )
                                        val exportRes = runCatching {
                                            LocalVideoEditorEngine.exportEditedVideo(
                                                context = context,
                                                inputUri = Uri.fromFile(target.file),
                                                outputFile = outFile,
                                                totalDurationMs = durationMs,
                                                trimStartMs = trimStartMs,
                                                trimEndMs = trimEndMs,
                                                cutRanges = cutRanges,
                                                redactions = masks,
                                                speedMultiplier = speedMultiplier,
                                                crop = cropRect,
                                                rotationDegrees = rotationDegrees,
                                                onProgress = { pct -> exportProgress = pct }
                                            )
                                        }
                                        val exported = exportRes.getOrNull()
                                        if (exported != null && exported.outputFile.exists()) {
                                            exportStatusText = "Saving to Movies/Lookout..."
                                            val savedGallery = withContext(Dispatchers.IO) {
                                                LocalTimelapseEncoder.saveMp4ToGallery(
                                                    context,
                                                    exported.outputFile,
                                                    "Lookout_Edited_${System.currentTimeMillis()}"
                                                )
                                            }
                                            isExporting = false
                                            playerSessionNonce++
                                            onLocalExported(exported.outputFile, shareAfter)
                                            onShowMessage(
                                                if (savedGallery) "Edited MP4 saved to Movies/Lookout"
                                                else "Edited MP4 exported"
                                            )
                                        } else {
                                            isExporting = false
                                            playerSessionNonce++
                                            onShowMessage("Export failed: ${exportRes.exceptionOrNull()?.message ?: "unknown error"}")
                                        }
                                    }
                                }
                                Button(
                                    enabled = !isExporting && keptSegments.isNotEmpty(),
                                    onClick = { runLocalExport(shareAfter = false) },
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = StudioTheme.Mint,
                                        contentColor = Color.Black
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(44.dp)
                                ) {
                                    Text(
                                        text = if (isExporting) "Exporting $exportProgress%..." else "Export MP4",
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 13.sp
                                    )
                                }
                                if ((target.panelUrl != null || target.redirectUrl != null) && onPublishToLapse != null) {
                                    Button(
                                        enabled = !isExporting,
                                        onClick = { onPublishToLapse(target.panelUrl, target.redirectUrl, target.sessionToken) },
                                        shape = RoundedCornerShape(12.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = StudioTheme.Crimson,
                                            contentColor = Color.White
                                        ),
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(44.dp)
                                    ) {
                                        Text("Publish to Lapse", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                    }
                                } else {
                                    Button(
                                        enabled = !isExporting && keptSegments.isNotEmpty(),
                                        onClick = { runLocalExport(shareAfter = true) },
                                        shape = RoundedCornerShape(12.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = StudioTheme.Crimson,
                                            contentColor = Color.White
                                        ),
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(44.dp)
                                    ) {
                                        Text("Export & Share", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun formatSecMs(ms: Long): String {
    val safe = ms.coerceAtLeast(0L)
    val totalSec = safe / 1000L
    val mins = totalSec / 60L
    val secs = totalSec % 60L
    val tenths = (safe % 1000L) / 100L
    return if (mins > 0L) "%d:%02d.%d".format(mins, secs, tenths) else "%02d.%ds".format(secs, tenths)
}
