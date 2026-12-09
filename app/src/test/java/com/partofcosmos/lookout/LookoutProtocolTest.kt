package com.partofcosmos.lookout

import com.partofcosmos.lookout.capture.CaptureHealth
import com.partofcosmos.lookout.capture.LocalTimelapseEncoder
import com.partofcosmos.lookout.capture.LookoutCaptureService
import com.partofcosmos.lookout.protocol.CapturedFrame
import com.partofcosmos.lookout.protocol.LapsePanelClient
import com.partofcosmos.lookout.protocol.LookoutApiClient
import com.partofcosmos.lookout.protocol.ProgramPairingManager
import com.partofcosmos.lookout.protocol.SessionConflictException
import com.partofcosmos.lookout.protocol.SessionLifecycleStatus
import com.partofcosmos.lookout.protocol.SessionTimerRatchet
import com.partofcosmos.lookout.update.GitHubAutoUpdater
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class LookoutProtocolTest {

    @Test
    fun extractToken_parsesHttpsLookoutDeepLinksAndRawToken() {
        val raw = "5b70dd2299aa11bb22cc33dd44ee55ff66778899aabbccddeeff001122334455"
        assertEquals(raw, LookoutApiClient.extractToken("https://lookout.hackclub.com/session?token=$raw"))
        assertEquals(raw, LookoutApiClient.extractToken("https://lookout.hackclub.com/session?app=lapse&token=$raw&edit=false"))
        assertEquals(raw, LookoutApiClient.extractToken("lookout://session?token=$raw"))
        assertEquals(raw, LookoutApiClient.extractToken("lookout://session/$raw"))
        assertEquals(raw, LookoutApiClient.extractToken(raw))
        assertTrue(LookoutApiClient.isLocalToken(LookoutApiClient.generateLocalToken()))
        assertNull(LookoutApiClient.extractToken("not-a-token"))
    }

    @Test
    fun fullScreenScaler_preservesPortraitAndLandscapeAspectRatioWithoutCropping() {
        val (pw, ph) = LookoutCaptureService.scaleByLongEdge(1080, 2340, 1280)
        assertEquals(1280, ph)
        assertTrue(pw in 588..592)
        assertEquals(0, pw % 2)
        assertEquals(0, ph % 2)

        val (lw, lh) = LookoutCaptureService.scaleByLongEdge(2340, 1080, 1280)
        assertEquals(1280, lw)
        assertTrue(lh in 588..592)
    }

    @Test
    fun localTimelapseEncoder_adaptiveFpsAnd16pxAlignmentAreValid() {
        assertEquals(1, LocalTimelapseEncoder.chooseAdaptiveFps(2))
        assertEquals(2, LocalTimelapseEncoder.chooseAdaptiveFps(10))
        assertEquals(5, LocalTimelapseEncoder.chooseAdaptiveFps(30))
        assertEquals(10, LocalTimelapseEncoder.chooseAdaptiveFps(80))
        assertEquals(15, LocalTimelapseEncoder.chooseAdaptiveFps(200))

        val w = LocalTimelapseEncoder.alignTo16(590)
        val h = LocalTimelapseEncoder.alignTo16(1080)
        assertEquals(0, w % 16)
        assertEquals(0, h % 16)
        assertTrue(w >= 320 && h >= 320)
    }

    @Test
    fun blankFrameGuard_rejectsPureBlackAndAcceptsRealUiFrames() {
        assertTrue(LookoutCaptureService.isBlankLumaSamples(IntArray(144) { 0 }))
        assertTrue(LookoutCaptureService.isBlankLumaSamples(IntArray(144) { 3 }))
        assertFalse(LookoutCaptureService.isBlankLumaSamples(IntArray(144) { 18 }))
    }

    @Test
    fun sessionTimerRatchet_capsInterpolationAt75SecondsWithSlackAndNeverDecreases() {
        var now = 1_000_000L
        val ratchet = SessionTimerRatchet(intervalSeconds = 60, clockMs = { now })
        ratchet.startTicking()
        ratchet.onServerTrackedSeconds(120)
        assertEquals(120, ratchet.getDisplaySeconds())

        now += 45_000L
        assertEquals(165, ratchet.getDisplaySeconds())

        // Official hackclub/lookout 15s latency slack: caps at 120 + 75 = 195 (no xx:00 freeze)
        now += 180_000L
        assertEquals(195, ratchet.getDisplaySeconds())

        // Stale/lower server value never reduces base or display
        ratchet.onServerTrackedSeconds(60)
        assertEquals(120, ratchet.baseSeconds)
        assertEquals(195, ratchet.getDisplaySeconds())

        ratchet.onSessionInactive(finalServerTracked = 180)
        assertEquals(195, ratchet.getDisplaySeconds())
    }

    @Test
    fun recordingClock_carriesOvershootAndHandlesHoldAndSourceLoss() {
        var now = 1_000_000L
        val ratchet = SessionTimerRatchet(intervalSeconds = 60, clockMs = { now })
        ratchet.startTicking()
        // Advance 64s (4s past 01:00 while clip upload is in flight)
        now += 64_000L
        assertEquals(64, ratchet.getDisplaySeconds())

        // Server confirms 60s at t=64s -> carries 4s overshoot instead of jumping 01:04 -> 01:00
        ratchet.onServerTrackedSeconds(60)
        assertEquals(60, ratchet.baseSeconds)
        assertEquals(64, ratchet.getDisplaySeconds())

        // Hold freezes displayed time during 12s flush budget
        ratchet.beginHold()
        now += 10_000L
        assertEquals(64, ratchet.getDisplaySeconds())
        ratchet.releaseHold()
        assertEquals(74, ratchet.getDisplaySeconds())

        // SourceLoss drops unconfirmed interpolated remainder back to server base
        ratchet.onSourceLoss()
        assertEquals(60, ratchet.getDisplaySeconds())
    }

    @Test
    fun singleAppMode_andLkgFrameHold_andClipsCadence_prevent60sStoppage() {
        // 1. Single-app mode disables full-screen VirtualDisplay orientation fight
        assertTrue(LookoutCaptureService.shouldSyncFullScreenOrientation(isSingleAppMode = false))
        assertFalse(LookoutCaptureService.shouldSyncFullScreenOrientation(isSingleAppMode = true))

        // 2. LKG frame hold reuses cached frame on static visible screen, but blocks when hidden
        val cached = CapturedFrame(byteArrayOf(7, 8, 9), 720, 1280, "2026-12-10T00:00:00Z")
        val (lkgFrame, lkgHealth) = LookoutCaptureService.resolveScreenFrameWithLkg(
            freshFrame = null,
            lastKnownGood = cached,
            isContentVisible = true,
            nowIso = "2026-12-10T00:00:10Z"
        )
        assertNotNull(lkgFrame)
        assertEquals("2026-12-10T00:00:10Z", lkgFrame!!.capturedAtIso)
        assertEquals(CaptureHealth.STATIC_HOLD, lkgHealth)

        val (hiddenFrame, hiddenHealth) = LookoutCaptureService.resolveScreenFrameWithLkg(
            freshFrame = null,
            lastKnownGood = cached,
            isContentVisible = false,
            nowIso = "2026-12-10T00:00:20Z"
        )
        assertNull(hiddenFrame)
        assertEquals(CaptureHealth.APP_HIDDEN, hiddenHealth)

        // 3. 6fpm clip cadence finishes well under 60s with 5s encode+upload headroom
        val cadenceMs = LookoutCaptureService.computeClipCadenceMs(60_000L)
        assertTrue("Expected cadence in 8500..9200ms, got $cadenceMs", cadenceMs in 8_500L..9_200L)
        assertTrue(cadenceMs * 6L + 4_000L < 60_000L)

        // 4. Stale nextExpectedAt guard ignores targets <= lastSlot + interval/2
        val lastSlot = java.time.Instant.parse("2026-12-10T00:01:00Z").toEpochMilli()
        val staleDelay = LookoutCaptureService.computeNextCaptureDelayMs(
            nextExpectedAtIso = "2026-12-10T00:01:10Z",
            lastSlotAtMs = lastSlot,
            intervalMs = 60_000L,
            nowMs = lastSlot + 2_000L
        )
        assertEquals(60_000L, staleDelay)

        // 5. Bounded 4-min backlog age rejects frames older than 4 minutes
        assertTrue(LookoutCaptureService.isWithinBacklogAge("2026-12-10T00:02:00Z", nowMs = java.time.Instant.parse("2026-12-10T00:05:30Z").toEpochMilli()))
        assertFalse(LookoutCaptureService.isWithinBacklogAge("2026-12-10T00:00:00Z", nowMs = java.time.Instant.parse("2026-12-10T00:05:30Z").toEpochMilli()))
    }

    @Test
    fun uploadFrameEndToEnd_executesCreditModePipeline() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val base = server.url("/").toString().trimEnd('/')
            val r2Url = server.url("/r2-presigned/shot-1.jpg").toString()

            server.enqueue(
                MockResponse().setBody(
                    """{"uploadUrl":"$r2Url","screenshotId":"shot-1","nextExpectedAt":"2026-12-05T02:10:00Z","trackingMode":"credit"}"""
                )
            )
            server.enqueue(MockResponse().setResponseCode(200))
            server.enqueue(
                MockResponse().setBody(
                    """{"confirmed":true,"trackedSeconds":60,"nextExpectedAt":"2026-12-05T02:11:00Z"}"""
                )
            )

            val client = LookoutApiClient(baseUrl = base)
            val frame = CapturedFrame(
                jpegBytes = byteArrayOf(1, 2, 3, 4),
                width = 590,
                height = 1280,
                capturedAtIso = "2026-12-05T02:09:00Z"
            )
            val resp = client.uploadFrameEndToEnd("5b70dd2299aa11bb22cc33dd", frame)

            assertTrue(resp.confirmed)
            assertEquals(60, resp.trackedSeconds)

            val req1 = server.takeRequest()
            assertTrue(req1.path!!.contains("upload-url?capturedAt="))
            val req2 = server.takeRequest()
            assertEquals("PUT", req2.method)
            assertEquals("/r2-presigned/shot-1.jpg", req2.path)
            val req3 = server.takeRequest()
            assertEquals("POST", req3.method)
            assertTrue(req3.path!!.endsWith("/screenshots"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun conflict409_isTerminalWithoutRetry() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(MockResponse().setResponseCode(409).setBody("""{"error":"paused"}"""))
            val client = LookoutApiClient(baseUrl = server.url("/").toString().trimEnd('/'))
            try {
                client.requestUploadUrl("5b70dd2299aa11bb22cc33dd", "2026-12-05T02:09:00Z")
                fail("Expected SessionConflictException")
            } catch (_: SessionConflictException) {
                assertEquals(1, server.requestCount)
            }
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun getSessionStatus_parsesRedirectUrlAndCompleteState() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(
                MockResponse().setBody(
                    """{"status":"complete","trackedSeconds":360,"screenshotCount":6,"videoUrl":"https://cdn.example/out.mp4","redirectUrl":"https://phantom.hackclub.com/submit?done=1","clips":true}"""
                )
            )
            val client = LookoutApiClient(baseUrl = server.url("/").toString().trimEnd('/'))
            val info = client.getSessionStatus("5b70dd2299aa11bb22cc33dd")
            assertEquals(SessionLifecycleStatus.COMPLETE, info.status)
            assertEquals(360, info.trackedSeconds)
            assertEquals("https://cdn.example/out.mp4", info.videoUrl)
            assertEquals("https://phantom.hackclub.com/submit?done=1", info.redirectUrl)
            assertTrue(info.clips)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun getVideoUrl_extractsPresignedVideoLink() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(
                MockResponse().setBody("""{"videoUrl":"https://r2.example/timelapse.mp4"}""")
            )
            val client = LookoutApiClient(baseUrl = server.url("/").toString().trimEnd('/'))
            assertEquals("https://r2.example/timelapse.mp4", client.getVideoUrl("5b70dd2299aa11bb22cc33dd"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun computeDelayMs_neverReturnsNegative() {
        assertEquals(0L, LookoutApiClient.computeDelayMs("2020-01-01T00:00:00Z", nowMs = 1_800_000_000_000L))
        assertEquals(60_000L, LookoutApiClient.computeDelayMs(null))
    }

    @Test
    fun autoUpdater_comparesSemanticVersionsCorrectly() {
        assertTrue(GitHubAutoUpdater.isNewerVersion("0.3.0-beta", "v0.3.0"))
        assertTrue(GitHubAutoUpdater.isNewerVersion("0.3.0-beta", "v0.3.1"))
        assertTrue(GitHubAutoUpdater.isNewerVersion("1.0.0", "v1.1.0"))
        assertFalse(GitHubAutoUpdater.isNewerVersion("0.3.0", "v0.3.0-beta"))
        assertFalse(GitHubAutoUpdater.isNewerVersion("0.3.0-beta", "v0.2.9"))
    }

    @Test
    fun programPairing_parsesRegistryAndPkceCallbacks() {
        val registryJson = """
            {
              "programs": [
                {
                  "name": "lapse",
                  "displayName": "Lapse",
                  "newSessionUrl": "https://lapse.hackclub.com/timelapse/create",
                  "iconUrl": "https://cdn.hackclub.com/lapse.png",
                  "pairUrl": "https://api.lapse.hackclub.com/lookout/pair",
                  "startUrl": "https://api.lapse.hackclub.com/lookout/start"
                }
              ]
            }
        """.trimIndent()
        val programs = ProgramPairingManager.parseProgramsJson(registryJson)
        assertEquals(1, programs.size)
        assertEquals("lapse", programs[0].name)
        assertTrue(programs[0].isLinkable)

        val pairCallback = ProgramPairingManager.parsePairCallback("lookout://pair?code=abc123&state=xyz789")
        assertNotNull(pairCallback)
        assertEquals("abc123", pairCallback!!.first)
        assertEquals("xyz789", pairCallback.second)
        assertNull(ProgramPairingManager.parsePairCallback("lookout://session?token=abc"))

        val challenge = ProgramPairingManager.sha256Base64Url("test-verifier")
        assertTrue(challenge.length == 43)
        assertFalse(challenge.contains('='))
        val pairUrl = ProgramPairingManager.buildPairUrl(
            "https://api.lapse.hackclub.com/lookout/pair",
            challenge,
            "state123",
            "Lookout Android"
        )
        assertTrue(pairUrl.contains("challenge=$challenge"))
        assertTrue(pairUrl.contains("state=state123"))
        assertTrue(ProgramPairingManager.isAcceptableEndpoint("https://api.lapse.hackclub.com/lookout/pair"))
        assertFalse(ProgramPairingManager.isAcceptableEndpoint("http://evil.example/pair"))
    }

    @Test
    fun lapsePanelClient_extractsTokenAndPublishesWithHackatimeProject() = runTest {
        assertEquals(
            "abc123_DEF456-7890xyz",
            LapsePanelClient.extractPanelToken("https://lapse.hackclub.com/lookout/panel/abc123_DEF456-7890xyz")
        )
        assertNull(LapsePanelClient.extractPanelToken("https://lapse.hackclub.com/timelapse/handoff/123"))

        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(
                MockResponse().setBody(
                    """{"draftId":"d_1","handle":"debanjan","hackatimeLinked":true,"suggestedName":"Building Lookout","submitted":null}"""
                )
            )
            server.enqueue(
                MockResponse().setBody(
                    """{"projects":["lookout-android","savantix"]}"""
                )
            )
            server.enqueue(
                MockResponse().setBody(
                    """{"published":true,"timelapseId":"tl_99","url":"https://lapse.hackclub.com/timelapse/tl_99"}"""
                )
            )

            val client = LapsePanelClient(apiBase = server.url("/").toString().trimEnd('/'))
            val info = client.fetchPanelInfo("abc123_DEF456-7890xyz")
            assertEquals("debanjan", info.handle)
            assertTrue(info.hackatimeLinked)
            assertEquals("Building Lookout", info.suggestedName)

            val projects = client.fetchHackatimeProjects("abc123_DEF456-7890xyz")
            assertEquals(listOf("lookout-android", "savantix"), projects)

            val res = client.publishTimelapse(
                panelToken = "abc123_DEF456-7890xyz",
                name = "Building Lookout Android",
                description = "Native Android client",
                visibility = "PUBLIC",
                hackatimeProject = "lookout-android"
            )
            assertTrue(res.published)
            assertEquals("https://lapse.hackclub.com/timelapse/tl_99", res.url)
        } finally {
            server.shutdown()
        }
    }
}
