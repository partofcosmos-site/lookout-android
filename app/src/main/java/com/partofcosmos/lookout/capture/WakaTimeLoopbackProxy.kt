package com.partofcosmos.lookout.capture

import android.content.Context
import android.util.Base64
import com.partofcosmos.lookout.protocol.HackatimeClient
import com.partofcosmos.lookout.protocol.HackatimeHeartbeatQueue
import com.partofcosmos.lookout.protocol.HeartbeatPayload
import com.partofcosmos.lookout.protocol.SecureTokenStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap

/**
 * Pure-JDK localhost WakaTime/Hackatime loopback proxy (`127.0.0.1:47123`).
 * Bypasses Android 16/17 SELinux Unix-socket blocks so Termux (`wakatime-cli`, `vim-wakatime`,
 * `hackatime-ls`, `terminal-wakatime`, `code-server`) and Acode push rich file/language/branch
 * heartbeats directly into Lookout's offline queue without ever storing the real API key on disk.
 */
object WakaTimeLoopbackProxy {
    const val PORT = 47123
    private const val TOKEN_KEY = "wakatime_loopback_token_v1"
    private const val MAX_BODY_BYTES = 262_144
    private const val MAX_CONCURRENT_CLIENTS = 8
    private const val SOCKET_TIMEOUT_MS = 5_000

    @Volatile
    private var serverSocket: ServerSocket? = null

    @Volatile
    private var acceptJob: Job? = null

    @Volatile
    private var drainJob: Job? = null

    @Volatile
    private var pendingRedrain: Boolean = false

    @Volatile
    private var pendingEditor: String? = null

    @Volatile
    private var pendingEntity: String? = null

    @Volatile
    private var cachedLocalToken: String? = null

    @Volatile
    private var starting: Boolean = false

    @Volatile
    var isRunning: Boolean = false
        private set

    private val concurrencyLimiter = Semaphore(MAX_CONCURRENT_CLIENTS)
    private val activeSockets = ConcurrentHashMap.newKeySet<Socket>()

    fun getOrCreateLocalToken(context: Context): String {
        val existing = SecureTokenStore.getString(context, TOKEN_KEY)
        if (!existing.isNullOrBlank()) {
            cachedLocalToken = existing
            return existing
        }
        cachedLocalToken?.takeIf { it.isNotBlank() }?.let { cached ->
            SecureTokenStore.putString(context, TOKEN_KEY, cached)
            return cached
        }
        val bytes = ByteArray(24)
        SecureRandom().nextBytes(bytes)
        val created = "lk_" + Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        val persisted: Any = SecureTokenStore.putString(context, TOKEN_KEY, created)
        cachedLocalToken = created
        if (persisted == false) {
            // Keystore temporarily unavailable; keep in-memory token so proxy auth stays consistent
            // and retry persistence on the next getOrCreateLocalToken call.
        }
        return created
    }

