package com.partofcosmos.lookout.protocol

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.ConnectionPool
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.ConnectException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

data class LapsePanelInfo(
    val draftId: String,
    val handle: String,
    val hackatimeLinked: Boolean,
    val suggestedName: String?,
    val alreadySubmitted: Boolean
)

data class LapsePublishResult(
    val published: Boolean,
    val timelapseId: String?,
    val url: String?
)

/**
 * Native client for Lapse's official Lookout Publish Panel API
 * (https://api.lapse.hackclub.com/lookout/panel/:panelToken).
 * Fetches the user's real Hackatime projects and publishes timelapses natively
 * without needing a slow WebView.
 */
class LapsePanelClient(
    private val apiBase: String = DEFAULT_LAPSE_API,
    private val http: OkHttpClient = sharedHttpClient
) {
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    suspend fun fetchPanelInfo(panelToken: String): LapsePanelInfo = withContext(Dispatchers.IO) {
        val cleanToken = panelToken.trim()
        if (cleanToken.isEmpty()) {
            throw HttpStatusException(400, "Missing Lapse panel token")
        }
        withGetRetry {
            val req = Request.Builder()
                .url("${apiBase.trimEnd('/')}/lookout/panel/$cleanToken")
                .header("X-Lookout-Client", LookoutApiClient.DEFAULT_CLIENT_INFO)
                .get()
                .build()
            http.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val msg = extractErrorMessage(body, "Panel load failed (HTTP ${resp.code})")
                    throw HttpStatusException(resp.code, msg)
                }
                val json = runCatching { JSONObject(body) }.getOrElse {
                    throw IOException("Invalid panel response from Lapse")
                }
                val sub = json.opt("submitted")
                val submitted = when (sub) {
                    null, JSONObject.NULL -> false
                    is Boolean -> sub
                    is String -> sub.isNotBlank() &&
                        !sub.equals("false", ignoreCase = true) &&
                        !sub.equals("null", ignoreCase = true)
                    else -> true
                }
                LapsePanelInfo(
                    draftId = json.optCleanString("draftId").orEmpty(),
                    handle = json.optCleanString("handle").orEmpty(),
                    hackatimeLinked = json.optBoolean("hackatimeLinked", false),
                    suggestedName = json.optCleanString("suggestedName"),
                    alreadySubmitted = submitted
                )
            }
        }
    }

    suspend fun fetchHackatimeProjectsResult(panelToken: String): Result<List<String>> =
        withContext(Dispatchers.IO) {
            val cleanToken = panelToken.trim()
            if (cleanToken.isEmpty()) {
                return@withContext Result.failure(HttpStatusException(400, "Missing Lapse panel token"))
            }
            try {
                val projects = withGetRetry {
                    val req = Request.Builder()
                        .url("${apiBase.trimEnd('/')}/lookout/panel/$cleanToken/hackatime-projects")
                        .header("X-Lookout-Client", LookoutApiClient.DEFAULT_CLIENT_INFO)
                        .get()
                        .build()
                    http.newCall(req).execute().use { resp ->
                        val body = resp.body?.string().orEmpty()
                        if (!resp.isSuccessful) {
                            val msg = extractErrorMessage(body, "Failed to load Hackatime projects (HTTP ${resp.code})")
                            throw HttpStatusException(resp.code, msg)
                        }
                        val trimmed = body.trim()
                        val arr: JSONArray = when {
                            trimmed.startsWith("[") -> JSONArray(trimmed)
                            trimmed.isEmpty() -> JSONArray()
                            else -> JSONObject(trimmed).optJSONArray("projects") ?: JSONArray()
                        }
                        buildList {
                            for (i in 0 until arr.length()) {
                                val item = arr.opt(i)
                                val name = when (item) {
                                    is String -> item.trim().takeIf { !it.equals("null", ignoreCase = true) }.orEmpty()
                                    is JSONObject -> item.optCleanString("name")
                                        ?: item.optCleanString("title")
                                        ?: ""
                                    else -> ""
                                }
                                if (name.isNotBlank()) add(name)
                            }
                        }
                    }
                }
                Result.success(projects)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    suspend fun fetchHackatimeProjects(panelToken: String): List<String> =
        fetchHackatimeProjectsResult(panelToken).getOrDefault(emptyList())

    suspend fun publishTimelapse(
        panelToken: String,
        name: String,
        description: String,
        visibility: String,
        hackatimeProject: String?
    ): LapsePublishResult = withContext(Dispatchers.IO) {
        val cleanToken = panelToken.trim()
        if (cleanToken.isEmpty()) {
            throw HttpStatusException(400, "Missing Lapse panel token")
        }
        val cleanName = name
            .replace(Regex("[\\p{Cntrl}]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(60)
        val cleanProject = hackatimeProject
            ?.replace(Regex("[\\p{Cntrl}]+"), " ")
            ?.replace(Regex("\\s+"), " ")
            ?.trim()
            ?.take(128)
        val payload = JSONObject().apply {
            put("name", cleanName)
            put("description", description.trim().take(280))
            put("visibility", if (visibility.equals("PUBLIC", ignoreCase = true)) "PUBLIC" else "UNLISTED")
            if (!cleanProject.isNullOrBlank()) {
                put("hackatimeProject", cleanProject)
            }
        }
        val req = Request.Builder()
            .url("${apiBase.trimEnd('/')}/lookout/panel/$cleanToken")
            .header("X-Lookout-Client", LookoutApiClient.DEFAULT_CLIENT_INFO)
            .post(payload.toString().toRequestBody(jsonMedia))
            .build()
        var lastErr: IOException? = null
        for (attempt in 1..2) {
            try {
                http.newCall(req).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        val msg = extractErrorMessage(body, "Publish failed (HTTP ${resp.code})")
                        val err = HttpStatusException(resp.code, msg)
                        if (resp.code in RETRYABLE_HTTP_CODES && attempt == 1) {
                            lastErr = err
                            delay(1_200L)
                            return@use
                        }
                        throw err
                    }
                    val json = runCatching { JSONObject(body) }.getOrElse {
                        throw IOException("Invalid publish response from Lapse")
                    }
                    return@withContext LapsePublishResult(
                        published = json.optBoolean("published", false),
                        timelapseId = json.optCleanString("timelapseId"),
                        url = json.optCleanString("url")
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: HttpStatusException) {
                throw e
            } catch (e: IOException) {
                val isPreFlightNetworkError = e is ConnectException || e is UnknownHostException
                if (attempt == 1 && isPreFlightNetworkError) {
                    lastErr = e
                    delay(1_200L)
                } else {
                    throw e
                }
            }
        }
        throw (lastErr ?: IOException("Publish failed"))
    }

    private suspend fun <T> withGetRetry(block: suspend () -> T): T {
        var lastErr: Exception? = null
        for (attempt in 1..2) {
            try {
                return block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: HttpStatusException) {
                if (attempt == 1 && e.code in RETRYABLE_HTTP_CODES) {
                    lastErr = e
                    delay(800L)
                } else {
                    throw e
                }
            } catch (e: IOException) {
                if (attempt == 1) {
                    lastErr = e
                    delay(800L)
                } else {
                    throw e
                }
            }
        }
        throw (lastErr ?: IOException("Request failed"))
    }

    private fun JSONObject.optCleanString(key: String): String? {
        if (isNull(key)) return null
        val raw = opt(key)
        if (raw == null || raw === JSONObject.NULL) return null
        val s = raw.toString().trim()
        return s.takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
    }

    private fun extractErrorFromJson(node: Any?): String? = when (node) {
        null, JSONObject.NULL -> null
        is String -> node.trim().takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
        is JSONObject -> {
            listOf("message", "error", "detail", "reason", "errors")
                .firstNotNullOfOrNull { key ->
                    if (node.has(key) && !node.isNull(key)) extractErrorFromJson(node.opt(key)) else null
                }
        }
        is JSONArray -> {
            (0 until node.length()).firstNotNullOfOrNull { idx ->
                extractErrorFromJson(node.opt(idx))
            }
        }
        else -> null
    }

    private fun extractErrorMessage(body: String, fallback: String): String {
        val trimmed = body.trim()
        if (trimmed.isEmpty()) return fallback
        val parsed = runCatching {
            when {
                trimmed.startsWith("{") -> extractErrorFromJson(JSONObject(trimmed))
                trimmed.startsWith("[") -> extractErrorFromJson(JSONArray(trimmed))
                else -> null
            }
        }.getOrNull()
        return parsed?.takeIf { it.isNotBlank() } ?: fallback
    }

    companion object {
        const val DEFAULT_LAPSE_API = "https://api.lapse.hackclub.com"
        private val RETRYABLE_HTTP_CODES = setOf(408, 429, 502, 503, 504)
        private val PANEL_PATH_REGEX = Regex("/lookout/panel/([A-Za-z0-9._-]{8,256})")
        private val PANEL_QUERY_REGEX = Regex("[?&]panel(?:Token)?=([A-Za-z0-9._-]{8,256})", RegexOption.IGNORE_CASE)

        val sharedHttpClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectionPool(ConnectionPool(4, 5, TimeUnit.MINUTES))
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(25, TimeUnit.SECONDS)
                .writeTimeout(25, TimeUnit.SECONDS)
                .callTimeout(40, TimeUnit.SECONDS)
                .build()
        }

        fun extractPanelToken(panelUrl: String?): String? {
            if (panelUrl.isNullOrBlank()) return null
            PANEL_PATH_REGEX.find(panelUrl)?.groupValues?.getOrNull(1)?.let { return it }
            PANEL_QUERY_REGEX.find(panelUrl)?.groupValues?.getOrNull(1)?.let { return it }
            return null
        }
    }
}
