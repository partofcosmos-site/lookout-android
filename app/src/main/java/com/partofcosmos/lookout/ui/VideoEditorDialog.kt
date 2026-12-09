package com.partofcosmos.lookout.ui

import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.widget.VideoView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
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
import com.partofcosmos.lookout.capture.LocalTimelapseEncoder
import com.partofcosmos.lookout.editor.LocalRedactionBox
import com.partofcosmos.lookout.editor.LocalVideoEditorEngine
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
    val speed: Float
)

private enum class EditorToolTab(val label: String) {
    TRIM_CUT("Trim & Cut"),
    MASKS("Blur / Mask"),
    SPEED("Speed")
}

private object StudioTheme {
    val Canvas = Color(0xFF0E1015)
    val Surface = Color(0xFF171921)
    val SurfaceHigh = Color(0xFF222531)
    val Divider = Color(0xFF282B38)
    val InkPrimary = Color(0xFFF3F4F6)
    val InkSecondary = Color(0xFF969CB0)
    val InkMuted = Color(0xFF6B7085)
    val Crimson = Color(0xFFEC3750)
    val Mint = Color(0xFF22C55E)
    val Amber = Color(0xFFF59E0B)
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

    // Resolved playable video URI
    val videoUri: Uri? = when (target) {
        is VideoEditorTarget.LocalFile -> Uri.fromFile(target.file)
        is VideoEditorTarget.CloudSession -> cloudUnits?.originalVideoUrl?.let { Uri.parse(it) }
    }

    // Player state
    var videoViewRef by remember(videoUri) { mutableStateOf<VideoView?>(null) }
    var isPrepared by remember(videoUri) { mutableStateOf(false) }
    var isPlaying by remember(videoUri) { mutableStateOf(true) }
    var isScrubbing by remember(videoUri) { mutableStateOf(false) }
    var durationMs by remember(videoUri) { mutableLongStateOf(0L) }
    var positionMs by remember(videoUri) { mutableLongStateOf(0L) }
    var videoAspectRatio by remember(videoUri) { mutableFloatStateOf(0f) }

    // Non-destructive edit state + undo/redo stack
    var trimStartMs by remember(target) { mutableLongStateOf(0L) }
    var trimEndMs by remember(target) { mutableLongStateOf(0L) }
    var cutRanges by remember(target) { mutableStateOf<List<TimeRangeMs>>(emptyList()) }
    var pendingCutStartMs by remember(target) { mutableStateOf<Long?>(null) }
    var masks by remember(target) { mutableStateOf<List<LocalRedactionBox>>(emptyList()) }
    var selectedMaskId by remember(target) { mutableStateOf<String?>(null) }
    var speedMultiplier by remember(target) { mutableFloatStateOf(1.0f) }
    var activeTool by remember(target) { mutableStateOf(EditorToolTab.TRIM_CUT) }

    val undoStack = remember(target) { mutableStateListOf<EditorSnapshot>() }
    val redoStack = remember(target) { mutableStateListOf<EditorSnapshot>() }

    fun pushUndoSnapshot() {
        undoStack.add(EditorSnapshot(trimStartMs, trimEndMs, cutRanges, masks, speedMultiplier))
        if (undoStack.size > 40) undoStack.removeAt(0)
        redoStack.clear()
    }

    fun performUndo() {
        val prev = undoStack.removeLastOrNull() ?: return
        redoStack.add(EditorSnapshot(trimStartMs, trimEndMs, cutRanges, masks, speedMultiplier))
        trimStartMs = prev.trimStartMs
        trimEndMs = prev.trimEndMs
        cutRanges = prev.cuts
        masks = prev.masks
        speedMultiplier = prev.speed
    }

    fun performRedo() {
        val next = redoStack.removeLastOrNull() ?: return
        undoStack.add(EditorSnapshot(trimStartMs, trimEndMs, cutRanges, masks, speedMultiplier))
        trimStartMs = next.trimStartMs
        trimEndMs = next.trimEndMs
        cutRanges = next.cuts
        masks = next.masks
        speedMultiplier = next.speed
    }

