package com.partofcosmos.lookout

import com.partofcosmos.lookout.capture.MultiSessionConfig
import com.partofcosmos.lookout.capture.MultiSessionCoordinator
import com.partofcosmos.lookout.capture.ProducerPhase
import com.partofcosmos.lookout.capture.SharedEncodedFrame
import com.partofcosmos.lookout.protocol.CapturedFrame
import com.partofcosmos.lookout.protocol.ClockOffset
import com.partofcosmos.lookout.protocol.EncodedClip
import com.partofcosmos.lookout.protocol.HackatimeClient
import com.partofcosmos.lookout.protocol.HeartbeatPayload
import com.partofcosmos.lookout.protocol.LookoutApiClient
import com.partofcosmos.lookout.protocol.ProgramPairingManager
import com.partofcosmos.lookout.protocol.SessionTimerRatchet
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LookoutV3EngineTest {

    @Test
    fun localTimerRatchet_advancesUnboundedPastOneMinute() {
        var now = 1_000_000L
        val ratchet = SessionTimerRatchet(intervalSeconds = 5, clockMs = { now })
        ratchet.configure(intervalSeconds = 5, unboundedLocal = true)
        ratchet.startTicking(now)

        // Advance 7 minutes 17 seconds (437s) — must NOT freeze at 60s
        now += 437_000L
        assertEquals(437, ratchet.getDisplaySeconds(now))
        assertEquals(437, ratchet.commitLocalProgress(now))
        assertEquals("07:17", SessionTimerRatchet.formatDuration(ratchet.getDisplaySeconds(now)))
    }

    @Test
    fun clockOffset_correctsLargeSkewAndIgnoresSmallJitter() {
        var localNow = 1_700_000_000_000L
        val offset = ClockOffset(localClockMs = { localNow })

        // Small 500ms skew stays inside 2000ms deadband
        offset.observe(serverMs = localNow + 500L, sentAtMs = localNow - 50L, recvAtMs = localNow + 50L)
        assertFalse(offset.isSignificant())
        assertEquals(localNow, offset.serverNowMs())

        // 120s skew triggers immediate step adoption
        offset.observe(serverMs = localNow + 120_000L, sentAtMs = localNow - 20L, recvAtMs = localNow + 20L)
        assertTrue(offset.isSignificant())
        assertEquals(localNow + 120_000L, offset.serverNowMs())

        // Transient high-RTT mobile handoff spikes (>6000ms RTT) are ignored unless they persist 3x
        offset.observe(serverMs = localNow + 240_000L, sentAtMs = localNow - 4_000L, recvAtMs = localNow + 4_000L)
        assertEquals(localNow + 120_000L, offset.serverNowMs())
        offset.observe(serverMs = localNow + 240_000L, sentAtMs = localNow - 4_000L, recvAtMs = localNow + 4_000L)
        assertEquals(localNow + 120_000L, offset.serverNowMs())
        offset.observe(serverMs = localNow + 240_000L, sentAtMs = localNow - 4_000L, recvAtMs = localNow + 4_000L)
        assertEquals(localNow + 240_000L, offset.serverNowMs())
    }

    @Test
    fun uploadClipEndToEnd_usesMp4FormatAndOmitsFormatFromConfirmBody() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val base = server.url("/").toString().trimEnd('/')
            val r2Url = "$base/r2/clip.mp4"
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"uploadUrl":"$r2Url","screenshotId":"clip-123","nextExpectedAt":"2026-12-07T00:01:00Z","format":"mp4","serverTime":"2026-12-07T00:00:00Z"}"""
                )
            )
            server.enqueue(MockResponse().setResponseCode(200))
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"confirmed":true,"trackedSeconds":120,"nextExpectedAt":"2026-12-07T00:01:00Z"}"""
                )
            )

            val api = LookoutApiClient(baseUrl = base)
            val clip = EncodedClip(
                mp4Bytes = byteArrayOf(0, 0, 0, 24, 102, 116, 121, 112),
                width = 720,
                height = 1280,
                frameCount = 6,
                capturedAtIso = "2026-12-07T00:00:00Z"
            )
            val fallback = CapturedFrame(byteArrayOf(1, 2, 3), 720, 1280, "2026-12-07T00:00:00Z")

            val (confirm, usedClip) = api.uploadClipWithJpegFallback("tok1234567890abcdef", clip, fallback)
            assertTrue(usedClip)
            assertEquals(120, confirm.trackedSeconds)

            val req1 = server.takeRequest()
            assertTrue(req1.path!!.contains("format=mp4"))
            val req2 = server.takeRequest()
            assertEquals("PUT", req2.method)
            assertTrue(req2.getHeader("Content-Type")!!.startsWith("video/mp4"))
            val req3 = server.takeRequest()
            val confirmBody = req3.body.readUtf8()
            assertTrue(confirmBody.contains("\"frameCount\":6"))
            assertFalse("Fastify rejects unknown `format` field in confirm body", confirmBody.contains("\"format\""))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun hackatimeSmartPasteAndBulkSync_workCleanly() = runTest {
        val rawCfg = """
            [settings]
            api_url = https://hackatime.hackclub.com/api/hackatime/v1
            api_key = 12345678-1234-4abc-9def-1234567890ab
        """.trimIndent()
        assertEquals("12345678-1234-4abc-9def-1234567890ab", HackatimeClient.extractApiKeyFromPaste(rawCfg))

        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(
                MockResponse().setResponseCode(201).setBody("""{"responses":[[{},201],[{},422]]}""")
            )
            val client = HackatimeClient(baseUrl = server.url("/").toString().trimEnd('/'))
            val batch = listOf(
                HeartbeatPayload(entity = "com.termux", time = 1700000000.0, project = "lookout", language = "Shell", editor = "Termux"),
                HeartbeatPayload(entity = "bad", time = 0.0, project = "lookout", language = "Other", editor = "Bad")
            )
            val res = client.pushHeartbeatsBulk("12345678-1234-4abc-9def-1234567890ab", batch)
            assertFalse(res.authFailed)
            assertEquals(setOf(0), res.acceptedIndices)
            assertEquals(setOf(1), res.rejectedPermanentIndices)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun parsePairCallback_handlesFragmentAndMalformedPercent() {
        val parsed = ProgramPairingManager.parsePairCallback("lookout://pair?code=abc+123&state=xyz789#_=_")
        assertNotNull(parsed)
        assertEquals("abc+123", parsed!!.first)
        assertEquals("xyz789", parsed.second)
    }

    @Test
    fun multiSessionCoordinator_fansOutFramesAndIsolatesTimers() = runTest {
        var now = 10_000L
        val phases = mutableListOf<ProducerPhase>()
        val coord = MultiSessionCoordinator(
            clockMs = { now },
            onProducerPhaseChanged = { phases.add(it) }
        )

        val chA = coord.startSession(MultiSessionConfig("sess-a", "Lookout A", "tok-a", "proj-a")).getOrThrow()
        val chB = coord.startSession(MultiSessionConfig("sess-b", "Lookout B", "tok-b", "proj-b")).getOrThrow()
        assertEquals(ProducerPhase.CAPTURING, coord.producerPhase.value)

        now += 10_000L
        val frame1 = SharedEncodedFrame(1L, now, 720, 1280, byteArrayOf(1, 2, 3))
        assertEquals(2, coord.fanOutFrame(frame1))
        assertNotNull(chA.tryReceive().getOrNull())
        assertNotNull(chB.tryReceive().getOrNull())

        // Pause Session A while Session B keeps recording
        coord.pauseSession("sess-a")
        assertEquals(ProducerPhase.CAPTURING, coord.producerPhase.value)
        now += 20_000L
        val frame2 = SharedEncodedFrame(2L, now, 720, 1280, byteArrayOf(4, 5, 6))
        assertEquals(1, coord.fanOutFrame(frame2))
        assertEquals(10_000L, coord.sessions.value["sess-a"]!!.elapsedMs(now))
        assertEquals(30_000L, coord.sessions.value["sess-b"]!!.elapsedMs(now))

        // Pause Session B -> producer drops to STANDBY (0% capture CPU, holds VirtualDisplay)
        coord.pauseSession("sess-b")
        assertEquals(ProducerPhase.STANDBY, coord.producerPhase.value)

        // Stop both -> producer drops to STOPPED
        coord.stopSession("sess-a")
        coord.stopSession("sess-b")
        assertEquals(ProducerPhase.STOPPED, coord.producerPhase.value)
        assertTrue(phases.contains(ProducerPhase.STANDBY))
    }
}
