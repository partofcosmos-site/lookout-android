package com.partofcosmos.lookout.ui

import android.graphics.SurfaceTexture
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
import kotlinx.coroutines.delay

private object CalmTheme {
    val Canvas = Color(0xFF101116)
    val Surface = Color(0xFF181A22)
    val SurfaceHigh = Color(0xFF222530)
    val Divider = Color(0xFF242733)
    val InkPrimary = Color(0xFFF3F4F6)
    val InkSecondary = Color(0xFF9398AA)
    val Crimson = Color(0xFFEC3750)
    val Mint = Color(0xFF22C55E)
}

/**
 * Built-in looping MP4 player powered by TextureView + MediaPlayer.
 * Eliminates SurfaceView z-order punch-through in dialogs, supports tap-to-play/pause,
 * OnSeekCompleteListener-gated coalesced scrubbing with zero thumb bounce, preserves true
 * video aspect ratio without layout jump, and loops cleanly.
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

    var mediaPlayerRef by remember(videoUri) { mutableStateOf<MediaPlayer?>(null) }
    var activeSurfaceRef by remember(videoUri) { mutableStateOf<Surface?>(null) }
    var isPrepared by remember(videoUri) { mutableStateOf(false) }
    var isPlaying by remember(videoUri) { mutableStateOf(false) }
    var shouldAutoPlayOnPrepare by remember(videoUri) { mutableStateOf(true) }
    var wasPlayingBeforePause by remember(videoUri) { mutableStateOf(false) }
    var wasPlayingBeforeScrub by remember(videoUri) { mutableStateOf(false) }
    var isScrubbing by remember(videoUri) { mutableStateOf(false) }
    var seekInFlight by remember(videoUri) { mutableStateOf(false) }
    var pendingSeekMs by remember(videoUri) { mutableStateOf<Int?>(null) }
    var pendingSeekExact by remember(videoUri) { mutableStateOf(false) }
    var resumeAfterSeek by remember(videoUri) { mutableStateOf(false) }
    var durationMs by remember(videoUri) { mutableIntStateOf(0) }
    var positionMs by remember(videoUri) { mutableIntStateOf(0) }
    var resumePositionMs by remember(videoUri) { mutableIntStateOf(0) }
    var videoWidth by remember(videoUri) { mutableIntStateOf(0) }
    var videoHeight by remember(videoUri) { mutableIntStateOf(0) }
    var videoAspectRatio by remember(videoUri) { mutableFloatStateOf(0f) }
    var errorMsg by remember(videoUri) { mutableStateOf<String?>(null) }

    fun releasePlayer() {
        runCatching { mediaPlayerRef?.stop() }
        runCatching { mediaPlayerRef?.release() }
        mediaPlayerRef = null
        runCatching { activeSurfaceRef?.release() }
        activeSurfaceRef = null
        isPrepared = false
        isPlaying = false
        seekInFlight = false
        pendingSeekMs = null
        pendingSeekExact = false
        resumeAfterSeek = false
        isScrubbing = false
    }

    fun dispatchSeek(mp: MediaPlayer, ms: Int, exact: Boolean) {
        val safe = ms.coerceIn(0, durationMs.coerceAtLeast(1))
        seekInFlight = true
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
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(CalmTheme.Canvas)
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            // Top Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(CalmTheme.Surface)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        color = CalmTheme.InkPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val resTag = if (videoWidth > 0 && videoHeight > 0) " \u00B7 ${videoWidth}\u00D7${videoHeight}" else ""
                    Text(
                        text = "$subtitle$resTag",
                        color = CalmTheme.InkSecondary,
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
                            Text("Edit", color = CalmTheme.Crimson, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        }
                    }
                    TextButton(onClick = onDismiss) {
                        Text("Close", color = CalmTheme.InkSecondary, fontSize = 13.sp)
                    }
                }
            }

            HorizontalDivider(thickness = 1.dp, color = CalmTheme.Divider)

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
                            color = CalmTheme.InkPrimary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp
                        )
                        Text(
                            text = errorMsg.orEmpty(),
                            color = CalmTheme.InkSecondary,
                            fontSize = 12.sp
                        )
                        if (onOpenExternal != null) {
                            Button(
                                onClick = onOpenExternal,
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = CalmTheme.Crimson,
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
                                                mp.setDataSource(context, videoUri)
                                                mp.isLooping = true
                                                mp.setOnVideoSizeChangedListener { _, vw, vh ->
                                                    if (vw > 0 && vh > 0) {
                                                        videoWidth = vw
                                                        videoHeight = vh
                                                        videoAspectRatio = vw.toFloat() / vh.toFloat()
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
                                                    if (prepared.videoWidth > 0 && prepared.videoHeight > 0) {
                                                        videoWidth = prepared.videoWidth
                                                        videoHeight = prepared.videoHeight
                                                        videoAspectRatio = prepared.videoWidth.toFloat() / prepared.videoHeight.toFloat()
                                                    }
                                                    durationMs = prepared.duration.coerceAtLeast(1)
                                                    isPrepared = true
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
                            modifier = videoModifier.alpha(if (isPrepared && videoAspectRatio > 0f) 1f else 0f)
                        )
                    }

                    if (!isPrepared) {
                        CircularProgressIndicator(color = CalmTheme.Crimson, strokeWidth = 2.5.dp)
                    } else if (!isPlaying && !isScrubbing) {
                        Box(
                            modifier = Modifier
                                .size(60.dp)
                                .clip(CircleShape)
                                .background(Color(0xB30D0E14)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = LookoutIcons.Play,
                                contentDescription = "Play",
                                tint = Color.White,
                                modifier = Modifier.size(28.dp)
                            )
                        }
                    }
                }
            }

            HorizontalDivider(thickness = 1.dp, color = CalmTheme.Divider)

            // Transport & Export Bar (reserved height so viewport never jumps on prepare)
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = CalmTheme.Surface
            ) {
                Box(
                    modifier = Modifier.fillMaxWidth(),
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
                                color = CalmTheme.SurfaceHigh,
                                modifier = Modifier
                                    .size(36.dp)
                                    .clickable(enabled = controlsReady) { togglePlayPause() }
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = if (isPlaying) LookoutIcons.Pause else LookoutIcons.Play,
                                        contentDescription = if (isPlaying) "Pause" else "Play",
                                        tint = CalmTheme.InkPrimary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                            Text(
                                text = formatPlayerTime(positionMs),
                                color = CalmTheme.InkSecondary,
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
                                    thumbColor = CalmTheme.Crimson,
                                    activeTrackColor = CalmTheme.Crimson,
                                    inactiveTrackColor = CalmTheme.SurfaceHigh
                                ),
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = formatPlayerTime(durationMs),
                                color = CalmTheme.InkSecondary,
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
                                        onClick = onPublishVideo,
                                        shape = RoundedCornerShape(12.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = CalmTheme.Crimson,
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
                                            containerColor = CalmTheme.Mint,
                                            contentColor = CalmTheme.Canvas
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
                                        onClick = onShareVideo,
                                        shape = RoundedCornerShape(12.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = CalmTheme.SurfaceHigh,
                                            contentColor = CalmTheme.InkPrimary
                                        ),
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(44.dp)
                                    ) {
                                        Icon(
                                            LookoutIcons.Share,
                                            contentDescription = null,
                                            tint = CalmTheme.InkPrimary,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Spacer(Modifier.width(5.dp))
                                        Text("Share", fontWeight = FontWeight.Medium, fontSize = 13.sp, maxLines = 1)
                                    }
                                } else if (onOpenExternal != null) {
                                    Button(
                                        onClick = onOpenExternal,
                                        shape = RoundedCornerShape(12.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = CalmTheme.SurfaceHigh,
                                            contentColor = CalmTheme.InkPrimary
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

private fun formatPlayerTime(ms: Int): String {
    val safe = ms.coerceAtLeast(0)
    val totalSec = safe / 1000
    val mins = totalSec / 60
    val secs = totalSec % 60
    val tenths = (safe % 1000) / 100
    return if (mins > 0) "%d:%02d.%d".format(mins, secs, tenths) else "%02d.%ds".format(secs, tenths)
}
