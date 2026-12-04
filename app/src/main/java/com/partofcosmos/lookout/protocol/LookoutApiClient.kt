package com.partofcosmos.lookout.protocol

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.util.concurrent.TimeUnit

class LookoutApiClient(
    private val baseUrl: String = DEFAULT_BASE_URL,
    private val clientInfo: String = "Lookout Android/0.1.0-alpha (Android)",
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()
) {
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val jpegMediaType = "image/jpeg".toMediaType()

    suspend fun getSession(token: String): SessionInfo = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/api/sessions/$token")
            .header("X-Lookout-Client", clientInfo)
            .get()
            .build()
        executeJson(req) { json ->
            SessionInfo(
                status = SessionLifecycleStatus.fromRaw(json.optString("status")),
                trackedSeconds = json.optInt("trackedSeconds", 0),
                screenshotCount = json.optInt("screenshotCount", 0),
                totalActiveSeconds = json.optInt("totalActiveSeconds", 0),
                videoUrl = json.optString("videoUrl").takeIf { it.isNotBlank() && it != "null" },
                thumbnailUrl = json.optString("thumbnailUrl").takeIf { it.isNotBlank() && it != "null" },
                trackingMode = json.optString("trackingMode").takeIf { it.isNotBlank() && it != "null" }
            )
        }
    }

    suspend fun requestUploadUrl(token: String, capturedAtIso: String): UploadUrlResponse =
        withRetry {
            val encodedTs = URLEncoder.encode(capturedAtIso, StandardCharsets.UTF_8.name())
            val req = Request.Builder()
                .url("${baseUrl.trimEnd('/')}/api/sessions/$token/upload-url?capturedAt=$encodedTs")
                .header("X-Lookout-Client", clientInfo)
                .get()
                .build()
            executeJson(req) { json ->
                UploadUrlResponse(
                    uploadUrl = json.getString("uploadUrl"),
                    screenshotId = json.getString("screenshotId"),
                    nextExpectedAt = json.optString("nextExpectedAt").takeIf { it.isNotBlank() && it != "null" },
                    trackingMode = json.optString("trackingMode").takeIf { it.isNotBlank() && it != "null" }
                )
            }
        }

    suspend fun uploadToR2(presignedUrl: String, jpegBytes: ByteArray) =
        withRetry {
            val req = Request.Builder()
                .url(presignedUrl)
                .put(jpegBytes.toRequestBody(jpegMediaType))
                .build()
            withContext(Dispatchers.IO) {
                http.newCall(req).execute().use { resp ->
                    if (resp.code == 409) throw SessionConflictException("R2 upload rejected (409)")
                    if (!resp.isSuccessful) throw IOException("R2 PUT failed: HTTP ${resp.code}")
                }
            }
        }

    suspend fun confirmScreenshot(
        token: String,
        screenshotId: String,
        width: Int,
        height: Int,
        fileSize: Int,
        isFinal: Boolean = false
    ): ConfirmScreenshotResponse = withRetry {
        val payload = JSONObject().apply {
            put("screenshotId", screenshotId)
            put("width", width)
            put("height", height)
            put("fileSize", fileSize)
            if (isFinal) put("final", true)
        }
        val req = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/api/sessions/$token/screenshots")
            .header("X-Lookout-Client", clientInfo)
            .post(payload.toString().toRequestBody(jsonMediaType))
            .build()
        executeJson(req) { json ->
            ConfirmScreenshotResponse(
                confirmed = json.optBoolean("confirmed", true),
                trackedSeconds = json.optInt("trackedSeconds", 0),
                nextExpectedAt = json.optString("nextExpectedAt").takeIf { it.isNotBlank() && it != "null" }
            )
        }
    }

    suspend fun uploadFrameEndToEnd(
        token: String,
        frame: CapturedFrame,
        isFinal: Boolean = false
    ): ConfirmScreenshotResponse {
        val uploadTarget = requestUploadUrl(token, frame.capturedAtIso)
        uploadToR2(uploadTarget.uploadUrl, frame.jpegBytes)
        return confirmScreenshot(
            token = token,
            screenshotId = uploadTarget.screenshotId,
            width = frame.width,
            height = frame.height,
            fileSize = frame.jpegBytes.size,
            isFinal = isFinal
        )
    }

    suspend fun pauseSession(token: String): SessionInfo = postLifecycle(token, "pause")

    suspend fun resumeSession(token: String): SessionInfo = postLifecycle(token, "resume")

    suspend fun stopSession(token: String): SessionInfo = postLifecycle(token, "stop")

    private suspend fun postLifecycle(token: String, action: String): SessionInfo =
        withContext(Dispatchers.IO) {
            val req = Request.Builder()
                .url("${baseUrl.trimEnd('/')}/api/sessions/$token/$action")
                .header("X-Lookout-Client", clientInfo)
                .post("{}".toRequestBody(jsonMediaType))
                .build()
            executeJson(req) { json ->
                SessionInfo(
                    status = SessionLifecycleStatus.fromRaw(json.optString("status", action)),
                    trackedSeconds = json.optInt("trackedSeconds", 0),
                    screenshotCount = json.optInt("screenshotCount", 0),
                    totalActiveSeconds = json.optInt("totalActiveSeconds", 0),
                    videoUrl = json.optString("videoUrl").takeIf { it.isNotBlank() && it != "null" }
                )
            }
        }

    private suspend fun <T> executeJson(req: Request, parser: (JSONObject) -> T): T =
        withContext(Dispatchers.IO) {
            http.newCall(req).execute().use { resp ->
                val bodyStr = resp.body?.string().orEmpty()
                if (resp.code == 409) {
                    throw SessionConflictException("Session conflict (409): $bodyStr")
                }
                if (!resp.isSuccessful) {
                    throw IOException("HTTP ${resp.code}: $bodyStr")
                }
                val json = if (bodyStr.isBlank()) JSONObject() else JSONObject(bodyStr)
                parser(json)
            }
        }

    private suspend fun <T> withRetry(
        maxAttempts: Int = 3,
        initialBackoffMs: Long = 2_000L,
        block: suspend () -> T
    ): T {
        var attempt = 0
        var backoff = initialBackoffMs
        var lastError: Throwable? = null
        while (attempt < maxAttempts) {
            try {
                return block()
            } catch (e: SessionConflictException) {
                throw e
            } catch (t: Throwable) {
                lastError = t
                attempt++
                if (attempt >= maxAttempts) break
                delay(backoff)
                backoff *= 2
            }
        }
        throw lastError ?: IOException("Unknown upload failure")
    }

    companion object {
        const val DEFAULT_BASE_URL = "https://lookout.hackclub.com"

        fun extractToken(input: String): String? {
            val trimmed = input.trim()
            if (trimmed.isBlank()) return null
            val tokenParamRegex = Regex("[?&]token=([A-Za-z0-9_-]{16,128})")
            tokenParamRegex.find(trimmed)?.let { return it.groupValues[1] }
            if (Regex("^[A-Za-z0-9_-]{16,128}$").matches(trimmed)) return trimmed
            return null
        }

        fun computeDelayMs(nextExpectedAtIso: String?, nowMs: Long = System.currentTimeMillis()): Long {
            if (nextExpectedAtIso.isNullOrBlank()) return 60_000L
            return try {
                val targetMs = Instant.parse(nextExpectedAtIso).toEpochMilli()
                (targetMs - nowMs).coerceAtLeast(0L)
            } catch (_: Exception) {
                60_000L
            }
        }
    }
}
