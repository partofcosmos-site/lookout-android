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
    val frameIntervalMs: Long = 10_000L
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

class SessionConflictException(message: String) : Exception(message)
