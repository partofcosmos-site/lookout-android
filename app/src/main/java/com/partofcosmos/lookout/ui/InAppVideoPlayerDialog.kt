package com.partofcosmos.lookout.ui

import android.media.MediaPlayer
import android.net.Uri
import android.widget.VideoView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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
 * Built-in looping MP4 player for both Local Offline Studio MP4s and Cloud R2/Lapse MP4s.
 * Preserves true video aspect ratio (Fit, zero cropping or distortion) and loops automatically.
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
    val lifecycleOwner = LocalLifecycleOwner.current

    var videoViewRef by remember(videoUri) { mutableStateOf<VideoView?>(null) }
    var isPrepared by remember(videoUri) { mutableStateOf(false) }
    var isPlaying by remember(videoUri) { mutableStateOf(true) }
    var wasPlayingBeforePause by remember(videoUri) { mutableStateOf(false) }
    var isScrubbing by remember(videoUri) { mutableStateOf(false) }
    var durationMs by remember(videoUri) { mutableIntStateOf(0) }
    var positionMs by remember(videoUri) { mutableIntStateOf(0) }
    var videoWidth by remember(videoUri) { mutableIntStateOf(0) }
    var videoHeight by remember(videoUri) { mutableIntStateOf(0) }
    var videoAspectRatio by remember(videoUri) { mutableFloatStateOf(0f) }
    var errorMsg by remember(videoUri) { mutableStateOf<String?>(null) }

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

    DisposableEffect(lifecycleOwner, videoUri) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> {
                    val active = isPlaying || (runCatching { videoViewRef?.isPlaying == true }.getOrDefault(false))
                    wasPlayingBeforePause = active
                    if (active) {
                        runCatching { videoViewRef?.pause() }
                        isPlaying = false
                    }
                }
                Lifecycle.Event.ON_RESUME -> {
                    if (wasPlayingBeforePause && isPrepared) {
                        wasPlayingBeforePause = false
                        runCatching { videoViewRef?.start() }
                        isPlaying = true
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    LaunchedEffect(videoViewRef, isPrepared, isPlaying) {
        while (isPrepared && videoViewRef != null) {
            if (!isScrubbing) {
                runCatching {
                    positionMs = videoViewRef?.currentPosition ?: 0
                    val d = videoViewRef?.duration ?: 0
                    if (d > 0) durationMs = d
                }
            }
            delay(150L)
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
            // Top Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(CalmTheme.Surface)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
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
                    val dimSuffix = if (videoWidth > 0 && videoHeight > 0) " \u00B7 ${videoWidth}\u00D7${videoHeight}" else ""
                    Text(
                        text = subtitle + dimSuffix,
                        color = CalmTheme.InkSecondary,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (onEditVideo != null) {
                    TextButton(onClick = onEditVideo) {
                        Text("Edit", color = CalmTheme.Crimson, fontWeight = FontWeight.Bold)
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text("Close", color = CalmTheme.InkSecondary, fontWeight = FontWeight.SemiBold)
                }
            }

            HorizontalDivider(thickness = 1.dp, color = CalmTheme.Divider)

            // Video Viewport — True Fit Aspect Ratio (Zero Crop / Zero Distortion)
            BoxWithConstraints(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(Color.Black),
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
                                        videoWidth = mp.videoWidth
                                        videoHeight = mp.videoHeight
                                        videoAspectRatio = mp.videoWidth.toFloat() / mp.videoHeight.toFloat()
                                    }
                                    mp.setOnVideoSizeChangedListener { _, width, height ->
                                        if (width > 0 && height > 0) {
                                            videoWidth = width
                                            videoHeight = height
                                            videoAspectRatio = width.toFloat() / height.toFloat()
                                        }
                                    }
                                    isPrepared = true
                                    durationMs = mp.duration.coerceAtLeast(1)
                                    start()
                                    isPlaying = true
                                }
                                setOnErrorListener { _, what, extra ->
                                    errorMsg = "MediaPlayer error ($what / $extra)"
                                    true
                                }
                                videoViewRef = this
                            }
                        },
                        onRelease = {
                            it.stopPlayback()
                            it.setOnPreparedListener(null)
                            it.setOnErrorListener(null)
                        },
                        modifier = videoModifier
                    )

                    if (!isPrepared) {
                        CircularProgressIndicator(color = CalmTheme.Crimson, strokeWidth = 2.5.dp)
                    }
                }
            }

            HorizontalDivider(thickness = 1.dp, color = CalmTheme.Divider)

            // Transport & Export Bar
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = CalmTheme.Surface
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (isPrepared && durationMs > 0) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = "%.1fs".format(positionMs / 1000f),
                                color = CalmTheme.InkSecondary,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace
                            )
                            Slider(
                                value = positionMs.toFloat().coerceIn(0f, durationMs.toFloat().coerceAtLeast(1f)),
                                onValueChange = { target ->
                                    isScrubbing = true
                                    positionMs = target.toInt()
                                },
                                onValueChangeFinished = {
                                    runCatching { videoViewRef?.seekTo(positionMs) }
                                    isScrubbing = false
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
                                text = "%.1fs".format(durationMs / 1000f),
                                color = CalmTheme.InkSecondary,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                val vv = videoViewRef ?: return@Button
                                if (vv.isPlaying) {
                                    vv.pause()
                                    isPlaying = false
                                } else {
                                    vv.start()
                                    isPlaying = true
                                }
                            },
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = CalmTheme.Crimson,
                                contentColor = Color.White
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .height(44.dp)
                        ) {
                            Icon(
                                imageVector = if (isPlaying) LookoutIcons.Pause else LookoutIcons.Play,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(if (isPlaying) "Pause" else "Play", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        }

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
                                Text("Publish", fontWeight = FontWeight.Bold, fontSize = 12.sp)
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
                                Text("Save Gallery", fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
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
                                Text("Share", fontWeight = FontWeight.Medium, fontSize = 12.sp)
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
                                Text("External", fontWeight = FontWeight.Medium, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}
