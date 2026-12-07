package com.partofcosmos.lookout.capture

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.os.Process
import com.partofcosmos.lookout.BuildConfig
import com.partofcosmos.lookout.protocol.CodingAppRegistry
import com.partofcosmos.lookout.protocol.HackatimeClient
import com.partofcosmos.lookout.protocol.HackatimeHeartbeatQueue
import com.partofcosmos.lookout.protocol.HackatimeTodayStats
import com.partofcosmos.lookout.protocol.HeartbeatPayload
import com.partofcosmos.lookout.protocol.QueueDrainResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class HackatimeLiveState(
    val lastApp: String? = null,
    val lastPackage: String? = null,
    val lastSentAtMs: Long = 0L,
    val heartbeatsSent: Int = 0,
    val queuedCount: Int = 0,
    val todayText: String? = null,
    val todaySeconds: Long = 0L,
    val proxyRunning: Boolean = false,
    val lastError: String? = null
)

object HackatimeTracker {
    private const val HEARTBEAT_INTERVAL_MS = 60_000L
    private const val COLD_LOOKBACK_MS = 15 * 60_000L
    private const val WARM_OVERLAP_MS = 5_000L
    private const val MAX_WARM_WINDOW_MS = 120_000L
    private const val STATS_FALLBACK_WINDOW_MS = 30 * 60_000L
    private const val STATS_REFRESH_INTERVAL_MS = 180_000L

    private val _liveState = MutableStateFlow(HackatimeLiveState())
    val liveState: StateFlow<HackatimeLiveState> = _liveState.asStateFlow()

    private val tickMutex = Mutex()

    @Volatile
    private var lastHeartbeatAtMs: Long = 0L

    @Volatile
    private var lastStatsRefreshAtMs: Long = 0L

    @Volatile
    private var lastKnownForegroundPackage: String? = null

    @Volatile
    private var lastEventQueryMs: Long = 0L

