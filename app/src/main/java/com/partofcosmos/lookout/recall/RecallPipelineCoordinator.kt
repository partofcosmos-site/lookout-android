package com.partofcosmos.lookout.recall

import java.io.File
import java.util.UUID

/**
 * Storage/index abstraction for Lookout Recall v3.1 so [RecallPipelineCoordinator] can run
 * against [RecallIndexStore] on Android and an in-memory fake in pure-Kotlin JVM unit tests.
 */
interface RecallIndexGateway {
    fun insertFrame(
        timestampMs: Long,
        appPackage: String,
        windowTitle: String,
        ocrText: String,
        encryptedChunkPath: String,
        chunkSizeBytes: Long,
        appLabel: String = "",
        segmentId: String = "",
        offsetMs: Long = 0L,
        dhash: Long = 0L,
        redacted: Boolean = false
    ): Long

    fun search(
        rawQuery: String,
        limit: Int = RecallIndexStore.DEFAULT_SEARCH_LIMIT,
        appPackageFilter: String? = null,
        sinceTimestampMs: Long? = null,
        untilTimestampMs: Long? = null
    ): List<RecallSearchHit>

    fun listRecentFrames(
        limit: Int = RecallIndexStore.DEFAULT_SEARCH_LIMIT,
        beforeTimestampMs: Long? = null
    ): List<RecallFrameRecord>

    fun getEncryptedChunkPath(frameId: Long): String?

    fun pruneRetention(
        nowMs: Long = System.currentTimeMillis(),
        incomingBytes: Long = 0L,
        onChunkEvicted: ((encryptedChunkPath: String) -> Unit)? = null
    ): RecallPruneStats

    fun getStorageStats(): RecallStorageStats

    fun clearAll(onChunkEvicted: ((encryptedChunkPath: String) -> Unit)? = null): List<String>
}

/**
 * Production [RecallIndexGateway] adapter backed by [RecallIndexStore] (SQLite FTS5 + WAL).
 */
class RecallIndexStoreGateway(
    private val store: RecallIndexStore
) : RecallIndexGateway {

    override fun insertFrame(
        timestampMs: Long,
        appPackage: String,
        windowTitle: String,
        ocrText: String,
        encryptedChunkPath: String,
        chunkSizeBytes: Long,
        appLabel: String,
        segmentId: String,
        offsetMs: Long,
        dhash: Long,
        redacted: Boolean
    ): Long = store.insertFrame(
        timestampMs = timestampMs,
        appPackage = appPackage,
        windowTitle = windowTitle,
        ocrText = ocrText,
        encryptedChunkPath = encryptedChunkPath,
        chunkSizeBytes = chunkSizeBytes,
        appLabel = appLabel,
        segmentId = segmentId,
        offsetMs = offsetMs,
        dhash = dhash,
        redacted = redacted
    )

    override fun search(
        rawQuery: String,
        limit: Int,
        appPackageFilter: String?,
        sinceTimestampMs: Long?,
        untilTimestampMs: Long?
    ): List<RecallSearchHit> = store.search(
        rawQuery = rawQuery,
        limit = limit,
        appPackageFilter = appPackageFilter,
        sinceTimestampMs = sinceTimestampMs,
        untilTimestampMs = untilTimestampMs
    )

    override fun listRecentFrames(
        limit: Int,
        beforeTimestampMs: Long?
    ): List<RecallFrameRecord> = store.listRecentFrames(
        limit = limit,
        beforeTimestampMs = beforeTimestampMs
    )

    override fun getEncryptedChunkPath(frameId: Long): String? =
        store.getEncryptedChunkPath(frameId)

    override fun pruneRetention(
        nowMs: Long,
        incomingBytes: Long,
        onChunkEvicted: ((encryptedChunkPath: String) -> Unit)?
    ): RecallPruneStats = store.pruneRetention(
        nowMs = nowMs,
        incomingBytes = incomingBytes,
        onChunkEvicted = onChunkEvicted
    )

    override fun getStorageStats(): RecallStorageStats = store.getStorageStats()

    override fun clearAll(
        onChunkEvicted: ((encryptedChunkPath: String) -> Unit)?
    ): List<String> = store.clearAll(onChunkEvicted = onChunkEvicted)
}

/**
 * Raw frame metadata + optional plaintext OCR text + optional raw media file submitted to
 * [RecallPipelineCoordinator.ingestFrame].
 */
data class RecallRawFrameInput(
    val timestampMs: Long,
    val packageName: String?,
    val appLabel: String = "",
    val windowTitle: String? = null,
    val rawOcrText: String? = null,
    val rawMediaFile: File? = null,
    val segmentId: String? = null,
    val offsetMs: Long = 0L,
    val dhash: Long = 0L,
    val isFlagSecure: Boolean = false,
    val windowFlags: Int = 0,
    val extraBlockedPackages: Set<String> = emptySet()
)

