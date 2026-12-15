package com.partofcosmos.lookout.protocol

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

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
    val plugin: String = "lookout-android/3.0.0",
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
        fun fromJson(obj: JSONObject, fallbackProject: String = "lookout-android"): HeartbeatPayload {
            val safeFallback = fallbackProject.ifBlank { "lookout-android" }
            return HeartbeatPayload(
                id = obj.optString("_id").ifBlank { UUID.randomUUID().toString() },
                entity = obj.optString("entity", "unknown"),
                type = obj.optString("type", "app"),
                time = obj.optDouble("time", System.currentTimeMillis() / 1000.0),
                project = obj.optString("project").ifBlank { safeFallback },
                language = obj.optString("language", "Other"),
                category = obj.optString("category", "coding"),
                editor = obj.optString("editor", "Lookout"),
                operatingSystem = obj.optString("operating_system", "Android"),
                machine = obj.optString("machine", "Android"),
                plugin = obj.optString("plugin", "lookout-android/3.0.0"),
                isWrite = obj.optBoolean("is_write", true),
                branch = obj.optString("branch").takeIf { it.isNotBlank() && it != "null" },
                lines = if (obj.has("lines") && !obj.isNull("lines")) obj.optInt("lines") else null,
                lineno = if (obj.has("lineno") && !obj.isNull("lineno")) obj.optInt("lineno") else null,
                cursorpos = if (obj.has("cursorpos") && !obj.isNull("cursorpos")) obj.optInt("cursorpos") else null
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

    val cachedCount: Int
        get() = countCache.get()

    @Volatile
    private var nextAllowedDrainMs: Long = 0L

    @Volatile
    private var backoffMs: Long = 30_000L

    private fun queueFile(context: Context): File =
        File(context.applicationContext.filesDir, QUEUE_FILE)

    suspend fun enqueue(context: Context, items: List<HeartbeatPayload>): Int =
        withContext(Dispatchers.IO) {
            if (items.isEmpty()) return@withContext count(context)
            mutex.withLock {
                val all = readAllLocked(context).toMutableList()
                all.addAll(items)
                val cutoff = (System.currentTimeMillis() / 1000.0) - MAX_AGE_SEC
                val pruned = all.filter { it.time >= cutoff }.takeLast(MAX_QUEUE_SIZE)
                writeAllLocked(context, pruned)
                countCache.set(pruned.size)
                pruned.size
            }
        }

    suspend fun count(context: Context): Int = withContext(Dispatchers.IO) {
        val cached = countCache.get()
        if (cached >= 0) return@withContext cached
        mutex.withLock {
            val again = countCache.get()
            if (again >= 0) return@withLock again
            val size = readAllLocked(context).size
            countCache.set(size)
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

            var synced = 0
            var dropped = 0
            var authFailed = false
            var lastError: String? = null
            var remainingCount = 0

            while (true) {
                val batch = mutex.withLock {
                    val all = readAllLocked(context)
                    countCache.set(all.size)
                    remainingCount = all.size
                    all.take(BATCH_SIZE)
                }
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

                if (res.authFailed) {
                    authFailed = true
                    lastError = res.message
                    nextAllowedDrainMs = System.currentTimeMillis() + 60_000L
                    break
                }

                val removeIndices = res.acceptedIndices + res.rejectedPermanentIndices
                if (removeIndices.isEmpty()) {
                    // Transient 429 / 5xx -> keep batch and back off
                    lastError = res.message
                    nextAllowedDrainMs = System.currentTimeMillis() + backoffMs
                    backoffMs = (backoffMs * 2L).coerceAtMost(300_000L)
                    break
                }

                synced += res.acceptedIndices.size
                dropped += res.rejectedPermanentIndices.size
                backoffMs = 30_000L
                nextAllowedDrainMs = 0L

                val removedIds = removeIndices.mapNotNull { idx -> batch.getOrNull(idx)?.id }.toHashSet()
                remainingCount = mutex.withLock {
                    val current = readAllLocked(context)
                    val updated = current.filterNot { it.id in removedIds }
                    writeAllLocked(context, updated)
                    countCache.set(updated.size)
                    updated.size
                }

                if (removeIndices.size < batch.size) {
                    lastError = res.message
                    break
                }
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

    private fun readAllLocked(context: Context): List<HeartbeatPayload> {
        val f = queueFile(context)
        if (!f.exists()) return emptyList()
        return runCatching {
            f.readLines().mapNotNull { line ->
                val trimmed = line.trim()
                if (trimmed.isBlank()) null
                else runCatching { HeartbeatPayload.fromJson(JSONObject(trimmed)) }.getOrNull()
            }
        }.getOrDefault(emptyList())
    }

    private fun writeAllLocked(context: Context, items: List<HeartbeatPayload>) {
        val target = queueFile(context)
        val tmp = File(target.parentFile, "$QUEUE_FILE.tmp")
        if (items.isEmpty()) {
            runCatching { target.delete() }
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
            target.delete()
            tmp.renameTo(target)
        }
    }
}
