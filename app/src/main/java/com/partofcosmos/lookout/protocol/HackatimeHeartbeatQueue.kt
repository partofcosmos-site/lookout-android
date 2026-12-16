package com.partofcosmos.lookout.protocol

import android.content.Context
import com.partofcosmos.lookout.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

data class HeartbeatPayload(
    val id: String = UUID.randomUUID().toString(),
    val entity: String,
    val type: String = "app",
    val time: Double,
    val project: String,
    val language: String,
    val category: String = "coding",
    val editor: String,
    val operatingSystem: String = "Android",
    val machine: String = "Android",
    val plugin: String = DEFAULT_PLUGIN,
    val isWrite: Boolean = true,
    val branch: String? = null,
    val lines: Int? = null,
    val lineno: Int? = null,
    val cursorpos: Int? = null
) {
    fun toApiJson(): JSONObject = JSONObject().apply {
        put("entity", entity)
        put("type", type)
        put("time", time)
        put("project", project)
        put("language", language)
        put("category", category)
        put("editor", editor)
        put("operating_system", operatingSystem)
        put("machine", machine)
        put("plugin", plugin)
        put("is_write", isWrite)
        if (!branch.isNullOrBlank()) put("branch", branch)
        if (lines != null) put("lines", lines)
        if (lineno != null) put("lineno", lineno)
        if (cursorpos != null) put("cursorpos", cursorpos)
    }

    fun toQueueJson(): JSONObject = toApiJson().apply {
        put("_id", id)
    }

    companion object {
        val DEFAULT_PLUGIN: String by lazy {
            val ver = runCatching { BuildConfig.VERSION_NAME }
                .getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?: "4.3.0"
            "lookout-android/$ver"
        }

        private fun deterministicFallbackId(
            entity: String,
            type: String,
            time: Double,
            project: String,
            language: String,
            category: String,
            editor: String,
            operatingSystem: String,
            machine: String,
            plugin: String,
            isWrite: Boolean,
            branch: String?,
            lines: Int?,
            lineno: Int?,
            cursorpos: Int?
        ): String {
            val canonical = buildString {
                append(entity).append('|')
                append(type).append('|')
                append(time.toBits()).append('|')
                append(project).append('|')
                append(language).append('|')
                append(category).append('|')
                append(editor).append('|')
                append(operatingSystem).append('|')
                append(machine).append('|')
                append(plugin).append('|')
                append(isWrite).append('|')
                append(branch.orEmpty()).append('|')
                append(lines ?: -1).append('|')
                append(lineno ?: -1).append('|')
                append(cursorpos ?: -1)
            }
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(canonical.toByteArray(StandardCharsets.UTF_8))
            val hex = StringBuilder(36).append("det_")
            for (i in 0 until 16) {
                val v = digest[i].toInt() and 0xFF
                hex.append("0123456789abcdef"[v ushr 4])
                hex.append("0123456789abcdef"[v and 0x0F])
            }
            return hex.toString()
        }

        fun fromJson(obj: JSONObject, fallbackProject: String = "lookout-android"): HeartbeatPayload {
            val safeFallback = fallbackProject.ifBlank { "lookout-android" }
            val entity = obj.optString("entity", "unknown")
            val type = obj.optString("type", "app")
            val time = obj.optDouble("time", System.currentTimeMillis() / 1000.0)
            val project = obj.optString("project").ifBlank { safeFallback }
            val language = obj.optString("language", "Other")
            val category = obj.optString("category", "coding")
            val editor = obj.optString("editor", "Lookout")
            val operatingSystem = obj.optString("operating_system", "Android")
            val machine = obj.optString("machine", "Android")
            val plugin = if (obj.has("plugin") && !obj.isNull("plugin")) {
                obj.optString("plugin").ifBlank { DEFAULT_PLUGIN }
            } else {
                DEFAULT_PLUGIN
            }
            val isWrite = obj.optBoolean("is_write", true)
            val branch = obj.optString("branch").takeIf { it.isNotBlank() && it != "null" }
            val lines = if (obj.has("lines") && !obj.isNull("lines")) obj.optInt("lines") else null
            val lineno = if (obj.has("lineno") && !obj.isNull("lineno")) obj.optInt("lineno") else null
            val cursorpos = if (obj.has("cursorpos") && !obj.isNull("cursorpos")) obj.optInt("cursorpos") else null
            val existingId = obj.optString("_id").trim()
            val resolvedId = if (existingId.isNotEmpty() && existingId != "null") {
                existingId
            } else {
                deterministicFallbackId(
                    entity = entity,
                    type = type,
                    time = time,
                    project = project,
                    language = language,
                    category = category,
                    editor = editor,
                    operatingSystem = operatingSystem,
                    machine = machine,
                    plugin = plugin,
                    isWrite = isWrite,
                    branch = branch,
                    lines = lines,
                    lineno = lineno,
                    cursorpos = cursorpos
                )
            }
            return HeartbeatPayload(
                id = resolvedId,
                entity = entity,
                type = type,
                time = time,
                project = project,
                language = language,
                category = category,
                editor = editor,
                operatingSystem = operatingSystem,
                machine = machine,
                plugin = plugin,
                isWrite = isWrite,
                branch = branch,
                lines = lines,
                lineno = lineno,
                cursorpos = cursorpos
            )
        }
    }
}

