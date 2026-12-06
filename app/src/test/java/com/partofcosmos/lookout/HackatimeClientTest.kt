package com.partofcosmos.lookout

import com.partofcosmos.lookout.protocol.CodingAppRegistry
import com.partofcosmos.lookout.protocol.HackatimeClient
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HackatimeClientTest {

    @Test
    fun pushHeartbeat_sendsValidPayloadAndParses202Accepted() = runTest {
        val server = MockWebServer()
        server.enqueue(
            MockResponse()
                .setResponseCode(202)
                .setBody("""{"responses":[[{},201]]}""")
        )
        server.start()
        try {
            val baseUrl = server.url("/api/hackatime/v1").toString().trimEnd('/')
            val client = HackatimeClient(baseUrl = baseUrl)

            val result = client.pushHeartbeat(
                apiKey = "test-hackatime-key",
                entity = "com.termux",
                project = "lookout-android",
                editor = "Termux",
                language = "Shell"
            )

            assertTrue(result.accepted)
            assertEquals(202, result.httpCode)
            assertEquals("OK", result.message)

            val recorded = server.takeRequest()
            assertEquals("POST", recorded.method)
            assertEquals("/api/hackatime/v1/users/current/heartbeats", recorded.path)
            assertEquals("Bearer test-hackatime-key", recorded.getHeader("Authorization"))

            val payload = JSONArray(recorded.body.readUtf8())
            assertEquals(1, payload.length())
            val item = payload.getJSONObject(0)
            assertEquals("com.termux", item.getString("entity"))
            assertEquals("app", item.getString("type"))
            assertEquals("lookout-android", item.getString("project"))
            assertEquals("Termux", item.getString("editor"))
            assertEquals("Shell", item.getString("language"))
            assertEquals("Android", item.getString("operating_system"))
            assertTrue(item.getLong("time") > 0L)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun pushHeartbeat_parses401Unauthorized() = runTest {
        val server = MockWebServer()
        server.enqueue(
            MockResponse()
                .setResponseCode(401)
                .setBody("""{"error":"Invalid API key"}""")
        )
        server.start()
        try {
            val baseUrl = server.url("/api/hackatime/v1").toString().trimEnd('/')
            val client = HackatimeClient(baseUrl = baseUrl)

            val result = client.pushHeartbeat(
                apiKey = "bad-key",
                entity = "com.termux",
                project = "lookout-android",
                editor = "Termux",
                language = "Shell"
            )

            assertFalse(result.accepted)
            assertEquals(401, result.httpCode)
            assertEquals("Invalid API key", result.message)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun fetchTodayStats_parsesGrandTotalTextAndTotalSeconds() = runTest {
        val server = MockWebServer()
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "data": {
                        "grand_total": {
                          "text": "2 hrs 15 mins",
                          "total_seconds": 8100.75
                        }
                      }
                    }
                    """.trimIndent()
                )
        )
        server.start()
        try {
            val baseUrl = server.url("/api/hackatime/v1").toString().trimEnd('/')
            val client = HackatimeClient(baseUrl = baseUrl)

            val stats = client.fetchTodayStats("test-hackatime-key")
            assertEquals("2 hrs 15 mins", stats.text)
            assertEquals(8100L, stats.totalSeconds)

            val recorded = server.takeRequest()
            assertEquals("GET", recorded.method)
            assertEquals("/api/hackatime/v1/users/current/statusbar/today", recorded.path)
            assertEquals("Bearer test-hackatime-key", recorded.getHeader("Authorization"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun codingAppRegistry_resolveMetadataRecognizesKnownAndUnknownPackages() {
        val termux = CodingAppRegistry.resolveMetadata("com.termux")
        assertEquals("Termux", termux.editor)
        assertEquals("Shell", termux.language)
        assertEquals("coding", termux.category)

        val acode = CodingAppRegistry.resolveMetadata("com.foxdebug.acode")
        assertEquals("Acode", acode.editor)
        assertEquals("JavaScript", acode.language)
        assertEquals("coding", acode.category)

        val unknown = CodingAppRegistry.resolveMetadata("com.figma.mirror", "Figma")
        assertEquals("Figma", unknown.editor)
        assertEquals("Other", unknown.language)
        assertEquals("coding", unknown.category)
    }

    @Test
    fun buildTermuxSetupCommand_outputsValidWakatimeCfgCommand() {
        val cmd = HackatimeClient.buildTermuxSetupCommand("hk_test_12345")
        assertTrue(cmd.contains("~/.wakatime.cfg"))
        assertTrue(cmd.contains("https://hackatime.hackclub.com/api/hackatime/v1"))
        assertTrue(cmd.contains("hk_test_12345"))
        assertTrue(cmd.contains("[settings]"))
        assertTrue(cmd.contains("api_url"))
        assertTrue(cmd.contains("api_key"))
    }
}
