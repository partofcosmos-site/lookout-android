package com.partofcosmos.lookout.ui

import android.media.MediaPlayer
import android.net.Uri
import android.widget.VideoView
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.delay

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
    onSaveToGallery: (() -> Unit)? = null,
    onShareVideo: (() -> Unit)? = null,
    onOpenExternal: (() -> Unit)? = null,
    onDismiss: () -> Unit
) {
    var videoViewRef by remember { mutableStateOf<VideoView?>(null) }
    var isPrepared by remember { mutableStateOf(false) }
    var isPlaying by remember { mutableStateOf(true) }
    var durationMs by remember { mutableIntStateOf(0) }
    var positionMs by remember { mutableIntStateOf(0) }
    var videoWidth by remember { mutableIntStateOf(0) }
    var videoHeight by remember { mutableIntStateOf(0) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(videoViewRef, isPrepared, isPlaying) {
        while (isPrepared && videoViewRef != null) {
            runCatching {
                positionMs = videoViewRef?.currentPosition ?: 0
                val d = videoViewRef?.duration ?: 0
                if (d > 0) durationMs = d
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
                .background(Color(0xF8050709))
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            // Top Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        color = LookoutPalette.InkPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp
                    )
                    val dimSuffix = if (videoWidth > 0 && videoHeight > 0) " \u00B7 ${videoWidth}\u00D7${videoHeight}" else ""
                    Text(
                        text = subtitle + dimSuffix,
                        color = LookoutPalette.Cyan,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
                TextButton(onClick = onDismiss) {
                    Text("Close", color = LookoutPalette.InkSecondary, fontWeight = FontWeight.SemiBold)
                }
            }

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
                            color = LookoutPalette.InkPrimary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp
                        )
                        Text(
                            text = errorMsg.orEmpty(),
                            color = LookoutPalette.InkSecondary,
                            fontSize = 12.sp
                        )
                        if (onOpenExternal != null) {
                            Button(
                                onClick = onOpenExternal,
                                colors = ButtonDefaults.buttonColors(containerColor = LookoutPalette.Cyan)
                            ) {
                                Text("Open in External Player", color = Color(0xFF041318), fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                } else {
                    val containerRatio = if (maxHeight.value > 0f) maxWidth.value / maxHeight.value else 1f
                    val videoModifier = if (videoWidth > 0 && videoHeight > 0) {
                        val videoRatio = videoWidth.toFloat() / videoHeight.toFloat()
                        if (videoRatio > containerRatio) {
                            Modifier.size(width = maxWidth, height = maxWidth / videoRatio)
                        } else {
                            Modifier.size(width = maxHeight * videoRatio, height = maxHeight)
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
                        modifier = videoModifier
                    )

                    if (!isPrepared) {
                        CircularProgressIndicator(color = LookoutPalette.Cyan, strokeWidth = 2.5.dp)
                    }
                }
            }

            // Transport & Export Bar
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = LookoutPalette.BgElevated,
                border = BorderStroke(1.dp, LookoutPalette.BorderHairline)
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
                                color = LookoutPalette.InkSecondary,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace
                            )
                            Slider(
                                value = positionMs.toFloat().coerceIn(0f, durationMs.toFloat()),
                                onValueChange = { target ->
                                    positionMs = target.toInt()
                                    videoViewRef?.seekTo(target.toInt())
                                },
                                valueRange = 0f..durationMs.toFloat().coerceAtLeast(1f),
                                colors = SliderDefaults.colors(
                                    thumbColor = LookoutPalette.Cyan,
                                    activeTrackColor = LookoutPalette.Cyan,
                                    inactiveTrackColor = LookoutPalette.BorderStrong
                                ),
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = "%.1fs".format(durationMs / 1000f),
                                color = LookoutPalette.InkSecondary,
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
                            colors = ButtonDefaults.buttonColors(containerColor = LookoutPalette.Crimson),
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

                        if (canSaveToGallery && onSaveToGallery != null) {
                            OutlinedButton(
                                onClick = onSaveToGallery,
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, LookoutPalette.Mint.copy(alpha = 0.55f)),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(44.dp)
                            ) {
                                Text("Save Gallery", color = LookoutPalette.Mint, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                            }
                        }

                        if (onShareVideo != null) {
                            OutlinedButton(
                                onClick = onShareVideo,
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, LookoutPalette.Cyan.copy(alpha = 0.5f)),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(44.dp)
                            ) {
                                Icon(LookoutIcons.Share, contentDescription = null, tint = LookoutPalette.Cyan, modifier = Modifier.size(14.dp))
                                Spacer(Modifier.width(5.dp))
                                Text("Share", color = LookoutPalette.InkPrimary, fontSize = 12.sp)
                            }
                        } else if (onOpenExternal != null) {
                            OutlinedButton(
                                onClick = onOpenExternal,
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, LookoutPalette.BorderStrong),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(44.dp)
                            ) {
                                Text("External", color = LookoutPalette.InkPrimary, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}