    fun start(context: Context, scope: CoroutineScope, client: HackatimeClient) {
        synchronized(this) {
            if (isRunning || starting || acceptJob?.isActive == true) return
            val appCtx = context.applicationContext ?: context
            val localToken = getOrCreateLocalToken(appCtx)
            starting = true
            acceptJob = scope.launch(Dispatchers.IO) {
                val srv = runCatching {
                    ServerSocket().apply {
                        reuseAddress = true
                        bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), PORT), 16)
                    }
                }.getOrNull()
                if (srv == null) {
                    synchronized(this@WakaTimeLoopbackProxy) {
                        starting = false
                        isRunning = false
                        serverSocket = null
                    }
                    HackatimeTracker.setProxyRunning(false)
                    return@launch
                }
                synchronized(this@WakaTimeLoopbackProxy) {
                    if (!starting) {
                        runCatching { srv.close() }
                        return@launch
                    }
                    serverSocket = srv
                    starting = false
                    isRunning = true
                }
                HackatimeTracker.setProxyRunning(true)
                try {
                    while (isActive && isRunning && !srv.isClosed) {
                        val sock = try {
                            srv.accept()
                        } catch (_: IOException) {
                            if (!isRunning || !isActive || srv.isClosed) break
                            delay(100L)
                            continue
                        }
                        runCatching { sock.soTimeout = SOCKET_TIMEOUT_MS }
                        activeSockets.add(sock)
                        launch(Dispatchers.IO) {
                            try {
                                concurrencyLimiter.withPermit {
                                    handleSocket(appCtx, sock, localToken, client, scope)
                                }
                            } finally {
                                activeSockets.remove(sock)
                                runCatching { sock.close() }
                            }
                        }
                    }
                } finally {
                    synchronized(this@WakaTimeLoopbackProxy) {
                        starting = false
                        isRunning = false
                        if (serverSocket === srv) {
                            serverSocket = null
                        }
                    }
                    HackatimeTracker.setProxyRunning(false)
                    runCatching { srv.close() }
                }
            }
        }
    }

    fun stop() {
        synchronized(this) {
            starting = false
            isRunning = false
            pendingRedrain = false
            HackatimeTracker.setProxyRunning(false)
            runCatching { serverSocket?.close() }
            serverSocket = null
            acceptJob?.cancel()
            acceptJob = null
            drainJob?.cancel()
            drainJob = null
            activeSockets.forEach { sock -> runCatching { sock.close() } }
            activeSockets.clear()
        }
    }

    private suspend fun handleSocket(
        context: Context,
        sock: Socket,
        expectedToken: String,
        client: HackatimeClient,
        scope: CoroutineScope
    ) {
        sock.use { s ->
            s.soTimeout = SOCKET_TIMEOUT_MS
            val input = BufferedInputStream(s.getInputStream())
            val headerBytes = readUntilHeadersEnd(input) ?: return
            val headerStr = String(headerBytes, Charsets.ISO_8859_1)
            val lines = headerStr.split("\r\n")
            val reqLine = lines.firstOrNull()?.trim()?.split(Regex("\\s+")) ?: return
            if (reqLine.size < 2) return
            val method = reqLine[0].uppercase()
            val path = reqLine[1].substringBefore('?')

            val headers = mutableMapOf<String, String>()
            for (i in 1 until lines.size) {
                val idx = lines[i].indexOf(':')
                if (idx > 0) {
                    headers[lines[i].substring(0, idx).trim().lowercase()] = lines[i].substring(idx + 1).trim()
                }
            }
            val corsOrigin = resolveCorsOrigin(headers["origin"])

            val allowedHosts = setOf("127.0.0.1:$PORT", "localhost:$PORT", "[::1]:$PORT")
            val hostHeader = headers["host"]?.lowercase()
            if (hostHeader == null || hostHeader !in allowedHosts) {
                writeResponse(s, 403, "Forbidden", """{"error":"forbidden host"}""", corsOrigin)
                return
            }

            if (method == "OPTIONS") {
                writeResponse(s, 204, "No Content", "", corsOrigin)
                return
            }

            if (method == "GET" && path == "/health") {
                val q = HackatimeHeartbeatQueue.count(context)
                writeResponse(s, 200, "OK", """{"ok":true,"port":$PORT,"queued":$q}""", corsOrigin)
                return
            }

            if (!verifyAuth(headers["authorization"], expectedToken)) {
                writeResponse(s, 401, "Unauthorized", """{"error":"invalid local proxy token"}""", corsOrigin)
                return
            }

            val isChunked = headers["transfer-encoding"]?.contains("chunked", ignoreCase = true) == true
            val rawContentLength = headers["content-length"]
            val contentLength = if (!isChunked && rawContentLength != null) {
                rawContentLength.toIntOrNull() ?: run {
                    writeResponse(s, 400, "Bad Request", """{"error":"invalid content-length"}""", corsOrigin)
                    return
                }
            } else {
                0
            }
            if (contentLength < 0) {
                writeResponse(s, 400, "Bad Request", """{"error":"invalid content-length"}""", corsOrigin)
                return
            }
            if (contentLength > MAX_BODY_BYTES) {
                writeResponse(s, 413, "Payload Too Large", """{"error":"body too large"}""", corsOrigin)
                return
            }

            if (headers["expect"]?.contains("100-continue", ignoreCase = true) == true) {
                runCatching {
                    val os = s.getOutputStream()
                    os.write("HTTP/1.1 100 Continue\r\n\r\n".toByteArray(Charsets.ISO_8859_1))
                    os.flush()
                }
            }

            val bodyBytes = when {
                isChunked -> {
                    when (val chunked = readChunkedBody(input, MAX_BODY_BYTES)) {
                        ChunkedReadResult.TooLarge -> {
                            writeResponse(s, 413, "Payload Too Large", """{"error":"body too large"}""", corsOrigin)
                            return
                        }
                        ChunkedReadResult.Malformed -> {
                            writeResponse(s, 400, "Bad Request", """{"error":"malformed chunked body"}""", corsOrigin)
                            return
                        }
                        is ChunkedReadResult.Ok -> chunked.bytes
                    }
                }
                contentLength > 0 -> {
                    readExact(input, contentLength) ?: run {
                        writeResponse(s, 400, "Bad Request", """{"error":"incomplete body"}""", corsOrigin)
                        return
                    }
                }
                else -> ByteArray(0)
            }
            val bodyStr = String(bodyBytes, Charsets.UTF_8).trim()

            when {
                method == "GET" && path.endsWith("/statusbar/today") -> {
                    val live = HackatimeTracker.liveState.value
                    val text = live.todayText ?: "0 mins"
                    val secs = live.todaySeconds
                    val json = JSONObject().put(
                        "data",
                        JSONObject().put(
                            "grand_total",
                            JSONObject().put("text", text).put("total_seconds", secs)
                        )
                    )
                    writeResponse(s, 200, "OK", json.toString(), corsOrigin)
                }

                method == "POST" && (path.endsWith("/heartbeats") || path.endsWith("/heartbeats.bulk")) -> {
                    val fallbackProject = HackatimeClient.getProject(context).ifBlank { "lookout-android" }
                    val parsed = parseHeartbeats(bodyStr, fallbackProject)
                    if (parsed.isEmpty()) {
                        writeResponse(s, 400, "Bad Request", """{"error":"no heartbeats"}""", corsOrigin)
                        return
                    }
                    val qSize = HackatimeHeartbeatQueue.enqueue(context, parsed)
                    HackatimeTracker.setQueuedCount(qSize)

                    val respArr = JSONArray()
                    repeat(parsed.size) {
                        respArr.put(JSONArray().put(JSONObject()).put(201))
                    }
                    val code = if (path.endsWith(".bulk")) 201 else 202
                    val statusText = if (code == 201) "Created" else "Accepted"
                    writeResponse(s, code, statusText, JSONObject().put("responses", respArr).toString(), corsOrigin)

                    val realApiKey = HackatimeClient.getApiKey(context)
                    if (realApiKey.isNotBlank()) {
                        val lastEditor = parsed.last().editor
                        val lastEntity = parsed.last().entity
                        scheduleAsyncDrain(scope, context, client, realApiKey, lastEditor, lastEntity)
                    }
                }

                else -> writeResponse(s, 404, "Not Found", """{"error":"unknown route"}""", corsOrigin)
            }
        }
    }

    private fun scheduleAsyncDrain(
        scope: CoroutineScope,
        context: Context,
        client: HackatimeClient,
        apiKey: String,
        lastEditor: String,
        lastEntity: String
    ) {
        synchronized(this) {
            pendingEditor = lastEditor
            pendingEntity = lastEntity
            if (drainJob?.isActive == true) {
                pendingRedrain = true
                return
            }
            pendingRedrain = false
            drainJob = scope.launch(Dispatchers.IO) {
                while (true) {
                    val editor = pendingEditor
                    val entity = pendingEntity
                    runCatching {
                        val drain = HackatimeHeartbeatQueue.drain(context, client, apiKey)
                        if (drain.syncedCount > 0) {
                            HackatimeTracker.onDrainResult(drain, editor, entity)
                        } else if (drain.lastError != null) {
                            HackatimeTracker.onDrainResult(drain)
                        }
                    }
                    val shouldLoop = synchronized(this@WakaTimeLoopbackProxy) {
                        if (pendingRedrain && isRunning) {
                            pendingRedrain = false
                            true
                        } else {
                            false
                        }
                    }
                    if (!shouldLoop) break
                }
            }
        }
    }

    private fun resolveCorsOrigin(originHeader: String?): String {
        val raw = originHeader?.trim().orEmpty()
        if (raw.isEmpty()) return "*"
        val lower = raw.lowercase()
        val isLocalhost = lower.startsWith("http://127.0.0.1") ||
            lower.startsWith("http://localhost") ||
            lower.startsWith("https://127.0.0.1") ||
            lower.startsWith("https://localhost")
        return if (isLocalhost && !raw.contains('\r') && !raw.contains('\n')) raw else "*"
    }

    private sealed class ChunkedReadResult {
        data class Ok(val bytes: ByteArray) : ChunkedReadResult()
        object TooLarge : ChunkedReadResult()
        object Malformed : ChunkedReadResult()
    }

    private fun readChunkedBody(input: BufferedInputStream, maxBytes: Int): ChunkedReadResult {
        val out = ByteArrayOutputStream(1024)
        while (true) {
            val sizeLine = readCrLfLine(input) ?: return ChunkedReadResult.Malformed
            val hexSize = sizeLine.substringBefore(';').trim()
            if (hexSize.isEmpty()) return ChunkedReadResult.Malformed
            val chunkSize = hexSize.toIntOrNull(16) ?: return ChunkedReadResult.Malformed
            if (chunkSize < 0) return ChunkedReadResult.Malformed
            if (chunkSize == 0) {
                // Consume optional trailer headers until blank line
                while (true) {
                    val trailer = readCrLfLine(input) ?: break
                    if (trailer.isEmpty()) break
                }
                return ChunkedReadResult.Ok(out.toByteArray())
            }
            if (out.size() + chunkSize > maxBytes) {
                return ChunkedReadResult.TooLarge
            }
            val chunk = readExact(input, chunkSize) ?: return ChunkedReadResult.Malformed
            out.write(chunk)
            // Consume trailing CRLF after chunk payload
            val cr = input.read()
            if (cr == '\r'.code) {
                val lf = input.read()
                if (lf != '\n'.code) return ChunkedReadResult.Malformed
            } else if (cr != '\n'.code) {
                return ChunkedReadResult.Malformed
            }
        }
    }

    private fun readCrLfLine(input: BufferedInputStream): String? {
        val buf = ByteArrayOutputStream(64)
        while (buf.size() < 4096) {
            val b = input.read()
            if (b == -1) return null
            if (b == '\n'.code) {
                val bytes = buf.toByteArray()
                val len = if (bytes.isNotEmpty() && bytes.last() == '\r'.code.toByte()) bytes.size - 1 else bytes.size
                return String(bytes, 0, len, Charsets.ISO_8859_1)
            }
            buf.write(b)
        }
        return null
    }

    private fun verifyAuth(authHeader: String?, expectedToken: String): Boolean {
        if (authHeader.isNullOrBlank()) return false
        val expectedBytes = expectedToken.toByteArray(Charsets.UTF_8)
        if (authHeader.startsWith("Bearer ", ignoreCase = true)) {
            val candidateBytes = authHeader.substring(7).trim().toByteArray(Charsets.UTF_8)
            return MessageDigest.isEqual(candidateBytes, expectedBytes)
        }
        if (authHeader.startsWith("Basic ", ignoreCase = true)) {
            val decoded = runCatching {
                String(Base64.decode(authHeader.substring(6).trim(), Base64.DEFAULT), Charsets.UTF_8)
            }.getOrDefault("")
            val candidateBytes = decoded.substringBefore(':').trim().toByteArray(Charsets.UTF_8)
            return MessageDigest.isEqual(candidateBytes, expectedBytes)
        }
        return false
    }

    private fun parseHeartbeats(bodyStr: String, fallbackProject: String): List<HeartbeatPayload> {
        if (bodyStr.isBlank()) return emptyList()
        return runCatching {
            if (bodyStr.startsWith("[")) {
                val arr = JSONArray(bodyStr)
                (0 until arr.length()).mapNotNull { i ->
                    arr.optJSONObject(i)?.let { HeartbeatPayload.fromJson(it, fallbackProject) }
                }
            } else {
                val obj = JSONObject(bodyStr)
                val nested = obj.optJSONObject("hackatime")?.optJSONArray("heartbeats")
                if (nested != null) {
                    (0 until nested.length()).mapNotNull { i ->
                        nested.optJSONObject(i)?.let { HeartbeatPayload.fromJson(it, fallbackProject) }
                    }
                } else {
                    listOf(HeartbeatPayload.fromJson(obj, fallbackProject))
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun readUntilHeadersEnd(input: BufferedInputStream): ByteArray? {
        val out = ByteArrayOutputStream(512)
        var state = 0
        while (out.size() < 16_384) {
            val b = input.read()
            if (b == -1) return null
            out.write(b)
            state = when {
                state == 0 && b == '\r'.code -> 1
                state == 1 && b == '\n'.code -> 2
                state == 2 && b == '\r'.code -> 3
                state == 3 && b == '\n'.code -> return out.toByteArray()
                else -> 0
            }
        }
        return null
    }

    private fun readExact(input: BufferedInputStream, count: Int): ByteArray? {
        val buf = ByteArray(count)
        var offset = 0
        while (offset < count) {
            val n = input.read(buf, offset, count - offset)
            if (n <= 0) return null
            offset += n
        }
        return buf
    }

    private fun writeResponse(
        sock: Socket,
        code: Int,
        reason: String,
        body: String,
        corsOrigin: String = "*"
    ) {
        val bodyBytes = body.toByteArray(Charsets.UTF_8)
        val headers = buildString {
            append("HTTP/1.1 $code $reason\r\n")
            append("Content-Type: application/json; charset=utf-8\r\n")
            append("Content-Length: ${bodyBytes.size}\r\n")
            append("Access-Control-Allow-Origin: $corsOrigin\r\n")
            append("Access-Control-Allow-Headers: Authorization, Content-Type, X-Machine-Name\r\n")
            append("Access-Control-Allow-Methods: GET, POST, OPTIONS\r\n")
            append("Connection: close\r\n\r\n")
        }
        runCatching {
            val os = sock.getOutputStream()
            os.write(headers.toByteArray(Charsets.ISO_8859_1))
            if (bodyBytes.isNotEmpty()) os.write(bodyBytes)
            os.flush()
        }
    }
}
