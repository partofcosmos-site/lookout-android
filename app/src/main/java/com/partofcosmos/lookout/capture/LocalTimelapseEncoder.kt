package com.partofcosmos.lookout.capture

import android.content.ContentValues
import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Color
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
import android.view.Surface
import com.partofcosmos.lookout.protocol.CapturedFrame
import com.partofcosmos.lookout.protocol.EncodedClip
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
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
 * - Sets KEY_MAX_B_FRAMES = 0 (API 29+) so deterministic PTS never scrambles on Exynos/Snapdragon B-frame reordering.
 * - Uses numeric frame sorting via SessionStorage so sessions >9,999 frames stay strictly ordered.
 * - `encodeClipToMp4`: encodes 6 frames/min into a single-IDR H.264 MP4 matching hackclub/lookout Clips Mode.
 */
object LocalTimelapseEncoder {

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
        val first = frames.first()
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(first.jpegBytes, 0, first.jpegBytes.size, opts)
        val srcW = opts.outWidth.takeIf { it > 0 } ?: first.width.coerceAtLeast(320)
        val srcH = opts.outHeight.takeIf { it > 0 } ?: first.height.coerceAtLeast(320)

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
            setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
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
            enc.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            val surface = enc.createInputSurface()
            inputSurface = surface
            enc.start()

            val mx = MediaMuxer(tempFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = mx
            val bufferInfo = MediaCodec.BufferInfo()
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

            fun drainEncoder(endOfStream: Boolean) {
                if (endOfStream) enc.signalEndOfInputStream()
                var eosRetries = 0
                while (true) {
                    val outIndex = enc.dequeueOutputBuffer(bufferInfo, 10_000L)
                    when {
                        outIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                            if (!endOfStream) break
                            if (++eosRetries > 200) break
                        }
                        outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            if (!muxerStarted) {
                                trackIndex = mx.addTrack(enc.outputFormat)
                                mx.start()
                                muxerStarted = true
                            }
                        }
                        outIndex >= 0 -> {
                            val encoded = enc.getOutputBuffer(outIndex)
                            if (encoded != null && (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && bufferInfo.size > 0 && muxerStarted) {
                                encoded.position(bufferInfo.offset)
                                encoded.limit(bufferInfo.offset + bufferInfo.size)
                                val deterministicInfo = MediaCodec.BufferInfo().apply {
                                    set(
                                        bufferInfo.offset,
                                        bufferInfo.size,
                                        writtenSamples * frameDurationUs,
                                        bufferInfo.flags
                                    )
                                }
                                mx.writeSampleData(trackIndex, encoded, deterministicInfo)
                                writtenSamples++
                            }
                            enc.releaseOutputBuffer(outIndex, false)
                            if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
                        }
                    }
                }
            }

            var submittedFrames = 0
            for (frame in frames) {
                val bmp = BitmapFactory.decodeByteArray(frame.jpegBytes, 0, frame.jpegBytes.size) ?: continue
                try {
                    val canvas = surface.lockCanvas(null)
                    try {
                        canvas.drawColor(Color.parseColor("#06090B"))
                        val fitScale = min(
                            videoW.toFloat() / bmp.width.toFloat(),
                            videoH.toFloat() / bmp.height.toFloat()
                        )
                        val drawW = bmp.width * fitScale
                        val drawH = bmp.height * fitScale
                        val left = (videoW - drawW) / 2f
                        val top = (videoH - drawH) / 2f
                        canvas.drawBitmap(bmp, null, RectF(left, top, left + drawW, top + drawH), paint)
                    } finally {
                        surface.unlockCanvasAndPost(canvas)
                    }
                    submittedFrames++
                    drainEncoder(endOfStream = false)
                    Thread.sleep(20L)
                } finally {
                    bmp.recycle()
                }
            }

            if (submittedFrames > 0) drainEncoder(endOfStream = true)
            // Strict teardown order (StopCodecAfterSurfaceRemovalCrashMediaServerQuirk): muxer -> codec -> inputSurface
            if (muxerStarted) {
                runCatching { muxer?.stop() }
                muxerStarted = false
            }
            runCatching { muxer?.release() }; muxer = null
            runCatching { codec?.stop() }
            runCatching { codec?.release() }; codec = null
            runCatching { inputSurface?.release() }; inputSurface = null

