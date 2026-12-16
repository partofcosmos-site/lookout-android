package com.partofcosmos.lookout.editor

import android.content.Context
import android.media.MediaCodecInfo
import android.net.Uri
import android.opengl.GLES20
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.audio.SpeedProvider
import androidx.media3.common.util.ExperimentalApi
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.Crop
import androidx.media3.effect.FrameDropEffect
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import androidx.media3.effect.ScaleAndRotateTransformation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.InAppMp4Muxer
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

enum class RedactionStyle(val label: String) {
    PIXELATE("Pixelate"),
    SOLID_BLACK("Black Box")
}

data class TimeRangeMs(
    val startMs: Long,
    val endMs: Long
) {
    val durationMs: Long get() = (endMs - startMs).coerceAtLeast(0L)
}

/**
 * Normalized [0..1] top-left origin crop rectangle (matches Compose Canvas coordinates).
 */
data class NormalizedCropRect(
    val left: Float = 0f,
    val top: Float = 0f,
    val right: Float = 1f,
    val bottom: Float = 1f
) {
    val width: Float get() = (right - left).coerceAtLeast(0.05f)
    val height: Float get() = (bottom - top).coerceAtLeast(0.05f)
    val isFullFrame: Boolean
        get() = left <= 0.005f && top <= 0.005f && right >= 0.995f && bottom >= 0.995f

    companion object {
        val FULL = NormalizedCropRect(0f, 0f, 1f, 1f)
    }
}

/**
 * Normalized [0..1] top-left origin redaction box (matches Compose Canvas coordinates).
 * Converted to OpenGL bottom-left UV coordinates inside [TimedRedactionShaderProgram].
 */
data class LocalRedactionBox(
    val id: String,
    val startMs: Long,
    val endMs: Long,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val style: RedactionStyle = RedactionStyle.PIXELATE
) {
    val width: Float get() = (right - left).coerceAtLeast(0.02f)
    val height: Float get() = (bottom - top).coerceAtLeast(0.02f)
}

data class LocalVideoExportResult(
    val outputFile: File,
    val keptDurationMs: Long,
    val fileSizeBytes: Long
)

/**
 * Pure Kotlin + Jetpack Media3 1.11.1 hardware-accelerated video editor engine:
 * - Multi-segment trimming & middle-cut deletion via [EditedMediaItemSequence]
 * - Clockwise [ScaleAndRotateTransformation] applied BEFORE redaction & crop so masks and crops align with the rotated frame
 * - Time-bounded regional mosaic pixelation & solid-black redaction via [GlEffect] + [BaseGlShaderProgram] (highp FP32 on Xclipse/Adreno)
 * - Normalized [Crop] followed by [EvenDimensionGlEffect] so Exynos H.264 never receives odd pixel dimensions
 * - Speed/timelapse adjustment via [EditedMediaItem.Builder.setSpeed] + [FrameDropEffect] (caps 4x/8x exports at 30fps)
 * - Faststart (moov-at-front) H.264 MP4 output via [InAppMp4Muxer]
 * - Automatic retry without trim optimization if a device's hardware decoder/muxer rejects fast-trim keyframe alignment.
 */
object LocalVideoEditorEngine {

    /**
     * Converts a normalized top-left [0..1] crop rectangle into Media3 NDC [left, right, bottom, top] in [-1..1].
     */
    fun toMedia3CropNdc(crop: NormalizedCropRect): FloatArray {
        val l = crop.left.coerceIn(0f, 0.94f)
        val t = crop.top.coerceIn(0f, 0.94f)
        val r = crop.right.coerceIn(l + 0.05f, 1f)
        val b = crop.bottom.coerceIn(t + 0.05f, 1f)
        val leftNdc = (l * 2f - 1f).coerceIn(-1f, 0.9f)
        val rightNdc = (r * 2f - 1f).coerceIn(leftNdc + 0.05f, 1f)
        val topNdc = (1f - t * 2f).coerceIn(-0.9f, 1f)
        val bottomNdc = (1f - b * 2f).coerceIn(-1f, topNdc - 0.05f)
        return floatArrayOf(leftNdc, rightNdc, bottomNdc, topNdc)
    }