/**
 * Outcome of a single [RecallPipelineCoordinator.ingestFrame] execution.
 */
sealed class RecallIngestResult {
    /**
     * Capture was denied by [RecallPrivacyRedactor] before any vault write or index insert.
     * Any provided raw media file has been shredded immediately.
     */
    data class Blocked(
        val decision: CapturePolicyDecision,
        val rawMediaShredded: Boolean
    ) : RecallIngestResult()

    /**
     * Frame passed privacy policy, had OCR text redacted in RAM, had optional media encrypted
     * to the local vault (and raw source shredded), and was indexed locally.
     */
    data class Indexed(
        val frameId: Long,
        val segmentId: String,
        val encryptedChunkPath: String,
        val chunkSizeBytes: Long,
        val redactedText: String,
        val redaction: RedactionResult,
        val pruneStats: RecallPruneStats?
    ) : RecallIngestResult()

    /**
     * Fail-closed failure (e.g., I/O or crypto error). Any partial vault artifact or raw media
     * file is shredded so unencrypted data is never left behind.
     */
    data class Failed(
        val reason: String,
        val cause: Throwable? = null,
        val rawMediaShredded: Boolean = false
    ) : RecallIngestResult()
}

/**
 * Local-only end-to-end Recall v3.1 pipeline coordinator.
 *
 * Security & privacy invariants:
 * 1. **Fail-closed in-RAM privacy gate FIRST**: [RecallPrivacyRedactor.evaluateAndRedact] runs
 *    synchronously in RAM before any vault write, encryption, or index mutation. Blocked frames
 *    (`FLAG_SECURE`, incognito/private browser, password managers, banking/UPI, user blocklist,
 *    or missing package) immediately shred any supplied raw media file and never touch the vault
 *    or index.
 * 2. **Encrypted local vault only**: Allowed raw media files are encrypted via [RecallVaultCrypto]
 *    (AES-256-GCM with `segmentId` AAD) and the plaintext source is shredded immediately.
 * 3. **Redacted-only indexing**: Only scrubbed OCR text and scrubbed window titles are passed to
 *    [RecallIndexGateway].
 * 4. **24h / 500 MB ring-buffer retention**: Periodically (and whenever storage exceeds cap)
 *    evicts expired or over-cap chunks and physically destroys evicted files via
 *    [RecallVaultCrypto.shredFile].
 * 5. **Zero cloud upload**: Purely local-first; contains no network clients, HTTP calls, or
 *    remote sync hooks ([CLOUD_UPLOAD_ENABLED] is strictly `false`).
 */