    // Export / compile progress state
    var isExporting by remember(target) { mutableStateOf(false) }
    var exportProgress by remember(target) { mutableIntStateOf(0) }
    var exportStatusText by remember(target) { mutableStateOf("") }

    // Filmstrip thumbnails (local MP4)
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
                // Hydrate existing masks if any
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

    // Extract filmstrip thumbnails for local MP4s on background thread
    LaunchedEffect(target) {
        if (target !is VideoEditorTarget.LocalFile) return@LaunchedEffect
        withContext(Dispatchers.IO) {
            val retriever = MediaMetadataRetriever()
            runCatching {
                retriever.setDataSource(target.file.absolutePath)
                val dur = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                if (dur > 0L) {
                    val count = 8
                    for (i in 0 until count) {
                        val timeUs = ((dur * i) / count) * 1000L
                        val bmp = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                            retriever.getScaledFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 144, 144)
                        } else {
                            retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                        }
                        if (bmp != null) {
                            withContext(Dispatchers.Main) {
                                filmstripThumbs.add(bmp.asImageBitmap())
                            }
                        }
                    }
                }
            }
            runCatching { retriever.release() }
        }
    }

    // Live playback tracking + real-time cut-range skipping!
    LaunchedEffect(videoViewRef, isPrepared, isPlaying, trimStartMs, trimEndMs, cutRanges) {
        while (isPrepared && videoViewRef != null) {
            if (!isScrubbing) {
                runCatching {
                    val vv = videoViewRef ?: return@runCatching
                    val pos = vv.currentPosition.toLong()
                    val dur = vv.duration.toLong().coerceAtLeast(1L)
                    if (durationMs <= 0L) {
                        durationMs = dur
                        if (trimEndMs <= 0L) trimEndMs = dur
                    }
                    positionMs = pos
                    if (isPlaying && trimEndMs > trimStartMs) {
                        // Skip over trimmed ends and any middle-cut segments
                        if (pos < trimStartMs) {
                            vv.seekTo(trimStartMs.toInt())
                        } else if (pos >= trimEndMs) {
                            vv.seekTo(trimStartMs.toInt())
                        } else {
                            val activeCut = cutRanges.firstOrNull { pos in it.startMs until it.endMs }
                            if (activeCut != null) {
                                val nextPos = activeCut.endMs.coerceAtMost(trimEndMs)
                                vv.seekTo(if (nextPos >= trimEndMs) trimStartMs.toInt() else nextPos.toInt())
                            }
                        }
                    }
                }
            }
            delay(80L)
        }
    }

    DisposableEffect(videoUri) {
        onDispose {
            videoViewRef?.let { vv ->
                runCatching { vv.stopPlayback() }
                vv.setOnPreparedListener(null)
                vv.setOnErrorListener(null)
            }
            videoViewRef = null
        }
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
            // Top Studio Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(StudioTheme.Surface)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isCloud) "Lookout Cloud Editor" else "Lookout Video Editor",
                        color = StudioTheme.InkPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val meta = if (durationMs > 0L) {
                        val orig = formatSecMs(durationMs)
                        val edited = formatSecMs(editedDurationMs)
                        val extra = buildString {
                            if (cutRanges.isNotEmpty()) append(" · ${cutRanges.size} cut")
                            if (masks.isNotEmpty()) append(" · ${masks.size} mask")
                            if (!isCloud && speedMultiplier != 1.0f) append(" · ${speedMultiplier}x")
                        }
                        "$orig → $edited$extra"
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
                        contentPadding = PaddingValues(horizontal = 8.dp)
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
                        contentPadding = PaddingValues(horizontal = 8.dp)
                    ) {
                        Text(
                            "Redo",
                            color = if (redoStack.isNotEmpty()) StudioTheme.InkPrimary else StudioTheme.InkMuted,
                            fontSize = 12.sp
                        )
                    }
                    TextButton(
                        onClick = { if (!isExporting) onDismiss() },
                        contentPadding = PaddingValues(horizontal = 8.dp)
                    ) {
                        Text("Close", color = StudioTheme.InkSecondary, fontSize = 12.sp)
                    }
                }
            }

            HorizontalDivider(thickness = 1.dp, color = StudioTheme.Divider)

            // Video Viewport + Interactive Drag/Resize Redaction Mask Overlay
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
                } else if (cloudError != null) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(24.dp)
                    ) {
                        Text("Cloud editor unavailable", color = StudioTheme.InkPrimary, fontWeight = FontWeight.Bold)
                        Text(cloudError.orEmpty(), color = StudioTheme.InkSecondary, fontSize = 12.sp)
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
                    val containerRatio = if (maxHeight > 0.dp) maxWidth.value / maxHeight.value else 1f
                    val fittedW = if (videoAspectRatio > 0f) {
                        if (videoAspectRatio > containerRatio) maxWidth else maxHeight * videoAspectRatio
                    } else maxWidth
                    val fittedH = if (videoAspectRatio > 0f) {
                        if (videoAspectRatio > containerRatio) maxWidth / videoAspectRatio else maxHeight
                    } else maxHeight

                    val fittedWPx = with(density) { fittedW.toPx().coerceAtLeast(1f) }
                    val fittedHPx = with(density) { fittedH.toPx().coerceAtLeast(1f) }

                    Box(modifier = Modifier.size(width = fittedW, height = fittedH)) {
                        AndroidView(
                            factory = { ctx ->
                                VideoView(ctx).apply {
                                    setVideoURI(videoUri)
                                    setOnPreparedListener { mp ->
                                        mp.isLooping = true
                                        runCatching {
                                            mp.setVideoScalingMode(MediaPlayer.VIDEO_SCALING_MODE_SCALE_TO_FIT)
                                        }
                                        if (mp.videoWidth > 0 && mp.videoHeight > 0) {
                                            videoAspectRatio = mp.videoWidth.toFloat() / mp.videoHeight.toFloat()
                                        }
                                        val dur = mp.duration.toLong().coerceAtLeast(1L)
                                        durationMs = dur
                                        if (trimEndMs <= 0L) trimEndMs = dur
                                        isPrepared = true
                                        start()
                                        isPlaying = true
                                    }
                                    videoViewRef = this
                                }
                            },
                            onRelease = {
                                it.stopPlayback()
                                it.setOnPreparedListener(null)
                            },
                            modifier = Modifier.fillMaxSize()
                        )

                        // Interactive Redaction/Blur Mask Overlay Canvas
                        val activeMasks = masks.filter {
                            positionMs in it.startMs..it.endMs || it.id == selectedMaskId
                        }
                        if (activeMasks.isNotEmpty() || activeTool == EditorToolTab.MASKS) {
                            var dragTargetId by remember { mutableStateOf<String?>(null) }
                            var draggingCorner by remember { mutableStateOf(false) }

                            Canvas(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .pointerInput(masks, selectedMaskId, fittedWPx, fittedHPx) {
                                        detectDragGestures(
                                            onDragStart = { startOffset ->
                                                val nx = (startOffset.x / fittedWPx).coerceIn(0f, 1f)
                                                val ny = (startOffset.y / fittedHPx).coerceIn(0f, 1f)
                                                val hit = masks.lastOrNull { m ->
                                                    nx in (m.left - 0.04f)..(m.right + 0.06f) &&
                                                        ny in (m.top - 0.04f)..(m.bottom + 0.06f)
                                                }
                                                if (hit != null) {
                                                    pushUndoSnapshot()
                                                    selectedMaskId = hit.id
                                                    dragTargetId = hit.id
                                                    draggingCorner =
                                                        abs(nx - hit.right) < 0.08f && abs(ny - hit.bottom) < 0.08f
                                                } else {
                                                    dragTargetId = null
                                                    draggingCorner = false
                                                }
                                            },
                                            onDrag = { change, dragAmount ->
                                                val id = dragTargetId ?: return@detectDragGestures
                                                change.consume()
                                                val dx = dragAmount.x / fittedWPx
                                                val dy = dragAmount.y / fittedHPx
                                                masks = masks.map { m ->
                                                    if (m.id != id) m
                                                    else if (draggingCorner) {
                                                        val newR = (m.right + dx).coerceIn(m.left + 0.06f, 1f)
                                                        val newB = (m.bottom + dy).coerceIn(m.top + 0.06f, 1f)
                                                        m.copy(right = newR, bottom = newB)
                                                    } else {
                                                        val w = m.right - m.left
                                                        val h = m.bottom - m.top
                                                        val newL = (m.left + dx).coerceIn(0f, (1f - w).coerceAtLeast(0f))
                                                        val newT = (m.top + dy).coerceIn(0f, (1f - h).coerceAtLeast(0f))
                                                        m.copy(left = newL, top = newT, right = newL + w, bottom = newT + h)
                                                    }
                                                }
                                            },
                                            onDragEnd = {
                                                dragTargetId = null
                                                draggingCorner = false
                                            }
                                        )
                                    }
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
                                            color = if (isCurrentlyActive) Color(0xEE000000) else Color(0x66000000),
                                            topLeft = Offset(x, y),
                                            size = Size(w, h)
                                        )
                                    } else {
                                        // Mosaic grid preview matching 16px pixelation
                                        drawRect(
                                            color = if (isCurrentlyActive) Color(0xBB11131A) else Color(0x5511131A),
                                            topLeft = Offset(x, y),
                                            size = Size(w, h)
                                        )
                                        val cell = 18f
                                        var gx = x
                                        var row = 0
                                        while (gx < x + w) {
                                            var gy = y
                                            var col = 0
                                            while (gy < y + h) {
                                                val shade = if ((row + col) % 2 == 0) 0x55FFFFFF else 0x22000000
                                                drawRect(
                                                    color = Color(shade),
                                                    topLeft = Offset(gx, gy),
                                                    size = Size(minOf(cell, x + w - gx), minOf(cell, y + h - gy))
                                                )
                                                gy += cell
                                                col++
                                            }
                                            gx += cell
                                            row++
                                        }
                                    }

                                    // Selection border + bottom-right resize handle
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
                                        drawCircle(
                                            color = StudioTheme.Amber,
                                            radius = 12f,
                                            center = Offset(x + w, y + h)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (!isPrepared) {
                        CircularProgressIndicator(color = StudioTheme.Crimson, strokeWidth = 2.5.dp)
                    }
                }
            }

            HorizontalDivider(thickness = 1.dp, color = StudioTheme.Divider)

            // Bottom Studio Controls Panel
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = StudioTheme.Surface
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // Export progress bar
                    if (isExporting) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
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
                                    .height(6.dp)
                                    .clip(RoundedCornerShape(999.dp))
                            )
                        }
                    }

                    // Playhead & Filmstrip Scrubber
                    if (isPrepared && durationMs > 0L) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            // Visual Filmstrip + Cut & Mask Overlay Track
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(40.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(StudioTheme.SurfaceHigh)
                            ) {
                                if (filmstripThumbs.isNotEmpty()) {
                                    Row(modifier = Modifier.fillMaxSize()) {
                                        filmstripThumbs.forEach { thumb ->
                                            Image(
                                                bitmap = thumb,
                                                contentDescription = null,
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .fillMaxHeight()
                                            )
                                        }
                                    }
                                }
                                Canvas(modifier = Modifier.fillMaxSize()) {
                                    val dur = durationMs.toFloat().coerceAtLeast(1f)
                                    // Dimmed trimmed ends
                                    val trimL = (trimStartMs / dur) * size.width
                                    val trimR = (trimEndMs / dur) * size.width
                                    if (trimL > 0f) {
                                        drawRect(Color(0xAA000000), Offset.Zero, Size(trimL, size.height))
                                    }
                                    if (trimR < size.width) {
                                        drawRect(Color(0xAA000000), Offset(trimR, 0f), Size(size.width - trimR, size.height))
                                    }
                                    // Crimson cut-out segments
                                    cutRanges.forEach { c ->
                                        val cx = (c.startMs / dur) * size.width
                                        val cw = ((c.endMs - c.startMs) / dur) * size.width
                                        drawRect(Color(0x99EC3750), Offset(cx, 0f), Size(cw, size.height))
                                    }
                                    // Amber mask bars along bottom
                                    masks.forEach { m ->
                                        val mx = (m.startMs / dur) * size.width
                                        val mw = ((m.endMs - m.startMs) / dur) * size.width
                                        drawRect(StudioTheme.Amber, Offset(mx, size.height - 6f), Size(mw.coerceAtLeast(4f), 6f))
                                    }
                                    // Playhead line
                                    val px = (positionMs / dur) * size.width
                                    drawLine(Color.White, Offset(px, 0f), Offset(px, size.height), strokeWidth = 3f)
                                }
                            }

                            // Play/Pause + Scrubber Slider
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = StudioTheme.SurfaceHigh,
                                    modifier = Modifier.clickable {
                                        val vv = videoViewRef ?: return@clickable
                                        if (vv.isPlaying) {
                                            vv.pause()
                                            isPlaying = false
                                        } else {
                                            vv.start()
                                            isPlaying = true
                                        }
                                    }
                                ) {
                                    Icon(
                                        imageVector = if (isPlaying) LookoutIcons.Pause else LookoutIcons.Play,
                                        contentDescription = if (isPlaying) "Pause" else "Play",
                                        tint = StudioTheme.InkPrimary,
                                        modifier = Modifier
                                            .padding(8.dp)
                                            .size(16.dp)
                                    )
                                }
                                Text(
                                    text = formatSecMs(positionMs),
                                    color = StudioTheme.InkSecondary,
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace
                                )
                                Slider(
                                    value = positionMs.toFloat().coerceIn(0f, durationMs.toFloat()),
                                    onValueChange = { v ->
                                        isScrubbing = true
                                        positionMs = v.toLong()
                                    },
                                    onValueChangeFinished = {
                                        runCatching { videoViewRef?.seekTo(positionMs.toInt()) }
                                        isScrubbing = false
                                    },
                                    valueRange = 0f..durationMs.toFloat().coerceAtLeast(1f),
                                    colors = SliderDefaults.colors(
                                        thumbColor = Color.White,
                                        activeTrackColor = StudioTheme.Crimson,
                                        inactiveTrackColor = StudioTheme.SurfaceHigh
                                    ),
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = formatSecMs(durationMs),
                                    color = StudioTheme.InkSecondary,
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace
                                )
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
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            availableTabs.forEach { tab ->
                                val selected = activeTool == tab
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (selected) StudioTheme.Surface else Color.Transparent)
                                        .clickable { activeTool = tab }
                                        .padding(vertical = 8.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = tab.label,
                                        color = if (selected) StudioTheme.InkPrimary else StudioTheme.InkSecondary,
                                        fontSize = 12.sp,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                                    )
                                }
                            }
                        }

                        // Active Tool Controls
                        when (activeTool) {
                            EditorToolTab.TRIM_CUT -> {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            "Trim In: ${formatSecMs(trimStartMs)}",
                                            color = StudioTheme.InkSecondary,
                                            fontSize = 11.sp,
                                            fontFamily = FontFamily.Monospace
                                        )
                                        Text(
                                            "Trim Out: ${formatSecMs(trimEndMs)}",
                                            color = StudioTheme.InkSecondary,
                                            fontSize = 11.sp,
                                            fontFamily = FontFamily.Monospace
                                        )
                                    }
                                    RangeSlider(
                                        value = trimStartMs.toFloat().coerceIn(0f, durationMs.toFloat())..
                                            trimEndMs.toFloat().coerceIn(0f, durationMs.toFloat()),
                                        onValueChange = { range ->
                                            val newS = range.start.toLong().coerceAtLeast(0L)
                                            val newE = range.endInclusive.toLong().coerceAtLeast(newS + 300L).coerceAtMost(durationMs)
                                            trimStartMs = newS
                                            trimEndMs = newE
                                        },
                                        onValueChangeFinished = {
                                            runCatching { videoViewRef?.seekTo(trimStartMs.toInt()) }
                                        },
                                        valueRange = 0f..durationMs.toFloat().coerceAtLeast(1f),
                                        colors = SliderDefaults.colors(
                                            thumbColor = StudioTheme.Mint,
                                            activeTrackColor = StudioTheme.Mint,
                                            inactiveTrackColor = StudioTheme.SurfaceHigh
                                        )
                                    )

                                    // Middle-Cut Controls
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        val pendingStart = pendingCutStartMs
                                        if (pendingStart == null) {
                                            Surface(
                                                shape = RoundedCornerShape(10.dp),
                                                color = StudioTheme.SurfaceHigh,
                                                border = BorderStroke(1.dp, StudioTheme.Crimson.copy(alpha = 0.5f)),
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .clickable { pendingCutStartMs = positionMs }
                                            ) {
                                                Text(
                                                    text = "Cut Start @ ${formatSecMs(positionMs)}",
                                                    color = StudioTheme.InkPrimary,
                                                    fontSize = 12.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)
                                                )
                                            }
                                        } else {
                                            Surface(
                                                shape = RoundedCornerShape(10.dp),
                                                color = StudioTheme.Crimson,
                                                modifier = Modifier
                                                    .weight(1f)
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
                                                Text(
                                                    text = "Cut End (${formatSecMs(pendingStart)}→${formatSecMs(positionMs)})",
                                                    color = Color.White,
                                                    fontSize = 12.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)
                                                )
                                            }
                                            TextButton(onClick = { pendingCutStartMs = null }) {
                                                Text("Cancel", color = StudioTheme.InkSecondary, fontSize = 12.sp)
                                            }
                                        }
                                    }

                                    if (cutRanges.isNotEmpty()) {
                                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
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
                                                        text = "Cut ${formatSecMs(cut.startMs)}–${formatSecMs(cut.endMs)}  ×",
                                                        color = StudioTheme.InkPrimary,
                                                        fontSize = 11.sp,
                                                        fontFamily = FontFamily.Monospace,
                                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            EditorToolTab.MASKS -> {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Surface(
                                            shape = RoundedCornerShape(10.dp),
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
                                            Text(
                                                text = "+ Add Blur Mask @ ${formatSecMs(positionMs)}",
                                                color = StudioTheme.InkPrimary,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)
                                            )
                                        }
                                    }

                                    val selected = masks.firstOrNull { it.id == selectedMaskId }
                                    if (selected != null) {
                                        Text(
                                            "Drag box on video to move · Drag amber dot to resize",
                                            color = StudioTheme.InkMuted,
                                            fontSize = 11.sp
                                        )
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                "Mask: ${formatSecMs(selected.startMs)} → ${formatSecMs(selected.endMs)}",
                                                color = StudioTheme.InkSecondary,
                                                fontSize = 11.sp,
                                                fontFamily = FontFamily.Monospace
                                            )
                                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                if (!isCloud) {
                                                    TextButton(
                                                        onClick = {
                                                            pushUndoSnapshot()
                                                            val nextStyle = if (selected.style == RedactionStyle.PIXELATE) {
                                                                RedactionStyle.SOLID_BLACK
                                                            } else RedactionStyle.PIXELATE
                                                            masks = masks.map { if (it.id == selected.id) it.copy(style = nextStyle) else it }
                                                        },
                                                        contentPadding = PaddingValues(horizontal = 8.dp)
                                                    ) {
                                                        Text(selected.style.label, color = StudioTheme.Amber, fontSize = 11.sp)
                                                    }
                                                }
                                                TextButton(
                                                    onClick = {
                                                        pushUndoSnapshot()
                                                        masks = masks.filterNot { it.id == selected.id }
                                                        selectedMaskId = masks.lastOrNull()?.id
                                                    },
                                                    contentPadding = PaddingValues(horizontal = 8.dp)
                                                ) {
                                                    Text("Remove", color = StudioTheme.Crimson, fontSize = 11.sp)
                                                }
                                            }
                                        }
                                        RangeSlider(
                                            value = selected.startMs.toFloat().coerceIn(0f, durationMs.toFloat())..
                                                selected.endMs.toFloat().coerceIn(0f, durationMs.toFloat()),
                                            onValueChange = { r ->
                                                val ns = r.start.toLong().coerceAtLeast(0L)
                                                val ne = r.endInclusive.toLong().coerceAtLeast(ns + 200L).coerceAtMost(durationMs)
                                                masks = masks.map { if (it.id == selected.id) it.copy(startMs = ns, endMs = ne) else it }
                                            },
                                            valueRange = 0f..durationMs.toFloat().coerceAtLeast(1f),
                                            colors = SliderDefaults.colors(
                                                thumbColor = StudioTheme.Amber,
                                                activeTrackColor = StudioTheme.Amber,
                                                inactiveTrackColor = StudioTheme.SurfaceHigh
                                            )
                                        )
                                    } else if (masks.isNotEmpty()) {
                                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            items(masks) { m ->
                                                Surface(
                                                    shape = RoundedCornerShape(999.dp),
                                                    color = StudioTheme.Amber.copy(alpha = 0.16f),
                                                    modifier = Modifier.clickable {
                                                        selectedMaskId = m.id
                                                        runCatching { videoViewRef?.seekTo(m.startMs.toInt()) }
                                                    }
                                                ) {
                                                    Text(
                                                        "Mask ${formatSecMs(m.startMs)}–${formatSecMs(m.endMs)}",
                                                        color = StudioTheme.InkPrimary,
                                                        fontSize = 11.sp,
                                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                                    )
                                                }
                                            }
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
                                            shape = RoundedCornerShape(10.dp),
                                            color = if (active) StudioTheme.Mint else StudioTheme.SurfaceHigh,
                                            modifier = Modifier
                                                .weight(1f)
                                                .clickable {
                                                    pushUndoSnapshot()
                                                    speedMultiplier = spd
                                                }
                                        ) {
                                            Box(
                                                modifier = Modifier.padding(vertical = 9.dp),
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

                        // Cloud tracked-time status pill
                        if (isCloud && cloudUncutSec > 0) {
                            Text(
                                text = "Lookout tracked time: ${SessionTimerRatchet.formatDuration(cloudTrackedSec)} (uncut ${SessionTimerRatchet.formatDuration(cloudUncutSec)}) · ${cloudUnits?.recompilesRemaining ?: 0} edits left",
                                color = StudioTheme.InkMuted,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }

                        // Primary Export / Publish CTA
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
                                        .height(46.dp)
                                ) {
                                    Text(
                                        text = if (isExporting) "Publishing..." else "Save & Publish to Lapse",
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 13.sp
                                    )
                                }
                                if ((target.panelUrl != null || target.redirectUrl != null) && onPublishToLapse != null) {
                                    Button(
                                        enabled = !isExporting,
                                        onClick = { onPublishToLapse(target.panelUrl, target.redirectUrl, target.token) },
                                        shape = RoundedCornerShape(12.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = StudioTheme.Crimson,
                                            contentColor = Color.White
                                        ),
                                        modifier = Modifier.height(46.dp)
                                    ) {
                                        Text("Publish", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                    }
                                }
                            } else if (target is VideoEditorTarget.LocalFile) {
                                fun runLocalExport(shareAfter: Boolean) {
                                    scope.launch {
                                        runCatching { videoViewRef?.pause() }
                                        isPlaying = false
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
                                                onProgress = { pct -> exportProgress = pct }
                                            )
                                        }
                                        val exported = exportRes.getOrNull()
                                        if (exported != null && exported.outputFile.exists()) {
                                            exportStatusText = "Saving to Movies/Lookout..."
                                            val savedGallery = LocalTimelapseEncoder.saveMp4ToGallery(
                                                context,
                                                exported.outputFile,
                                                "Lookout_Edited_${System.currentTimeMillis()}"
                                            )
                                            isExporting = false
                                            onLocalExported(exported.outputFile, shareAfter)
                                            onShowMessage(
                                                if (savedGallery) "Edited MP4 saved to Movies/Lookout"
                                                else "Edited MP4 exported"
                                            )
                                        } else {
                                            isExporting = false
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
                                        .height(46.dp)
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
                                            .height(46.dp)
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
                                            .height(46.dp)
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
