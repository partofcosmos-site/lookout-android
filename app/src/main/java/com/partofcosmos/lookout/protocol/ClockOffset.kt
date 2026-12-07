package com.partofcosmos.lookout.protocol

import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * 1:1 port of hackclub/lookout's ClockOffset estimator (`crates/lookout-session/src/clock_offset.rs`):
 * - Computes RTT-midpoint sample `s = serverMs - (sentMs + (recvMs - sentMs) / 2)`.
 * - Adopts immediately on first sample or step >= 10s; otherwise 75/25 EWMA smoothing.
 * - Applies correction only when |offsetMs| >= 2s deadband so healthy clocks stay untouched.
 */
class ClockOffset(
    private val localClockMs: () -> Long = { System.currentTimeMillis() }
) {
    private val lock = Any()
    private var offsetMsDouble: Double = 0.0
    private var samples: Long = 0L

    fun observe(serverMs: Long, sentAtMs: Long, recvAtMs: Long) {
        if (recvAtMs < sentAtMs) return // backward clock guard
        val midMs = sentAtMs + (recvAtMs - sentAtMs) / 2L
        val sample = (serverMs - midMs).toDouble()
        synchronized(lock) {
            val isStep = abs(sample - offsetMsDouble) >= STEP_MS
            offsetMsDouble = if (samples == 0L || isStep) {
                sample
            } else {
                0.75 * offsetMsDouble + 0.25 * sample
            }
            samples += 1L
        }
    }

    fun observeIso(serverTimeIso: String?, sentAtMs: Long, recvAtMs: Long) {
        if (serverTimeIso.isNullOrBlank()) return
        val serverMs = runCatching { Instant.parse(serverTimeIso).toEpochMilli() }.getOrNull() ?: return
        observe(serverMs, sentAtMs, recvAtMs)
    }

    fun observeHttpDate(httpDateHeader: String?, sentAtMs: Long, recvAtMs: Long) {
        if (httpDateHeader.isNullOrBlank()) return
        val serverMs = runCatching {
            ZonedDateTime.parse(httpDateHeader, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
        }.getOrNull() ?: return
        observe(serverMs, sentAtMs, recvAtMs)
    }

    fun offsetMs(): Long = synchronized(lock) {
        if (samples == 0L) 0L else offsetMsDouble.roundToLong()
    }

    fun isSignificant(): Boolean = abs(offsetMs()) >= DEADBAND_MS

    fun correct(localMs: Long): Long {
        val off = offsetMs()
        return if (abs(off) >= DEADBAND_MS) localMs + off else localMs
    }

    fun serverNowMs(): Long = correct(localClockMs())

    fun serverNowIso(): String = Instant.ofEpochMilli(serverNowMs()).toString()

    fun computeDelayMs(nextExpectedAtIso: String?, defaultMs: Long = 60_000L): Long {
        if (nextExpectedAtIso.isNullOrBlank()) return defaultMs
        return runCatching {
            val targetMs = Instant.parse(nextExpectedAtIso).toEpochMilli()
            (targetMs - serverNowMs()).coerceAtLeast(0L)
        }.getOrDefault(defaultMs)
    }

    companion object {
        private const val DEADBAND_MS = 2_000L
        private const val STEP_MS = 10_000.0
    }
}