class RecallPipelineCoordinator(
    private val vaultDir: File,
    private val indexGateway: RecallIndexGateway,
    private val redactor: RecallPrivacyRedactor = RecallPrivacyRedactor(),
    private val vaultCrypto: RecallVaultCrypto = RecallVaultCrypto(),
    private val retentionConfig: RecallRetentionConfig = RecallRetentionConfig(),
    private val pruneIntervalMs: Long = DEFAULT_PRUNE_INTERVAL_MS,
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {

    constructor(
        vaultDir: File,
        indexStore: RecallIndexStore,
        redactor: RecallPrivacyRedactor = RecallPrivacyRedactor(),
        vaultCrypto: RecallVaultCrypto = RecallVaultCrypto(),
        retentionConfig: RecallRetentionConfig = RecallRetentionConfig(),
        pruneIntervalMs: Long = DEFAULT_PRUNE_INTERVAL_MS,
        clockMs: () -> Long = { System.currentTimeMillis() }
    ) : this(
        vaultDir = vaultDir,
        indexGateway = RecallIndexStoreGateway(indexStore),
        redactor = redactor,
        vaultCrypto = vaultCrypto,
        retentionConfig = retentionConfig,
        pruneIntervalMs = pruneIntervalMs,
        clockMs = clockMs
    )

    private val pipelineLock = Any()

    @Volatile
    private var lastPruneTimestampMs: Long = Long.MIN_VALUE

    /**
     * Processes a single raw frame through the fail-closed privacy gate, optional AES-256-GCM
     * vault encryption, local redacted-text indexing, and periodic 24h / 500 MB retention pruning.
     */
    fun ingestFrame(input: RecallRawFrameInput): RecallIngestResult = synchronized(pipelineLock) {
        // 1. Fail-closed privacy evaluation + synchronous in-RAM OCR redaction FIRST.
        val evaluation = redactor.evaluateAndRedact(
            packageName = input.packageName,
            windowTitle = input.windowTitle,
            rawOcrText = input.rawOcrText.orEmpty(),
            isFlagSecure = input.isFlagSecure,
            windowFlags = input.windowFlags,
            extraBlockedPackages = input.extraBlockedPackages
        )

        val redaction = evaluation.redaction
        if (evaluation.decision.blocked || redaction == null) {
            val shredded = shredIfPresent(input.rawMediaFile)
            return@synchronized RecallIngestResult.Blocked(
                decision = evaluation.decision,
                rawMediaShredded = shredded
            )
        }

        val normalizedPackage = input.packageName?.trim().orEmpty()
        if (normalizedPackage.isEmpty()) {
            val shredded = shredIfPresent(input.rawMediaFile)
            return@synchronized RecallIngestResult.Blocked(
                decision = CapturePolicyDecision(
                    allowed = false,
                    blockReason = CaptureBlockReason.UNKNOWN_OR_EMPTY_PACKAGE,
                    detail = "Fail-closed: blank package name"
                ),
                rawMediaShredded = shredded
            )
        }

        val segmentId = resolveSegmentId(input.segmentId, input.timestampMs)
        var createdEncryptedFile: File? = null
        val encryptedChunkPath: String
        val chunkSizeBytes: Long

        // 2. Encrypt optional raw media file into local vault (only after policy allows).
        try {
            val rawMedia = input.rawMediaFile
            if (rawMedia != null) {
                if (!rawMedia.isFile) {
                    return@synchronized RecallIngestResult.Failed(
                        reason = "Raw media file does not exist or is not a regular file: ${rawMedia.path}",
                        rawMediaShredded = false
                    )
                }
                val destFile = File(vaultDir, "${sanitizeFileComponent(segmentId)}$VAULT_FILE_EXTENSION")
                chunkSizeBytes = vaultCrypto.encryptFileAndShredSource(
                    sourceFile = rawMedia,
                    destFile = destFile,
                    segmentId = segmentId
                )
                createdEncryptedFile = destFile
                encryptedChunkPath = destFile.absolutePath
            } else {
                encryptedChunkPath = "$MEMORY_ONLY_CHUNK_PREFIX$segmentId"
                chunkSizeBytes = 0L
            }
        } catch (t: Throwable) {
            val rawShredded = shredIfPresent(input.rawMediaFile)
            return@synchronized RecallIngestResult.Failed(
                reason = "Vault encryption failed: ${t.message ?: t.javaClass.simpleName}",
                cause = t,
                rawMediaShredded = rawShredded
            )
        }

        // 3. Index ONLY the in-RAM redacted text and window title via RecallIndexGateway.
        val titleRedaction = redactor.redactText(input.windowTitle?.trim().orEmpty())
        val frameId = try {
            indexGateway.insertFrame(
                timestampMs = input.timestampMs,
                appPackage = normalizedPackage,
                windowTitle = titleRedaction.text,
                ocrText = redaction.text,
                encryptedChunkPath = encryptedChunkPath,
                chunkSizeBytes = chunkSizeBytes,
                appLabel = input.appLabel.trim(),
                segmentId = segmentId,
                offsetMs = input.offsetMs.coerceAtLeast(0L),
                dhash = input.dhash,
                redacted = redaction.redacted || titleRedaction.redacted
            )
        } catch (t: Throwable) {
            createdEncryptedFile?.let { vaultCrypto.shredFile(it) }
            return@synchronized RecallIngestResult.Failed(
                reason = "Index insertion failed: ${t.message ?: t.javaClass.simpleName}",
                cause = t,
                rawMediaShredded = true
            )
        }

        // 4. Periodic 24h / 500 MB retention pruning with physical shredFile() on evicted chunks.
        val nowMs = clockMs()
        val pruneStats = if (shouldTriggerPeriodicPrune(nowMs)) {
            pruneRetentionLocked(nowMs = nowMs, incomingBytes = 0L)
        } else {
            null
        }

        RecallIngestResult.Indexed(
            frameId = frameId,
            segmentId = segmentId,
            encryptedChunkPath = encryptedChunkPath,
            chunkSizeBytes = chunkSizeBytes,
            redactedText = redaction.text,
            redaction = redaction,
            pruneStats = pruneStats
        )
    }

    /**
     * Runs retention pruning immediately against [nowMs] and physically shreds every evicted
     * encrypted vault chunk via [RecallVaultCrypto.shredFile].
     */
    fun pruneRetentionNow(
        nowMs: Long = clockMs(),
        incomingBytes: Long = 0L
    ): RecallPruneStats = synchronized(pipelineLock) {
        pruneRetentionLocked(nowMs = nowMs, incomingBytes = incomingBytes)
    }

    /**
     * Searches locally indexed redacted frames via [RecallIndexGateway].
     */
    fun search(
        rawQuery: String,
        limit: Int = RecallIndexStore.DEFAULT_SEARCH_LIMIT,
        appPackageFilter: String? = null,
        sinceTimestampMs: Long? = null,
        untilTimestampMs: Long? = null
    ): List<RecallSearchHit> = indexGateway.search(
        rawQuery = rawQuery,
        limit = limit,
        appPackageFilter = appPackageFilter,
        sinceTimestampMs = sinceTimestampMs,
        untilTimestampMs = untilTimestampMs
    )

    /**
     * Decrypts a local vault segment directly into RAM (zero plaintext disk writes).
     */
    fun decryptChunkToRam(encryptedChunkPath: String, segmentId: String): ByteArray {
        require(!encryptedChunkPath.startsWith(MEMORY_ONLY_CHUNK_PREFIX)) {
            "Segment $segmentId has no encrypted media file on disk"
        }
        val file = resolveVaultFile(encryptedChunkPath)
        return vaultCrypto.decryptToRam(file, segmentId)
    }

    /**
     * Returns current local index and encrypted vault footprint statistics.
     */
    fun getStorageStats(): RecallStorageStats = indexGateway.getStorageStats()

    /**
     * Wipes the entire local Recall index and physically shreds all tracked vault chunks.
     */
    fun wipeAll(): List<String> = synchronized(pipelineLock) {
        val evicted = indexGateway.clearAll { path -> shredEvictedChunk(path) }
        lastPruneTimestampMs = clockMs()
        evicted
    }

    private fun shouldTriggerPeriodicPrune(nowMs: Long): Boolean {
        if (lastPruneTimestampMs == Long.MIN_VALUE) return true
        if ((nowMs - lastPruneTimestampMs) >= pruneIntervalMs) return true
        val stats = indexGateway.getStorageStats()
        return stats.totalChunkBytes > retentionConfig.maxStorageBytes
    }

    private fun pruneRetentionLocked(nowMs: Long, incomingBytes: Long): RecallPruneStats {
        val stats = indexGateway.pruneRetention(
            nowMs = nowMs,
            incomingBytes = incomingBytes
        ) { evictedPath ->
            shredEvictedChunk(evictedPath)
        }
        lastPruneTimestampMs = nowMs
        return stats
    }

    private fun shredIfPresent(file: File?): Boolean {
        if (file == null) return false
        return vaultCrypto.shredFile(file)
    }

    private fun shredEvictedChunk(encryptedChunkPath: String) {
        if (encryptedChunkPath.isBlank() || encryptedChunkPath.startsWith(MEMORY_ONLY_CHUNK_PREFIX)) {
            return
        }
        vaultCrypto.shredFile(resolveVaultFile(encryptedChunkPath))
    }

    private fun resolveVaultFile(path: String): File {
        val vaultRootPath = vaultDir.canonicalFile.toPath()
        val direct = File(path)
        val candidate = if (direct.isAbsolute) direct else File(vaultDir, path)
        val canonicalCandidate = candidate.canonicalFile
        val candidatePath = canonicalCandidate.toPath()
        if (!candidatePath.startsWith(vaultRootPath) || candidatePath == vaultRootPath) {
            throw SecurityException("Vault path escapes vaultDir: $path")
        }
        return canonicalCandidate
    }

    private fun resolveSegmentId(explicitId: String?, timestampMs: Long): String {
        val trimmed = explicitId?.trim().orEmpty()
        if (trimmed.isNotEmpty()) return trimmed
        val suffix = UUID.randomUUID().toString().replace("-", "").take(8)
        return "seg_${timestampMs}_$suffix"
    }

    private fun sanitizeFileComponent(segmentId: String): String {
        val cleaned = buildString(segmentId.length) {
            for (ch in segmentId) {
                if (ch.isLetterOrDigit() || ch == '_' || ch == '-') {
                    append(ch)
                } else {
                    append('_')
                }
            }
        }
        return cleaned.ifEmpty { "seg" }
    }

    companion object {
        /** Strict local-only guarantee: Recall v3.1 never uploads frames, OCR, or vault chunks. */
        const val CLOUD_UPLOAD_ENABLED: Boolean = false

        /** Default periodic retention sweep cadence (5 minutes). */
        const val DEFAULT_PRUNE_INTERVAL_MS: Long = 5L * 60L * 1000L

        const val VAULT_FILE_EXTENSION: String = ".rcl"
        const val MEMORY_ONLY_CHUNK_PREFIX: String = "mem://"
    }
}