    /**
     * Normalizes clockwise UI rotation degrees (0, 90, 180, 270) to Media3 OpenGL counter-clockwise degrees.
     */
    fun toMedia3CcwRotationDegrees(clockwiseDegrees: Int): Float {
        val cw = ((clockwiseDegrees % 360) + 360) % 360
        return ((360 - cw) % 360).toFloat()
    }

    /**
     * Subtracts [cutRanges] from [[trimStartMs], [trimEndMs]] and returns sorted, non-overlapping kept ranges.
     */
    fun computeKeptSegments(
        totalDurationMs: Long,
        trimStartMs: Long = 0L,
        trimEndMs: Long = totalDurationMs,
        cutRanges: List<TimeRangeMs> = emptyList()
    ): List<TimeRangeMs> {
        val safeTotal = totalDurationMs.coerceAtLeast(0L)
        val windowStart = trimStartMs.coerceIn(0L, safeTotal)
        val windowEnd = trimEndMs.coerceIn(windowStart, safeTotal)
        if (windowEnd <= windowStart) return emptyList()

        val mergedCuts = cutRanges
            .map {
                TimeRangeMs(
                    startMs = it.startMs.coerceIn(windowStart, windowEnd),
                    endMs = it.endMs.coerceIn(windowStart, windowEnd)
                )
            }
            .filter { it.endMs > it.startMs }
            .sortedBy { it.startMs }
            .fold(mutableListOf<TimeRangeMs>()) { acc, range ->
                val last = acc.lastOrNull()
                if (last != null && range.startMs <= last.endMs) {
                    acc[acc.lastIndex] = TimeRangeMs(last.startMs, maxOf(last.endMs, range.endMs))
                } else {
                    acc.add(range)
                }
                acc
            }

        val kept = mutableListOf<TimeRangeMs>()
        var cursor = windowStart
        for (cut in mergedCuts) {
            if (cut.startMs > cursor) {
                kept.add(TimeRangeMs(cursor, cut.startMs))
            }
            cursor = maxOf(cursor, cut.endMs)
        }
        if (cursor < windowEnd) {
            kept.add(TimeRangeMs(cursor, windowEnd))
        }
        return kept
    }

    @OptIn(UnstableApi::class)
    suspend fun exportEditedVideo(
        context: Context,
        inputUri: Uri,
        outputFile: File,
        totalDurationMs: Long,
        trimStartMs: Long,
        trimEndMs: Long,
        cutRanges: List<TimeRangeMs>,
        redactions: List<LocalRedactionBox>,
        speedMultiplier: Float = 1.0f,
        crop: NormalizedCropRect = NormalizedCropRect.FULL,
        rotationDegrees: Int = 0,
        onProgress: (Int) -> Unit = {}
    ): LocalVideoExportResult {
        val keptSegments = computeKeptSegments(totalDurationMs, trimStartMs, trimEndMs, cutRanges)
        require(keptSegments.isNotEmpty()) { "Cuts remove the entire video. Keep at least one segment." }

        val safeSpeed = speedMultiplier.coerceIn(0.25f, 16f)
        val normRotation = ((rotationDegrees % 360) + 360) % 360
        val hasEffects = redactions.isNotEmpty() || safeSpeed != 1.0f || !crop.isFullFrame || normRotation != 0
        val isSingleClipTrimOnly = keptSegments.size == 1 && !hasEffects

        return try {
            runTransformerExport(
                context = context,
                inputUri = inputUri,
                outputFile = outputFile,
                keptSegments = keptSegments,
                redactions = redactions,
                safeSpeed = safeSpeed,
                crop = crop,
                normRotation = normRotation,
                enableTrimOptimization = isSingleClipTrimOnly,
                onProgress = onProgress
            )
        } catch (err: Exception) {
            if (err is CancellationException || !isSingleClipTrimOnly) throw err
            // Samsung/Exynos fallback: retry with full clean transcode when fast-trim fails
            runTransformerExport(
                context = context,
                inputUri = inputUri,
                outputFile = outputFile,
                keptSegments = keptSegments,
                redactions = redactions,
                safeSpeed = safeSpeed,
                crop = crop,
                normRotation = normRotation,
                enableTrimOptimization = false,
                onProgress = onProgress
            )
        }
    }

