package com.partofcosmos.lookout.protocol

import java.util.Locale
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * 1:1 port of official hackclub/lookout's RecordingClock (`crates/lookout-session/src/clock.rs`).
 *
 * Rules:
 * 1. Cloud Credit Mode caps local interpolation at `intervalSeconds + slackSeconds` (60 + 15 = 75s)
 *    so multi-MB clip upload jitter never freezes the clock at an xx:00 boundary.
 * 2. `baseSeconds` and displayed time are strictly forward-only while active (never jumps 01:05 -> 01:00).
 * 3. When `baseSeconds` advances on server confirmation, any overshoot above the new base is carried
 *    into the anchor (clamped to `slackSeconds`) so the clock continues smoothly.
 *    If a duplicate/stale confirm arrives (`serverTrackedSeconds <= baseSeconds`), the anchor is NOT reset.
 * 4. `beginHold()` freezes "now" during Pause/Stop flush (up to 12s budget); `releaseHold()` resumes if
 *    the transition fails.
 * 5. `onSourceLoss()` / `onSessionInactive(dropInterpolatedRemainder = true)` drops the unconfirmed
 *    interpolated remainder back to server-confirmed `baseSeconds` (no inflated frozen timer).
 * - Local Offline Studio Mode (`unboundedLocal = true`): counts continuously past 01:00 with zero freeze.
 */
class SessionTimerRatchet(
    private var intervalSeconds: Int = 60,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private var slackSeconds: Int = DEFAULT_INTERPOLATION_SLACK_SECS
) {
    @Volatile
    var baseSeconds: Int = 0
        private set
    private var highestDisplaySeconds: Int = 0
    private var lastSyncMs: Long = 0L
    private var holdNowMs: Long? = null
    private var active: Boolean = false
    private var unboundedLocal: Boolean = false

    @Synchronized
    fun configure(
        intervalSeconds: Int = 60,
        unboundedLocal: Boolean = false,
        slackSeconds: Int = DEFAULT_INTERPOLATION_SLACK_SECS
    ) {
        this.intervalSeconds = intervalSeconds.coerceAtLeast(1)
        this.unboundedLocal = unboundedLocal
        this.slackSeconds = slackSeconds.coerceAtLeast(0)
    }

    @Synchronized
    fun restoreBaseSeconds(savedSeconds: Int) {
        if (savedSeconds > baseSeconds) {
            baseSeconds = savedSeconds
            if (savedSeconds > highestDisplaySeconds) {
                highestDisplaySeconds = savedSeconds
            }
        }
    }

    @Synchronized
    fun reset() {
        baseSeconds = 0
        highestDisplaySeconds = 0
        lastSyncMs = 0L
        holdNowMs = null
        active = false
        unboundedLocal = false
    }

    @Synchronized
    fun startTicking(nowMs: Long = clockMs()) {
        holdNowMs = null
        lastSyncMs = nowMs
        active = true
        if (baseSeconds > highestDisplaySeconds) {
            highestDisplaySeconds = baseSeconds
        }
    }

    @Synchronized
    fun beginHold(nowMs: Long = clockMs()) {
        if (holdNowMs == null) {
            holdNowMs = nowMs
        }
    }

    @Synchronized
    fun releaseHold() {
        holdNowMs = null
    }

    @Synchronized
    fun onServerTrackedSeconds(serverTrackedSeconds: Int, nowMs: Long = clockMs()) {
        if (serverTrackedSeconds > baseSeconds) {
            val effectiveNow = holdNowMs ?: nowMs
            val prevDisplay = if (active) getDisplaySeconds(effectiveNow) else baseSeconds
            baseSeconds = serverTrackedSeconds
            val overshootSec = (prevDisplay - serverTrackedSeconds).coerceIn(0, slackSeconds)
            lastSyncMs = effectiveNow - overshootSec * 1_000L
            highestDisplaySeconds = max(highestDisplaySeconds, serverTrackedSeconds + overshootSec)
        }
    }

    @Synchronized
    fun commitLocalProgress(nowMs: Long = clockMs()): Int {
        if (active && unboundedLocal) {
            val effectiveNow = holdNowMs ?: nowMs
            val elapsedS = floor((effectiveNow - lastSyncMs).coerceAtLeast(0L) / 1000.0).toInt()
            if (elapsedS > 0) {
                baseSeconds += elapsedS
                highestDisplaySeconds = max(highestDisplaySeconds, baseSeconds)
                lastSyncMs += elapsedS * 1_000L
            }
        }
        return baseSeconds
    }

    @Synchronized
    fun onSourceLoss(finalServerTracked: Int? = null, nowMs: Long = clockMs()) {
        onSessionInactive(
            finalServerTracked = finalServerTracked,
            dropInterpolatedRemainder = true,
            nowMs = nowMs
        )
    }

    @Synchronized
    fun onSessionInactive(
        finalServerTracked: Int? = null,
        nowMs: Long = clockMs(),
        dropInterpolatedRemainder: Boolean = false
    ) {
        if (dropInterpolatedRemainder) {
            if (finalServerTracked != null && finalServerTracked > baseSeconds) {
                baseSeconds = finalServerTracked
            }
            highestDisplaySeconds = baseSeconds
        } else {
            val currentDisplay = getDisplaySeconds(nowMs)
            if (currentDisplay > baseSeconds) {
                baseSeconds = currentDisplay
            }
            if (finalServerTracked != null && finalServerTracked > baseSeconds) {
                baseSeconds = finalServerTracked
            }
            highestDisplaySeconds = max(highestDisplaySeconds, baseSeconds)
        }
        holdNowMs = null
        active = false
    }

    @Synchronized
    fun getDisplaySeconds(nowMs: Long = clockMs()): Int {
        if (!active) return baseSeconds
        val effectiveNow = holdNowMs ?: nowMs
        val elapsedS = floor((effectiveNow - lastSyncMs).coerceAtLeast(0L) / 1000.0).toInt()
        val raw = if (unboundedLocal) {
            baseSeconds + elapsedS
        } else {
            val cap = intervalSeconds + slackSeconds
            baseSeconds + min(cap, elapsedS)
        }
        if (raw > highestDisplaySeconds) {
            highestDisplaySeconds = raw
        }
        return highestDisplaySeconds
    }

    companion object {
        const val DEFAULT_INTERPOLATION_SLACK_SECS = 15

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
