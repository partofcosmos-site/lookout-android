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
        val req = Request.Builder()
            .url("${apiBase.trimEnd('/')}/lookout/panel/$panelToken")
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
                draftId = json.optString("draftId"),
                handle = json.optString("handle"),
                hackatimeLinked = json.optBoolean("hackatimeLinked", false),
                suggestedName = json.optString("suggestedName").takeIf { it.isNotBlank() && it != "null" },
                alreadySubmitted = submitted
            )
        }
    }

    suspend fun fetchHackatimeProjectsResult(panelToken: String): Result<List<String>> =
        withContext(Dispatchers.IO) {
            try {
                val req = Request.Builder()
                    .url("${apiBase.trimEnd('/')}/lookout/panel/$panelToken/hackatime-projects")
                    .header("X-Lookout-Client", LookoutApiClient.DEFAULT_CLIENT_INFO)
                    .get()
                    .build()
                http.newCall(req).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        val msg = extractErrorMessage(body, "Failed to load Hackatime projects (HTTP ${resp.code})")
                        return@withContext Result.failure(HttpStatusException(resp.code, msg))
                    }
                    val trimmed = body.trim()
                    val arr: JSONArray = when {
                        trimmed.startsWith("[") -> JSONArray(trimmed)
                        trimmed.isEmpty() -> JSONArray()
                        else -> JSONObject(trimmed).optJSONArray("projects") ?: JSONArray()
                    }
                    val list = buildList {
                        for (i in 0 until arr.length()) {
                            val item = arr.opt(i)
                            val name = when (item) {
                                is String -> item.trim()
                                is JSONObject -> item.optString("name")
                                    .ifBlank { item.optString("title") }
                                    .trim()
                                else -> ""
                            }
                            if (name.isNotBlank()) add(name)
                        }
                    }
                    Result.success(list)
                }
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
        val payload = JSONObject().apply {
            put("name", name.trim().take(60))
            put("description", description.trim().take(280))
            put("visibility", if (visibility.equals("PUBLIC", ignoreCase = true)) "PUBLIC" else "UNLISTED")
            if (!hackatimeProject.isNullOrBlank()) {
                put("hackatimeProject", hackatimeProject.trim().take(128))
            }
        }
        val req = Request.Builder()
            .url("${apiBase.trimEnd('/')}/lookout/panel/$panelToken")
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
                        timelapseId = json.optString("timelapseId").takeIf { it.isNotBlank() && it != "null" },
                        url = json.optString("url").takeIf { it.isNotBlank() && it != "null" }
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

    private fun extractErrorMessage(body: String, fallback: String): String {
        val parsed = runCatching {
            val j = JSONObject(body)
            listOf("error", "message", "detail")
                .map { j.optString(it).trim() }
                .firstOrNull { it.isNotBlank() && it != "null" }
                .orEmpty()
        }.getOrNull().orEmpty()
        return parsed.ifBlank { fallback }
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
