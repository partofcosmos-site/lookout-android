package com.partofcosmos.lookout.recall

import java.util.Locale

/**
 * Single indexed Recall frame snapshot tied to an encrypted vault segment.
 */
data class RecallFrameRecord(
    val id: Long = 0L,
    val timestampMs: Long,
    val packageName: String,
    val appLabel: String = "",
    val windowTitle: String = "",
    val ocrText: String,
    val segmentId: String,
    val offsetMs: Long = 0L,
    val dhash: Long = 0L,
    val redacted: Boolean = false
)

/**
 * Ranked FTS5 search hit returned from the local Recall index.
 */
data class RecallSearchHit(
    val frameId: Long,
    val timestampMs: Long,
    val packageName: String,
    val appLabel: String,
    val snippet: String,
    val segmentId: String,
    val offsetMs: Long,
    val rankScore: Double = 0.0
)

/**
 * Metadata describing an encrypted media segment stored inside the Recall vault.
 */
data class RecallSegmentMeta(
    val segmentId: String,
    val fileName: String,
    val startTimestampMs: Long,
    val endTimestampMs: Long,
    val sizeBytes: Long,
    val frameCount: Int,
    val codec: String = "video/avc",
    val encrypted: Boolean = true
) {
    val durationMs: Long
        get() = (endTimestampMs - startTimestampMs).coerceAtLeast(0L)
}

/**
 * Local-first retention policy for the Recall vault.
 * Defaults to a 24-hour rolling window and a 500 MB hard storage cap.
 */
data class RecallRetentionConfig(
    val maxAgeMs: Long = DEFAULT_MAX_AGE_MS,
    val maxStorageBytes: Long = DEFAULT_MAX_STORAGE_BYTES
) {
    init {
        require(maxAgeMs > 0L) { "maxAgeMs must be > 0" }
        require(maxStorageBytes > 0L) { "maxStorageBytes must be > 0" }
    }

    /**
     * Earliest timestamp still eligible for retention at [nowMs].
     */
    fun cutoffTimestampMs(nowMs: Long): Long = (nowMs - maxAgeMs).coerceAtLeast(0L)

    /**
     * Returns true when [segment] ended strictly before the retention window at [nowMs].
     */
    fun isExpired(segment: RecallSegmentMeta, nowMs: Long): Boolean {
        return (nowMs - segment.endTimestampMs) > maxAgeMs
    }

    /**
     * Returns how many bytes [segments] (plus optional [incomingBytes]) exceed [maxStorageBytes].
     */
    fun bytesOverCap(segments: List<RecallSegmentMeta>, incomingBytes: Long = 0L): Long {
        val currentBytes = segments.sumOf { it.sizeBytes.coerceAtLeast(0L) }
        val projected = currentBytes + incomingBytes.coerceAtLeast(0L)
        return (projected - maxStorageBytes).coerceAtLeast(0L)
    }

    /**
     * Computes the deterministic list of segments to evict in oldest-first order:
     * 1. All segments expired past [maxAgeMs] relative to [nowMs].
     * 2. Oldest remaining segments until total retained bytes + [incomingBytes] <= [maxStorageBytes].
     */
    fun selectSegmentsToEvict(
        segments: List<RecallSegmentMeta>,
        nowMs: Long,
        incomingBytes: Long = 0L
    ): List<RecallSegmentMeta> {
        if (segments.isEmpty()) return emptyList()

        val sorted = segments.sortedWith(
            compareBy<RecallSegmentMeta> { it.startTimestampMs }
                .thenBy { it.endTimestampMs }
                .thenBy { it.segmentId }
        )

        val toEvict = ArrayList<RecallSegmentMeta>()
        val retained = ArrayList<RecallSegmentMeta>(sorted.size)

        for (segment in sorted) {
            if (isExpired(segment, nowMs)) {
                toEvict.add(segment)
            } else {
                retained.add(segment)
            }
        }

        var projectedBytes = retained.sumOf { it.sizeBytes.coerceAtLeast(0L) } +
            incomingBytes.coerceAtLeast(0L)

        var idx = 0
        while (projectedBytes > maxStorageBytes && idx < retained.size) {
            val victim = retained[idx++]
            toEvict.add(victim)
            projectedBytes -= victim.sizeBytes.coerceAtLeast(0L)
        }

        return toEvict
    }

    companion object {
        const val DEFAULT_MAX_AGE_MS: Long = 24L * 60L * 60L * 1000L
        const val DEFAULT_MAX_STORAGE_BYTES: Long = 500L * 1024L * 1024L
    }
}

private const val MAX_FTS_TERMS = 8
private const val MAX_FTS_TOKEN_LENGTH = 64

/**
 * Sanitizes raw user search input into a safe SQLite FTS5 prefix MATCH expression.
 *
 * - Strips all SQL and FTS5 syntax/operator characters by keeping only Unicode letters and digits.
 * - Normalizes tokens to lowercase, caps individual token length, and caps total terms at 8.
 * - Wraps each token as `"term"*` so reserved FTS5 keywords (AND/OR/NOT/NEAR) are treated literally.
 * - Returns an empty string when no searchable tokens remain.
 */
fun sanitizeFtsQuery(raw: String): String {
    if (raw.isBlank()) return ""

    val cleaned = StringBuilder(raw.length)
    for (ch in raw) {
        cleaned.append(if (ch.isLetterOrDigit()) ch else ' ')
    }

    val tokens = cleaned
        .toString()
        .trim()
        .split(Regex("\\s+"))
        .asSequence()
        .filter { it.isNotEmpty() }
        .map { it.lowercase(Locale.ROOT).take(MAX_FTS_TOKEN_LENGTH) }
        .take(MAX_FTS_TERMS)
        .map { "\"$it\"*" }
        .toList()

    return tokens.joinToString(" ")
}
