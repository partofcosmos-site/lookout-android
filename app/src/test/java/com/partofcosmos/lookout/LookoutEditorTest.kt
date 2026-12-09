package com.partofcosmos.lookout

import com.partofcosmos.lookout.editor.LocalVideoEditorEngine
import com.partofcosmos.lookout.editor.NormalizedCropRect
import com.partofcosmos.lookout.editor.TimeRangeMs
import com.partofcosmos.lookout.protocol.CutInterval
import com.partofcosmos.lookout.protocol.LookoutApiClient
import com.partofcosmos.lookout.protocol.MaskRegion
import com.partofcosmos.lookout.protocol.SessionLifecycleStatus
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class LookoutEditorTest {

    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun computeKeptSegments_handlesTrimAndOverlappingCuts() {
        val kept = LocalVideoEditorEngine.computeKeptSegments(
            totalDurationMs = 20_000L,
            trimStartMs = 2_000L,
            trimEndMs = 18_000L,
            cutRanges = listOf(
                TimeRangeMs(5_000L, 7_000L),
                TimeRangeMs(6_500L, 9_000L),
                TimeRangeMs(14_000L, 15_000L)
            )
        )
        assertEquals(
            listOf(
                TimeRangeMs(2_000L, 5_000L),
                TimeRangeMs(9_000L, 14_000L),
                TimeRangeMs(15_000L, 18_000L)
            ),
            kept
        )
    }

    @Test
    fun computeKeptSegments_emptyWhenFullyCut() {
        val kept = LocalVideoEditorEngine.computeKeptSegments(
            totalDurationMs = 10_000L,
            trimStartMs = 1_000L,
            trimEndMs = 9_000L,
            cutRanges = listOf(TimeRangeMs(0L, 10_000L))
        )
        assertTrue(kept.isEmpty())
    }

    @Test
    fun cropAndRotationHelpers_convertComposeCoordsToMedia3NdcAndCcwDegrees() {
        assertTrue(NormalizedCropRect.FULL.isFullFrame)
        val fullNdc = LocalVideoEditorEngine.toMedia3CropNdc(NormalizedCropRect.FULL)
        assertEquals(-1f, fullNdc[0], 0.001f)
        assertEquals(1f, fullNdc[1], 0.001f)
        assertEquals(-1f, fullNdc[2], 0.001f)
        assertEquals(1f, fullNdc[3], 0.001f)

        // Top-left quarter [0..0.5, 0..0.5] -> left=-1, right=0, bottom=0, top=1
        val topLeft = NormalizedCropRect(0f, 0f, 0.5f, 0.5f)
        assertFalse(topLeft.isFullFrame)
        val tlNdc = LocalVideoEditorEngine.toMedia3CropNdc(topLeft)
        assertEquals(-1f, tlNdc[0], 0.001f)
        assertEquals(0f, tlNdc[1], 0.001f)
        assertEquals(0f, tlNdc[2], 0.001f)
        assertEquals(1f, tlNdc[3], 0.001f)

        // Clockwise 90° UI rotation -> 270° CCW in OpenGL/Media3
        assertEquals(0f, LocalVideoEditorEngine.toMedia3CcwRotationDegrees(0), 0.001f)
        assertEquals(270f, LocalVideoEditorEngine.toMedia3CcwRotationDegrees(90), 0.001f)
        assertEquals(180f, LocalVideoEditorEngine.toMedia3CcwRotationDegrees(180), 0.001f)
        assertEquals(90f, LocalVideoEditorEngine.toMedia3CcwRotationDegrees(270), 0.001f)
    }

    @Test
    fun apiClient_supportsOfficialLookoutEditWorkflow() = runBlocking {
        val base = server.url("/").toString().trimEnd('/')
        val api = LookoutApiClient(baseUrl = base)

        // 1. POST /stop with edit=true
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"status":"stopped","trackedSeconds":42,"screenshotCount":4,"editHoldUntil":"2026-12-09T11:00:00Z"}""")
        )
        val stopInfo = api.stopSession("tok_edit_1", edit = true)
        assertEquals(SessionLifecycleStatus.STOPPED, stopInfo.status)
        assertEquals("2026-12-09T11:00:00Z", stopInfo.editHoldUntil)
        val stopReq = server.takeRequest()
        assertEquals("/api/sessions/tok_edit_1/stop", stopReq.path)
        assertTrue(stopReq.body.readUtf8().contains("\"edit\":true"))

        // 2. GET /units
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """{
                      "units":[{"capturedAt":"2026-12-09T10:00:00Z","screenshotId":"s0","frameCount":1}],
                      "cuts":[],
                      "masks":[],
                      "editable":true,
                      "editHoldUntil":"2026-12-09T11:00:00Z",
                      "expectedUnits":1,
                      "originalVideoUrl":"https://cdn.example.com/orig.mp4",
                      "recompilesRemaining":5
                    }"""
                )
        )
        val unitsResp = api.getSessionUnits("tok_edit_1")
        assertTrue(unitsResp.editable)
        assertEquals(1, unitsResp.units.size)
        assertEquals(5, unitsResp.recompilesRemaining)
        assertEquals("https://cdn.example.com/orig.mp4", unitsResp.originalVideoUrl)
        assertEquals("/api/sessions/tok_edit_1/units", server.takeRequest().path)

        // 3. POST /editing heartbeat
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"editHoldUntil":"2026-12-09T11:02:00Z","held":true}""")
        )
        val hb = api.renewEditHold("tok_edit_1")
        assertEquals("2026-12-09T11:02:00Z", hb.editHoldUntil)
        assertTrue(hb.held)
        assertEquals("/api/sessions/tok_edit_1/editing", server.takeRequest().path)

        // 4. PUT /cuts
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"cuts":[{"start":"2026-12-09T10:01:00Z","end":"2026-12-09T10:02:00Z"}],"masks":[],"unitsTotal":10,"unitsCut":2,"trackedSeconds":480,"uncutTrackedSeconds":600}""")
        )
        val putResp = api.putSessionEdits(
            token = "tok_edit_1",
            cuts = listOf(CutInterval("2026-12-09T10:01:00Z", "2026-12-09T10:02:00Z")),
            masks = listOf(
                MaskRegion(
                    id = "m1",
                    start = "2026-12-09T10:00:00Z",
                    end = "2026-12-09T10:05:00Z",
                    startSec = 0.0,
                    endSec = 5.0,
                    x = 0.1,
                    y = 0.2,
                    width = 0.3,
                    height = 0.2
                )
            )
        )
        assertEquals(2, putResp.unitsCut)
        assertEquals(480, putResp.trackedSeconds)
        val putReq = server.takeRequest()
        assertEquals("PUT", putReq.method)
        assertEquals("/api/sessions/tok_edit_1/cuts", putReq.path)

        // 5. POST /compile
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"status":"compiling","instant":false,"recompilesRemaining":4,"redirectUrl":"https://lapse.hackclub.com/s/1"}""")
        )
        val comp = api.compileSession("tok_edit_1")
        assertFalse(comp.instant)
        assertEquals(4, comp.recompilesRemaining)
        assertEquals("/api/sessions/tok_edit_1/compile", server.takeRequest().path)
    }
}