    @OptIn(UnstableApi::class, ExperimentalApi::class)
    private suspend fun runTransformerExport(
        context: Context,
        inputUri: Uri,
        outputFile: File,
        keptSegments: List<TimeRangeMs>,
        redactions: List<LocalRedactionBox>,
        safeSpeed: Float,
        crop: NormalizedCropRect,
        normRotation: Int,
        enableTrimOptimization: Boolean,
        onProgress: (Int) -> Unit
    ): LocalVideoExportResult {
        val keptDurationMs = (keptSegments.sumOf { it.durationMs } / safeSpeed).toLong().coerceAtLeast(100L)

        outputFile.parentFile?.mkdirs()
        if (outputFile.exists()) outputFile.delete()

        val editedItems = keptSegments.map { seg ->
            val clippedMediaItem = MediaItem.Builder()
                .setUri(inputUri)
                .setClippingConfiguration(
                    MediaItem.ClippingConfiguration.Builder()
                        .setStartPositionMs(seg.startMs)
                        .setEndPositionMs(seg.endMs)
                        .build()
                )
                .build()

            // Media3 passes item-local PTS starting at 0 for each clipped EditedMediaItem
            val segBoxes = redactions.mapNotNull { box ->
                val overlapStart = maxOf(box.startMs, seg.startMs)
                val overlapEnd = minOf(box.endMs, seg.endMs)
                if (overlapEnd <= overlapStart) null
                else {
                    val localStartMs = ((overlapStart - seg.startMs) / safeSpeed).toLong()
                    val localEndMs = maxOf(
                        localStartMs + 33L,
                        ((overlapEnd - seg.startMs) / safeSpeed).toLong()
                    )
                    box.copy(startMs = localStartMs, endMs = localEndMs)
                }
            }

            val builder = EditedMediaItem.Builder(clippedMediaItem)
                .setRemoveAudio(true)

            if (safeSpeed != 1.0f) {
                val speedProvider = object : SpeedProvider {
                    override fun getSpeed(presentationTimeUs: Long): Float = safeSpeed
                    override fun getNextSpeedChangeTimeUs(timeUs: Long): Long = C.TIME_UNSET
                }
                builder.setSpeed(speedProvider)
            }

            // Apply rotation FIRST so masks and crop rects (drawn in rotated preview space) align 1:1
            val videoEffects = mutableListOf<Effect>()
            if (safeSpeed > 1.0f) {
                // Cap accelerated video frame rate at 30fps so 4x/8x exports don't overload Exynos H.264
                videoEffects.add(FrameDropEffect.createDefaultFrameDropEffect(30f))
            }
            if (normRotation != 0) {
                videoEffects.add(
                    ScaleAndRotateTransformation.Builder()
                        .setRotationDegrees(toMedia3CcwRotationDegrees(normRotation))
                        .build()
                )
            }
            if (segBoxes.isNotEmpty()) {
                videoEffects.add(TimedRedactionGlEffect(segBoxes))
            }
            if (!crop.isFullFrame) {
                val ndc = toMedia3CropNdc(crop)
                videoEffects.add(Crop(ndc[0], ndc[1], ndc[2], ndc[3]))
                // Safeguard: ensure even pixel dimensions after arbitrary Crop for Exynos H.264 compatibility
                videoEffects.add(EvenDimensionGlEffect())
            }
            if (videoEffects.isNotEmpty()) {
                builder.setEffects(Effects(emptyList(), videoEffects))
            }

            builder.build()
        }

        val sequence = EditedMediaItemSequence.withVideoFrom(editedItems)
        val composition = Composition.Builder(sequence)
            .setHdrMode(Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL)
            .build()

        return suspendCancellableCoroutine { cont ->
            val mainHandler = Handler(Looper.getMainLooper())
            val progressHolder = ProgressHolder()
            var transformerRef: Transformer? = null
            val finished = AtomicBoolean(false)

            val pollRunnable = object : Runnable {
                override fun run() {
                    if (finished.get()) return
                    val t = transformerRef ?: return
                    when (t.getProgress(progressHolder)) {
                        Transformer.PROGRESS_STATE_AVAILABLE -> {
                            onProgress(progressHolder.progress.coerceIn(0, 99))
                            mainHandler.postDelayed(this, 200L)
                        }
                        Transformer.PROGRESS_STATE_WAITING_FOR_AVAILABILITY -> {
                            mainHandler.postDelayed(this, 200L)
                        }
                        else -> Unit
                    }
                }
            }

            val listener = object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    if (!finished.compareAndSet(false, true)) return
                    mainHandler.removeCallbacks(pollRunnable)
                    runCatching { transformerRef?.removeAllListeners() }
                    transformerRef = null
                    onProgress(100)
                    cont.resume(
                        LocalVideoExportResult(
                            outputFile = outputFile,
                            keptDurationMs = keptDurationMs,
                            fileSizeBytes = outputFile.length()
                        )
                    )
                }

                override fun onError(
                    composition: Composition,
                    exportResult: ExportResult,
                    exportException: ExportException
                ) {
                    if (!finished.compareAndSet(false, true)) return
                    mainHandler.removeCallbacks(pollRunnable)
                    runCatching { transformerRef?.removeAllListeners() }
                    transformerRef = null
                    if (outputFile.exists()) outputFile.delete()
                    cont.resumeWithException(exportException)
                }
            }

