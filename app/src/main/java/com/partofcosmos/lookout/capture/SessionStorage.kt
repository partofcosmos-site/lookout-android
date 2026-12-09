package com.partofcosmos.lookout.capture

import android.content.Context
import com.partofcosmos.lookout.protocol.SessionLifecycleStatus
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.util.Locale
import java.nio.file.StandardCopyOption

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
 * with fsync + atomic rename `session.json` checkpoints for instant recovery after LMK/reboot.
 */
object SessionStorage {
    private const val SESSIONS_DIR = "sessions"
    private const val CHECKPOINT_FILE = "session.json"

    fun sessionsRoot(context: Context): File =
        File(context.applicationContext.filesDir, SESSIONS_DIR).apply { mkdirs() }

    fun sanitizeToken(token: String): String =
        token.replace(Regex("[^A-Za-z0-9_-]"), "_").take(64).ifBlank { "default" }

    fun sessionDirFor(context: Context, token: String): File =
        File(sessionsRoot(context), sanitizeToken(token)).apply { mkdirs() }

    fun frameFile(sessionDir: File, frameIndex: Int): File =
        File(sessionDir, String.format(Locale.ROOT, "frame_%06d.jpg", frameIndex))

    fun listFramesSorted(sessionDir: File): List<File> {
        val raw = sessionDir.listFiles { f ->
            f.isFile && f.name.startsWith("frame_") && f.name.endsWith(".jpg") && f.length() > 0L
        }?.toList().orEmpty()
        return raw.sortedBy { f ->
            f.name.removePrefix("frame_").removeSuffix(".jpg").toIntOrNull() ?: Int.MAX_VALUE
        }
    }

    fun writeCheckpointAtomic(sessionDir: File, cp: SessionCheckpoint) {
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
            tmp.outputStream().use { fos ->
                fos.write(obj.toString().toByteArray(Charsets.UTF_8))
                fos.flush()
                runCatching { fos.fd.sync() }
            }
            runCatching {
                Files.move(
                    tmp.toPath(),
                    target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE
                )
            }.onFailure {
                if (!tmp.renameTo(target)) {
                    target.delete()
                    tmp.renameTo(target)
                }
            }
        }
    }

    fun readCheckpoint(sessionDir: File): SessionCheckpoint? {
        val target = File(sessionDir, CHECKPOINT_FILE)
        if (!target.exists()) return null
        return runCatching {
            val obj = JSONObject(target.readText())
            SessionCheckpoint(
                token = obj.optString("token"),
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
                updatedAtMs = obj.optLong("updatedAtMs", target.lastModified())
            )
        }.getOrNull()
    }

    fun findInterruptedSessions(context: Context): List<Pair<File, SessionCheckpoint>> {
        val root = sessionsRoot(context)
        val dirs = root.listFiles { f -> f.isDirectory } ?: return emptyList()
        return dirs.mapNotNull { dir ->
            val cp = readCheckpoint(dir) ?: return@mapNotNull null
            if (cp.status == SessionLifecycleStatus.ACTIVE || cp.status == SessionLifecycleStatus.PAUSED) {
                val frames = listFramesSorted(dir)
                if (frames.isNotEmpty()) {
                    dir to cp.copy(screenshotCount = maxOf(cp.screenshotCount, frames.size))
                } else null
            } else null
        }.sortedByDescending { it.second.updatedAtMs }
    }

    fun deleteSessionDir(context: Context, token: String) {
        runCatching {
            sessionDirFor(context, token).deleteRecursively()
            // Also clean legacy cacheDir path if present
            File(File(context.applicationContext.cacheDir, "local_sessions"), sanitizeToken(token)).deleteRecursively()
        }
    }

    fun deleteFramesOnly(context: Context, token: String) {
        runCatching {
            val dir = sessionDirFor(context, token)
            listFramesSorted(dir).forEach { it.delete() }
            File(File(context.applicationContext.cacheDir, "local_sessions"), "latest_frame.jpg").delete()
        }
    }
}
