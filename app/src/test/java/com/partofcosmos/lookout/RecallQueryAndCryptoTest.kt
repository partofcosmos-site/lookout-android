package com.partofcosmos.lookout

import com.partofcosmos.lookout.recall.DirectBufferMediaDataSource
import com.partofcosmos.lookout.recall.RecallRetentionConfig
import com.partofcosmos.lookout.recall.RecallSegmentMeta
import com.partofcosmos.lookout.recall.RecallVaultCrypto
import com.partofcosmos.lookout.recall.sanitizeFtsQuery
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.spec.SecretKeySpec
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class RecallQueryAndCryptoTest {

    @Test
    fun sanitizeFtsQuery_emptyAndPunctuationOnly_returnsEmpty() {
        assertEquals("", sanitizeFtsQuery(""))
        assertEquals("", sanitizeFtsQuery("    \t\n  "))
        assertEquals("", sanitizeFtsQuery("*** ; -- \"' () [] {} : ^ !@#$%"))
    }

    @Test
    fun sanitizeFtsQuery_buildsPrefixTokensForNormalTerms() {
        assertEquals("\"lookout\"*", sanitizeFtsQuery("Lookout"))
        assertEquals("\"kotlin\"* \"compose\"* \"v31\"*", sanitizeFtsQuery("  Kotlin   Compose  v31 "))
    }

    @Test
    fun sanitizeFtsQuery_stripsSqlAndFts5InjectionCharacters() {
        val sqlInjection = "foo'; DROP TABLE recall_fts; --"
        assertEquals(
            "\"foo\"* \"drop\"* \"table\"* \"recall\"* \"fts\"*",
            sanitizeFtsQuery(sqlInjection)
        )

        val ftsOperators = "col:\"secret\"* OR NEAR(a, b, 5) NOT ^prefix"
        val sanitized = sanitizeFtsQuery(ftsOperators)
        assertFalse("Must not contain raw semicolon", sanitized.contains(';'))
        assertFalse("Must not contain raw single quote", sanitized.contains('\''))
        assertFalse("Must not contain raw parentheses", sanitized.contains('(') || sanitized.contains(')'))
        assertFalse("Must not contain raw colon", sanitized.contains(':'))
        assertFalse("Must not contain raw caret", sanitized.contains('^'))
        assertEquals(
            "\"col\"* \"secret\"* \"or\"* \"near\"* \"a\"* \"b\"* \"5\"* \"not\"*",
            sanitized
        )
    }

    @Test
    fun sanitizeFtsQuery_capsAtEightTerms() {
        val twelveTerms = "one two three four five six seven eight nine ten eleven twelve"
        val sanitized = sanitizeFtsQuery(twelveTerms)
        val tokens = sanitized.split(" ")
        assertEquals(8, tokens.size)
        assertEquals(
            "\"one\"* \"two\"* \"three\"* \"four\"* \"five\"* \"six\"* \"seven\"* \"eight\"*",
            sanitized
        )
    }

    @Test
    fun retentionConfig_defaultsTo24HoursAnd500Mb() {
        val config = RecallRetentionConfig()
        assertEquals(24L * 60L * 60L * 1000L, config.maxAgeMs)
        assertEquals(500L * 1024L * 1024L, config.maxStorageBytes)
    }

    @Test
    fun retentionConfig_evictsAgeExpiredSegmentsFirst() {
        val config = RecallRetentionConfig()
        val nowMs = 1_800_000_000_000L
        val expiredSeg = segment("seg-old", endMs = nowMs - config.maxAgeMs - 1L, sizeBytes = 10L * MB)
        val boundarySeg = segment("seg-boundary", endMs = nowMs - config.maxAgeMs, sizeBytes = 10L * MB)
        val freshSeg = segment("seg-fresh", endMs = nowMs - 60_000L, sizeBytes = 10L * MB)

        assertTrue(config.isExpired(expiredSeg, nowMs))
        assertFalse(config.isExpired(boundarySeg, nowMs))
        assertFalse(config.isExpired(freshSeg, nowMs))

        val evicted = config.selectSegmentsToEvict(listOf(freshSeg, expiredSeg, boundarySeg), nowMs)
        assertEquals(listOf("seg-old"), evicted.map { it.segmentId })
    }

    @Test
    fun retentionConfig_evictsOldestSegmentsWhenOver500MbCap() {
        val config = RecallRetentionConfig()
        val nowMs = 1_800_000_000_000L
        val seg1 = segment("seg-1", endMs = nowMs - 40_000L, sizeBytes = 200L * MB)
        val seg2 = segment("seg-2", endMs = nowMs - 30_000L, sizeBytes = 200L * MB)
        val seg3 = segment("seg-3", endMs = nowMs - 20_000L, sizeBytes = 150L * MB)

        // Total = 550 MB > 500 MB cap -> evict oldest (seg-1, 200 MB) leaving 350 MB
        assertEquals(50L * MB, config.bytesOverCap(listOf(seg1, seg2, seg3)))
        val evicted = config.selectSegmentsToEvict(listOf(seg3, seg1, seg2), nowMs)
        assertEquals(listOf("seg-1"), evicted.map { it.segmentId })

        // With 160 MB incoming, remaining 350 MB + 160 MB = 510 MB > 500 MB -> must also evict seg-2
        val evictedWithIncoming = config.selectSegmentsToEvict(
            segments = listOf(seg3, seg1, seg2),
            nowMs = nowMs,
            incomingBytes = 160L * MB
        )
        assertEquals(listOf("seg-1", "seg-2"), evictedWithIncoming.map { it.segmentId })
    }

    @Test
    fun retentionConfig_combinesAgeAndSizeEvictionDeterministically() {
        val config = RecallRetentionConfig(
            maxAgeMs = 3_600_000L,
            maxStorageBytes = 300L * MB
        )
        val nowMs = 1_800_000_000_000L
        val expired = segment("seg-expired", endMs = nowMs - 4_000_000L, sizeBytes = 200L * MB)
        val oldestFresh = segment("seg-fresh-1", endMs = nowMs - 2_000_000L, sizeBytes = 180L * MB)
        val newestFresh = segment("seg-fresh-2", endMs = nowMs - 1_000_000L, sizeBytes = 150L * MB)

        // Expired (200 MB) is dropped first; remaining 330 MB > 300 MB so oldestFresh is also evicted.
        val evicted = config.selectSegmentsToEvict(listOf(newestFresh, expired, oldestFresh), nowMs)
        assertEquals(listOf("seg-expired", "seg-fresh-1"), evicted.map { it.segmentId })
    }

    @Test
    fun vaultCrypto_encryptsWithRcl1HeaderDecryptsAndShredsSource() {
        val key = randomAes256Key()
        val crypto = RecallVaultCrypto(keyProvider = { key })
        val tempDir = Files.createTempDirectory("lookout-recall-test").toFile()
        try {
            val source = File(tempDir, "raw_segment.mp4")
            val encrypted = File(tempDir, "seg_001.rcl")
            val plaintext = "lookout-v31-private-recall-payload".toByteArray(StandardCharsets.UTF_8)
            source.writeBytes(plaintext)

            val encryptedLen = crypto.encryptFileAndShredSource(source, encrypted, segmentId = "seg-001")

            assertFalse("Plaintext source must be shredded and deleted", source.exists())
            assertTrue("Encrypted segment must exist", encrypted.exists())
            assertEquals(encrypted.length(), encryptedLen)

            val wireBytes = encrypted.readBytes()
            val magic = String(wireBytes.copyOfRange(0, 4), StandardCharsets.US_ASCII)
            assertEquals(RecallVaultCrypto.WIRE_MAGIC, magic)
            assertEquals(
                RecallVaultCrypto.HEADER_LENGTH_BYTES + plaintext.size + RecallVaultCrypto.GCM_TAG_LENGTH_BYTES,
                wireBytes.size
            )

            val decrypted = crypto.decryptToRam(encrypted, segmentId = "seg-001")
            assertArrayEquals(plaintext, decrypted)

            val directBuf = crypto.decryptToDirectBuffer(encrypted, segmentId = "seg-001")
            assertTrue(directBuf.isDirect)
            val ds = DirectBufferMediaDataSource(directBuf)
            val readOut = ByteArray(plaintext.size)
            assertEquals(plaintext.size, ds.readAt(0L, readOut, 0, plaintext.size))
            assertArrayEquals(plaintext, readOut)
            ds.close()
            assertTrue(ds.isClosed())
            assertEquals(-1, ds.readAt(0L, readOut, 0, plaintext.size))
            val zeroCheck = ByteArray(plaintext.size)
            directBuf.duplicate().apply { clear(); get(zeroCheck) }
            assertArrayEquals(ByteArray(plaintext.size), zeroCheck)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun vaultCrypto_rejectsWrongSegmentIdAadAndTamperedHeader() {
        val key = randomAes256Key()
        val crypto = RecallVaultCrypto(keyProvider = { key })
        val plaintext = "sensitive-screen-frame".toByteArray(StandardCharsets.UTF_8)
        val wire = crypto.encryptBytes(plaintext, segmentId = "seg-alpha")

        // Wrong segmentId (AAD mismatch) must fail GCM authentication.
        try {
            crypto.decryptBytes(wire, segmentId = "seg-beta")
            fail("Expected AEADBadTagException for mismatched segmentId AAD")
        } catch (_: AEADBadTagException) {
            // Expected
        }

        // Corrupted magic header must fail with SecurityException.
        val badHeader = wire.copyOf()
        badHeader[0] = 'X'.code.toByte()
        try {
            crypto.decryptBytes(badHeader, segmentId = "seg-alpha")
            fail("Expected SecurityException for invalid wire header")
        } catch (_: SecurityException) {
            // Expected
        }
    }

    private fun segment(id: String, endMs: Long, sizeBytes: Long): RecallSegmentMeta {
        return RecallSegmentMeta(
            segmentId = id,
            fileName = "$id.rcl",
            startTimestampMs = endMs - 10_000L,
            endTimestampMs = endMs,
            sizeBytes = sizeBytes,
            frameCount = 12
        )
    }

    private fun randomAes256Key(): SecretKeySpec {
        val raw = ByteArray(32)
        SecureRandom().nextBytes(raw)
        return SecretKeySpec(raw, "AES")
    }

    companion object {
        private const val MB: Long = 1024L * 1024L
    }
}