            mainHandler.post {
                if (finished.get()) return@post
                try {
                    val encoderSettings = VideoEncoderSettings.Builder()
                        .setBitrateMode(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
                        .setRepeatPreviousFrameIntervalUs(100_000L)
                        .build()

                    val encoderFactory = DefaultEncoderFactory.Builder(context.applicationContext)
                        .setRequestedVideoEncoderSettings(encoderSettings)
                        .setEnableFallback(true)
                        .setEnableCodecDbLite(true)
                        .build()

                    val muxerFactory = InAppMp4Muxer.Factory()
                        .setAttemptStreamableOutputEnabled(true)

                    val transformer = Transformer.Builder(context.applicationContext)
                        .setLooper(Looper.getMainLooper())
                        .setVideoMimeType(MimeTypes.VIDEO_H264)
                        .setEncoderFactory(encoderFactory)
                        .setMuxerFactory(muxerFactory)
                        .setMaxDelayBetweenMuxerSamplesMs(30_000L)
                        .experimentalSetMaxFramesInEncoder(4)
                        .apply {
                            if (enableTrimOptimization) {
                                experimentalSetTrimOptimizationEnabled(true)
                            }
                        }
                        .addListener(listener)
                        .build()

                    transformerRef = transformer
                    transformer.start(composition, outputFile.absolutePath)
                    mainHandler.postDelayed(pollRunnable, 200L)
                } catch (t: Throwable) {
                    if (finished.compareAndSet(false, true)) {
                        mainHandler.removeCallbacks(pollRunnable)
                        runCatching { transformerRef?.removeAllListeners() }
                        transformerRef = null
                        if (outputFile.exists()) outputFile.delete()
                        cont.resumeWithException(t)
                    }
                }
            }

            cont.invokeOnCancellation {
                finished.set(true)
                mainHandler.post {
                    mainHandler.removeCallbacks(pollRunnable)
                    runCatching {
                        transformerRef?.removeAllListeners()
                        transformerRef?.cancel()
                    }
                    transformerRef = null
                    if (outputFile.exists()) outputFile.delete()
                }
            }
        }
    }
}

/**
 * Guarantees even pixel dimensions (>= 16px) after arbitrary [Crop] effects so
 * Samsung Exynos H.264 hardware encoders never receive odd width/height frames.
 */
