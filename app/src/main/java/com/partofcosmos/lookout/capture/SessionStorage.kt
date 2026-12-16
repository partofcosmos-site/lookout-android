package com.partofcosmos.lookout.capture

import android.content.Context
import com.partofcosmos.lookout.protocol.SessionLifecycleStatus
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.min

data class SessionCheckpoint(
    val token: String,
    val isLocalMode: Boolean,
    val clipsMode: Boolean,
    val localIntervalSec: Int,
    val status: SessionLifecycleStatus,
    val trackedSeconds: Int,
    val displaySeconds: Int,
    val screenshotCount: Int,
    val panelUrl: String? = null,
    val redirectUrl: String? = null,
    val localMp4Path: String? = null,
    val updatedAtMs: Long = System.currentTimeMillis()
)

/**
 * Durable crash-proof session storage under `filesDir/sessions/<token>/` (immune to OS/Device Care cache wipes)
 * with fsync + atomic rename `session.json` checkpoints (and `.bak` fallback) for instant recovery after LMK/reboot.
 */
object SessionStorage {
    private const val SESSIONS_DIR = "sessions"
    private const val CHECKPOINT_FILE = "session.json"
    private const val CHECKPOINT_BACKUP_FILE = "session.json.bak"

    private val dirLocks = ConcurrentHashMap<String, Any>()

    private fun dirLockKey(sessionDir: File): String =
        runCatching { sessionDir.canonicalPath }.getOrElse { sessionDir.absolutePath }

    private fun dirLockFor(sessionDir: File): Any =
        dirLocks.computeIfAbsent(dirLockKey(sessionDir)) { Any() }

    private fun moveAtomically(src: File, dst: File): Boolean {
        val atomicMoved = runCatching {
            Files.move(
                src.toPath(),
                dst.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE
            )
            true
        }.getOrDefault(false)
        if (atomicMoved) return true

        val replaceMoved = runCatching {
            Files.move(
                src.toPath(),
                dst.toPath(),
                StandardCopyOption.REPLACE_EXISTING
            )
            true
        }.getOrDefault(false)
        if (replaceMoved) return true

        if (src.renameTo(dst)) return true

        // Safe backup-and-swap fallback: never delete dst without a backup to restore on failure.
        val parent = dst.parentFile ?: return false
        val swapBak = File(parent, "${dst.name}.swap")
        val hadDst = dst.exists()
        if (hadDst) {
            if (swapBak.exists()) swapBak.delete()
            if (!dst.renameTo(swapBak)) return false
        }
        return if (src.renameTo(dst)) {
            if (swapBak.exists()) runCatching { swapBak.delete() }
            true
        } else {
            if (hadDst && swapBak.exists()) runCatching { swapBak.renameTo(dst) }
            false
        }
    }

    private fun isValidJpegFile(file: File): Boolean {
        val len = file.length()
        if (len < 4L) return false
        return runCatching {
            RandomAccessFile(file, "r").use { raf ->
                val b0 = raf.read()
                val b1 = raf.read()
                if (b0 != 0xFF || b1 != 0xD8) return@use false

                val tailLen = min(len, 16L).toInt()
                val tail = ByteArray(tailLen)
                raf.seek(len - tailLen)
                raf.readFully(tail)
                for (i in tailLen - 2 downTo 0) {
                    if ((tail[i].toInt() and 0xFF) == 0xFF && (tail[i + 1].toInt() and 0xFF) == 0xD9) {
                        return@use true
                    }
                }
                false
            }
        }.getOrDefault(false)
    }

    private fun parseFrameIndex(file: File): Int? =
        file.name.removePrefix("frame_").removeSuffix(".jpg").toIntOrNull()

    fun sessionsRoot(context: Context): File =
        File(context.applicationContext.filesDir, SESSIONS_DIR).apply { mkdirs() }

    fun sanitizeToken(token: String): String =
        token.replace(Regex("[^A-Za-z0-9_-]"), "_").take(64).ifBlank { "default" }

    fun sessionDirFor(context: Context, token: String): File =
        File(sessionsRoot(context), sanitizeToken(token)).apply { mkdirs() }

    fun frameFile(sessionDir: File, frameIndex: Int): File =
        File(sessionDir, String.format(Locale.ROOT, "frame_%06d.jpg", frameIndex))

    fun writeFrameAtomic(sessionDir: File, frameIndex: Int, jpegBytes: ByteArray): File {
        if (!sessionDir.exists()) sessionDir.mkdirs()
        val target = frameFile(sessionDir, frameIndex)
        val tmp = File(sessionDir, "${target.name}.tmp")
        try {
            tmp.outputStream().use { fos ->
                fos.write(jpegBytes)
                fos.flush()
                runCatching { fos.fd.sync() }
            }
            if (!moveAtomically(tmp, target)) {
                throw IOException("Atomic move failed for ${target.name}")
            }
            return target
        } finally {
            if (tmp.exists()) {
                runCatching { tmp.delete() }
            }
        }
    }

    fun listFramesSorted(sessionDir: File): List<File> {
        val raw = sessionDir.listFiles { f ->
            f.isFile && f.name.startsWith("frame_") && f.name.endsWith(".jpg") && isValidJpegFile(f)
        }?.toList().orEmpty()
        return raw.sortedBy { f -> parseFrameIndex(f) ?: Int.MAX_VALUE }
    }

