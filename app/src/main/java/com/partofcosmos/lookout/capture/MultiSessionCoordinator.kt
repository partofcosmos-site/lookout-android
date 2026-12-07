package com.partofcosmos.lookout.capture

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class ProducerPhase { STOPPED, STANDBY, CAPTURING }

sealed interface MultiSessionPhase {
    data object Recording : MultiSessionPhase
    data object Paused : MultiSessionPhase
    data object Stopping : MultiSessionPhase
    data class Completed(val finalArtifactPath: String? = null, val publishedUrl: String? = null) : MultiSessionPhase
    data class Failed(val reason: String) : MultiSessionPhase
}

data class MultiSessionConfig(
    val id: String,
    val title: String,
    val sessionToken: String? = null,
    val projectLabel: String? = null,
)

data class MultiSessionSnapshot(
    val id: String,
    val title: String,
    val sessionToken: String?,
    val projectLabel: String?,
    val phase: MultiSessionPhase,
    val accumulatedActiveMs: Long,
    val resumedAtMs: Long?,
    val capturedFrames: Long,
    val droppedFrames: Long,
) {
    fun elapsedMs(nowMs: Long): Long =
        if (phase is MultiSessionPhase.Recording && resumedAtMs != null) {
            accumulatedActiveMs + (nowMs - resumedAtMs).coerceAtLeast(0L)
        } else {
            accumulatedActiveMs
        }
}

class SharedEncodedFrame(
    val sequenceId: Long,
    val capturedAtMs: Long,
    val width: Int,
    val height: Int,
    val jpegBytes: ByteArray,
)

/**
 * Single-Producer, Multi-Session Coordinator for Lookout Dual-Session Multitasking.
 * Allows two or more independent Lookout sessions (each with its own timer, token,
 * and pause/resume/stop lifecycle) to share ONE VirtualDisplay / Shizuku capture frame
 * without duplicating GPU readback or MediaProjection grants.
 */
class MultiSessionCoordinator(
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val maxConcurrentSessions: Int = 4,
    private val onProducerPhaseChanged: (ProducerPhase) -> Unit = {},
) {
    private class Slot(
        val config: MultiSessionConfig,
        val frameChannel: Channel<SharedEncodedFrame>,
        var snapshot: MultiSessionSnapshot,
    )

    private val mutex = Mutex()
    private val slots = LinkedHashMap<String, Slot>()

    private val _sessions = MutableStateFlow<Map<String, MultiSessionSnapshot>>(emptyMap())
    val sessions: StateFlow<Map<String, MultiSessionSnapshot>> = _sessions.asStateFlow()

    private val _producerPhase = MutableStateFlow(ProducerPhase.STOPPED)
    val producerPhase: StateFlow<ProducerPhase> = _producerPhase.asStateFlow()

    suspend fun startSession(config: MultiSessionConfig): Result<Channel<SharedEncodedFrame>> = mutex.withLock {
        if (slots.containsKey(config.id)) {
            return Result.failure(IllegalStateException("Session ${config.id} already exists"))
        }
        val activeCount = slots.values.count { !it.snapshot.phase.isTerminal() }
        if (activeCount >= maxConcurrentSessions) {
            return Result.failure(IllegalStateException("Concurrent session limit ($maxConcurrentSessions) reached"))
        }

        val now = clockMs()
        val channel = Channel<SharedEncodedFrame>(
            capacity = 4,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )
        val snapshot = MultiSessionSnapshot(
            id = config.id,
            title = config.title,
            sessionToken = config.sessionToken,
            projectLabel = config.projectLabel,
            phase = MultiSessionPhase.Recording,
            accumulatedActiveMs = 0L,
            resumedAtMs = now,
            capturedFrames = 0L,
            droppedFrames = 0L,
        )
        slots[config.id] = Slot(config, channel, snapshot)
        publishLocked()
        reconcileProducerLocked()
        Result.success(channel)
    }

    suspend fun pauseSession(id: String) = mutex.withLock {
        val slot = slots[id] ?: return@withLock
        if (slot.snapshot.phase !is MultiSessionPhase.Recording) return@withLock
        val now = clockMs()
        slot.snapshot = slot.snapshot.copy(
            phase = MultiSessionPhase.Paused,
            accumulatedActiveMs = slot.snapshot.elapsedMs(now),
            resumedAtMs = null,
        )
        publishLocked()
        reconcileProducerLocked()
    }

    suspend fun resumeSession(id: String) = mutex.withLock {
        val slot = slots[id] ?: return@withLock
        if (slot.snapshot.phase !is MultiSessionPhase.Paused) return@withLock
        slot.snapshot = slot.snapshot.copy(
            phase = MultiSessionPhase.Recording,
            resumedAtMs = clockMs(),
        )
        publishLocked()
        reconcileProducerLocked()
    }

    suspend fun stopSession(id: String, finalArtifactPath: String? = null, publishedUrl: String? = null) = mutex.withLock {
        val slot = slots[id] ?: return@withLock
        if (slot.snapshot.phase.isTerminal()) return@withLock
        val now = clockMs()
        slot.frameChannel.close()
        slot.snapshot = slot.snapshot.copy(
            phase = MultiSessionPhase.Completed(finalArtifactPath, publishedUrl),
            accumulatedActiveMs = slot.snapshot.elapsedMs(now),
            resumedAtMs = null,
        )
        publishLocked()
        reconcileProducerLocked()
    }

    suspend fun fanOutFrame(frame: SharedEncodedFrame): Int = mutex.withLock {
        var delivered = 0
        for (slot in slots.values) {
            if (slot.snapshot.phase !is MultiSessionPhase.Recording) continue
            val res = slot.frameChannel.trySend(frame)
            if (res.isSuccess) {
                slot.snapshot = slot.snapshot.copy(capturedFrames = slot.snapshot.capturedFrames + 1L)
                delivered++
            } else {
                slot.snapshot = slot.snapshot.copy(droppedFrames = slot.snapshot.droppedFrames + 1L)
            }
        }
        if (delivered > 0) publishLocked()
        delivered
    }

    private fun reconcileProducerLocked() {
        val hasRecording = slots.values.any { it.snapshot.phase is MultiSessionPhase.Recording }
        val hasPaused = slots.values.any { it.snapshot.phase is MultiSessionPhase.Paused }
        val target = when {
            hasRecording -> ProducerPhase.CAPTURING
            hasPaused -> ProducerPhase.STANDBY
            else -> ProducerPhase.STOPPED
        }
        if (_producerPhase.value != target) {
            _producerPhase.value = target
            onProducerPhaseChanged(target)
        }
    }

    private fun publishLocked() {
        _sessions.value = slots.mapValues { it.value.snapshot }
    }

    private fun MultiSessionPhase.isTerminal(): Boolean =
        this is MultiSessionPhase.Completed || this is MultiSessionPhase.Failed
}