@OptIn(UnstableApi::class)
private class EvenDimensionGlEffect : GlEffect {
    override fun isNoOp(inputWidth: Int, inputHeight: Int): Boolean =
        inputWidth >= 16 && inputHeight >= 16 && (inputWidth % 2 == 0) && (inputHeight % 2 == 0)

    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram =
        EvenDimensionShaderProgram(useHdr)
}

@OptIn(UnstableApi::class)
private class EvenDimensionShaderProgram(
    useHdr: Boolean
) : BaseGlShaderProgram(useHdr, /* texturePoolCapacity = */ 1) {

    private val glProgram = GlProgram(VERTEX_SHADER, FRAGMENT_SHADER).apply {
        setBufferAttribute(
            "aFramePosition",
            GlUtil.getNormalizedCoordinateBounds(),
            GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE
        )
    }

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        val evenW = (inputWidth and 1.inv()).coerceAtLeast(16)
        val evenH = (inputHeight and 1.inv()).coerceAtLeast(16)
        return Size(evenW, evenH)
    }

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        GLES20.glDisable(GLES20.GL_BLEND)
        glProgram.use()
        glProgram.setSamplerTexIdUniform("uTexSampler", inputTexId, 0)
        glProgram.bindAttributesAndUniforms()
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    override fun release() {
        super.release()
        glProgram.delete()
    }

    companion object {
        private const val VERTEX_SHADER = """
            attribute vec4 aFramePosition;
            varying vec2 vTexSamplingCoord;
            void main() {
                gl_Position = aFramePosition;
                vTexSamplingCoord = aFramePosition.xy * 0.5 + 0.5;
            }
        """

        private const val FRAGMENT_SHADER = """
            precision highp float;
            uniform sampler2D uTexSampler;
            varying vec2 vTexSamplingCoord;
            void main() {
                gl_FragColor = texture2D(uTexSampler, vTexSamplingCoord);
            }
        """
    }
}

@OptIn(UnstableApi::class)
private class TimedRedactionGlEffect(
    private val boxes: List<LocalRedactionBox>
) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram =
        TimedRedactionShaderProgram(useHdr, boxes)
}