    fun writeCheckpointAtomic(sessionDir: File, cp: SessionCheckpoint) {
        synchronized(dirLockFor(sessionDir)) {
            runCatching {
                if (!sessionDir.exists()) sessionDir.mkdirs()
                val obj = JSONObject().apply {
                    put("schemaVersion", 1)
                    put("token", cp.token)
                    put("isLocalMode", cp.isLocalMode)
                    put("clipsMode", cp.clipsMode)
                    put("localIntervalSec", cp.localIntervalSec)
                    put("status", cp.status.raw)
                    put("trackedSeconds", cp.trackedSeconds)
                    put("displaySeconds", cp.displaySeconds)
                    put("screenshotCount", cp.screenshotCount)
                    if (!cp.panelUrl.isNullOrBlank()) put("panelUrl", cp.panelUrl)
                    if (!cp.redirectUrl.isNullOrBlank()) put("redirectUrl", cp.redirectUrl)
                    if (!cp.localMp4Path.isNullOrBlank()) put("localMp4Path", cp.localMp4Path)
                    put("updatedAtMs", cp.updatedAtMs)
                }
                val tmp = File(sessionDir, "$CHECKPOINT_FILE.tmp")
                val target = File(sessionDir, CHECKPOINT_FILE)
                val backup = File(sessionDir, CHECKPOINT_BACKUP_FILE)
                val backupTmp = File(sessionDir, "$CHECKPOINT_BACKUP_FILE.tmp")
                try {
                    tmp.outputStream().use { fos ->
                        fos.write(obj.toString().toByteArray(Charsets.UTF_8))
                        fos.flush()
                        runCatching { fos.fd.sync() }
                    }
                    if (target.exists() && target.length() > 0L) {
                        runCatching {
                            Files.copy(
                                target.toPath(),
                                backupTmp.toPath(),
                                StandardCopyOption.REPLACE_EXISTING
                            )
                            moveAtomically(backupTmp, backup)
                        }
                    }
                    moveAtomically(tmp, target)
                } finally {
                    if (tmp.exists()) runCatching { tmp.delete() }
                    if (backupTmp.exists()) runCatching { backupTmp.delete() }
                }
            }
        }
    }

    private fun parseCheckpointFile(file: File): SessionCheckpoint? {
        if (!file.exists() || file.length() == 0L) return null
        return runCatching {
            val obj = JSONObject(file.readText(Charsets.UTF_8))
            val token = obj.optString("token")
            if (token.isBlank()) return@runCatching null
            SessionCheckpoint(
                token = token,
                isLocalMode = obj.optBoolean("isLocalMode", true),
                clipsMode = obj.optBoolean("clipsMode", false),
                localIntervalSec = obj.optInt("localIntervalSec", 5),
                status = SessionLifecycleStatus.fromRaw(obj.optString("status", "idle")),
                trackedSeconds = obj.optInt("trackedSeconds", 0),
                displaySeconds = obj.optInt("displaySeconds", 0),
                screenshotCount = obj.optInt("screenshotCount", 0),
                panelUrl = obj.optString("panelUrl").takeIf { it.isNotBlank() && it != "null" },
                redirectUrl = obj.optString("redirectUrl").takeIf { it.isNotBlank() && it != "null" },
                localMp4Path = obj.optString("localMp4Path").takeIf { it.isNotBlank() && it != "null" },
                updatedAtMs = obj.optLong("updatedAtMs", file.lastModified())
            )
        }.getOrNull()
    }

    fun readCheckpoint(sessionDir: File): SessionCheckpoint? {
        return synchronized(dirLockFor(sessionDir)) {
            parseCheckpointFile(File(sessionDir, CHECKPOINT_FILE))
                ?: parseCheckpointFile(File(sessionDir, CHECKPOINT_BACKUP_FILE))
        }
    }

    fun findInterruptedSessions(context: Context): List<Pair<File, SessionCheckpoint>> {
        val root = sessionsRoot(context)
        val dirs = root.listFiles { f -> f.isDirectory } ?: return emptyList()
        return dirs.mapNotNull { dir ->
            val cp = readCheckpoint(dir) ?: return@mapNotNull null
            if (cp.status == SessionLifecycleStatus.ACTIVE || cp.status == SessionLifecycleStatus.PAUSED) {
                val frames = listFramesSorted(dir)
                if (frames.isNotEmpty()) {
                    val maxIndex = frames.mapNotNull { parseFrameIndex(it) }.maxOrNull() ?: 0
                    val nextCount = maxOf(cp.screenshotCount, frames.size, maxIndex)
                    dir to cp.copy(screenshotCount = nextCount)
                } else null
            } else null
        }.sortedByDescending { it.second.updatedAtMs }
    }

    fun deleteSessionDir(context: Context, token: String) {
        runCatching {
            val dir = File(sessionsRoot(context), sanitizeToken(token))
            val lockKey = dirLockKey(dir)
            if (dir.exists()) dir.deleteRecursively()
            dirLocks.remove(lockKey)
            // Also clean legacy cacheDir path if present
            val legacy = File(File(context.applicationContext.cacheDir, "local_sessions"), sanitizeToken(token))
            if (legacy.exists()) legacy.deleteRecursively()
        }
    }

    fun deleteFramesOnly(context: Context, token: String) {
        runCatching {
            val dir = File(sessionsRoot(context), sanitizeToken(token))
            if (dir.exists()) {
                dir.listFiles { f ->
                    f.isFile && f.name.startsWith("frame_") && (f.name.endsWith(".jpg") || f.name.endsWith(".jpg.tmp"))
                }?.forEach { it.delete() }
            }
        }
    }
}
