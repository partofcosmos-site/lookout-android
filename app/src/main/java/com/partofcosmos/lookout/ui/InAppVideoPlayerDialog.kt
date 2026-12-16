package com.partofcosmos.lookout.ui

import android.content.Context
import android.graphics.SurfaceTexture
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.view.Surface
import android.view.TextureView
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream

private object ObsidianPlayerTheme {
    val Canvas = Color(0xFF0B0B0D)
    val Surface = Color(0xFF131316)
    val Elevated = Color(0xFF1B1B1F)
    val Border = Color(0xFF2A2A32)
    val InkPrimary = Color(0xFFF4F4F6)
    val InkMuted = Color(0xFF9A9AA3)
    val Crimson = Color(0xFFE5484D)
    val Emerald = Color(0xFF34D399)
}

/**
 * Built-in looping MP4 player powered by TextureView + MediaPlayer.
 * Uses Neutral Graphite Obsidian styling, FD/URL direct data sources (zero ContentResolver main-thread stall),
 * portrait rotation metadata correction, OnSeekComplete-gated scrubbing with a 1.5s Exynos deadlock watchdog,
 * and safe HTTPS completion looping.
 */
@Composable
fun InAppVideoPlayerDialog(
    title: String,
    videoUri: Uri,
    subtitle: String,
    canSaveToGallery: Boolean,
    onEditVideo: (() -> Unit)? = null,
    onPublishVideo: (() -> Unit)? = null,
    onSaveToGallery: (() -> Unit)? = null,
    onShareVideo: (() -> Unit)? = null,
    onOpenExternal: (() -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val isRemoteHttp = remember(videoUri) {
        val scheme = videoUri.scheme?.lowercase()
        scheme == "http" || scheme == "https"
    }

    var mediaPlayerRef by remember(videoUri) { mutableStateOf<MediaPlayer?>(null) }
    var activeSurfaceRef by remember(videoUri) { mutableStateOf<Surface?>(null) }
    var isPrepared by remember(videoUri) { mutableStateOf(false) }
    var isBuffering by remember(videoUri) { mutableStateOf(false) }
    var isPlaying by remember(videoUri) { mutableStateOf(false) }
    var shouldAutoPlayOnPrepare by remember(videoUri) { mutableStateOf(true) }
    var wasPlayingBeforePause by remember(videoUri) { mutableStateOf(false) }
    var wasPlayingBeforeScrub by remember(videoUri) { mutableStateOf(false) }
    var isScrubbing by remember(videoUri) { mutableStateOf(false) }
    var seekInFlight by remember(videoUri) { mutableStateOf(false) }
    var seekGeneration by remember(videoUri) { mutableIntStateOf(0) }
    var lastDispatchedSeekMs by remember(videoUri) { mutableIntStateOf(-1) }
    var pendingSeekMs by remember(videoUri) { mutableStateOf<Int?>(null) }
    var pendingSeekExact by remember(videoUri) { mutableStateOf(false) }
    var resumeAfterSeek by remember(videoUri) { mutableStateOf(false) }
    var durationMs by remember(videoUri) { mutableIntStateOf(0) }
    var positionMs by remember(videoUri) { mutableIntStateOf(0) }
    var resumePositionMs by remember(videoUri) { mutableIntStateOf(0) }
    var videoWidth by remember(videoUri) { mutableIntStateOf(0) }
    var videoHeight by remember(videoUri) { mutableIntStateOf(0) }
    var videoAspectRatio by remember(videoUri) { mutableFloatStateOf(0f) }
    var metaRotation by remember(videoUri) { mutableIntStateOf(0) }
    var metaRawWidth by remember(videoUri) { mutableIntStateOf(0) }
    var metaRawHeight by remember(videoUri) { mutableIntStateOf(0) }
    var errorMsg by remember(videoUri) { mutableStateOf<String?>(null) }

    fun applyVideoDimensions(vw: Int, vh: Int) {
        if (vw <= 0 || vh <= 0) return
        val needsSwap = (metaRotation % 180) != 0 && (
            (metaRawWidth > 0 && metaRawHeight > 0 && vw == metaRawWidth && vh == metaRawHeight) ||
                (metaRawWidth == 0 && vw > vh)
            )
        val dispW = if (needsSwap) vh else vw
        val dispH = if (needsSwap) vw else vh
        videoWidth = dispW
        videoHeight = dispH
        videoAspectRatio = dispW.toFloat() / dispH.toFloat()
    }

    // Read portrait rotation metadata off the main thread for local MP4s
    LaunchedEffect(videoUri) {
        if (isRemoteHttp) return@LaunchedEffect
        val result = withContext(Dispatchers.IO) {
            val retriever = MediaMetadataRetriever()
            try {
                val scheme = videoUri.scheme?.lowercase()
                val localPath = if (scheme == "file") videoUri.path else if (scheme == null) videoUri.toString() else null
                if (!localPath.isNullOrBlank() && File(localPath).exists()) {
                    retriever.setDataSource(localPath)
                } else {
                    retriever.setDataSource(context, videoUri)
                }
                val rot = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                val rw = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                val rh = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                Triple(rot, rw, rh)
            } catch (_: Throwable) {
                Triple(0, 0, 0)
            } finally {
                runCatching { retriever.release() }
            }
        }
        metaRotation = result.first
        metaRawWidth = result.second
        metaRawHeight = result.third
        if (result.second > 0 && result.third > 0) {
            val curW = if (videoWidth > 0) videoWidth else result.second
            val curH = if (videoHeight > 0) videoHeight else result.third
            applyVideoDimensions(curW, curH)
        }
    }

    fun pausePlayback() {
        val mp = mediaPlayerRef
        if (mp != null && isPrepared) {
            runCatching {
                if (mp.isPlaying) mp.pause()
            }
        }
        isPlaying = false
        shouldAutoPlayOnPrepare = false
    }

    fun releasePlayer() {
        mediaPlayerRef?.let { mp ->
            // Clear all listeners BEFORE reset/release to prevent "mediaplayer went away with unhandled events"
            runCatching { mp.setOnPreparedListener(null) }
            runCatching { mp.setOnSeekCompleteListener(null) }
            runCatching { mp.setOnCompletionListener(null) }
            runCatching { mp.setOnErrorListener(null) }
            runCatching { mp.setOnVideoSizeChangedListener(null) }
            runCatching { mp.setOnInfoListener(null) }
            runCatching { mp.stop() }
            runCatching { mp.reset() }
            runCatching { mp.release() }
        }
        mediaPlayerRef = null
        runCatching { activeSurfaceRef?.release() }
        activeSurfaceRef = null
        isPrepared = false
        isBuffering = false
        isPlaying = false
        seekInFlight = false
        lastDispatchedSeekMs = -1
        pendingSeekMs = null
        pendingSeekExact = false
        resumeAfterSeek = false
        isScrubbing = false
    }

    fun dispatchSeek(mp: MediaPlayer, ms: Int, exact: Boolean) {
        val safe = ms.coerceIn(0, durationMs.coerceAtLeast(1))
        seekInFlight = true
        seekGeneration++
        lastDispatchedSeekMs = safe
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val useClosest = exact || durationMs <= 60_000
                val mode = if (useClosest) MediaPlayer.SEEK_CLOSEST else MediaPlayer.SEEK_CLOSEST_SYNC
                mp.seekTo(safe.toLong(), mode)
            } else {
                mp.seekTo(safe)
            }
        }.onFailure {
            seekInFlight = false
        }
    }

    fun seekToMs(ms: Int, liveScrub: Boolean = false) {
        val safe = ms.coerceIn(0, durationMs.coerceAtLeast(1))
        positionMs = safe
        resumePositionMs = safe
        val mp = mediaPlayerRef ?: return
        if (!isPrepared) return
        if (seekInFlight) {
            // Avoid queuing a redundant identical seek that Samsung Exynos may no-op without firing OnSeekComplete
            if (!liveScrub && pendingSeekMs == null && lastDispatchedSeekMs == safe) return
            pendingSeekMs = safe
            pendingSeekExact = pendingSeekExact || !liveScrub
            return
        }
        dispatchSeek(mp, safe, exact = !liveScrub)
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
                mp.start()
                isPlaying = true
                shouldAutoPlayOnPrepare = true
            }
        }
    }

    // 1.5s Exynos seek-complete deadlock watchdog
    LaunchedEffect(videoUri, seekInFlight, seekGeneration) {
        if (!seekInFlight) return@LaunchedEffect
        delay(1_500L)
        if (seekInFlight) {
            val mp = mediaPlayerRef
            val nextMs = pendingSeekMs
            if (mp != null && isPrepared && nextMs != null) {
                val nextExact = pendingSeekExact
                pendingSeekMs = null
                pendingSeekExact = false
                dispatchSeek(mp, nextMs, exact = nextExact)
            } else {
                seekInFlight = false
                pendingSeekMs = null
                pendingSeekExact = false
                if (resumeAfterSeek) {
                    resumeAfterSeek = false
                    isScrubbing = false
                    if (wasPlayingBeforeScrub && isPrepared) {
                        runCatching { mediaPlayerRef?.start() }
                        isPlaying = true
                    }
                    wasPlayingBeforeScrub = false
                } else {
                    isScrubbing = false
                }
            }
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

    LaunchedEffect(videoUri, isPrepared, isPlaying, isScrubbing) {
        while (isPrepared && isPlaying && !isScrubbing) {
            val mp = mediaPlayerRef
            if (mp != null && !seekInFlight) {
                runCatching {
                    val cur = mp.currentPosition
                    if (cur >= 0) {
                        positionMs = cur
                        resumePositionMs = cur
                    }
                }
            }
            delay(33L)
        }
    }

    Dialog(
        onDismissRequest = {
            releasePlayer()
            onDismiss()
        },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(ObsidianPlayerTheme.Canvas)
                .statusBarsPadding()
        ) {
            // Top Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(ObsidianPlayerTheme.Surface)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        color = ObsidianPlayerTheme.InkPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val resTag = if (videoWidth > 0 && videoHeight > 0) " \u00B7 ${videoWidth}\u00D7${videoHeight}" else ""
                    Text(
                        text = "$subtitle$resTag",
                        color = ObsidianPlayerTheme.InkMuted,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (onEditVideo != null) {
                        TextButton(
                            onClick = {
                                releasePlayer()
                                onEditVideo()
                            }
                        ) {
                            Text("Edit", color = ObsidianPlayerTheme.Crimson, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        }
                    }
                    TextButton(
                        onClick = {
                            releasePlayer()
                            onDismiss()
                        }
                    ) {
                        Text("Close", color = ObsidianPlayerTheme.InkMuted, fontSize = 13.sp)
                    }
                }
            }

            HorizontalDivider(thickness = 1.dp, color = ObsidianPlayerTheme.Border)

            // Video Viewport - True Fit Aspect Ratio (TextureView + Tap-to-Play/Pause)
            BoxWithConstraints(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(Color.Black)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { togglePlayPause() },
                contentAlignment = Alignment.Center
            ) {
                if (errorMsg != null) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(24.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "Unable to play video inline",
                            color = ObsidianPlayerTheme.InkPrimary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp
                        )
                        Text(
                            text = errorMsg.orEmpty(),
                            color = ObsidianPlayerTheme.InkMuted,
                            fontSize = 12.sp
                        )
                        if (onOpenExternal != null) {
                            Button(
                                onClick = {
                                    pausePlayback()
                                    onOpenExternal()
                                },
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = ObsidianPlayerTheme.Crimson,
                                    contentColor = Color.White
                                )
                            ) {
                                Text("Open in External Player", fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                } else {
                    val containerRatio = if (maxHeight > 0.dp) maxWidth.value / maxHeight.value else 1f
                    val videoModifier = if (videoAspectRatio > 0f) {
                        if (videoAspectRatio > containerRatio) {
                            Modifier.size(width = maxWidth, height = maxWidth / videoAspectRatio)
                        } else {
                            Modifier.size(width = maxHeight * videoAspectRatio, height = maxHeight)
                        }
                    } else {
                        Modifier.fillMaxSize()
                    }

                    key(videoUri) {
                        AndroidView(
                            factory = { ctx ->
                                TextureView(ctx).apply {
                                    isOpaque = true
                                    surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                                        override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                                            releasePlayer()
                                            val surface = Surface(st)
                                            activeSurfaceRef = surface
                                            val mp = MediaPlayer()
                                            mediaPlayerRef = mp
                                            runCatching {
                                                mp.setSurface(surface)
                                                setSafeMediaPlayerDataSource(mp, context, videoUri)
                                                // Avoid mp.isLooping on remote HTTPS streams (prevents Exynos loop-boundary stalls)
                                                mp.isLooping = !isRemoteHttp
                                                mp.setOnVideoSizeChangedListener { _, vw, vh ->
                                                    applyVideoDimensions(vw, vh)
                                                }
                                                mp.setOnInfoListener { _, what, _ ->
                                                    when (what) {
                                                        MediaPlayer.MEDIA_INFO_BUFFERING_START -> isBuffering = true
                                                        MediaPlayer.MEDIA_INFO_BUFFERING_END,
                                                        MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START -> isBuffering = false
                                                    }
                                                    false
                                                }
                                                mp.setOnCompletionListener { completedMp ->
                                                    if (mediaPlayerRef !== completedMp) return@setOnCompletionListener
                                                    if (isRemoteHttp && !isScrubbing && lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                                                        runCatching {
                                                            positionMs = 0
                                                            resumePositionMs = 0
                                                            completedMp.seekTo(0)
                                                            completedMp.start()
                                                            isPlaying = true
                                                        }
                                                    }
                                                }
                                                mp.setOnSeekCompleteListener { completedMp ->
                                                    if (mediaPlayerRef !== completedMp) return@setOnSeekCompleteListener
                                                    val nextMs = pendingSeekMs
                                                    if (nextMs != null) {
                                                        val nextExact = pendingSeekExact
                                                        pendingSeekMs = null
                                                        pendingSeekExact = false
                                                        dispatchSeek(completedMp, nextMs, exact = nextExact)
                                                    } else {
                                                        seekInFlight = false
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
                                                    applyVideoDimensions(prepared.videoWidth, prepared.videoHeight)
                                                    durationMs = prepared.duration.coerceAtLeast(1)
                                                    isPrepared = true
                                                    isBuffering = false
                                                    val restoreMs = resumePositionMs.coerceIn(0, durationMs)
                                                    if (restoreMs > 0) {
                                                        positionMs = restoreMs
                                                        dispatchSeek(prepared, restoreMs, exact = true)
                                                    }
                                                    if (shouldAutoPlayOnPrepare && lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                                                        prepared.start()
                                                        isPlaying = true
                                                    } else {
                                                        isPlaying = false
                                                        wasPlayingBeforePause = shouldAutoPlayOnPrepare
                                                    }
                                                }
                                                mp.setOnErrorListener { _, what, extra ->
                                                    errorMsg = "MediaPlayer error ($what / $extra)"
                                                    releasePlayer()
                                                    true
                                                }
                                                mp.prepareAsync()
                                            }.onFailure { err ->
                                                errorMsg = err.message ?: "Failed to open video"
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
                            modifier = videoModifier.alpha(if (isPrepared) 1f else 0f)
                        )
                    }

                    if (!isPrepared || isBuffering) {
                        CircularProgressIndicator(color = ObsidianPlayerTheme.Crimson, strokeWidth = 2.5.dp)
                    } else if (!isPlaying && !isScrubbing) {
                        Box(
                            modifier = Modifier
                                .size(60.dp)
                                .clip(CircleShape)
                                .background(Color(0xB30B0B0D)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = LookoutIcons.Play,
                                contentDescription = "Play",
                                tint = ObsidianPlayerTheme.InkPrimary,
                                modifier = Modifier.size(28.dp)
                            )
                        }
                    }
                }
            }

            HorizontalDivider(thickness = 1.dp, color = ObsidianPlayerTheme.Border)

            // Transport & Export Bar (reserved height so viewport never jumps on prepare)
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = ObsidianPlayerTheme.Surface
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        modifier = Modifier
                            .widthIn(max = 880.dp)
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        val controlsReady = isPrepared && durationMs > 0
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .alpha(if (controlsReady) 1f else 0f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = ObsidianPlayerTheme.Elevated,
                                modifier = Modifier
                                    .size(36.dp)
                                    .clickable(enabled = controlsReady) { togglePlayPause() }
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = if (isPlaying) LookoutIcons.Pause else LookoutIcons.Play,
                                        contentDescription = if (isPlaying) "Pause" else "Play",
                                        tint = ObsidianPlayerTheme.InkPrimary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                            Text(
                                text = formatPlayerTime(positionMs),
                                color = ObsidianPlayerTheme.InkMuted,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace
                            )
                            Slider(
                                enabled = controlsReady,
                                value = positionMs.toFloat().coerceIn(0f, durationMs.toFloat().coerceAtLeast(1f)),
                                onValueChange = { target ->
                                    if (!isScrubbing) {
                                        isScrubbing = true
                                        resumeAfterSeek = false
                                        wasPlayingBeforeScrub = isPlaying
                                        if (isPlaying) {
                                            runCatching { mediaPlayerRef?.pause() }
                                            isPlaying = false
                                        }
                                    }
                                    seekToMs(target.toInt(), liveScrub = true)
                                },
                                onValueChangeFinished = {
                                    resumeAfterSeek = true
                                    seekToMs(positionMs, liveScrub = false)
                                    if (!seekInFlight) {
                                        resumeAfterSeek = false
                                        isScrubbing = false
                                        if (wasPlayingBeforeScrub && isPrepared) {
                                            runCatching { mediaPlayerRef?.start() }
                                            isPlaying = true
                                        }
                                        wasPlayingBeforeScrub = false
                                    }
                                },
                                valueRange = 0f..durationMs.toFloat().coerceAtLeast(1f),
                                colors = SliderDefaults.colors(
                                    thumbColor = ObsidianPlayerTheme.Crimson,
                                    activeTrackColor = ObsidianPlayerTheme.Crimson,
                                    inactiveTrackColor = ObsidianPlayerTheme.Elevated
                                ),
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = formatPlayerTime(durationMs),
                                color = ObsidianPlayerTheme.InkMuted,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }

                        val hasActionButtons = onPublishVideo != null ||
                            (canSaveToGallery && onSaveToGallery != null) ||
                            onShareVideo != null ||
                            onOpenExternal != null

                        if (hasActionButtons) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                if (onPublishVideo != null) {
                                    Button(
                                        onClick = {
                                            pausePlayback()
                                            onPublishVideo()
                                        },
                                        shape = RoundedCornerShape(12.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = ObsidianPlayerTheme.Crimson,
                                            contentColor = Color.White
                                        ),
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(44.dp)
                                    ) {
                                        Text("Publish", fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1)
                                    }
                                }

                                if (canSaveToGallery && onSaveToGallery != null) {
                                    Button(
                                        onClick = onSaveToGallery,
                                        shape = RoundedCornerShape(12.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = ObsidianPlayerTheme.Emerald,
                                            contentColor = ObsidianPlayerTheme.Canvas
                                        ),
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(44.dp)
                                    ) {
                                        Text("Save", fontWeight = FontWeight.SemiBold, fontSize = 13.sp, maxLines = 1)
                                    }
                                }

                                if (onShareVideo != null) {
                                    Button(
                                        onClick = {
                                            pausePlayback()
                                            onShareVideo()
                                        },
                                        shape = RoundedCornerShape(12.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = ObsidianPlayerTheme.Elevated,
                                            contentColor = ObsidianPlayerTheme.InkPrimary
                                        ),
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(44.dp)
                                    ) {
                                        Icon(
                                            LookoutIcons.Share,
                                            contentDescription = null,
                                            tint = ObsidianPlayerTheme.InkPrimary,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Spacer(Modifier.width(5.dp))
                                        Text("Share", fontWeight = FontWeight.Medium, fontSize = 13.sp, maxLines = 1)
                                    }
                                } else if (onOpenExternal != null) {
                                    Button(
                                        onClick = {
                                            pausePlayback()
                                            onOpenExternal()
                                        },
                                        shape = RoundedCornerShape(12.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = ObsidianPlayerTheme.Elevated,
                                            contentColor = ObsidianPlayerTheme.InkPrimary
                                        ),
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(44.dp)
                                    ) {
                                        Text("External", fontWeight = FontWeight.Medium, fontSize = 13.sp, maxLines = 1)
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

private fun setSafeMediaPlayerDataSource(mp: MediaPlayer, context: Context, uri: Uri) {
    val scheme = uri.scheme?.lowercase()
    when {
        scheme == "http" || scheme == "https" -> {
            // Avoid MediaPlayer.setDataSource(context, httpUri) which probes ContentResolver on the UI thread
            mp.setDataSource(uri.toString())
        }
        scheme == "file" || scheme == null -> {
            val path = if (scheme == "file") uri.path else uri.toString()
            val file = path?.let { File(it) }
            if (file != null && file.exists()) {
                FileInputStream(file).use { fis -> mp.setDataSource(fis.fd) }
            } else {
                mp.setDataSource(context, uri)
            }
        }
        else -> {
            mp.setDataSource(context, uri)
        }
    }
}

private fun formatPlayerTime(ms: Int): String {
    val safe = ms.coerceAtLeast(0)
    val totalSec = safe / 1000
    val mins = totalSec / 60
    val secs = totalSec % 60
    val tenths = (safe % 1000) / 100
    return if (mins > 0) "%d:%02d.%d".format(mins, secs, tenths) else "%02d.%ds".format(secs, tenths)
}
