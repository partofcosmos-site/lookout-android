package com.partofcosmos.lookout

import com.partofcosmos.lookout.recall.CaptureBlockReason
import com.partofcosmos.lookout.recall.RecallFrameRecord
import com.partofcosmos.lookout.recall.RecallIndexGateway
import com.partofcosmos.lookout.recall.RecallIngestResult
import com.partofcosmos.lookout.recall.RecallPipelineCoordinator
import com.partofcosmos.lookout.recall.RecallPrivacyRedactor
import com.partofcosmos.lookout.recall.RecallPruneStats
import com.partofcosmos.lookout.recall.RecallRawFrameInput
import com.partofcosmos.lookout.recall.RecallRetentionConfig
import com.partofcosmos.lookout.recall.RecallSearchHit
import com.partofcosmos.lookout.recall.RecallSegmentMeta
import com.partofcosmos.lookout.recall.RecallStorageStats
import com.partofcosmos.lookout.recall.RecallVaultCrypto
import com.partofcosmos.lookout.recall.RedactionCategory
import com.partofcosmos.lookout.recall.sanitizeFtsQuery
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.security.SecureRandom
import java.util.Locale
import javax.crypto.spec.SecretKeySpec
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class RecallPipelineCoordinatorTest {

    private lateinit var tempRoot: File
    private lateinit var vaultDir: File
    private lateinit var stagingDir: File
    private lateinit var crypto: RecallVaultCrypto

    @Before
    fun setUp() {
        tempRoot = Files.createTempDirectory("lookout-recall-pipeline-test").toFile()
        vaultDir = File(tempRoot, "vault").apply { mkdirs() }
        stagingDir = File(tempRoot, "staging").apply { mkdirs() }
        val rawKey = ByteArray(32).also { SecureRandom().nextBytes(it) }
        crypto = RecallVaultCrypto(keyProvider = { SecretKeySpec(rawKey, "AES") })
    }

    @After
    fun tearDown() {
        tempRoot.deleteRecursively()
    }

    @Test
    fun blockedFlagSecureFrame_neverWritesToVaultOrIndex_andShredsRawMedia() {
        val index = InMemoryRecallIndexGateway()
        val coordinator = RecallPipelineCoordinator(
            vaultDir = vaultDir,
            indexGateway = index,
            vaultCrypto = crypto
        )

        val rawMediaByBool = File(stagingDir, "secure_bool.mp4").apply {
            writeBytes("secret-screen-bytes".toByteArray(StandardCharsets.UTF_8))
        }
        val resBool = coordinator.ingestFrame(
            RecallRawFrameInput(
                timestampMs = 1_800_000_000_000L,
                packageName = "com.example.notes",
                windowTitle = "Private Note",
                rawOcrText = "Confidential OTP 482913",
                rawMediaFile = rawMediaByBool,
                isFlagSecure = true
            )
        )

        assertTrue(resBool is RecallIngestResult.Blocked)
        val blockedBool = resBool as RecallIngestResult.Blocked
        assertEquals(CaptureBlockReason.FLAG_SECURE, blockedBool.decision.blockReason)
        assertTrue("Raw media file must be shredded on block", blockedBool.rawMediaShredded)
        assertFalse("Raw media file must no longer exist", rawMediaByBool.exists())

        val rawMediaByBit = File(stagingDir, "secure_bit.mp4").apply {
            writeBytes("secret-flag-bit".toByteArray(StandardCharsets.UTF_8))
        }
        val resBit = coordinator.ingestFrame(
            RecallRawFrameInput(
                timestampMs = 1_800_000_001_000L,
                packageName = "com.example.notes",
                windowTitle = "Private Note",
                rawOcrText = "Sensitive data",
                rawMediaFile = rawMediaByBit,
                windowFlags = RecallPrivacyRedactor.FLAG_SECURE_MASK
            )
        )

        assertTrue(resBit is RecallIngestResult.Blocked)
        assertEquals(CaptureBlockReason.FLAG_SECURE, (resBit as RecallIngestResult.Blocked).decision.blockReason)
        assertFalse(rawMediaByBit.exists())
        assertEquals("Blocked frames must never enter index", 0, index.frameCount())
        assertEquals("Blocked frames must never create vault files", 0, vaultDir.listFiles()?.size ?: 0)
    }

    @Test
    fun blockedUpiAndIncognitoFrames_neverWriteToVaultOrIndex() {
        val index = InMemoryRecallIndexGateway()
        val coordinator = RecallPipelineCoordinator(
            vaultDir = vaultDir,
            indexGateway = index,
            vaultCrypto = crypto
        )

        val upiMedia = File(stagingDir, "upi.mp4").apply {
            writeBytes("upi-payment-frame".toByteArray(StandardCharsets.UTF_8))
        }
        val upiResult = coordinator.ingestFrame(
            RecallRawFrameInput(
                timestampMs = 1_800_000_010_000L,
                packageName = "com.phonepe.app",
                windowTitle = "Pay Merchant",
                rawOcrText = "UPI PIN: 2580",
                rawMediaFile = upiMedia
            )
        )
        assertTrue(upiResult is RecallIngestResult.Blocked)
        assertEquals(
            CaptureBlockReason.BANKING_OR_UPI_PAYMENT,
            (upiResult as RecallIngestResult.Blocked).decision.blockReason
        )
        assertFalse(upiMedia.exists())

        val incognitoMedia = File(stagingDir, "incognito.mp4").apply {
            writeBytes("incognito-tab-frame".toByteArray(StandardCharsets.UTF_8))
        }
        val incognitoResult = coordinator.ingestFrame(
            RecallRawFrameInput(
                timestampMs = 1_800_000_020_000L,
                packageName = "com.android.chrome",
                windowTitle = "New Incognito tab - Chrome",
                rawOcrText = "Private search query",
                rawMediaFile = incognitoMedia
            )
        )
        assertTrue(incognitoResult is RecallIngestResult.Blocked)
        assertEquals(
            CaptureBlockReason.INCOGNITO_OR_PRIVATE_BROWSER,
            (incognitoResult as RecallIngestResult.Blocked).decision.blockReason
        )
        assertFalse(incognitoMedia.exists())

        assertEquals(0, index.frameCount())
        assertEquals(0, vaultDir.listFiles()?.size ?: 0)
    }

    @Test
    fun allowedFrame_redactsOtpApiKeysAndEmailsBeforeIndexing_andEncryptsMedia() {
        val index = InMemoryRecallIndexGateway()
        val nowMs = 1_800_000_100_000L
        val coordinator = RecallPipelineCoordinator(
            vaultDir = vaultDir,
            indexGateway = index,
            vaultCrypto = crypto,
            clockMs = { nowMs }
        )

        val syntheticApiKey = "sk-test-1234567890abcdef1234567890"
        val syntheticEmail = "alice.qa+recall@example.invalid"
        val rawOcr = "Build notes: OTP is 482913, key $syntheticApiKey, contact $syntheticEmail for Lookout v31."
        val rawPayload = "allowed-frame-video-chunk-bytes".toByteArray(StandardCharsets.UTF_8)
        val rawMedia = File(stagingDir, "allowed_frame.mp4").apply { writeBytes(rawPayload) }

        val result = coordinator.ingestFrame(
            RecallRawFrameInput(
                timestampMs = nowMs,
                packageName = "com.example.docs",
                appLabel = "Docs",
                windowTitle = "Architecture Notes",
                rawOcrText = rawOcr,
                rawMediaFile = rawMedia,
                segmentId = "seg-allowed-001"
            )
        )

        assertTrue("Expected Indexed result, got $result", result is RecallIngestResult.Indexed)
        val indexed = result as RecallIngestResult.Indexed

        // Raw source must be shredded; encrypted vault file must exist with RCL1 header and decrypt cleanly.
        assertFalse("Raw plaintext media must be shredded after encryption", rawMedia.exists())
        val encryptedFile = File(indexed.encryptedChunkPath)
        assertTrue("Encrypted vault chunk must exist", encryptedFile.isFile)
        assertEquals(encryptedFile.length(), indexed.chunkSizeBytes)
        val decrypted = coordinator.decryptChunkToRam(indexed.encryptedChunkPath, indexed.segmentId)
        assertArrayEquals(rawPayload, decrypted)

        // Indexed OCR text must have OTP, API key, and email scrubbed before touching the index.
        assertTrue(indexed.redaction.redacted)
        assertTrue(RedactionCategory.OTP in indexed.redaction.categories)
        assertTrue(RedactionCategory.API_KEY in indexed.redaction.categories)
        assertTrue(RedactionCategory.EMAIL in indexed.redaction.categories)

        val stored = index.listRecentFrames(limit = 10)
        assertEquals(1, stored.size)
        val storedOcr = stored.single().ocrText
        assertTrue(stored.single().redacted)
        assertFalse("OTP must never be indexed", storedOcr.contains("482913"))
        assertFalse("API key must never be indexed", storedOcr.contains(syntheticApiKey))
        assertFalse("Email must never be indexed", storedOcr.contains(syntheticEmail))
        assertTrue(storedOcr.contains(RecallPrivacyRedactor.REDACTED_OTP))
        assertTrue(storedOcr.contains(RecallPrivacyRedactor.REDACTED_API_KEY))
        assertTrue(storedOcr.contains(RecallPrivacyRedactor.REDACTED_EMAIL))

        // Non-sensitive terms remain searchable, while scrubbed secrets return zero hits.
        assertEquals(1, coordinator.search("Lookout").size)
        assertEquals(0, coordinator.search("482913").size)
        assertEquals(0, coordinator.search(syntheticEmail).size)
        assertFalse("Zero cloud upload invariant must hold", RecallPipelineCoordinator.CLOUD_UPLOAD_ENABLED)
    }

    @Test
    fun ingestFrame_redactsSensitiveWindowTitle_beforeIndexing() {
        val index = InMemoryRecallIndexGateway()
        val nowMs = 1_800_000_200_000L
        val coordinator = RecallPipelineCoordinator(
            vaultDir = vaultDir,
            indexGateway = index,
            vaultCrypto = crypto,
            clockMs = { nowMs }
        )

        val result = coordinator.ingestFrame(
            RecallRawFrameInput(
                timestampMs = nowMs,
                packageName = "com.example.browser",
                appLabel = "Browser",
                windowTitle = "Portal password=TitleSecret999 https://devuser:urlPass888@internal.example.invalid/app alice.title@example.invalid",
                rawOcrText = "Clean body text with no secrets",
                segmentId = "seg-title-redact-001"
            )
        )

        assertTrue("Expected Indexed result, got $result", result is RecallIngestResult.Indexed)
        val stored = index.listRecentFrames(limit = 10).single()
        assertTrue("Frame must be marked redacted when windowTitle is scrubbed", stored.redacted)
        assertFalse("Password in windowTitle must never be indexed", stored.windowTitle.contains("TitleSecret999"))
        assertFalse("URL password in windowTitle must never be indexed", stored.windowTitle.contains("urlPass888"))
        assertFalse("Email in windowTitle must never be indexed", stored.windowTitle.contains("alice.title@example.invalid"))
        assertTrue(stored.windowTitle.contains(RecallPrivacyRedactor.REDACTED_API_KEY))
        assertTrue(stored.windowTitle.contains(RecallPrivacyRedactor.REDACTED_TOKEN))
        assertTrue(stored.windowTitle.contains(RecallPrivacyRedactor.REDACTED_EMAIL))
        assertEquals(0, coordinator.search("TitleSecret999").size)
    }

    @Test
    fun decryptChunkToRam_rejectsDotDotPathTraversalOutsideVaultDir() {
        val index = InMemoryRecallIndexGateway()
        val coordinator = RecallPipelineCoordinator(
            vaultDir = vaultDir,
            indexGateway = index,
            vaultCrypto = crypto
        )

        val outsideFile = File(tempRoot, "outside_secret.rcl").apply {
            writeBytes("outside-vault-bytes".toByteArray(StandardCharsets.UTF_8))
        }

        try {
            coordinator.decryptChunkToRam("../outside_secret.rcl", "seg-escape-rel")
            fail("Expected SecurityException for relative .. traversal outside vaultDir")
        } catch (_: SecurityException) {
            // Expected
        }

        try {
            coordinator.decryptChunkToRam(outsideFile.absolutePath, "seg-escape-abs")
            fail("Expected SecurityException for absolute path outside vaultDir")
        } catch (_: SecurityException) {
            // Expected
        }
    }

    @Test
    fun retentionEviction_physicallyShredsExpiredAndOverCapChunks() {
        val retentionConfig = RecallRetentionConfig(
            maxAgeMs = RecallRetentionConfig.DEFAULT_MAX_AGE_MS,
            maxStorageBytes = 500L * 1024L * 1024L
        )
        val index = InMemoryRecallIndexGateway(retentionConfig)

        var currentNowMs = 1_800_000_000_000L
        val coordinator = RecallPipelineCoordinator(
            vaultDir = vaultDir,
            indexGateway = index,
            vaultCrypto = crypto,
            retentionConfig = retentionConfig,
            pruneIntervalMs = 60_000L,
            clockMs = { currentNowMs }
        )

        // 1. Ingest an initial frame at T0.
        val oldRaw = File(stagingDir, "old.mp4").apply {
            writeBytes("old-chunk-payload-beyond-24h".toByteArray(StandardCharsets.UTF_8))
        }
        val oldRes = coordinator.ingestFrame(
            RecallRawFrameInput(
                timestampMs = currentNowMs,
                packageName = "com.example.reader",
                windowTitle = "Article 1",
                rawOcrText = "Older article text",
                rawMediaFile = oldRaw,
                segmentId = "seg-expired-001"
            )
        ) as RecallIngestResult.Indexed
        val oldEncryptedFile = File(oldRes.encryptedChunkPath)
        assertTrue(oldEncryptedFile.isFile)

        // 2. Advance clock past 24h retention window (+1s) and ingest a fresh frame.
        currentNowMs += RecallRetentionConfig.DEFAULT_MAX_AGE_MS + 1_000L
        val freshRaw = File(stagingDir, "fresh.mp4").apply {
            writeBytes("fresh-chunk-payload-within-24h".toByteArray(StandardCharsets.UTF_8))
        }
        val freshRes = coordinator.ingestFrame(
            RecallRawFrameInput(
                timestampMs = currentNowMs,
                packageName = "com.example.reader",
                windowTitle = "Article 2",
                rawOcrText = "Fresh article text",
                rawMediaFile = freshRaw,
                segmentId = "seg-fresh-002"
            )
        ) as RecallIngestResult.Indexed
        val freshEncryptedFile = File(freshRes.encryptedChunkPath)

        // Periodic retention sweep triggered during ingestFrame must have evicted and physically deleted old chunk.
        assertNotNull("Expected periodic prune to run after pruneIntervalMs", freshRes.pruneStats)
        assertTrue(oldRes.encryptedChunkPath in freshRes.pruneStats!!.evictedChunkPaths)
        assertFalse("Expired encrypted chunk must be physically shredded/deleted", oldEncryptedFile.exists())
        assertTrue("Fresh encrypted chunk must remain on disk", freshEncryptedFile.isFile)
        assertEquals(1, index.frameCount())
        assertEquals("seg-fresh-002", index.listRecentFrames().single().segmentId)

        // 3. Verify storage-cap eviction physically shreds oldest non-expired chunk when over cap.
        val tightCapConfig = RecallRetentionConfig(
            maxAgeMs = RecallRetentionConfig.DEFAULT_MAX_AGE_MS,
            maxStorageBytes = 120L
        )
        val capIndex = InMemoryRecallIndexGateway(tightCapConfig)
        val capVaultDir = File(tempRoot, "cap-vault").apply { mkdirs() }
        var capNowMs = 1_800_100_000_000L
        val capCoordinator = RecallPipelineCoordinator(
            vaultDir = capVaultDir,
            indexGateway = capIndex,
            vaultCrypto = crypto,
            retentionConfig = tightCapConfig,
            pruneIntervalMs = 60_000L,
            clockMs = { capNowMs }
        )

        val chunk1Raw = File(stagingDir, "cap1.mp4").apply { writeBytes(ByteArray(64) { 0x11 }) }
        val chunk1Res = capCoordinator.ingestFrame(
            RecallRawFrameInput(
                timestampMs = capNowMs,
                packageName = "com.example.editor",
                windowTitle = "Doc 1",
                rawOcrText = "First cap doc",
                rawMediaFile = chunk1Raw,
                segmentId = "seg-cap-1"
            )
        ) as RecallIngestResult.Indexed
        val chunk1File = File(chunk1Res.encryptedChunkPath)
        assertTrue(chunk1File.isFile)

        // Second 64-byte payload -> encrypted ~96 bytes each -> total ~192 bytes > 120 byte cap.
        capNowMs += 1_000L
        val chunk2Raw = File(stagingDir, "cap2.mp4").apply { writeBytes(ByteArray(64) { 0x22 }) }
        val chunk2Res = capCoordinator.ingestFrame(
            RecallRawFrameInput(
                timestampMs = capNowMs,
                packageName = "com.example.editor",
                windowTitle = "Doc 2",
                rawOcrText = "Second cap doc",
                rawMediaFile = chunk2Raw,
                segmentId = "seg-cap-2"
            )
        ) as RecallIngestResult.Indexed
        val chunk2File = File(chunk2Res.encryptedChunkPath)

        assertFalse("Over-cap oldest chunk must be physically deleted", chunk1File.exists())
        assertTrue("Newest chunk within cap must remain on disk", chunk2File.isFile)
        assertEquals(1, capIndex.frameCount())
        assertEquals("seg-cap-2", capIndex.listRecentFrames().single().segmentId)
    }

    /**
     * Pure-Kotlin in-memory [RecallIndexGateway] fake mirroring [com.partofcosmos.lookout.recall.RecallIndexStore]
     * retention and sanitized-search semantics without Android SQLite dependencies.
     */
    private class InMemoryRecallIndexGateway(
        private val retentionConfig: RecallRetentionConfig = RecallRetentionConfig()
    ) : RecallIndexGateway {

        private data class StoredRow(
            val record: RecallFrameRecord,
            val encryptedChunkPath: String,
            val chunkSizeBytes: Long
        )

        private var nextId: Long = 1L
        private val rows = mutableListOf<StoredRow>()

        fun frameCount(): Int = rows.size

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
        ): Long {
            val id = nextId++
            rows.add(
                StoredRow(
                    record = RecallFrameRecord(
                        id = id,
                        timestampMs = timestampMs,
                        packageName = appPackage,
                        appLabel = appLabel,
                        windowTitle = windowTitle,
                        ocrText = ocrText,
                        segmentId = segmentId.ifBlank { encryptedChunkPath },
                        offsetMs = offsetMs,
                        dhash = dhash,
                        redacted = redacted
                    ),
                    encryptedChunkPath = encryptedChunkPath,
                    chunkSizeBytes = chunkSizeBytes.coerceAtLeast(0L)
                )
            )
            return id
        }

        override fun search(
            rawQuery: String,
            limit: Int,
            appPackageFilter: String?,
            sinceTimestampMs: Long?,
            untilTimestampMs: Long?
        ): List<RecallSearchHit> {
            val sanitized = sanitizeFtsQuery(rawQuery)
            if (sanitized.isEmpty()) return emptyList()
            val terms = sanitized.split(" ")
                .map { it.trim().removeSurrounding("\"", "\"*") }
                .filter { it.isNotEmpty() }

            return rows.asSequence()
                .filter { row ->
                    (appPackageFilter.isNullOrBlank() || row.record.packageName == appPackageFilter.trim()) &&
                        (sinceTimestampMs == null || row.record.timestampMs >= sinceTimestampMs) &&
                        (untilTimestampMs == null || row.record.timestampMs <= untilTimestampMs)
                }
                .filter { row ->
                    val haystack = "${row.record.packageName} ${row.record.windowTitle} ${row.record.ocrText}"
                        .lowercase(Locale.ROOT)
                    terms.all { term -> haystack.contains(term) }
                }
                .sortedByDescending { it.record.timestampMs }
                .take(limit.coerceIn(1, 100))
                .map { row ->
                    RecallSearchHit(
                        frameId = row.record.id,
                        timestampMs = row.record.timestampMs,
                        packageName = row.record.packageName,
                        appLabel = row.record.appLabel,
                        snippet = row.record.ocrText,
                        segmentId = row.record.segmentId,
                        offsetMs = row.record.offsetMs,
                        rankScore = 0.0
                    )
                }
                .toList()
        }

        override fun listRecentFrames(limit: Int, beforeTimestampMs: Long?): List<RecallFrameRecord> {
            return rows.asSequence()
                .filter { beforeTimestampMs == null || it.record.timestampMs < beforeTimestampMs }
                .sortedByDescending { it.record.timestampMs }
                .take(limit.coerceIn(1, 100))
                .map { it.record }
                .toList()
        }

        override fun getEncryptedChunkPath(frameId: Long): String? =
            rows.firstOrNull { it.record.id == frameId }?.encryptedChunkPath

        override fun pruneRetention(
            nowMs: Long,
            incomingBytes: Long,
            onChunkEvicted: ((encryptedChunkPath: String) -> Unit)?
        ): RecallPruneStats {
            val cutoffMs = retentionConfig.cutoffTimestampMs(nowMs)
            val chunksBefore = buildChunkMetaMap()
            val evictedPaths = LinkedHashSet<String>()
            var deletedRows = 0
            var reclaimedBytes = 0L

            val ageIterator = rows.iterator()
            while (ageIterator.hasNext()) {
                val row = ageIterator.next()
                if (row.record.timestampMs < cutoffMs) {
                    ageIterator.remove()
                    deletedRows++
                }
            }

            val chunksAfterAge = buildChunkMetaMap()
            for ((path, meta) in chunksBefore) {
                if (path !in chunksAfterAge) {
                    evictedPaths.add(path)
                    reclaimedBytes += meta.sizeBytes
                }
            }

            val toEvictForCap = retentionConfig.selectSegmentsToEvict(
                segments = chunksAfterAge.values.toList(),
                nowMs = nowMs,
                incomingBytes = incomingBytes
            )
            for (victim in toEvictForCap) {
                val path = victim.fileName
                val beforeSize = rows.size
                rows.removeAll { it.encryptedChunkPath == path }
                deletedRows += (beforeSize - rows.size)
                if (evictedPaths.add(path)) {
                    reclaimedBytes += victim.sizeBytes
                }
            }

            val remainingBytes = chunksAfterAge.values
                .asSequence()
                .filter { it.fileName !in evictedPaths }
                .sumOf { it.sizeBytes }

            if (onChunkEvicted != null) {
                for (path in evictedPaths) {
                    onChunkEvicted(path)
                }
            }

            return RecallPruneStats(
                deletedRows = deletedRows,
                evictedChunkPaths = evictedPaths.toList(),
                reclaimedBytes = reclaimedBytes,
                remainingBytes = remainingBytes
            )
        }

        override fun getStorageStats(): RecallStorageStats {
            val chunks = buildChunkMetaMap()
            return RecallStorageStats(
                frameCount = rows.size.toLong(),
                distinctChunkCount = chunks.size.toLong(),
                totalChunkBytes = chunks.values.sumOf { it.sizeBytes },
                oldestTimestampMs = rows.minOfOrNull { it.record.timestampMs },
                newestTimestampMs = rows.maxOfOrNull { it.record.timestampMs }
            )
        }

        override fun clearAll(onChunkEvicted: ((encryptedChunkPath: String) -> Unit)?): List<String> {
            val allPaths = rows.map { it.encryptedChunkPath }.distinct()
            rows.clear()
            if (onChunkEvicted != null) {
                for (path in allPaths) {
                    onChunkEvicted(path)
                }
            }
            return allPaths
        }

        private fun buildChunkMetaMap(): LinkedHashMap<String, RecallSegmentMeta> {
            val grouped = LinkedHashMap<String, MutableList<StoredRow>>()
            for (row in rows) {
                grouped.getOrPut(row.encryptedChunkPath) { mutableListOf() }.add(row)
            }
            val map = LinkedHashMap<String, RecallSegmentMeta>()
            for ((path, chunkRows) in grouped) {
                val startTs = chunkRows.minOf { it.record.timestampMs }
                val endTs = chunkRows.maxOf { it.record.timestampMs }
                val sizeBytes = chunkRows.maxOf { it.chunkSizeBytes }
                val segId = chunkRows.first().record.segmentId
                map[path] = RecallSegmentMeta(
                    segmentId = segId,
                    fileName = path,
                    startTimestampMs = startTs,
                    endTimestampMs = endTs,
                    sizeBytes = sizeBytes,
                    frameCount = chunkRows.size
                )
            }
            return map
        }
    }
}
