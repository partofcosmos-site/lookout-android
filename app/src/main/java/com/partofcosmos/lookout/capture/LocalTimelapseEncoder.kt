package com.partofcosmos.lookout.capture

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Paint
import android.graphics.RectF
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import android.view.Surface
import com.partofcosmos.lookout.protocol.CapturedFrame
import com.partofcosmos.lookout.protocol.EncodedClip
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlin.math.min
import kotlin.math.roundToInt

data class EncodedTimelapseResult(
    val mp4File: File,
    val frameCount: Int,
    val fps: Int,
    val durationSec: Float,
    val width: Int,
    val height: Int
)

/**
 * Pure on-device H.264 MP4 stitcher & Official Lookout Clips Mode encoder using MediaCodec + MediaMuxer.
 * - Serializes hardware MediaCodec encodes behind a single-permit Semaphore to prevent codec exhaustion / OOM.
 * - Sets KEY_MAX_B_FRAMES = 0 (API 29+) so deterministic PTS never scrambles on Exynos/Snapdragon B-frame reordering.
 * - Uses 5ms bounded per-frame drain and resets EOS retry counter on progress so Exynos C2 never drops frames.
 * - Decodes JPEGs with power-of-two inSampleSize + ARGB_8888 (memory-safe without RGB_565 dark-UI banding).
 * - Uses atomic `.tmp` -> final rename for session MP4s so mid-encode crashes never corrupt `timelapse.mp4`.
 */
object LocalTimelapseEncoder {

    private const val TAG = "LocalTimelapseEncoder"
    private const val BG_COLOR: Int = 0xFF06090B.toInt()
    private const val PER_FRAME_DRAIN_TIMEOUT_US: Long = 5_000L
    private const val EOS_DRAIN_TIMEOUT_US: Long = 10_000L
    private val encodeSemaphore = Semaphore(permits = 1)

    fun chooseAdaptiveFps(frameCount: Int): Int = when {
        frameCount <= 4 -> 1
        frameCount <= 14 -> 2
        frameCount <= 40 -> 5
        frameCount <= 120 -> 10
        else -> 15
    }

    fun alignTo16(value: Int, minVal: Int = 320, maxVal: Int = 1280): Int {
        val clamped = value.coerceIn(minVal, maxVal)
        return ((clamped + 8) / 16 * 16).coerceIn(minVal, maxVal)
    }

    private fun calculateInSampleSize(srcW: Int, srcH: Int, reqW: Int, reqH: Int): Int {
        var sampleSize = 1
        if (srcH > reqH || srcW > reqW) {
            val halfH = srcH / 2
            val halfW = srcW / 2
            while ((halfH / sampleSize) >= reqH && (halfW / sampleSize) >= reqW) {
                sampleSize *= 2
            }
        }
        return sampleSize.coerceAtLeast(1)
    }

    private fun decodeScaledBitmap(bytes: ByteArray, reqW: Int, reqH: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val opts = BitmapFactory.Options().apply {
            inSampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, reqW, reqH)
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }

    private fun decodeScaledBitmap(file: File, reqW: Int, reqH: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val opts = BitmapFactory.Options().apply {
            inSampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, reqW, reqH)
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeFile(file.absolutePath, opts)
    }