data class QueueDrainResult(
    val syncedCount: Int,
    val droppedPermanentCount: Int,
    val remainingCount: Int,
    val authFailed: Boolean = false,
    val lastError: String? = null
)

/**
 * Crash-safe JSONL offline heartbeat queue backed by `filesDir/hackatime_heartbeats.jsonl`.
 * Flushes in batches of up to 25 items via Hackatime's `/users/current/heartbeats.bulk` endpoint.
 */
object HackatimeHeartbeatQueue {
    private const val QUEUE_FILE = "hackatime_heartbeats.jsonl"
    private const val MAX_QUEUE_SIZE = 5_000
    private const val MAX_AGE_SEC = 7.0 * 24.0 * 3600.0
    private const val BATCH_SIZE = 25

    private val mutex = Mutex()
    private val drainMutex = Mutex()
    private val countCache = AtomicInteger(-1)
    private val cachedFilePath = AtomicReference<String?>(null)
    private val cachedFileMtime = AtomicLong(-1L)

    val cachedCount: Int
        get() = countCache.get()

    @Volatile
    private var nextAllowedDrainMs: Long = 0L

    @Volatile
    private var backoffMs: Long = 30_000L

    private fun queueFile(context: Context): File =
        File(context.applicationContext.filesDir, QUEUE_FILE)

    private fun syncCacheMetadata(file: File, size: Int) {
        cachedFilePath.set(file.absolutePath)
        cachedFileMtime.set(if (file.exists()) file.lastModified() else 0L)
        countCache.set(size)
    }

    suspend fun enqueue(context: Context, items: List<HeartbeatPayload>): Int =
        withContext(Dispatchers.IO) {
            if (items.isEmpty()) return@withContext count(context)
            mutex.withLock {
                val target = queueFile(context)
                val existing = try {
                    readAllOrThrowLocked(target)
                } catch (_: IOException) {
                    // Never overwrite or truncate the queue file on a transient read error
                    return@withLock countCache.get().coerceAtLeast(0)
                }
                val all = existing.toMutableList()
                all.addAll(items)
                val cutoff = (System.currentTimeMillis() / 1000.0) - MAX_AGE_SEC
                val pruned = all.filter { it.time >= cutoff }.takeLast(MAX_QUEUE_SIZE)
                try {
                    writeAllLocked(target, pruned)
                    syncCacheMetadata(target, pruned.size)
                    pruned.size
                } catch (_: IOException) {
                    countCache.get().coerceAtLeast(existing.size)
                }
            }
        }

    suspend fun count(context: Context): Int = withContext(Dispatchers.IO) {
        val target = queueFile(context)
        val path = target.absolutePath
        val mtime = if (target.exists()) target.lastModified() else 0L
        val cached = countCache.get()
        if (cached >= 0 && cachedFilePath.get() == path && cachedFileMtime.get() == mtime) {
            return@withContext cached
        }
        mutex.withLock {
            val mtimeLocked = if (target.exists()) target.lastModified() else 0L
            val again = countCache.get()
            if (again >= 0 && cachedFilePath.get() == path && cachedFileMtime.get() == mtimeLocked) {
                return@withLock again
            }
            val size = try {
                readAllOrThrowLocked(target).size
            } catch (_: IOException) {
                return@withLock countCache.get().coerceAtLeast(0)
            }
            syncCacheMetadata(target, size)
            size
        }
    }

