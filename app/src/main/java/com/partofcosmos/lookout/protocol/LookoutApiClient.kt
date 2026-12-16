package com.partofcosmos.lookout.protocol

import com.partofcosmos.lookout.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import okhttp3.ConnectionPool
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.util.concurrent.TimeUnit

class HttpStatusException(val code: Int, message: String) : IOException(message)

class LookoutApiClient(
    private val baseUrl: String = DEFAULT_BASE_URL,
    private val clientInfo: String = DEFAULT_CLIENT_INFO,
    val clockOffset: ClockOffset = ClockOffset(),
    private val http: OkHttpClient = sharedHttpClient
) {
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val jpegMediaType = "image/jpeg".toMediaType()
    private val mp4MediaType = "video/mp4".toMediaType()

    suspend fun getSession(token: String): SessionInfo = withRetry(maxAttempts = 2) {
        val req = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/api/sessions/$token")
            .header("X-Lookout-Client", clientInfo)
            .get()
            .build()
        executeJson(req) { json -> parseSessionInfo(json) }
    }

    suspend fun getSessionStatus(token: String): SessionInfo = withRetry(maxAttempts = 2) {
        val req = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/api/sessions/$token/status")
            .header("X-Lookout-Client", clientInfo)
            .get()
            .build()
        executeJson(req) { json -> parseSessionInfo(json) }
    }

    suspend fun getVideoUrl(token: String): String? = withRetry(maxAttempts = 2) {
        val req = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/api/sessions/$token/video")
            .header("X-Lookout-Client", clientInfo)
            .get()
            .build()
        executeJson(req) { json ->
            optCleanString(json, "videoUrl") ?: optCleanString(json, "url")
        }
    }

    suspend fun requestUploadUrl(
        token: String,
        capturedAtIso: String,
        format: String? = null
    ): UploadUrlResponse = withRetry {
        val encodedTs = URLEncoder.encode(capturedAtIso, StandardCharsets.UTF_8.name())
        val encodedClient = URLEncoder.encode(clientInfo, StandardCharsets.UTF_8.name())
        val formatQuery = if (!format.isNullOrBlank()) "&format=${URLEncoder.encode(format, StandardCharsets.UTF_8.name())}" else ""
        val req = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/api/sessions/$token/upload-url?capturedAt=$encodedTs&clientInfo=$encodedClient$formatQuery")
            .header("X-Lookout-Client", clientInfo)
            .get()
            .build()
        val sentMs = System.currentTimeMillis()
        executeJson(req, sentMs) { json ->
            val serverTime = optCleanString(json, "serverTime")
            clockOffset.observeIso(serverTime, sentMs, System.currentTimeMillis())
            UploadUrlResponse(
                uploadUrl = json.getString("uploadUrl"),
                screenshotId = json.getString("screenshotId"),
                nextExpectedAt = optCleanString(json, "nextExpectedAt"),
                trackingMode = optCleanString(json, "trackingMode"),
                format = optCleanString(json, "format"),
                serverTime = serverTime,
                frameIntervalMs = if (json.has("frameIntervalMs") && !json.isNull("frameIntervalMs")) {
                    json.optLong("frameIntervalMs", 10_000L).coerceIn(500L, 30_000L)
                } else null
            )
        }
    }

    suspend fun uploadToR2(
        presignedUrl: String,
        bytes: ByteArray,
        contentType: MediaType = jpegMediaType
    ) = withRetry {
        val req = Request.Builder()
            .url(presignedUrl)
            .put(bytes.toRequestBody(contentType))
            .build()
        withContext(Dispatchers.IO) {
            http.newCall(req).awaitResponse().use { resp ->
                val errBody = if (!resp.isSuccessful) resp.body?.string()?.take(200).orEmpty() else ""
                if (resp.code == 409) throw SessionConflictException("R2 upload rejected (409)")
                if (!resp.isSuccessful) {
                    throw HttpStatusException(resp.code, "R2 PUT failed: HTTP ${resp.code} $errBody".trim())
                }
            }
        }
    }

    suspend fun confirmScreenshot(
        token: String,
        screenshotId: String,
        width: Int,
        height: Int,
        fileSize: Int,
        isFinal: Boolean = false,
        frameCount: Int? = null
    ): ConfirmScreenshotResponse = withRetry {
        // Fastify enforces additionalProperties: false; NEVER send `format` in confirm body.
        val payload = JSONObject().apply {
            put("screenshotId", screenshotId)
            put("width", width)
            put("height", height)
            put("fileSize", fileSize)
            if (frameCount != null && frameCount >= 1) put("frameCount", frameCount.coerceAtMost(600))
            if (isFinal) put("final", true)
        }
        val req = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/api/sessions/$token/screenshots")
            .header("X-Lookout-Client", clientInfo)
            .post(payload.toString().toRequestBody(jsonMediaType))
            .build()
        val sentMs = System.currentTimeMillis()
        executeJson(req, sentMs) { json ->
            val serverTime = optCleanString(json, "serverTime")
            clockOffset.observeIso(serverTime, sentMs, System.currentTimeMillis())
            ConfirmScreenshotResponse(
                confirmed = json.optBoolean("confirmed", true),
                trackedSeconds = json.optInt("trackedSeconds", 0),
                nextExpectedAt = optCleanString(json, "nextExpectedAt"),
                serverTime = serverTime
            )
        }
    }

    suspend fun uploadFrameEndToEnd(
        token: String,
        frame: CapturedFrame,
        isFinal: Boolean = false
    ): ConfirmScreenshotResponse {
        val uploadTarget = requestUploadUrl(token, frame.capturedAtIso, format = null)
        uploadToR2(uploadTarget.uploadUrl, frame.jpegBytes, jpegMediaType)
        return confirmScreenshot(
            token = token,
            screenshotId = uploadTarget.screenshotId,
            width = frame.width,
            height = frame.height,
            fileSize = frame.jpegBytes.size,
            isFinal = isFinal,
            frameCount = null
        )
    }

    /**
     * Official Lookout Clips Mode pipeline (`format=mp4`, `Content-Type: video/mp4`, `frameCount` on confirm).
     * If the server downgrades the granted format to `jpeg`, throws so caller cleanly falls back to JPEG.
     */
    suspend fun uploadClipEndToEnd(
        token: String,
        clip: EncodedClip,
        isFinal: Boolean = false
    ): ConfirmScreenshotResponse {
        val uploadTarget = requestUploadUrl(token, clip.capturedAtIso, format = "mp4")
        val grantedFormat = uploadTarget.format ?: "jpeg"
        if (!grantedFormat.equals("mp4", ignoreCase = true)) {
            throw HttpStatusException(415, "Server granted $grantedFormat instead of mp4")
        }
        uploadToR2(uploadTarget.uploadUrl, clip.mp4Bytes, mp4MediaType)
        return confirmScreenshot(
            token = token,
            screenshotId = uploadTarget.screenshotId,
            width = clip.width,
            height = clip.height,
            fileSize = clip.mp4Bytes.size,
            isFinal = isFinal,
            frameCount = clip.frameCount
        )
    }

    suspend fun uploadClipWithJpegFallback(
        token: String,
        clip: EncodedClip?,
        fallbackFrame: CapturedFrame,
        isFinal: Boolean = false
    ): Pair<ConfirmScreenshotResponse, Boolean> {
        if (clip != null && clip.mp4Bytes.isNotEmpty() && clip.mp4Bytes.size <= MAX_CLIP_BYTES) {
            try {
                return uploadClipEndToEnd(token, clip, isFinal) to true
            } catch (e: CancellationException) {
                throw e
            } catch (e: SessionConflictException) {
                throw e
            } catch (e: HttpStatusException) {
                if (e.code == 401 || e.code == 403 || e.code == 404) throw e
                // Fall back seamlessly to legacy single-JPEG upload so the minute is never lost
            } catch (_: Exception) {
                // Fall back seamlessly to legacy single-JPEG upload so the minute is never lost
            }
        }
        return uploadFrameEndToEnd(token, fallbackFrame, isFinal) to false
    }

    suspend fun pauseSession(token: String): SessionInfo = postLifecycle(token, "pause")

    suspend fun resumeSession(token: String): SessionInfo = postLifecycle(token, "resume")

    /**
     * Stops a recording session. When [edit] is true, opens Lookout's 120s lease-backed
     * pre-publication edit hold (`{"edit": true}`) so cuts and pixelation masks can be applied
     * before final compilation.
     */
    suspend fun stopSession(token: String, edit: Boolean = false): SessionInfo =
        withRetry(maxAttempts = 2) {
            val bodyJson = if (edit) """{"edit":true}""" else "{}"
            val req = Request.Builder()
                .url("${baseUrl.trimEnd('/')}/api/sessions/$token/stop")
                .header("X-Lookout-Client", clientInfo)
                .post(bodyJson.toRequestBody(jsonMediaType))
                .build()
            executeJson(req) { json -> parseSessionInfo(json, defaultStatus = "stopped") }
        }

    // --- Official hackclub/lookout Pre-Publication Video Editor API ---

    suspend fun getSessionUnits(token: String): SessionUnitsResponse = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/api/sessions/$token/units")
            .header("X-Lookout-Client", clientInfo)
            .get()
            .build()
        executeJson(req) { json ->
            SessionUnitsResponse(
                units = parseUnits(json.optJSONArray("units")),
                cuts = parseCuts(json.optJSONArray("cuts")),
                masks = parseMasks(json.optJSONArray("masks")),
                editable = json.optBoolean("editable", false),
                editableReason = optCleanString(json, "editableReason"),
                editHoldUntil = optCleanString(json, "editHoldUntil"),
                expectedUnits = json.optInt("expectedUnits", 0),
                originalVideoUrl = optCleanString(json, "originalVideoUrl"),
                recompilesRemaining = json.optInt("recompilesRemaining", 0)
            )
        }
    }

    suspend fun renewEditHold(token: String): EditHeartbeatResponse = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/api/sessions/$token/editing")
            .header("X-Lookout-Client", clientInfo)
            .post("{}".toRequestBody(jsonMediaType))
            .build()
        executeJson(req) { json ->
            EditHeartbeatResponse(
                editHoldUntil = optCleanString(json, "editHoldUntil"),
                held = json.optBoolean("held", false)
            )
        }
    }

    suspend fun putSessionEdits(
        token: String,
        cuts: List<CutInterval>,
        masks: List<MaskRegion>
    ): PutCutsResponse = withContext(Dispatchers.IO) {
        val cutsArr = JSONArray().apply {
            cuts.forEach { c ->
                put(JSONObject().apply {
                    put("start", c.start)
                    put("end", c.end)
                })
            }
        }
        val masksArr = JSONArray().apply {
            masks.forEach { m ->
                put(JSONObject().apply {
                    put("id", m.id)
                    put("start", m.start)
                    put("end", m.end)
                    put("startSec", m.startSec)
                    put("endSec", m.endSec)
                    put("x", m.x)
                    put("y", m.y)
                    put("width", m.width)
                    put("height", m.height)
                })
            }
        }
        val payload = JSONObject().apply {
            put("cuts", cutsArr)
            put("masks", masksArr)
        }
        val req = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/api/sessions/$token/cuts")
            .header("X-Lookout-Client", clientInfo)
            .put(payload.toString().toRequestBody(jsonMediaType))
            .build()
        executeJson(req) { json ->
            PutCutsResponse(
                cuts = parseCuts(json.optJSONArray("cuts")),
                masks = parseMasks(json.optJSONArray("masks")),
                unitsTotal = json.optInt("unitsTotal", 0),
                unitsCut = json.optInt("unitsCut", 0),
                trackedSeconds = json.optInt("trackedSeconds", 0),
                uncutTrackedSeconds = json.optInt("uncutTrackedSeconds", 0)
            )
        }
    }

    suspend fun compileSession(token: String): CompileSessionResponse = withRetry(maxAttempts = 2) {
        val req = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/api/sessions/$token/compile")
            .header("X-Lookout-Client", clientInfo)
            .post("{}".toRequestBody(jsonMediaType))
            .build()
        executeJson(req) { json ->
            CompileSessionResponse(
                status = SessionLifecycleStatus.fromRaw(json.optString("status", "compiling")),
                instant = json.optBoolean("instant", false),
                recompilesRemaining = json.optInt("recompilesRemaining", 0),
                redirectUrl = optCleanString(json, "redirectUrl"),
                panelUrl = optCleanString(json, "panelUrl"),
                panelResolved = json.optBoolean("panelResolved", false)
            )
        }
    }

    private fun parseUnits(arr: JSONArray?): List<VideoUnit> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val capturedAt = optCleanString(o, "capturedAt").orEmpty()
                val screenshotId = optCleanString(o, "screenshotId").orEmpty()
                if (capturedAt.isNotBlank()) {
                    add(VideoUnit(capturedAt = capturedAt, screenshotId = screenshotId, frameCount = o.optInt("frameCount", 1)))
                }
            }
        }
    }

    private fun parseCuts(arr: JSONArray?): List<CutInterval> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val start = optCleanString(o, "start").orEmpty()
                val end = optCleanString(o, "end").orEmpty()
                if (start.isNotBlank() && end.isNotBlank()) {
                    add(CutInterval(start = start, end = end))
                }
            }
        }
    }

    private fun parseMasks(arr: JSONArray?): List<MaskRegion> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = optCleanString(o, "id") ?: "mask-$i"
                add(
                    MaskRegion(
                        id = id,
                        start = optCleanString(o, "start").orEmpty(),
                        end = optCleanString(o, "end").orEmpty(),
                        startSec = o.optDouble("startSec", 0.0),
                        endSec = o.optDouble("endSec", 0.0),
                        x = o.optDouble("x", 0.0),
                        y = o.optDouble("y", 0.0),
                        width = o.optDouble("width", 0.0),
                        height = o.optDouble("height", 0.0)
                    )
                )
            }
        }
    }

    private suspend fun postLifecycle(token: String, action: String): SessionInfo =
        withContext(Dispatchers.IO) {
            val req = Request.Builder()
                .url("${baseUrl.trimEnd('/')}/api/sessions/$token/$action")
                .header("X-Lookout-Client", clientInfo)
                .post("{}".toRequestBody(jsonMediaType))
                .build()
            executeJson(req) { json -> parseSessionInfo(json, defaultStatus = action) }
        }

    private fun parseSessionInfo(json: JSONObject, defaultStatus: String = "idle"): SessionInfo {
        return SessionInfo(
            status = SessionLifecycleStatus.fromRaw(optCleanString(json, "status") ?: defaultStatus),
            trackedSeconds = json.optInt("trackedSeconds", 0),
            screenshotCount = json.optInt("screenshotCount", 0),
            totalActiveSeconds = json.optInt("totalActiveSeconds", 0),
            videoUrl = optCleanString(json, "videoUrl"),
            thumbnailUrl = optCleanString(json, "thumbnailUrl"),
            trackingMode = optCleanString(json, "trackingMode"),
            redirectUrl = optCleanString(json, "redirectUrl"),
            panelUrl = optCleanString(json, "panelUrl"),
            clips = json.optBoolean("clips", false),
            frameIntervalMs = json.optLong("frameIntervalMs", 10_000L).coerceIn(500L, 30_000L),
            editHoldUntil = optCleanString(json, "editHoldUntil")
        )
    }

    private fun optCleanString(json: JSONObject, key: String): String? {
        if (json.isNull(key)) return null
        val raw = json.opt(key)
        if (raw == null || raw === JSONObject.NULL) return null
        val s = raw.toString().trim()
        return s.takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
    }

    private fun extractErrorDetail(bodyStr: String): String? {
        val trimmed = bodyStr.trim()
        if (trimmed.isEmpty()) return null
        val fromJson = runCatching {
            val j = JSONObject(trimmed)
            listOf("error", "message", "detail")
                .mapNotNull { optCleanString(j, it) }
                .firstOrNull()
        }.getOrNull()
        if (!fromJson.isNullOrBlank()) return fromJson
        // Avoid dumping raw HTML pages into UI errors
        if (trimmed.startsWith("<", ignoreCase = true)) return null
        return trimmed.take(160)
    }

    private suspend fun Call.awaitResponse(): Response = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { runCatching { cancel() } }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) cont.resumeWithException(e)
            }
            override fun onResponse(call: Call, response: Response) {
                if (cont.isActive) {
                    cont.resume(response)
                } else {
                    runCatching { response.close() }
                }
            }
        })
    }

    private suspend fun <T> executeJson(
        req: Request,
        sentAtMs: Long = System.currentTimeMillis(),
        parser: (JSONObject) -> T
    ): T = withContext(Dispatchers.IO) {
        http.newCall(req).awaitResponse().use { resp ->
            val recvAtMs = System.currentTimeMillis()
            clockOffset.observeHttpDate(resp.header("Date"), sentAtMs, recvAtMs)
            val bodyStr = resp.body?.string().orEmpty()
            if (resp.code == 409) {
                val detail = extractErrorDetail(bodyStr)
                throw SessionConflictException(
                    if (detail != null) "Session conflict (409): $detail" else "Session conflict (409)"
                )
            }
            if (!resp.isSuccessful) {
                val detail = extractErrorDetail(bodyStr)
                throw HttpStatusException(
                    resp.code,
                    if (detail != null) "HTTP ${resp.code}: $detail" else "HTTP ${resp.code}"
                )
            }
            val json = if (bodyStr.isBlank()) {
                JSONObject()
            } else {
                runCatching { JSONObject(bodyStr) }.getOrElse {
                    throw IOException("Invalid JSON response (HTTP ${resp.code})")
                }
            }
            parser(json)
        }
    }

    private suspend fun <T> withRetry(
        maxAttempts: Int = 3,
        initialBackoffMs: Long = 1_500L,
        block: suspend () -> T
    ): T {
        var attempt = 0
        var backoff = initialBackoffMs
        var lastError: Throwable? = null
        while (attempt < maxAttempts) {
            try {
                return block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: SessionConflictException) {
                throw e
            } catch (e: HttpStatusException) {
                // Fail fast on permanent 4xx (except 408 timeout and 429 rate limit)
                if (e.code in 400..499 && e.code != 408 && e.code != 429) {
                    throw e
                }
                lastError = e
                attempt++
                if (attempt >= maxAttempts) break
                delay(backoff)
                backoff *= 2
            } catch (e: Exception) {
                lastError = e
                attempt++
                if (attempt >= maxAttempts) break
                delay(backoff)
                backoff *= 2
            }
        }
        throw lastError ?: IOException("Unknown upload failure")
    }

    fun computeDelayMs(nextExpectedAtIso: String?): Long =
        clockOffset.computeDelayMs(nextExpectedAtIso, 60_000L)

    companion object {
        const val DEFAULT_BASE_URL = "https://lookout.hackclub.com"
        val DEFAULT_CLIENT_INFO: String = "Lookout Android/${BuildConfig.VERSION_NAME} (Android)"
        const val LOCAL_TOKEN_PREFIX = "local-"
        const val MAX_CLIP_BYTES = 8 * 1024 * 1024 // 8 MiB official server cap

        val sharedHttpClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectionPool(ConnectionPool(6, 5, TimeUnit.MINUTES))
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .writeTimeout(30, TimeUnit.SECONDS)
                .callTimeout(45, TimeUnit.SECONDS)
                .retryOnConnectionFailure(true)
                .build()
        }

        fun isLocalToken(token: String?): Boolean =
            !token.isNullOrBlank() && token.startsWith(LOCAL_TOKEN_PREFIX)

        fun generateLocalToken(): String {
            val stamp = System.currentTimeMillis().toString(36).uppercase()
            return "${LOCAL_TOKEN_PREFIX}STUDIO-$stamp"
        }

        fun extractToken(input: String): String? {
            val trimmed = input.trim()
            if (trimmed.isBlank()) return null
            if (isLocalToken(trimmed)) return trimmed
            val tokenParamRegex = Regex("[?&]token=([A-Za-z0-9_-]{16,128})")
            tokenParamRegex.find(trimmed)?.let { return it.groupValues[1] }
            val pathTokenRegex = Regex("lookout://(?:session|record)/([A-Za-z0-9_-]{16,128})")
            pathTokenRegex.find(trimmed)?.let { return it.groupValues[1] }
            val webSessionRegex = Regex("https?://[^/]+/session/([A-Za-z0-9_-]{16,128})", RegexOption.IGNORE_CASE)
            webSessionRegex.find(trimmed)?.let { return it.groupValues[1] }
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