    private fun applyBitrateModeIfSupported(enc: MediaCodec, format: MediaFormat) {
        val vbrSupported = runCatching {
            enc.codecInfo
                .getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC)
                ?.encoderCapabilities
                ?.isBitrateModeSupported(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR) == true
        }.getOrDefault(false)
        if (vbrSupported) {
            format.setInteger(
                MediaFormat.KEY_BITRATE_MODE,
                MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR
            )
        }
    }

    private fun moveAtomically(src: File, dst: File): Boolean {
        val atomicMoved = runCatching {
            Files.move(
                src.toPath(),
                dst.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE
            )
            true
        }.getOrDefault(false)
        if (atomicMoved) return true

        val replaceMoved = runCatching {
            Files.move(
                src.toPath(),
                dst.toPath(),
                StandardCopyOption.REPLACE_EXISTING
            )
            true
        }.getOrDefault(false)
        if (replaceMoved) return true

        if (src.renameTo(dst)) return true

        // Safe backup-and-swap fallback: never delete existing dst without a backup to restore on failure.
        val parent = dst.parentFile ?: return false
        val backup = File(parent, "${dst.name}.bak")
        val hadDst = dst.exists()
        if (hadDst) {
            if (backup.exists()) backup.delete()
            if (!dst.renameTo(backup)) return false
        }
        return if (src.renameTo(dst)) {
            if (backup.exists()) runCatching { backup.delete() }
            true
        } else {
            if (hadDst && backup.exists()) runCatching { backup.renameTo(dst) }
            false
        }
    }

    /**
     * Encodes a 1-minute Lookout Clips Mode batch (typically 6 frames at 10s cadence) into a
     * compact single-IDR H.264 MP4 (`video/mp4`) with zero B-frames.
     */
    suspend fun encodeClipToMp4(
        frames: List<CapturedFrame>,
        tempFile: File,
        fps: Int = 6
    ): EncodedClip? = withContext(Dispatchers.IO) {
        if (frames.isEmpty()) return@withContext null

        encodeSemaphore.withPermit {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            var detectedW = 0
            var detectedH = 0
            for (frame in frames) {
                bounds.outWidth = 0
                bounds.outHeight = 0
                BitmapFactory.decodeByteArray(frame.jpegBytes, 0, frame.jpegBytes.size, bounds)
                if (bounds.outWidth > 0 && bounds.outHeight > 0) {
                    detectedW = bounds.outWidth
                    detectedH = bounds.outHeight
                    break
                }
            }
            val first = frames.first()
            val srcW = detectedW.takeIf { it > 0 } ?: first.width.coerceAtLeast(320)
            val srcH = detectedH.takeIf { it > 0 } ?: first.height.coerceAtLeast(320)

            val maxEdge = 1280f
            val scale = min(1f, maxEdge / maxOf(srcW, srcH).toFloat())
            val videoW = alignTo16((srcW * scale).roundToInt())
            val videoH = alignTo16((srcH * scale).roundToInt())

            val safeFps = fps.coerceIn(1, 15)
            val frameDurationUs = 1_000_000L / safeFps.toLong()
            // Cadence-scaled VBR ceiling matching hackclub/lookout's CLIP_FRAME_BYTE_BUDGET (~400 KB/frame)
            val bitrate = (videoW * videoH * 3).coerceIn(900_000, 3_200_000)

            if (tempFile.exists()) tempFile.delete()
            tempFile.parentFile?.mkdirs()

            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, videoW, videoH).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
                setInteger(MediaFormat.KEY_FRAME_RATE, safeFps)
                // Single IDR keyframe at frame 0 + P-frames for the remaining frames in the 1-min clip
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 60)
                setInteger(MediaFormat.KEY_PRIORITY, 1) // non-realtime best-effort DVFS (low thermal on Exynos)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
                }
                if (Build.VERSION.SDK_INT >= 35) {
                    setInteger(MediaFormat.KEY_IMPORTANCE, 1)
                }
            }

            var codec: MediaCodec? = null
            var inputSurface: Surface? = null
            var muxer: MediaMuxer? = null
            var muxerStarted = false
            var trackIndex = -1
            var writtenSamples = 0L

            try {
                val enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
                codec = enc
                applyBitrateModeIfSupported(enc, format)
                enc.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                val surface = enc.createInputSurface()
                inputSurface = surface
                enc.start()

                val mx = MediaMuxer(tempFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                muxer = mx
                val bufferInfo = MediaCodec.BufferInfo()
                val deterministicInfo = MediaCodec.BufferInfo()
                val dstRect = RectF()
                val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

                fun drainEncoder(endOfStream: Boolean) {
                    if (endOfStream) enc.signalEndOfInputStream()
                    val timeoutUs = if (endOfStream) EOS_DRAIN_TIMEOUT_US else PER_FRAME_DRAIN_TIMEOUT_US
                    var eosRetries = 0
                    var frameDrainSteps = 0
                    while (true) {
                        val outIndex = enc.dequeueOutputBuffer(bufferInfo, timeoutUs)
                        when {
                            outIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                                if (!endOfStream) break
                                if (++eosRetries > 200) break
                            }
                            outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                                eosRetries = 0
                                if (!muxerStarted) {
                                    trackIndex = mx.addTrack(enc.outputFormat)
                                    mx.start()
                                    muxerStarted = true
                                }
                            }
                            outIndex >= 0 -> {
                                eosRetries = 0
                                val encoded = enc.getOutputBuffer(outIndex)
                                if (encoded != null && (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && bufferInfo.size > 0 && muxerStarted) {
                                    encoded.position(bufferInfo.offset)
                                    encoded.limit(bufferInfo.offset + bufferInfo.size)
                                    deterministicInfo.set(
                                        bufferInfo.offset,
                                        bufferInfo.size,
                                        writtenSamples * frameDurationUs,
                                        bufferInfo.flags
                                    )
                                    mx.writeSampleData(trackIndex, encoded, deterministicInfo)
                                    writtenSamples++
                                }
                                enc.releaseOutputBuffer(outIndex, false)
                                if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
                                if (!endOfStream && ++frameDrainSteps >= 16) break
                            }
                        }
                    }
                }

                var submittedFrames = 0
                for (frame in frames) {
                    currentCoroutineContext().ensureActive()
                    val bmp = decodeScaledBitmap(frame.jpegBytes, videoW, videoH) ?: continue
                    try {
                        val canvas = surface.lockCanvas(null)
                        try {
                            canvas.drawColor(BG_COLOR)
                            val fitScale = min(
                                videoW.toFloat() / bmp.width.toFloat(),
                                videoH.toFloat() / bmp.height.toFloat()
                            )
                            val drawW = bmp.width * fitScale
                            val drawH = bmp.height * fitScale
                            val left = (videoW - drawW) / 2f
                            val top = (videoH - drawH) / 2f
                            dstRect.set(left, top, left + drawW, top + drawH)
                            canvas.drawBitmap(bmp, null, dstRect, paint)
                        } finally {
                            surface.unlockCanvasAndPost(canvas)
                        }
                        submittedFrames++
                        drainEncoder(endOfStream = false)
                    } finally {
                        bmp.recycle()
                    }
                }

                if (submittedFrames > 0) {
                    // Brief pre-EOS drain so Exynos C2 acquires the final Surface buffer before EOS arrives.
                    drainEncoder(endOfStream = false)
                    drainEncoder(endOfStream = true)
                }
                // Strict teardown order (StopCodecAfterSurfaceRemovalCrashMediaServerQuirk): muxer -> codec -> inputSurface
                if (muxerStarted) {
                    muxerStarted = false
                    runCatching { muxer?.stop() }.onFailure { t ->
                        Log.e(TAG, "encodeClipToMp4 muxer.stop failed", t)
                    }
                }
                runCatching { muxer?.release() }; muxer = null
                runCatching { codec?.stop() }
                runCatching { codec?.release() }; codec = null
                runCatching { inputSurface?.release() }; inputSurface = null

                if (!tempFile.exists() || tempFile.length() == 0L || writtenSamples == 0L) return@withPermit null
                val bytes = tempFile.readBytes()
                EncodedClip(
                    mp4Bytes = bytes,
                    width = videoW,
                    height = videoH,
                    frameCount = writtenSamples.toInt().coerceAtLeast(1),
                    capturedAtIso = frames.last().capturedAtIso
                )
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.e(TAG, "encodeClipToMp4 failed (frames=${frames.size}, ${videoW}x${videoH}, fps=$safeFps)", t)
                null
            } finally {
                if (muxerStarted) {
                    muxerStarted = false
                    runCatching { muxer?.stop() }
                }
                runCatching { muxer?.release() }
                runCatching { codec?.stop() }
                runCatching { codec?.release() }
                runCatching { inputSurface?.release() }
                runCatching { tempFile.delete() }
            }
        }
    }

    suspend fun encodeSessionToMp4(
        sessionDir: File,
        outputFile: File = File(sessionDir, "timelapse.mp4")
    ): EncodedTimelapseResult? = withContext(Dispatchers.IO) {
        val frames = SessionStorage.listFramesSorted(sessionDir)
        if (frames.isEmpty()) return@withContext null

        encodeSemaphore.withPermit {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            var detectedW = 0
            var detectedH = 0
            for (frameFile in frames) {
                bounds.outWidth = 0
                bounds.outHeight = 0
                BitmapFactory.decodeFile(frameFile.absolutePath, bounds)
                if (bounds.outWidth > 0 && bounds.outHeight > 0) {
                    detectedW = bounds.outWidth
                    detectedH = bounds.outHeight
                    break
                }
            }
            val srcW = detectedW.takeIf { it > 0 } ?: 720
            val srcH = detectedH.takeIf { it > 0 } ?: 1280

            val maxEdge = 1280f
            val scale = min(1f, maxEdge / maxOf(srcW, srcH).toFloat())
            val videoW = alignTo16((srcW * scale).roundToInt())
            val videoH = alignTo16((srcH * scale).roundToInt())

            val fps = chooseAdaptiveFps(frames.size)
            val repeatPerFrame = if (frames.size == 1) 2 else 1
            val frameDurationUs = 1_000_000L / fps.toLong()
            val bitrate = (videoW * videoH * 4).coerceIn(1_500_000, 6_000_000)

            outputFile.parentFile?.mkdirs()
            val tmpOutput = File(outputFile.parentFile ?: sessionDir, "${outputFile.name}.tmp")
            if (tmpOutput.exists()) tmpOutput.delete()

            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, videoW, videoH).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
                setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                setInteger(MediaFormat.KEY_PRIORITY, 1)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
                }
                if (Build.VERSION.SDK_INT >= 35) {
                    setInteger(MediaFormat.KEY_IMPORTANCE, 1)
                }
            }

            var codec: MediaCodec? = null
            var inputSurface: Surface? = null
            var muxer: MediaMuxer? = null
            var muxerStarted = false
            var trackIndex = -1
            var writtenSamples = 0L

            try {
                val enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
                codec = enc
                applyBitrateModeIfSupported(enc, format)
                enc.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                val surface = enc.createInputSurface()
                inputSurface = surface
                enc.start()

                val mx = MediaMuxer(tmpOutput.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                muxer = mx
                val bufferInfo = MediaCodec.BufferInfo()
                val deterministicInfo = MediaCodec.BufferInfo()
                val dstRect = RectF()
                val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

                fun drainEncoder(endOfStream: Boolean) {
                    if (endOfStream) enc.signalEndOfInputStream()
                    val timeoutUs = if (endOfStream) EOS_DRAIN_TIMEOUT_US else PER_FRAME_DRAIN_TIMEOUT_US
                    var eosRetries = 0
                    var frameDrainSteps = 0
                    while (true) {
                        val outIndex = enc.dequeueOutputBuffer(bufferInfo, timeoutUs)
                        when {
                            outIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                                if (!endOfStream) break
                                if (++eosRetries > 200) break
                            }
                            outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                                eosRetries = 0
                                if (!muxerStarted) {
                                    trackIndex = mx.addTrack(enc.outputFormat)
                                    mx.start()
                                    muxerStarted = true
                                }
                            }
                            outIndex >= 0 -> {
                                eosRetries = 0
                                val encoded = enc.getOutputBuffer(outIndex)
                                if (encoded != null && (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && bufferInfo.size > 0 && muxerStarted) {
                                    encoded.position(bufferInfo.offset)
                                    encoded.limit(bufferInfo.offset + bufferInfo.size)
                                    deterministicInfo.set(
                                        bufferInfo.offset,
                                        bufferInfo.size,
                                        writtenSamples * frameDurationUs,
                                        bufferInfo.flags
                                    )
                                    mx.writeSampleData(trackIndex, encoded, deterministicInfo)
                                    writtenSamples++
                                }
                                enc.releaseOutputBuffer(outIndex, false)
                                if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
                                if (!endOfStream && ++frameDrainSteps >= 16) break
                            }
                        }
                    }
                }

                var submittedFrames = 0
                for (frameFile in frames) {
                    currentCoroutineContext().ensureActive()
                    val bmp = decodeScaledBitmap(frameFile, videoW, videoH) ?: continue
                    try {
                        repeat(repeatPerFrame) {
                            currentCoroutineContext().ensureActive()
                            val canvas = surface.lockCanvas(null)
                            try {
                                canvas.drawColor(BG_COLOR)
                                val fitScale = min(
                                    videoW.toFloat() / bmp.width.toFloat(),
                                    videoH.toFloat() / bmp.height.toFloat()
                                )
                                val drawW = bmp.width * fitScale
                                val drawH = bmp.height * fitScale
                                val left = (videoW - drawW) / 2f
                                val top = (videoH - drawH) / 2f
                                dstRect.set(left, top, left + drawW, top + drawH)
                                canvas.drawBitmap(bmp, null, dstRect, paint)
                            } finally {
                                surface.unlockCanvasAndPost(canvas)
                            }
                            submittedFrames++
                            drainEncoder(endOfStream = false)
                        }
                    } finally {
                        bmp.recycle()
                    }
                }

                if (submittedFrames > 0) {
                    // Brief pre-EOS drain so Exynos C2 acquires the final Surface buffer before EOS arrives.
                    drainEncoder(endOfStream = false)
                    drainEncoder(endOfStream = true)
                }

                // Strict teardown order before checking tmpOutput size: muxer -> codec -> inputSurface
                var muxerStoppedCleanly = true
                if (muxerStarted) {
                    muxerStarted = false
                    try {
                        muxer?.stop()
                    } catch (t: Throwable) {
                        Log.e(TAG, "encodeSessionToMp4 muxer.stop failed", t)
                        muxerStoppedCleanly = false
                    }
                }
                runCatching { muxer?.release() }; muxer = null
                runCatching { codec?.stop() }
                runCatching { codec?.release() }; codec = null
                runCatching { inputSurface?.release() }; inputSurface = null

                if (!muxerStoppedCleanly || !tmpOutput.exists() || tmpOutput.length() == 0L || writtenSamples == 0L) {
                    return@withPermit null
                }

                if (!moveAtomically(tmpOutput, outputFile)) {
                    Log.e(TAG, "encodeSessionToMp4 failed to move ${tmpOutput.name} -> ${outputFile.name}")
                    return@withPermit null
                }

                EncodedTimelapseResult(
                    mp4File = outputFile,
                    frameCount = writtenSamples.toInt(),
                    fps = fps,
                    durationSec = writtenSamples.toFloat() / fps.toFloat(),
                    width = videoW,
                    height = videoH
                )
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.e(TAG, "encodeSessionToMp4 failed (frames=${frames.size}, ${videoW}x${videoH}, fps=$fps)", t)
                null
            } finally {
                if (muxerStarted) {
                    muxerStarted = false
                    runCatching { muxer?.stop() }
                }
                runCatching { muxer?.release() }
                runCatching { codec?.stop() }
                runCatching { codec?.release() }
                runCatching { inputSurface?.release() }
                if (tmpOutput.exists()) {
                    runCatching { tmpOutput.delete() }
                }
            }
        }
    }

    suspend fun saveMp4ToGallery(context: Context, mp4File: File, title: String): Boolean =
        withContext(Dispatchers.IO) {
            if (!mp4File.exists()) return@withContext false
            val safeTitle = title.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "lookout_timelapse" }
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val values = ContentValues().apply {
                        put(MediaStore.Video.Media.DISPLAY_NAME, "$safeTitle.mp4")
                        put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                        put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/Lookout")
                        put(MediaStore.Video.Media.IS_PENDING, 1)
                    }
                    val resolver = context.contentResolver
                    val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                        ?: return@withContext false
                    try {
                        val out = resolver.openOutputStream(uri)
                            ?: throw IllegalStateException("Unable to open output stream for $uri")
                        out.use { stream ->
                            mp4File.inputStream().use { inp -> inp.copyTo(stream) }
                        }
                        values.clear()
                        values.put(MediaStore.Video.Media.IS_PENDING, 0)
                        resolver.update(uri, values, null, null)
                        true
                    } catch (t: Throwable) {
                        runCatching { resolver.delete(uri, null, null) }
                        throw t
                    }
                } else {
                    @Suppress("DEPRECATION")
                    val publicDir = File(
                        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES),
                        "Lookout"
                    )
                    val destFile = runCatching {
                        if (!publicDir.exists()) publicDir.mkdirs()
                        val target = File(publicDir, "$safeTitle.mp4")
                        mp4File.copyTo(target, overwrite = true)
                        target
                    }.getOrElse {
                        val fallbackDir = File(
                            context.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: context.filesDir,
                            "Lookout"
                        ).apply { mkdirs() }
                        val fallback = File(fallbackDir, "$safeTitle.mp4")
                        mp4File.copyTo(fallback, overwrite = true)
                        fallback
                    }
                    MediaScannerConnection.scanFile(
                        context,
                        arrayOf(destFile.absolutePath),
                        arrayOf("video/mp4"),
                        null
                    )
                    true
                }
            }.getOrDefault(false)
        }
}
