package com.partofcosmos.lookout.protocol

enum class CaptureMode {
    SCREEN,
    CAMERA
}

enum class SessionLifecycleStatus(val raw: String) {
    IDLE("idle"),
    PENDING("pending"),
    ACTIVE("active"),
    PAUSED("paused"),
    STOPPED("stopped"),
    COMPILING("compiling"),
    COMPLETE("complete"),
    FAILED("failed");

    companion object {
        fun fromRaw(raw: String?): SessionLifecycleStatus {
            return entries.firstOrNull { it.raw.equals(raw, ignoreCase = true) } ?: IDLE
        }
    }
}

data class SessionInfo(
    val status: SessionLifecycleStatus,
    val trackedSeconds: Int,
    val screenshotCount: Int,
    val totalActiveSeconds: Int = 0,
    val videoUrl: String? = null,
    val thumbnailUrl: String? = null,
    val trackingMode: String? = null,
    val redirectUrl: String? = null,
    val panelUrl: String? = null,
    val clips: Boolean = false,
    val frameIntervalMs: Long = 10_000L,
    val editHoldUntil: String? = null
)

data class UploadUrlResponse(
    val uploadUrl: String,
    val screenshotId: String,
    val nextExpectedAt: String?,
    val trackingMode: String?,
    val format: String? = null,
    val serverTime: String? = null,
    val frameIntervalMs: Long? = null
)

data class ConfirmScreenshotResponse(
    val confirmed: Boolean,
    val trackedSeconds: Int,
    val nextExpectedAt: String?,
    val serverTime: String? = null
)

data class CapturedFrame(
    val jpegBytes: ByteArray,
    val width: Int,
    val height: Int,
    val capturedAtIso: String
)

data class EncodedClip(
    val mp4Bytes: ByteArray,
    val width: Int,
    val height: Int,
    val frameCount: Int,
    val capturedAtIso: String
)

// Official hackclub/lookout pre-publication editor models (GET /units, POST /editing, PUT /cuts, POST /compile)

data class VideoUnit(
    val capturedAt: String,
    val screenshotId: String,
    val frameCount: Int = 1
)

data class CutInterval(
    val start: String,
    val end: String
)

data class MaskRegion(
    val id: String,
    val start: String,
    val end: String,
    val startSec: Double,
    val endSec: Double,
    val x: Double,
    val y: Double,
    val width: Double,
    val height: Double
)

data class SessionUnitsResponse(
    val units: List<VideoUnit>,
    val cuts: List<CutInterval>,
    val masks: List<MaskRegion>,
    val editable: Boolean,
    val editableReason: String? = null,
    val editHoldUntil: String? = null,
    val expectedUnits: Int = 0,
    val originalVideoUrl: String? = null,
    val recompilesRemaining: Int = 0
)

data class EditHeartbeatResponse(
    val editHoldUntil: String? = null,
    val held: Boolean = false
)

data class PutCutsResponse(
    val cuts: List<CutInterval>,
    val masks: List<MaskRegion>,
    val unitsTotal: Int,
    val unitsCut: Int,
    val trackedSeconds: Int,
    val uncutTrackedSeconds: Int
)

data class CompileSessionResponse(
    val status: SessionLifecycleStatus,
    val instant: Boolean,
    val recompilesRemaining: Int,
    val redirectUrl: String? = null,
    val panelUrl: String? = null,
    val panelResolved: Boolean = false
)

class SessionConflictException(message: String) : Exception(message)