    fun hasUsageStatsPermission(context: Context): Boolean {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager ?: return false
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            appOps.unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName
            )
        } else {
            @Suppress("DEPRECATION")
            appOps.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName
            )
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    /**
     * Stateful foreground package detector eliminating the 20-second UsageStatsManager blind spot:
     * - Queries incrementally with 5s overlap (15m on cold start).
     * - Preserves `lastKnownForegroundPackage` while the user stays in the same coding app for >20s.
     * - Clears cache on SCREEN_NON_INTERACTIVE / KEYGUARD_SHOWN.
     * - Falls back to `queryUsageStats(INTERVAL_DAILY)` on cold start when event buffer is empty.
     */
    fun detectForegroundPackage(context: Context): String? {
        if (!hasUsageStatsPermission(context)) return null
        val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager ?: return null
        val now = System.currentTimeMillis()
        val queryStart = if (lastEventQueryMs > 0L) {
            (lastEventQueryMs - WARM_OVERLAP_MS).coerceAtLeast(now - MAX_WARM_WINDOW_MS)
        } else {
            now - COLD_LOOKBACK_MS
        }

        val events = runCatching { usm.queryEvents(queryStart, now) }.getOrNull()
        val resumeType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            UsageEvents.Event.ACTIVITY_RESUMED
        } else {
            @Suppress("DEPRECATION")
            UsageEvents.Event.MOVE_TO_FOREGROUND
        }

        var latestPkg: String? = null
        var latestTs = 0L
        var screenLockedAt = 0L

        if (events != null) {
            val event = UsageEvents.Event()
            while (events.hasNextEvent()) {
                events.getNextEvent(event)
                when (event.eventType) {
                    resumeType -> {
                        val pkg = event.packageName
                        if (!pkg.isNullOrBlank() && event.timeStamp >= latestTs) {
                            latestTs = event.timeStamp
                            latestPkg = pkg
                        }
                    }
                    UsageEvents.Event.SCREEN_NON_INTERACTIVE,
                    UsageEvents.Event.KEYGUARD_SHOWN -> {
                        if (event.timeStamp >= screenLockedAt) {
                            screenLockedAt = event.timeStamp
                        }
                    }
                }
            }
        }
        lastEventQueryMs = now

        if (screenLockedAt > latestTs) {
            lastKnownForegroundPackage = null
        }
        if (latestPkg != null) {
            lastKnownForegroundPackage = latestPkg
            return latestPkg
        }
        lastKnownForegroundPackage?.let { return it }

        // Cold-start fallback when user was already inside a coding app before Lookout started
        val stats = runCatching {
            usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, now - STATS_FALLBACK_WINDOW_MS, now)
        }.getOrNull().orEmpty()
        val best = stats
            .filter {
                !it.packageName.isNullOrBlank() &&
                    it.packageName != "com.android.systemui" &&
                    !it.packageName.contains("launcher", ignoreCase = true)
            }
            .maxByOrNull {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) it.lastTimeVisible else it.lastTimeUsed
            }
            ?.packageName
        if (best != null) {
            lastKnownForegroundPackage = best
        }
        return best
    }

    fun updateTodayStats(text: String?, totalSeconds: Long = 0L) {
        _liveState.update {
            it.copy(
                todayText = text?.takeIf { t -> t.isNotBlank() },
                todaySeconds = totalSeconds.coerceAtLeast(0L)
            )
        }
    }

    fun setProxyRunning(running: Boolean) {
        _liveState.update { it.copy(proxyRunning = running) }
    }

    fun setQueuedCount(count: Int) {
        _liveState.update { it.copy(queuedCount = count.coerceAtLeast(0)) }
    }

    fun onDrainResult(drain: QueueDrainResult, lastEditor: String? = null, lastPkg: String? = null) {
        val now = System.currentTimeMillis()
        _liveState.update { st ->
            st.copy(
                lastApp = lastEditor ?: st.lastApp,
                lastPackage = lastPkg ?: st.lastPackage,
                lastSentAtMs = if (drain.syncedCount > 0) now else st.lastSentAtMs,
                heartbeatsSent = st.heartbeatsSent + drain.syncedCount,
                queuedCount = drain.remainingCount,
                lastError = drain.lastError
            )
        }
    }

    suspend fun refreshTodayStats(
        context: Context,
        client: HackatimeClient,
        force: Boolean = false
    ): HackatimeTodayStats? {
        val apiKey = HackatimeClient.getApiKey(context)
        if (apiKey.isBlank()) return null
        val now = System.currentTimeMillis()
        if (!force && (now - lastStatsRefreshAtMs) < STATS_REFRESH_INTERVAL_MS) return null
        return runCatching { client.fetchTodayStats(apiKey) }
            .onSuccess { stats ->
                lastStatsRefreshAtMs = now
                updateTodayStats(stats.text, stats.totalSeconds)
            }
            .getOrNull()
    }

    suspend fun tickHeartbeatIfDue(
        context: Context,
        client: HackatimeClient,
        fallbackPackage: String? = null,
        force: Boolean = false
    ) {
        if (!HackatimeClient.isEnabled(context)) return
        val apiKey = HackatimeClient.getApiKey(context)
        if (apiKey.isBlank()) return

        val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        if (!force && powerManager != null && !powerManager.isInteractive) return

        tickMutex.withLock {
            val now = System.currentTimeMillis()
            if (!force && (now - lastHeartbeatAtMs) < HEARTBEAT_INTERVAL_MS) {
                // Still opportunistically drain any offline queued heartbeats
                val drain = HackatimeHeartbeatQueue.drain(context, client, apiKey, force = false)
                if (drain.syncedCount > 0 || drain.lastError != null) {
                    onDrainResult(drain)
                }
                return
            }

            val detected = detectForegroundPackage(context) ?: fallbackPackage?.takeIf { it.isNotBlank() }
            val activePackage = detected ?: if (force) context.packageName else return

            val allowed = CodingAppRegistry.isTrackAllAppsEnabled(context) ||
                activePackage in CodingAppRegistry.getTrackedPackages(context) ||
                force
            if (!allowed) return

            val appLabel = resolveAppLabel(context, activePackage)
            val (editor, language, category) = CodingAppRegistry.resolveMetadata(activePackage, appLabel)
            val project = HackatimeClient.getProject(context).ifBlank { "lookout-android" }

            val payload = HeartbeatPayload(
                entity = activePackage,
                type = "app",
                time = now / 1000.0,
                project = project,
                language = language,
                category = category,
                editor = editor,
                operatingSystem = "Android",
                machine = (Build.MODEL ?: "Android").ifBlank { "Android" },
                plugin = "lookout-android/${BuildConfig.VERSION_NAME}",
                isWrite = true
            )

            lastHeartbeatAtMs = now
            val qSize = HackatimeHeartbeatQueue.enqueue(context, listOf(payload))
            setQueuedCount(qSize)

            val drain = HackatimeHeartbeatQueue.drain(context, client, apiKey, force = force)
            onDrainResult(drain, lastEditor = editor, lastPkg = activePackage)
            if (drain.syncedCount > 0) {
                refreshTodayStats(context, client, force = false)
            }
        }
    }

    private fun resolveAppLabel(context: Context, packageName: String): String? = runCatching {
        val pm = context.packageManager
        val appInfo = pm.getApplicationInfo(packageName, 0)
        pm.getApplicationLabel(appInfo)?.toString()?.takeIf { it.isNotBlank() }
    }.getOrNull()
}
