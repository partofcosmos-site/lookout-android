package com.partofcosmos.lookout.protocol

import android.content.Context
import android.net.Uri
import android.os.Build
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.TimeUnit

data class LookoutProgram(
    val name: String,
    val displayName: String,
    val newSessionUrl: String,
    val iconUrl: String?,
    val pairUrl: String?,
    val startUrl: String?
) {
    val isLinkable: Boolean
        get() = ProgramPairingManager.isAcceptableEndpoint(pairUrl) && ProgramPairingManager.isAcceptableEndpoint(startUrl)
}

data class LinkedProgram(
    val program: String,
    val displayName: String,
    val origin: String,
    val pairUrl: String,
    val startUrl: String,
    val iconUrl: String?,
    val pairedAtMs: Long
)

data class PendingPairing(
    val program: String,
    val displayName: String,
    val state: String,
    val verifier: String,
    val origin: String,
    val pairUrl: String,
    val startUrl: String,
    val iconUrl: String?,
    val createdAtMs: Long
)

sealed class InstantStartResult {
    data class Started(val sessionToken: String, val sessionInfo: SessionInfo) : InstantStartResult()
    data class NeedsRePair(val reason: String) : InstantStartResult()
    data class Failed(val message: String) : InstantStartResult()
}

class ProgramPairingManager(
    context: Context? = null,
    private val baseUrl: String = LookoutApiClient.DEFAULT_BASE_URL,
    private val http: OkHttpClient = sharedHttp
) {
    private val appContext: Context? = context?.applicationContext ?: context

    private val prefs by lazy {
        requireNotNull(appContext) { "Context required for persistent pairing store" }
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    suspend fun fetchPrograms(): List<LookoutProgram> = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/api/programs")
            .header("X-Lookout-Client", LookoutApiClient.DEFAULT_CLIENT_INFO)
            .get()
            .build()

        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("Failed to fetch programs: HTTP ${resp.code}")
            val body = resp.body?.string().orEmpty()
            parseProgramsJson(body)
        }
    }

    fun getLinkedPrograms(): List<LinkedProgram> {
        val raw = prefs.getString(KEY_LINKED_PROGRAMS, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    add(
                        LinkedProgram(
                            program = o.getString("program"),
                            displayName = o.optString("displayName").ifBlank { o.getString("program") },
                            origin = o.getString("origin"),
                            pairUrl = o.getString("pairUrl"),
                            startUrl = o.getString("startUrl"),
                            iconUrl = o.optString("iconUrl").takeIf { it.isNotBlank() && it != "null" },
                            pairedAtMs = o.optLong("pairedAtMs", 0L)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun isLinked(programName: String): Boolean {
        return getLinkedPrograms().any { it.program == programName } &&
            !getDeviceToken(programName).isNullOrBlank()
    }

    fun getDeviceToken(programName: String): String? {
        val ctx = appContext ?: return null
        val key = "$KEY_TOKEN_PREFIX$programName"
        return SecureTokenStore.migrateFromPlaintext(ctx, PREFS_NAME, key, key)?.takeIf { it.isNotBlank() }
    }

    fun beginPairing(program: LookoutProgram): Uri {
        require(program.isLinkable) { "${program.displayName} does not support instant pairing" }
        val pairUrl = requireNotNull(program.pairUrl)
        val startUrl = requireNotNull(program.startUrl)
        val verifier = randomBase64Url(32)
        val state = randomBase64Url(16)
        val challenge = sha256Base64Url(verifier)
        val origin = originOf(pairUrl).orEmpty()

        val pending = PendingPairing(
            program = program.name,
            displayName = program.displayName,
            state = state,
            verifier = verifier,
            origin = origin,
            pairUrl = pairUrl,
            startUrl = startUrl,
            iconUrl = program.iconUrl,
            createdAtMs = System.currentTimeMillis()
        )
        savePendingPairing(pending)

        val deviceName = "Lookout Android (${Build.MODEL ?: "Phone"})"
        return Uri.parse(buildPairUrl(pairUrl, challenge, state, deviceName))
    }

    suspend fun completePairing(callbackRaw: String): Result<LinkedProgram> = withContext(Dispatchers.IO) {
        val parsed = parsePairCallback(callbackRaw)
            ?: return@withContext Result.failure(IllegalArgumentException("Invalid pairing callback"))
        val (code, state) = parsed
        val pending = loadPendingPairing()
            ?: return@withContext Result.failure(IllegalStateException("No pending pairing found"))

        if (pending.state != state) {
            return@withContext Result.failure(IllegalStateException("Pairing state mismatch"))
        }
        if (System.currentTimeMillis() - pending.createdAtMs > PENDING_TTL_MS) {
            clearPendingPairing()
            return@withContext Result.failure(IllegalStateException("Pairing request expired"))
        }

        val payload = JSONObject().apply {
            put("code", code)
            put("verifier", pending.verifier)
        }
        val req = Request.Builder()
            .url(pending.pairUrl)
            .header("X-Lookout-Client", LookoutApiClient.DEFAULT_CLIENT_INFO)
            .post(payload.toString().toRequestBody(jsonMediaType))
            .build()

        runCatching {
            http.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    if (resp.code in 400..499) {
                        clearPendingPairing()
                    }
                    throw IOException("Pairing exchange failed (HTTP ${resp.code}): $body")
                }
                val json = JSONObject(body)
                val deviceToken = json.optString("deviceToken").trim()
                if (deviceToken.isBlank() || deviceToken.length > 4096) {
                    throw IOException("Server returned no valid deviceToken")
                }
                val linked = LinkedProgram(
                    program = pending.program,
                    displayName = pending.displayName,
                    origin = pending.origin,
                    pairUrl = pending.pairUrl,
                    startUrl = pending.startUrl,
                    iconUrl = pending.iconUrl,
                    pairedAtMs = System.currentTimeMillis()
                )
                saveLinkedProgram(linked, deviceToken)
                clearPendingPairing()
                linked
            }
        }
    }

    suspend fun instantStartSession(
        program: LookoutProgram,
        apiClient: LookoutApiClient
    ): InstantStartResult = withContext(Dispatchers.IO) {
        val link = getLinkedPrograms().firstOrNull { it.program == program.name }
            ?: return@withContext InstantStartResult.NeedsRePair("Not linked yet")
        val startUrl = program.startUrl.orEmpty()
        val expectedStartOrigin = originOf(link.startUrl) ?: link.origin
        if (!isAcceptableEndpoint(startUrl) || originOf(startUrl) != expectedStartOrigin) {
            unlinkLocal(program.name)
            return@withContext InstantStartResult.NeedsRePair("Program endpoint changed")
        }
        val deviceToken = getDeviceToken(program.name)
            ?: return@withContext InstantStartResult.NeedsRePair("Missing device token")

        val req = Request.Builder()
            .url(startUrl)
            .header("Authorization", "Bearer $deviceToken")
            .header("X-Lookout-Client", LookoutApiClient.DEFAULT_CLIENT_INFO)
            .post("{}".toRequestBody(jsonMediaType))
            .build()

        try {
            val sessionToken = http.newCall(req).execute().use { resp ->
                if (resp.code == 401) {
                    unlinkLocal(program.name)
                    return@withContext InstantStartResult.NeedsRePair("Session expired \u2014 please reconnect")
                }
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return@withContext InstantStartResult.Failed("Start failed (HTTP ${resp.code})")
                }
                val json = JSONObject(body)
                json.optString("sessionToken").trim()
            }

            val cleanToken = LookoutApiClient.extractToken(sessionToken)
                ?: return@withContext InstantStartResult.Failed("Program returned an invalid session token")

            val info = apiClient.getSession(cleanToken)
            InstantStartResult.Started(cleanToken, info)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            InstantStartResult.Failed(t.message ?: "Instant start failed")
        }
    }

    suspend fun unlinkProgram(programName: String) = withContext(Dispatchers.IO) {
        val link = getLinkedPrograms().firstOrNull { it.program == programName }
        val token = getDeviceToken(programName)
        if (link != null && !token.isNullOrBlank()) {
            runCatching {
                val req = Request.Builder()
                    .url(link.pairUrl)
                    .header("Authorization", "Bearer $token")
                    .delete()
                    .build()
                http.newCall(req).execute().close()
            }
        }
        unlinkLocal(programName)
    }

    fun unlinkLocal(programName: String) {
        val updated = getLinkedPrograms().filterNot { it.program == programName }
        persistLinkedList(updated)
        val key = "$KEY_TOKEN_PREFIX$programName"
        appContext?.let { SecureTokenStore.remove(it, key) }
        prefs.edit().remove(key).apply()
    }

    private fun saveLinkedProgram(link: LinkedProgram, deviceToken: String) {
        val key = "$KEY_TOKEN_PREFIX${link.program}"
        val ctx = requireNotNull(appContext) { "Context required for persistent pairing store" }
        SecureTokenStore.putString(ctx, key, deviceToken)
        val updated = getLinkedPrograms().filterNot { it.program == link.program } + link
        persistLinkedList(updated)
        prefs.edit().remove(key).apply()
    }

    private fun persistLinkedList(list: List<LinkedProgram>) {
        val arr = JSONArray()
        list.forEach { l ->
            arr.put(
                JSONObject().apply {
                    put("program", l.program)
                    put("displayName", l.displayName)
                    put("origin", l.origin)
                    put("pairUrl", l.pairUrl)
                    put("startUrl", l.startUrl)
                    if (l.iconUrl != null) put("iconUrl", l.iconUrl)
                    put("pairedAtMs", l.pairedAtMs)
                }
            )
        }
        prefs.edit().putString(KEY_LINKED_PROGRAMS, arr.toString()).apply()
    }

    private fun savePendingPairing(p: PendingPairing) {
        val obj = JSONObject().apply {
            put("program", p.program)
            put("displayName", p.displayName)
            put("state", p.state)
            put("verifier", p.verifier)
            put("origin", p.origin)
            put("pairUrl", p.pairUrl)
            put("startUrl", p.startUrl)
            if (p.iconUrl != null) put("iconUrl", p.iconUrl)
            put("createdAtMs", p.createdAtMs)
        }
        val ctx = requireNotNull(appContext) { "Context required for persistent pairing store" }
        SecureTokenStore.putString(ctx, KEY_PENDING_PAIRING, obj.toString())
        prefs.edit().remove(KEY_PENDING_PAIRING).apply()
    }

    private fun loadPendingPairing(): PendingPairing? {
        val ctx = appContext ?: return null
        val raw = SecureTokenStore.migrateFromPlaintext(ctx, PREFS_NAME, KEY_PENDING_PAIRING, KEY_PENDING_PAIRING)
            ?: return null
        return runCatching {
            val o = JSONObject(raw)
            PendingPairing(
                program = o.getString("program"),
                displayName = o.optString("displayName").ifBlank { o.getString("program") },
                state = o.getString("state"),
                verifier = o.getString("verifier"),
                origin = o.getString("origin"),
                pairUrl = o.getString("pairUrl"),
                startUrl = o.getString("startUrl"),
                iconUrl = o.optString("iconUrl").takeIf { it.isNotBlank() && it != "null" },
                createdAtMs = o.getLong("createdAtMs")
            )
        }.getOrNull()
    }

    private fun clearPendingPairing() {
        appContext?.let { SecureTokenStore.remove(it, KEY_PENDING_PAIRING) }
        prefs.edit().remove(KEY_PENDING_PAIRING).apply()
    }

    companion object {
        private const val PREFS_NAME = "lookout_program_pairing"
        private const val KEY_LINKED_PROGRAMS = "linked_programs_v1"
        private const val KEY_PENDING_PAIRING = "pending_pairing_v1"
        private const val KEY_TOKEN_PREFIX = "device_token_"
        private const val PENDING_TTL_MS = 10 * 60_000L

        private val sharedHttp: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(20, TimeUnit.SECONDS)
                .writeTimeout(20, TimeUnit.SECONDS)
                .build()
        }

        fun parseProgramsJson(rawJson: String): List<LookoutProgram> {
            val root = JSONObject(rawJson)
            val arr = root.optJSONArray("programs") ?: return emptyList()
            return buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val name = o.optString("name").trim()
                    if (name.isBlank()) continue
                    val displayName = o.optString("displayName").trim().ifBlank { name }
                    val newSessionUrl = o.optString("newSessionUrl").trim()
                    val iconUrl = o.optString("iconUrl").takeIf { it.isNotBlank() && it != "null" }
                    val pairUrl = o.optString("pairUrl").takeIf { it.isNotBlank() && it != "null" }
                    val startUrl = o.optString("startUrl").takeIf { it.isNotBlank() && it != "null" }
                    add(
                        LookoutProgram(
                            name = name,
                            displayName = displayName,
                            newSessionUrl = newSessionUrl,
                            iconUrl = iconUrl,
                            pairUrl = pairUrl,
                            startUrl = startUrl
                        )
                    )
                }
            }
        }

        fun isAcceptableEndpoint(raw: String?): Boolean {
            if (raw.isNullOrBlank()) return false
            return try {
                val u = java.net.URI(raw)
                when (u.scheme?.lowercase()) {
                    "https" -> !u.host.isNullOrBlank()
                    "http" -> u.host == "localhost" || u.host == "127.0.0.1"
                    else -> false
                }
            } catch (_: Exception) {
                false
            }
        }

        fun originOf(raw: String): String? {
            return try {
                val u = java.net.URI(raw)
                val scheme = u.scheme?.lowercase() ?: return null
                val host = u.host?.lowercase() ?: return null
                val portPart = if (u.port > 0 && !((scheme == "https" && u.port == 443) || (scheme == "http" && u.port == 80))) {
                    ":${u.port}"
                } else {
                    ""
                }
                "$scheme://$host$portPart"
            } catch (_: Exception) {
                null
            }
        }

        fun randomBase64Url(numBytes: Int): String {
            val bytes = ByteArray(numBytes)
            SecureRandom().nextBytes(bytes)
            return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        }

        fun sha256Base64Url(verifier: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(StandardCharsets.UTF_8))
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
        }

        fun buildPairUrl(pairUrl: String, challenge: String, state: String, deviceLabel: String): String {
            val sep = if (pairUrl.contains('?')) "&" else "?"
            val enc = { s: String -> URLEncoder.encode(s, StandardCharsets.UTF_8.name()) }
            return "${pairUrl}${sep}challenge=${enc(challenge)}&state=${enc(state)}&device=${enc(deviceLabel)}"
        }

        fun parsePairCallback(raw: String): Pair<String, String>? {
            val trimmed = raw.trim()
            val basePart = trimmed.substringBefore('?').substringBefore('#')
            val uri = runCatching { java.net.URI(basePart) }.getOrNull() ?: return null
            if (!uri.scheme.equals("lookout", ignoreCase = true) || !uri.host.equals("pair", ignoreCase = true)) {
                return null
            }
            val query = trimmed.substringAfter('?', "").substringBefore('#')
            if (query.isBlank()) return null
            val params = query.split('&').mapNotNull { part ->
                val idx = part.indexOf('=')
                if (idx <= 0) null
                else {
                    val k = part.substring(0, idx)
                    val rawVal = part.substring(idx + 1)
                    val v = runCatching { java.net.URLDecoder.decode(rawVal.replace("+", "%2B"), StandardCharsets.UTF_8.name()) }.getOrElse { rawVal }
                    k to v
                }
            }.toMap()
            val code = params["code"]?.trim().orEmpty()
            val state = params["state"]?.trim().orEmpty()
            if (code.isBlank() || state.isBlank() || code.length > 512 || state.length > 512) return null
            return code to state
        }
    }
}
