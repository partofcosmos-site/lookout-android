package com.partofcosmos.lookout.protocol

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class SavedSession(
    val token: String,
    val programName: String,
    val status: SessionLifecycleStatus,
    val trackedSeconds: Int,
    val screenshotCount: Int,
    val videoUrl: String?,
    val redirectUrl: String?,
    val panelUrl: String? = null,
    val publishedUrl: String? = null,
    val publishedAtMs: Long? = null,
    val updatedAtMs: Long
)

class SessionHistoryStore(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun list(): List<SavedSession> {
        val raw = prefs.getString(KEY_SESSIONS, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    add(
                        SavedSession(
                            token = o.getString("token"),
                            programName = o.optString("programName").ifBlank { "Lookout" },
                            status = SessionLifecycleStatus.fromRaw(o.optString("status")),
                            trackedSeconds = o.optInt("trackedSeconds", 0),
                            screenshotCount = o.optInt("screenshotCount", 0),
                            videoUrl = o.optString("videoUrl").takeIf { it.isNotBlank() && it != "null" },
                            redirectUrl = o.optString("redirectUrl").takeIf { it.isNotBlank() && it != "null" },
                            panelUrl = o.optString("panelUrl").takeIf { it.isNotBlank() && it != "null" },
                            publishedUrl = o.optString("publishedUrl").takeIf { it.isNotBlank() && it != "null" },
                            publishedAtMs = if (o.has("publishedAtMs") && !o.isNull("publishedAtMs")) o.optLong("publishedAtMs") else null,
                            updatedAtMs = o.optLong("updatedAtMs", 0L)
                        )
                    )
                }
            }.sortedByDescending { it.updatedAtMs }
        }.getOrDefault(emptyList())
    }

    fun upsert(
        token: String,
        programName: String = "Lapse",
        info: SessionInfo
    ): List<SavedSession> {
        val existing = list().firstOrNull { it.token == token }
        val entry = SavedSession(
            token = token,
            programName = existing?.programName ?: programName,
            status = info.status,
            trackedSeconds = info.trackedSeconds,
            screenshotCount = info.screenshotCount,
            videoUrl = info.videoUrl ?: existing?.videoUrl,
            redirectUrl = info.redirectUrl ?: existing?.redirectUrl,
            panelUrl = info.panelUrl ?: existing?.panelUrl,
            publishedUrl = existing?.publishedUrl,
            publishedAtMs = existing?.publishedAtMs,
            updatedAtMs = System.currentTimeMillis()
        )
        val merged = (listOf(entry) + list().filterNot { it.token == token }).take(MAX_SESSIONS)
        saveAll(merged)
        return merged
    }

    fun markPublished(token: String, publishedUrl: String?): List<SavedSession> {
        val current = list()
        val now = System.currentTimeMillis()
        val updated = current.map { s ->
            if (s.token == token) {
                s.copy(
                    publishedUrl = publishedUrl ?: s.publishedUrl,
                    redirectUrl = publishedUrl ?: s.redirectUrl,
                    publishedAtMs = now,
                    updatedAtMs = now
                )
            } else s
        }
        saveAll(updated)
        return updated
    }

    fun updateVideoUrl(token: String, videoUrl: String): List<SavedSession> {
        val now = System.currentTimeMillis()
        val updated = list().map { s ->
            if (s.token == token) s.copy(videoUrl = videoUrl, updatedAtMs = now) else s
        }
        saveAll(updated)
        return updated
    }

    fun remove(token: String): List<SavedSession> {
        val updated = list().filterNot { it.token == token }
        saveAll(updated)
        return updated
    }

    private fun saveAll(sessions: List<SavedSession>) {
        val arr = JSONArray()
        sessions.forEach { s ->
            arr.put(
                JSONObject().apply {
                    put("token", s.token)
                    put("programName", s.programName)
                    put("status", s.status.raw)
                    put("trackedSeconds", s.trackedSeconds)
                    put("screenshotCount", s.screenshotCount)
                    if (s.videoUrl != null) put("videoUrl", s.videoUrl)
                    if (s.redirectUrl != null) put("redirectUrl", s.redirectUrl)
                    if (s.panelUrl != null) put("panelUrl", s.panelUrl)
                    if (s.publishedUrl != null) put("publishedUrl", s.publishedUrl)
                    if (s.publishedAtMs != null) put("publishedAtMs", s.publishedAtMs)
                    put("updatedAtMs", s.updatedAtMs)
                }
            )
        }
        prefs.edit().putString(KEY_SESSIONS, arr.toString()).apply()
    }

    companion object {
        private const val PREFS_NAME = "lookout_session_history"
        private const val KEY_SESSIONS = "sessions_v1"
        private const val MAX_SESSIONS = 30
    }
}