@OptIn(UnstableApi::class)
private class TimedRedactionShaderProgram(
    useHdr: Boolean,
    private val boxes: List<LocalRedactionBox>
) : BaseGlShaderProgram(useHdr, /* texturePoolCapacity = */ 1) {

    private var frameWidth = 1
    private var frameHeight = 1

    // Reusable per-frame buffers (zero heap allocation inside drawFrame)
    private val rectData = FloatArray(MAX_BOXES * 4)
    private val styleData = FloatArray(MAX_BOXES)
    private val resolutionBuf = FloatArray(2)
    private val currentProgramBuf = IntArray(1)

    private var uBoxesLoc = -1
    private var uStylesLoc = -1
    private var uniformsResolved = false

    private val glProgram = GlProgram(VERTEX_SHADER, FRAGMENT_SHADER).apply {
        setBufferAttribute(
            "aFramePosition",
            GlUtil.getNormalizedCoordinateBounds(),
            GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE
        )
        val identity = GlUtil.create4x4IdentityMatrix()
        setFloatsUniform("uTransformationMatrix", identity)
        setFloatsUniform("uTexTransformationMatrix", identity)
    }

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        frameWidth = inputWidth.coerceAtLeast(1)
        frameHeight = inputHeight.coerceAtLeast(1)
        resolutionBuf[0] = frameWidth.toFloat()
        resolutionBuf[1] = frameHeight.toFloat()
        return Size(frameWidth, frameHeight)
    }

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        val timeMs = presentationTimeUs / 1000L
        var activeCount = 0
        for (i in boxes.indices) {
            val box = boxes[i]
            if (timeMs in box.startMs..box.endMs) {
                val base = activeCount * 4
                // Flip Y from Compose top-left [0..1] to OpenGL UV bottom-left [0..1]
                rectData[base] = box.left.coerceIn(0f, 1f)
                rectData[base + 1] = (1f - box.bottom).coerceIn(0f, 1f)
                rectData[base + 2] = box.right.coerceIn(0f, 1f)
                rectData[base + 3] = (1f - box.top).coerceIn(0f, 1f)
                styleData[activeCount] = if (box.style == RedactionStyle.SOLID_BLACK) 1f else 0f
                activeCount++
                if (activeCount >= MAX_BOXES) break
            }
        }

        val pixelSize = (minOf(frameWidth, frameHeight) / 40f).coerceIn(10f, 48f)

        GLES20.glDisable(GLES20.GL_BLEND)
        glProgram.use()
        glProgram.setSamplerTexIdUniform("uTexSampler", inputTexId, 0)
        glProgram.setIntUniform("uBoxCount", activeCount)
        glProgram.setFloatsUniform("uResolution", resolutionBuf)
        glProgram.setFloatUniform("uPixelSize", pixelSize)
        glProgram.bindAttributesAndUniforms()

        // Upload vec4[16] and float[16] directly via GLES20 (Media3 GlProgram caps float uniforms at 16 floats / count=1)
        if (!uniformsResolved) {
            GLES20.glGetIntegerv(GLES20.GL_CURRENT_PROGRAM, currentProgramBuf, 0)
            val progId = currentProgramBuf[0]
            if (progId != 0) {
                uBoxesLoc = GLES20.glGetUniformLocation(progId, "uBoxes[0]")
                if (uBoxesLoc < 0) uBoxesLoc = GLES20.glGetUniformLocation(progId, "uBoxes")
                uStylesLoc = GLES20.glGetUniformLocation(progId, "uStyles[0]")
                if (uStylesLoc < 0) uStylesLoc = GLES20.glGetUniformLocation(progId, "uStyles")
                uniformsResolved = true
            }
        }
        if (activeCount > 0) {
            if (uBoxesLoc >= 0) GLES20.glUniform4fv(uBoxesLoc, activeCount, rectData, 0)
            if (uStylesLoc >= 0) GLES20.glUniform1fv(uStylesLoc, activeCount, styleData, 0)
        }

        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    override fun release() {
        super.release()
        glProgram.delete()
    }

    companion object {
        private const val MAX_BOXES = 16

        private const val VERTEX_SHADER = """
            attribute vec4 aFramePosition;
            uniform mat4 uTransformationMatrix;
            uniform mat4 uTexTransformationMatrix;
            varying vec2 vTexSamplingCoord;
            void main() {
                gl_Position = uTransformationMatrix * aFramePosition;
                vec4 texCoord = vec4(aFramePosition.x * 0.5 + 0.5, aFramePosition.y * 0.5 + 0.5, 0.0, 1.0);
                vTexSamplingCoord = (uTexTransformationMatrix * texCoord).xy;
            }
        """

        private const val FRAGMENT_SHADER = """
            precision highp float;
            uniform sampler2D uTexSampler;
            uniform int uBoxCount;
            uniform vec4 uBoxes[16];
            uniform float uStyles[16];
            uniform vec2 uResolution;
            uniform float uPixelSize;
            varying vec2 vTexSamplingCoord;
            void main() {
                vec2 uv = vTexSamplingCoord;
                for (int i = 0; i < 16; i++) {
                    if (i >= uBoxCount) break;
                    vec4 b = uBoxes[i];
                    if (uv.x >= b.x && uv.x <= b.z && uv.y >= b.y && uv.y <= b.w) {
                        if (uStyles[i] > 0.5) {
                            gl_FragColor = vec4(0.0, 0.0, 0.0, 1.0);
                            return;
                        }
                        vec2 stepUv = vec2(uPixelSize) / uResolution;
                        uv = (floor(uv / stepUv) + 0.5) * stepUv;
                        uv = clamp(uv, b.xy, b.zw);
                        break;
                    }
                }
                gl_FragColor = texture2D(uTexSampler, uv);
            }
        """
    }
}
