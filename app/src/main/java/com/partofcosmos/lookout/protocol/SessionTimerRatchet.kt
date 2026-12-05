package com.partofcosmos.lookout.protocol

import kotlin.math.floor
import kotlin.math.min

/**
 * Matches Hack Club Lookout's official `useSessionTimer` spec:
 * - Ratchets forward strictly from server-authoritative `trackedSeconds`.
 * - Interpolates locally between captures, capped at 1 capture interval (60s)
 *   so the display never overshoots if uploads stall.
 */
class SessionTimerRatchet(
    private val intervalSeconds: Int = 60,
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {
    var baseSeconds: Int = 0
        private set

    private var lastSyncMs: Long = clockMs()
    private var active: Boolean = false

    fun onServerTrackedSeconds(serverTracked: Int) {
        if (serverTracked > baseSeconds) {
            baseSeconds = serverTracked
            lastSyncMs = clockMs()
        }
    }

    fun startTicking() {
        active = true
        lastSyncMs = clockMs()
    }

    fun onSessionInactive(finalServerTracked: Int? = null) {
        val currentDisplay = getDisplaySeconds()
        active = false
        // Never regress backwards to 0 when /pause omits trackedSeconds
        val serverVal = finalServerTracked?.takeIf { it > 0 } ?: 0
        baseSeconds = maxOf(baseSeconds, serverVal, currentDisplay)
    }

    fun reset() {
        active = false
        baseSeconds = 0
        lastSyncMs = clockMs()
    }

    fun getDisplaySeconds(): Int {
        if (!active) return baseSeconds
        val elapsedS = floor((clockMs() - lastSyncMs).coerceAtLeast(0L) / 1000.0).toInt()
        return baseSeconds + min(intervalSeconds, elapsedS)
    }

    companion object {
        fun formatDuration(totalSeconds: Int): String {
            val safe = totalSeconds.coerceAtLeast(0)
            val hrs = safe / 3600
            val mins = (safe % 3600) / 60
            val secs = safe % 60
            return if (hrs > 0) {
                "%02d:%02d:%02d".format(hrs, mins, secs)
            } else {
                "%02d:%02d".format(mins, secs)
            }
        }
    }
}
