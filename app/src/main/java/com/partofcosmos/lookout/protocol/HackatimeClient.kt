package com.partofcosmos.lookout.protocol

import android.content.Context
import android.os.Build
import com.partofcosmos.lookout.BuildConfig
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

data class BulkHeartbeatResult(
    val acceptedIndices: Set<Int>,
    val rejectedPermanentIndices: Set<Int>,
    val authFailed: Boolean,
    val httpCode: Int,
    val message: String
)

class HackatimeClient(
    private val baseUrl: String = DEFAULT_BASE_URL,
    private val http: OkHttpClient = sharedHttp
) {
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    suspend fun fetchTodayStats(apiKey: String): HackatimeTodayStats = withContext(Dispatchers.IO) {
        val key = extractApiKeyFromPaste(apiKey)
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
            val text = grandTotal?.optNonNullString("text").orEmpty().ifBlank { "0 secs" }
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
        pluginVersion: String = BuildConfig.VERSION_NAME
    ): HeartbeatResult = withContext(Dispatchers.IO) {
        val key = extractApiKeyFromPaste(apiKey)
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

    suspend fun pushHeartbeatsBulk(
        apiKey: String,
        heartbeats: List<HeartbeatPayload>
    ): BulkHeartbeatResult = withContext(Dispatchers.IO) {
        val key = extractApiKeyFromPaste(apiKey)
        if (key.isEmpty() || heartbeats.isEmpty()) {
            return@withContext BulkHeartbeatResult(emptySet(), emptySet(), key.isEmpty(), 0, "Missing API key or empty batch")
        }
        val batch = heartbeats.take(100)
        val arr = JSONArray()
        batch.forEach { arr.put(it.toApiJson()) }

        val req = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/users/current/heartbeats.bulk")
            .header("Authorization", "Bearer $key")
            .header("Accept", "application/json")
            .post(arr.toString().toRequestBody(jsonMedia))
            .build()

        http.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (resp.code == 401 || resp.code == 403) {
                return@withContext BulkHeartbeatResult(
                    acceptedIndices = emptySet(),
                    rejectedPermanentIndices = emptySet(),
                    authFailed = true,
                    httpCode = resp.code,
                    message = "Invalid Hackatime API key (HTTP ${resp.code})"
                )
            }
            if (resp.code == 429 || resp.code >= 500) {
                return@withContext BulkHeartbeatResult(
                    acceptedIndices = emptySet(),
                    rejectedPermanentIndices = emptySet(),
                    authFailed = false,
                    httpCode = resp.code,
                    message = extractMessage(body, resp.code)
                )
            }
            if (resp.code in 200..299) {
                val accepted = mutableSetOf<Int>()
                val rejected = mutableSetOf<Int>()
                var itemAuthFailed = false
                var resultMessage = "OK"
                val parsed = runCatching { JSONObject(body).optJSONArray("responses") }.getOrNull()
                if (parsed != null && parsed.length() == batch.size) {
                    for (i in 0 until parsed.length()) {
                        val tuple = parsed.optJSONArray(i)
                        val itemCode = tuple?.optInt(1, 500) ?: 500
                        when {
                            itemCode in 200..299 -> accepted.add(i)
                            itemCode == 401 || itemCode == 403 -> itemAuthFailed = true
                            itemCode == 400 || itemCode == 422 -> rejected.add(i)
                        }
                    }
                    if (itemAuthFailed) {
                        resultMessage = "Invalid Hackatime API key"
                    }
                } else {
                    val trimmed = body.trim()
                    val jsonObj = runCatching { JSONObject(trimmed) }.getOrNull()
                    val hasJsonError = jsonObj != null && hasTruthyErrorField(jsonObj)
                    if (hasJsonError) {
                        resultMessage = extractMessage(body, resp.code)
                    } else {
                        val isValidJsonOrEmpty = trimmed.isEmpty() ||
                            jsonObj != null ||
                            runCatching { JSONArray(trimmed); true }.getOrDefault(false)
                        if (isValidJsonOrEmpty) {
                            for (i in batch.indices) accepted.add(i)
                        } else {
                            resultMessage = extractMessage(body, resp.code)
                        }
                    }
                }
                return@withContext BulkHeartbeatResult(
                    acceptedIndices = accepted,
                    rejectedPermanentIndices = rejected,
                    authFailed = itemAuthFailed,
                    httpCode = resp.code,
                    message = resultMessage
                )
            }
            // Permanent 4xx batch error
            BulkHeartbeatResult(
                acceptedIndices = emptySet(),
                rejectedPermanentIndices = batch.indices.toSet(),
                authFailed = false,
                httpCode = resp.code,
                message = extractMessage(body, resp.code)
            )
        }
    }

    private fun JSONObject.optNonNullString(key: String): String =
        if (has(key) && !isNull(key)) optString(key, "").trim() else ""

    private fun hasTruthyErrorField(json: JSONObject): Boolean {
        if (json.has("error") && !json.isNull("error")) {
            val raw = json.opt("error")
            return when (raw) {
                is Boolean -> raw
                is String -> raw.isNotBlank() && !raw.equals("false", ignoreCase = true)
                is JSONObject -> raw.length() > 0
                is JSONArray -> raw.length() > 0
                else -> true
            }
        }
        if (json.has("errors") && !json.isNull("errors")) {
            val raw = json.opt("errors")
            return when (raw) {
                is JSONArray -> raw.length() > 0
                is JSONObject -> raw.length() > 0
                is String -> raw.isNotBlank()
                else -> true
            }
        }
        return false
    }

    private fun extractMessage(body: String, httpCode: Int): String {
        val parsed = runCatching {
            val json = JSONObject(body)
            json.optNonNullString("error").ifBlank { json.optNonNullString("message") }
        }.getOrNull().orEmpty().trim()
        if (parsed.isNotBlank()) return parsed

        val trimmed = body.trim()
        if (trimmed.isEmpty()) return "HTTP $httpCode"
        if (trimmed.startsWith("<!", ignoreCase = true) ||
            trimmed.startsWith("<html", ignoreCase = true) ||
            trimmed.contains("</html>", ignoreCase = true) ||
            trimmed.contains("<body", ignoreCase = true)
        ) {
            val title = HTML_TITLE_REGEX.find(trimmed)?.groupValues?.getOrNull(1)?.trim().orEmpty()
            return if (title.isNotBlank()) "HTTP $httpCode ($title)" else "HTTP $httpCode"
        }
        return trimmed.take(160)
    }

    companion object {
        const val DEFAULT_BASE_URL = "https://hackatime.hackclub.com/api/hackatime/v1"
        private const val PREFS_NAME = "lookout_hackatime"
        private const val KEY_API_KEY = "api_key"
        private const val SECURE_KEY_API_KEY = "hackatime_api_key_v1"
        private const val KEY_PROJECT = "project"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_PROXY_ENABLED = "loopback_proxy_enabled"

        private val HTML_TITLE_REGEX = Regex("<title[^>]*>([^<]+)</title>", RegexOption.IGNORE_CASE)

        private val sharedHttp: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(20, TimeUnit.SECONDS)
                .writeTimeout(20, TimeUnit.SECONDS)
                .callTimeout(25, TimeUnit.SECONDS)
                .build()
        }

        @Volatile
        private var cachedApiKey: String? = null

        private val UUID_REGEX = Regex("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")
        private val CFG_KEY_REGEX = Regex("(?m)^\\s*api_key\\s*=\\s*['\"]?([^'\"\\s\\r\\n]+)['\"]?")

        /**
         * Smart paste parser: cleanly extracts the Hackatime API key whether the user pasted
         * a raw UUID, `api_key = <key>`, a full `~/.wakatime.cfg` block, or a curl command.
         */
        fun extractApiKeyFromPaste(raw: String): String {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return ""
            CFG_KEY_REGEX.find(trimmed)?.let { return it.groupValues[1].trim() }
            UUID_REGEX.find(trimmed)?.let { return it.value }
            return trimmed.trim('"', '\'', ' ')
        }

        private fun prefs(context: Context) =
            context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

        fun getApiKey(context: Context): String {
            cachedApiKey?.takeIf { it.isNotEmpty() }?.let { return it }
            val resolved = SecureTokenStore.migrateFromPlaintext(
                context = context,
                legacyPrefsName = PREFS_NAME,
                legacyKey = KEY_API_KEY,
                secureKey = SECURE_KEY_API_KEY
            )?.trim().orEmpty()
            if (resolved.isNotEmpty()) {
                cachedApiKey = resolved
            }
            return resolved
        }

        fun setApiKey(context: Context, key: String) {
            val clean = extractApiKeyFromPaste(key)
            if (clean.isEmpty()) {
                SecureTokenStore.remove(context, SECURE_KEY_API_KEY)
                cachedApiKey = null
            } else {
                SecureTokenStore.putString(context, SECURE_KEY_API_KEY, clean)
                cachedApiKey = clean
            }
            prefs(context).edit().remove(KEY_API_KEY).apply()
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

        fun isLoopbackProxyEnabled(context: Context): Boolean =
            prefs(context).getBoolean(KEY_PROXY_ENABLED, true)

        fun setLoopbackProxyEnabled(context: Context, enabled: Boolean) {
            prefs(context).edit().putBoolean(KEY_PROXY_ENABLED, enabled).apply()
        }

        fun buildTermuxSetupCommand(apiKey: String): String {
            val safeKey = extractApiKeyFromPaste(apiKey).replace("'", "'\\''")
            return "printf '[settings]\\napi_url = %s\\napi_key = %s\\nheartbeat_rate_limit_seconds = 30\\n' '$DEFAULT_BASE_URL' '$safeKey' > ~/.wakatime.cfg && chmod 600 ~/.wakatime.cfg"
        }

        fun buildTermuxProxySetupCommand(proxyToken: String, port: Int = 47123): String {
            val safeToken = proxyToken.trim().replace("'", "'\\''")
            return "printf '[settings]\\napi_url = http://127.0.0.1:%d/api/v1\\napi_key = %s\\nheartbeat_rate_limit_seconds = 30\\n' '$port' '$safeToken' > ~/.wakatime.cfg && chmod 600 ~/.wakatime.cfg"
        }
    }
}
