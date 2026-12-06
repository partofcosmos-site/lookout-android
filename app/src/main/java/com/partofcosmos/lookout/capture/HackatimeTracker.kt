package com.partofcosmos.lookout.capture

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.os.Process
import com.partofcosmos.lookout.protocol.CodingAppRegistry
import com.partofcosmos.lookout.protocol.HackatimeClient
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class HackatimeLiveState(
    val lastApp: String? = null,
    val lastSentAtMs: Long = 0L,
    val heartbeatsSent: Int = 0,
    val todayText: String? = null,
    val lastError: String? = null
)

object HackatimeTracker {
    private const val HEARTBEAT_INTERVAL_MS = 60_000L
    private const val USAGE_LOOKBACK_MS = 20_000L

    private val _liveState = MutableStateFlow(HackatimeLiveState())
    val liveState: StateFlow<HackatimeLiveState> = _liveState.asStateFlow()

    private val tickMutex = Mutex()

    @Volatile
    private var lastHeartbeatAtMs: Long = 0L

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

    fun detectForegroundPackage(context: Context): String? {
        if (!hasUsageStatsPermission(context)) return null
        val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager ?: return null
        val now = System.currentTimeMillis()
        val events = runCatching { usm.queryEvents(now - USAGE_LOOKBACK_MS, now) }.getOrNull() ?: return null

        val targetEventType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            UsageEvents.Event.ACTIVITY_RESUMED
        } else {
            @Suppress("DEPRECATION")
            UsageEvents.Event.MOVE_TO_FOREGROUND
        }

        val event = UsageEvents.Event()
        var latestPackage: String? = null
        var latestTimestamp = 0L
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            val pkg = event.packageName
            if (event.eventType == targetEventType && !pkg.isNullOrBlank() && event.timeStamp >= latestTimestamp) {
                latestTimestamp = event.timeStamp
                latestPackage = pkg
            }
        }
        return latestPackage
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
        if (powerManager != null && !powerManager.isInteractive) return

        tickMutex.withLock {
            val now = System.currentTimeMillis()
            if (!force && (now - lastHeartbeatAtMs) < HEARTBEAT_INTERVAL_MS) return

            val activePackage = detectForegroundPackage(context)
                ?: fallbackPackage?.takeIf { it.isNotBlank() }
                ?: context.packageName

            val allowed = CodingAppRegistry.isTrackAllAppsEnabled(context) ||
                activePackage in CodingAppRegistry.getTrackedPackages(context) ||
                force
            if (!allowed) return

            val appLabel = resolveAppLabel(context, activePackage)
            val (editor, language, category) = CodingAppRegistry.resolveMetadata(activePackage, appLabel)
            val project = HackatimeClient.getProject(context).ifBlank { "lookout-android" }

            val result = runCatching {
                client.pushHeartbeat(
                    apiKey = apiKey,
                    entity = activePackage,
                    project = project,
                    editor = editor,
                    language = language,
                    category = category
                )
            }

            result.onSuccess { heartbeat ->
                if (heartbeat.accepted) {
                    lastHeartbeatAtMs = now
                    _liveState.update { state ->
                        state.copy(
                            lastApp = editor,
                            lastSentAtMs = now,
                            heartbeatsSent = state.heartbeatsSent + 1,
                            lastError = null
                        )
                    }
                } else {
                    _liveState.update { state ->
                        state.copy(
                            lastApp = editor,
                            lastError = "HTTP ${heartbeat.httpCode}: ${heartbeat.message}"
                        )
                    }
                }
            }.onFailure { err ->
                _liveState.update { state ->
                    state.copy(
                        lastApp = editor,
                        lastError = err.message ?: "Heartbeat request failed"
                    )
                }
            }
        }
    }

    private fun resolveAppLabel(context: Context, packageName: String): String? = runCatching {
        val pm = context.packageManager
        val appInfo = pm.getApplicationInfo(packageName, 0)
        pm.getApplicationLabel(appInfo)?.toString()?.takeIf { it.isNotBlank() }
    }.getOrNull()
}
