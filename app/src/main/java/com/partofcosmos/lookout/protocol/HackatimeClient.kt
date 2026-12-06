package com.partofcosmos.lookout.protocol

import android.content.Context
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

data class HackatimeTodayStats(
    val text: String,
    val totalSeconds: Long
)

data class HeartbeatResult(
    val accepted: Boolean,
    val httpCode: Int,
    val message: String
)

class HackatimeClient(
    private val baseUrl: String = DEFAULT_BASE_URL,
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()
) {
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    suspend fun fetchTodayStats(apiKey: String): HackatimeTodayStats = withContext(Dispatchers.IO) {
        val key = apiKey.trim()
        require(key.isNotEmpty()) { "Hackatime API key is required" }

        val req = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/users/current/statusbar/today")
            .header("Authorization", "Bearer $key")
            .header("Accept", "application/json")
            .get()
            .build()

        http.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IOException("Hackatime stats failed (HTTP ${resp.code}): ${extractMessage(body, resp.code)}")
            }
            val grandTotal = JSONObject(body)
                .optJSONObject("data")
                ?.optJSONObject("grand_total")
            val text = grandTotal?.optString("text").orEmpty().ifBlank { "0 secs" }
            val totalSeconds = grandTotal?.optDouble("total_seconds", 0.0)?.toLong()?.coerceAtLeast(0L) ?: 0L
            HackatimeTodayStats(text = text, totalSeconds = totalSeconds)
        }
    }

    suspend fun pushHeartbeat(
        apiKey: String,
        entity: String,
        project: String,
        editor: String,
        language: String,
        category: String = "coding",
        machine: String = Build.MODEL ?: "Android",
        pluginVersion: String = "2.4.0"
    ): HeartbeatResult = withContext(Dispatchers.IO) {
        val key = apiKey.trim()
        if (key.isEmpty()) {
            return@withContext HeartbeatResult(
                accepted = false,
                httpCode = 0,
                message = "Missing Hackatime API key"
            )
        }

        val heartbeat = JSONObject().apply {
            put("entity", entity)
            put("type", "app")
            put("time", System.currentTimeMillis() / 1000L)
            put("project", project)
            put("language", language)
            put("category", category)
            put("editor", editor)
            put("operating_system", "Android")
            put("machine", machine.ifBlank { "Android" })
            put("plugin", "lookout-android/$pluginVersion")
            put("is_write", true)
        }
        val payload = JSONArray().put(heartbeat).toString()

        val req = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/users/current/heartbeats")
            .header("Authorization", "Bearer $key")
            .header("Accept", "application/json")
            .post(payload.toRequestBody(jsonMedia))
            .build()

        http.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            val accepted = resp.code in 200..299
            HeartbeatResult(
                accepted = accepted,
                httpCode = resp.code,
                message = if (accepted) "OK" else extractMessage(body, resp.code)
            )
        }
    }

    private fun extractMessage(body: String, httpCode: Int): String {
        val parsed = runCatching {
            val json = JSONObject(body)
            json.optString("error").ifBlank { json.optString("message") }
        }.getOrNull().orEmpty().trim()
        return parsed.ifBlank { body.trim().take(160) }.ifBlank { "HTTP $httpCode" }
    }

    companion object {
        const val DEFAULT_BASE_URL = "https://hackatime.hackclub.com/api/hackatime/v1"
        private const val PREFS_NAME = "lookout_hackatime"
        private const val KEY_API_KEY = "api_key"
        private const val KEY_PROJECT = "project"
        private const val KEY_ENABLED = "enabled"

        private fun prefs(context: Context) =
            context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

        fun getApiKey(context: Context): String =
            prefs(context).getString(KEY_API_KEY, "")?.trim().orEmpty()

        fun setApiKey(context: Context, key: String) {
            prefs(context).edit().putString(KEY_API_KEY, key.trim()).apply()
        }

        fun getProject(context: Context): String =
            prefs(context).getString(KEY_PROJECT, "")?.trim().orEmpty()

        fun setProject(context: Context, project: String) {
            prefs(context).edit().putString(KEY_PROJECT, project.trim()).apply()
        }

        fun isEnabled(context: Context): Boolean =
            prefs(context).getBoolean(KEY_ENABLED, false)

        fun setEnabled(context: Context, enabled: Boolean) {
            prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply()
        }

        fun buildTermuxSetupCommand(apiKey: String): String {
            val safeKey = apiKey.trim().replace("'", "'\\''")
            return "printf '[settings]\\napi_url = %s\\napi_key = %s\\nheartbeat_rate_limit_seconds = 30\\n' '$DEFAULT_BASE_URL' '$safeKey' > ~/.wakatime.cfg && chmod 600 ~/.wakatime.cfg"
        }
    }
}