    suspend fun drain(
        context: Context,
        client: HackatimeClient,
        apiKey: String,
        force: Boolean = false
    ): QueueDrainResult = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        if (!force && now < nextAllowedDrainMs) {
            return@withContext QueueDrainResult(
                syncedCount = 0,
                droppedPermanentCount = 0,
                remainingCount = count(context)
            )
        }
        drainMutex.withLock {
            val checkNow = System.currentTimeMillis()
            if (!force && checkNow < nextAllowedDrainMs) {
                return@withLock QueueDrainResult(
                    syncedCount = 0,
                    droppedPermanentCount = 0,
                    remainingCount = count(context)
                )
            }

            val target = queueFile(context)
            var synced = 0
            var dropped = 0
            var authFailed = false
            var lastError: String? = null
            var remainingCount = countCache.get().coerceAtLeast(0)

            while (true) {
                val batch = mutex.withLock {
                    val all = try {
                        readAllOrThrowLocked(target)
                    } catch (err: IOException) {
                        lastError = err.message ?: "Queue read error"
                        return@withLock null
                    }
                    syncCacheMetadata(target, all.size)
                    remainingCount = all.size
                    all.take(BATCH_SIZE)
                } ?: break

                if (batch.isEmpty()) break

                val res = try {
                    client.pushHeartbeatsBulk(apiKey, batch)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (err: Throwable) {
                    lastError = err.message ?: "Network error"
                    nextAllowedDrainMs = System.currentTimeMillis() + backoffMs
                    backoffMs = (backoffMs * 2L).coerceAtMost(300_000L)
                    break
                }

                val removeIndices = res.acceptedIndices + res.rejectedPermanentIndices
                if (removeIndices.isNotEmpty()) {
                    synced += res.acceptedIndices.size
                    dropped += res.rejectedPermanentIndices.size
                    val removedIds = removeIndices.mapNotNull { idx -> batch.getOrNull(idx)?.id }.toHashSet()
                    val updatedSize = mutex.withLock {
                        val current = try {
                            readAllOrThrowLocked(target)
                        } catch (err: IOException) {
                            lastError = err.message ?: "Queue read error"
                            return@withLock null
                        }
                        val updated = current.filterNot { it.id in removedIds }
                        try {
                            writeAllLocked(target, updated)
                            syncCacheMetadata(target, updated.size)
                            updated.size
                        } catch (err: IOException) {
                            lastError = err.message ?: "Queue write error"
                            null
                        }
                    }
                    if (updatedSize == null) break
                    remainingCount = updatedSize
                }

                if (res.authFailed) {
                    authFailed = true
                    lastError = res.message
                    nextAllowedDrainMs = System.currentTimeMillis() + 60_000L
                    break
                }

                if (removeIndices.isEmpty()) {
                    // Transient 429 / 5xx -> keep batch and back off
                    lastError = res.message
                    nextAllowedDrainMs = System.currentTimeMillis() + backoffMs
                    backoffMs = (backoffMs * 2L).coerceAtMost(300_000L)
                    break
                }

                if (removeIndices.size < batch.size) {
                    // Partial batch failure -> back off so stuck items don't tight-loop
                    lastError = res.message
                    nextAllowedDrainMs = System.currentTimeMillis() + backoffMs
                    backoffMs = (backoffMs * 2L).coerceAtMost(300_000L)
                    break
                }

                backoffMs = 30_000L
                nextAllowedDrainMs = 0L
            }

            QueueDrainResult(
                syncedCount = synced,
                droppedPermanentCount = dropped,
                remainingCount = remainingCount,
                authFailed = authFailed,
                lastError = lastError
            )
        }
    }

    @Throws(IOException::class)
    private fun readAllOrThrowLocked(f: File): List<HeartbeatPayload> {
        if (!f.exists()) return emptyList()
        return f.readLines(Charsets.UTF_8).mapNotNull { line ->
            val trimmed = line.trim()
            if (trimmed.isBlank()) null
            else runCatching { HeartbeatPayload.fromJson(JSONObject(trimmed)) }.getOrNull()
        }
    }

    @Throws(IOException::class)
    private fun writeAllLocked(target: File, items: List<HeartbeatPayload>) {
        val tmp = File(target.parentFile, "$QUEUE_FILE.tmp")
        if (items.isEmpty()) {
            if (target.exists() && !target.delete()) {
                throw IOException("Failed to delete empty queue file")
            }
            runCatching { tmp.delete() }
            return
        }
        tmp.outputStream().use { fos ->
            val sb = StringBuilder(items.size * 180)
            for (item in items) {
                sb.append(item.toQueueJson().toString()).append('\n')
            }
            fos.write(sb.toString().toByteArray(Charsets.UTF_8))
            fos.flush()
            runCatching { fos.fd.sync() }
        }
        if (!tmp.renameTo(target)) {
            if (target.exists() && !target.delete()) {
                throw IOException("Failed to replace queue file")
            }
            if (!tmp.renameTo(target)) {
                throw IOException("Failed to finalize queue file rename")
            }
        }
    }
}
