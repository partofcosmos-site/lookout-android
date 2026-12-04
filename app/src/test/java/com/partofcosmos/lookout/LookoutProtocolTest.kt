package com.partofcosmos.lookout

import com.partofcosmos.lookout.protocol.CapturedFrame
import com.partofcosmos.lookout.protocol.LookoutApiClient
import com.partofcosmos.lookout.protocol.SessionConflictException
import com.partofcosmos.lookout.protocol.SessionTimerRatchet
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class LookoutProtocolTest {

    @Test
    fun extractToken_parsesSessionUrlAndRawToken() {
        val raw = "5b70dd2299aa11bb22cc33dd44ee55ff66778899aabbccddeeff001122334455"
        assertEquals(raw, LookoutApiClient.extractToken("https://lookout.hackclub.com/session?token=$raw"))
        assertEquals(raw, LookoutApiClient.extractToken("https://lookout.hackclub.com/session?app=lapse&token=$raw&edit=false"))
        assertEquals(raw, LookoutApiClient.extractToken(raw))
        assertNull(LookoutApiClient.extractToken("not-a-token"))
    }

    @Test
    fun sessionTimerRatchet_capsInterpolationAt60SecondsAndNeverDecreases() {
        var now = 1_000_000L
        val ratchet = SessionTimerRatchet(intervalSeconds = 60, clockMs = { now })
        ratchet.startTicking()
        ratchet.onServerTrackedSeconds(120)
        assertEquals(120, ratchet.getDisplaySeconds())

        now += 45_000L
        assertEquals(165, ratchet.getDisplaySeconds())

        now += 180_000L
        assertEquals(180, ratchet.getDisplaySeconds())

        ratchet.onServerTrackedSeconds(60)
        assertEquals(120, ratchet.baseSeconds)

        ratchet.onSessionInactive(finalServerTracked = 180)
        assertEquals(180, ratchet.getDisplaySeconds())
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
                width = 1920,
                height = 1080,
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
}
