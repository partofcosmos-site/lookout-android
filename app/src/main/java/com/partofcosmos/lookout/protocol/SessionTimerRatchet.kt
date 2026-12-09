package com.partofcosmos.lookout.protocol

import java.util.Locale
import kotlin.math.floor
import kotlin.math.min

/**
 * Monotonic session timer ratchet.
 * - Cloud Credit Mode: caps local interpolation at `intervalSeconds` (60s) between server confirmations.
 * - Local Offline Studio Mode (`unboundedLocal = true`): counts continuously past 01:00 with zero freeze.
 */
class SessionTimerRatchet(
    private var intervalSeconds: Int = 60,
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {
    var baseSeconds: Int = 0
        private set
    private var lastSyncMs: Long = 0L
    private var active: Boolean = false
    private var unboundedLocal: Boolean = false

    fun configure(intervalSeconds: Int = 60, unboundedLocal: Boolean = false) {
        this.intervalSeconds = intervalSeconds.coerceAtLeast(1)
        this.unboundedLocal = unboundedLocal
    }

    fun restoreBaseSeconds(savedSeconds: Int) {
        if (savedSeconds > baseSeconds) {
            baseSeconds = savedSeconds
        }
    }

    fun reset() {
        baseSeconds = 0
        lastSyncMs = 0L
        active = false
        unboundedLocal = false
    }

    fun startTicking(nowMs: Long = clockMs()) {
        lastSyncMs = nowMs
        active = true
    }

    fun onServerTrackedSeconds(serverTrackedSeconds: Int, nowMs: Long = clockMs()) {
        if (serverTrackedSeconds > baseSeconds) {
            baseSeconds = serverTrackedSeconds
        }
        lastSyncMs = nowMs
    }

    fun commitLocalProgress(nowMs: Long = clockMs()): Int {
        if (active && unboundedLocal) {
            val elapsedS = floor((nowMs - lastSyncMs).coerceAtLeast(0L) / 1000.0).toInt()
            if (elapsedS > 0) {
                baseSeconds += elapsedS
                lastSyncMs = nowMs
            }
        }
        return baseSeconds
    }

    fun onSessionInactive(finalServerTracked: Int? = null, nowMs: Long = clockMs()) {
        val currentDisplay = getDisplaySeconds(nowMs)
        if (currentDisplay > baseSeconds) {
            baseSeconds = currentDisplay
        }
        if (finalServerTracked != null && finalServerTracked > baseSeconds) {
            baseSeconds = finalServerTracked
        }
        active = false
    }

    fun getDisplaySeconds(nowMs: Long = clockMs()): Int {
        if (!active) return baseSeconds
        val elapsedS = floor((nowMs - lastSyncMs).coerceAtLeast(0L) / 1000.0).toInt()
        return if (unboundedLocal) {
            baseSeconds + elapsedS
        } else {
            baseSeconds + min(intervalSeconds, elapsedS)
        }
    }

    companion object {
        fun formatDuration(totalSeconds: Int): String {
            val safe = totalSeconds.coerceAtLeast(0)
            val h = safe / 3600
            val m = (safe % 3600) / 60
            val s = safe % 60
            return if (h > 0) {
                String.format(Locale.ROOT, "%d:%02d:%02d", h, m, s)
            } else {
                String.format(Locale.ROOT, "%02d:%02d", m, s)
            }
        }
    }
}
