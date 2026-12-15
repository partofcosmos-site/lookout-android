package com.partofcosmos.lookout.protocol

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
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
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()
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
            if (!resp.isSuccessful) throw IOException("Panel load failed (HTTP ${resp.code}): $body")
            val json = JSONObject(body)
            LapsePanelInfo(
                draftId = json.optString("draftId"),
                handle = json.optString("handle"),
                hackatimeLinked = json.optBoolean("hackatimeLinked", false),
                suggestedName = json.optString("suggestedName").takeIf { it.isNotBlank() && it != "null" },
                alreadySubmitted = !json.isNull("submitted") && json.opt("submitted") != null
            )
        }
    }

    suspend fun fetchHackatimeProjects(panelToken: String): List<String> = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url("${apiBase.trimEnd('/')}/lookout/panel/$panelToken/hackatime-projects")
            .header("X-Lookout-Client", LookoutApiClient.DEFAULT_CLIENT_INFO)
            .get()
            .build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@withContext emptyList()
            val body = resp.body?.string().orEmpty()
            val json = JSONObject(body)
            val arr = json.optJSONArray("projects") ?: return@withContext emptyList()
            buildList {
                for (i in 0 until arr.length()) {
                    val item = arr.opt(i)
                    val name = when (item) {
                        is String -> item.trim()
                        is JSONObject -> item.optString("name").trim()
                        else -> ""
                    }
                    if (name.isNotBlank()) add(name)
                }
            }
        }
    }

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
                        val parsed = runCatching {
                            val j = JSONObject(body)
                            listOf("error", "message", "detail")
                                .map { j.optString(it).trim() }
                                .firstOrNull { it.isNotBlank() && it != "null" }
                                .orEmpty()
                        }.getOrNull().orEmpty()
                        val msg = parsed.ifBlank { "Publish failed (HTTP ${resp.code})" }
                        if (resp.code in listOf(502, 503, 504) && attempt == 1) {
                            lastErr = IOException(msg)
                            kotlinx.coroutines.delay(1_200L)
                            return@use
                        }
                        throw IOException(msg)
                    }
                    val json = JSONObject(body)
                    return@withContext LapsePublishResult(
                        published = json.optBoolean("published", false),
                        timelapseId = json.optString("timelapseId").takeIf { it.isNotBlank() && it != "null" },
                        url = json.optString("url").takeIf { it.isNotBlank() && it != "null" }
                    )
                }
            } catch (e: IOException) {
                lastErr = e
                if (attempt == 1 && (e.message?.contains("HTTP 4") != true)) {
                    kotlinx.coroutines.delay(1_200L)
                } else {
                    throw e
                }
            }
        }
        throw (lastErr ?: IOException("Publish failed"))
    }

    companion object {
        const val DEFAULT_LAPSE_API = "https://api.lapse.hackclub.com"

        fun extractPanelToken(panelUrl: String?): String? {
            if (panelUrl.isNullOrBlank()) return null
            val match = Regex("/lookout/panel/([A-Za-z0-9_-]{16,128})").find(panelUrl)
            return match?.groupValues?.getOrNull(1)
        }
    }
}