            if (!tempFile.exists() || tempFile.length() == 0L || writtenSamples == 0L) return@withContext null
            val bytes = tempFile.readBytes()
            EncodedClip(
                mp4Bytes = bytes,
                width = videoW,
                height = videoH,
                frameCount = writtenSamples.toInt().coerceAtLeast(1),
                capturedAtIso = frames.last().capturedAtIso
            )
        } catch (_: Throwable) {
            null
        } finally {
            if (muxerStarted) runCatching { muxer?.stop() }
            runCatching { muxer?.release() }
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { inputSurface?.release() }
            runCatching { tempFile.delete() }
        }
    }

    suspend fun encodeSessionToMp4(
        sessionDir: File,
        outputFile: File = File(sessionDir, "timelapse.mp4")
    ): EncodedTimelapseResult? = withContext(Dispatchers.IO) {
        val frames = SessionStorage.listFramesSorted(sessionDir)
        if (frames.isEmpty()) return@withContext null

        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(frames.first().absolutePath, opts)
        val srcW = opts.outWidth.takeIf { it > 0 } ?: 720
        val srcH = opts.outHeight.takeIf { it > 0 } ?: 1280

        val maxEdge = 1280f
        val scale = min(1f, maxEdge / maxOf(srcW, srcH).toFloat())
        val videoW = alignTo16((srcW * scale).roundToInt())
        val videoH = alignTo16((srcH * scale).roundToInt())

        val fps = chooseAdaptiveFps(frames.size)
        val repeatPerFrame = if (frames.size == 1) 2 else 1
        val frameDurationUs = 1_000_000L / fps.toLong()
        val bitrate = (videoW * videoH * 4).coerceIn(1_500_000, 6_000_000)

        if (outputFile.exists()) outputFile.delete()

        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, videoW, videoH).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
            setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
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
            codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            val surface = codec.createInputSurface()
            inputSurface = surface
            codec.start()

            muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val bufferInfo = MediaCodec.BufferInfo()
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

            fun drainEncoder(endOfStream: Boolean) {
                if (endOfStream) codec.signalEndOfInputStream()
                var eosRetries = 0
                while (true) {
                    val outIndex = codec.dequeueOutputBuffer(bufferInfo, 10_000L)
                    when {
                        outIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                            if (!endOfStream) break
                            if (++eosRetries > 200) break
                        }
                        outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            if (!muxerStarted) {
                                trackIndex = muxer.addTrack(codec.outputFormat)
                                muxer.start()
                                muxerStarted = true
                            }
                        }
                        outIndex >= 0 -> {
                            val encoded = codec.getOutputBuffer(outIndex)
                            if (encoded != null && (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && bufferInfo.size > 0 && muxerStarted) {
                                encoded.position(bufferInfo.offset)
                                encoded.limit(bufferInfo.offset + bufferInfo.size)
                                val deterministicInfo = MediaCodec.BufferInfo().apply {
                                    set(
                                        bufferInfo.offset,
                                        bufferInfo.size,
                                        writtenSamples * frameDurationUs,
                                        bufferInfo.flags
                                    )
                                }
                                muxer.writeSampleData(trackIndex, encoded, deterministicInfo)
                                writtenSamples++
                            }
                            codec.releaseOutputBuffer(outIndex, false)
                            if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
                        }
                    }
                }
            }

            var submittedFrames = 0
            for (frameFile in frames) {
                val bmp = BitmapFactory.decodeFile(frameFile.absolutePath) ?: continue
                try {
                    repeat(repeatPerFrame) {
                        val canvas = surface.lockCanvas(null)
                        try {
                            canvas.drawColor(Color.parseColor("#06090B"))
                            val fitScale = min(
                                videoW.toFloat() / bmp.width.toFloat(),
                                videoH.toFloat() / bmp.height.toFloat()
                            )
                            val drawW = bmp.width * fitScale
                            val drawH = bmp.height * fitScale
                            val left = (videoW - drawW) / 2f
                            val top = (videoH - drawH) / 2f
                            canvas.drawBitmap(bmp, null, RectF(left, top, left + drawW, top + drawH), paint)
                        } finally {
                            surface.unlockCanvasAndPost(canvas)
                        }
                        submittedFrames++
                        drainEncoder(endOfStream = false)
                        Thread.sleep(20L)
                    }
                } finally {
                    bmp.recycle()
                }
            }

            if (submittedFrames > 0) {
                drainEncoder(endOfStream = true)
            }

            if (muxerStarted) {
                try {
                    muxer?.stop()
                    muxerStarted = false
                } catch (_: Throwable) {
                    return@withContext null
                }
            }

            if (!outputFile.exists() || outputFile.length() == 0L || writtenSamples == 0L) return@withContext null

            EncodedTimelapseResult(
                mp4File = outputFile,
                frameCount = frames.size,
                fps = fps,
                durationSec = writtenSamples.toFloat() / fps.toFloat(),
                width = videoW,
                height = videoH
            )
        } finally {
            if (muxerStarted) {
                runCatching { muxer?.stop() }
            }
            runCatching { muxer?.release() }
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { inputSurface?.release() }
        }
    }

    suspend fun saveMp4ToGallery(context: Context, mp4File: File, title: String): Boolean =
        withContext(Dispatchers.IO) {
            if (!mp4File.exists()) return@withContext false
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val values = ContentValues().apply {
                        put(MediaStore.Video.Media.DISPLAY_NAME, "$title.mp4")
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
                        val target = File(publicDir, "$title.mp4")
                        mp4File.copyTo(target, overwrite = true)
                        target
                    }.getOrElse {
                        val fallbackDir = File(
                            context.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: context.filesDir,
                            "Lookout"
                        ).apply { mkdirs() }
                        val fallback = File(fallbackDir, "$title.mp4")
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
