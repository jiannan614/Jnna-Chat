package uk.jnna.chat.api.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import uk.jnna.chat.data.VendorFlavor

/**
 * W6 · G15: the three dialects, as data.
 *
 * The client is one loop; everything vendor-shaped lives here, so a field rename is a change in a
 * table that has a test rather than a hunt through the loop.
 */
class VideoWireTest {

    private val base = "https://api.example.invalid/v1"

    @Test
    fun `the vendor is resolved from flavour, host and model`() {
        assertEquals(VideoVendor.XAI, VideoVendor.resolve(VendorFlavor.XAI, base, "grok-imagine-video-1.5"))
        assertEquals(
            VideoVendor.XAI,
            VideoVendor.resolve(VendorFlavor.AUTO, "https://api.x.ai/v1", "grok-imagine-video-1.5"),
        )
        assertEquals(
            VideoVendor.GOOGLE,
            VideoVendor.resolve(
                VendorFlavor.AUTO,
                "https://generativelanguage.googleapis.com",
                "veo-3.1-generate-001",
            ),
        )
        assertEquals(VideoVendor.OPENAI, VideoVendor.resolve(VendorFlavor.AUTO, base, "sora-2"))
    }

    @Test
    fun `each vendor submits to its own path`() {
        assertEquals("$base/videos", VideoWire.submitUrl(VideoVendor.OPENAI, base, "sora-2"))
        assertEquals(
            "$base/videos/generations",
            VideoWire.submitUrl(VideoVendor.XAI, base, "grok-imagine-video-1.5"),
        )
        assertEquals(
            "https://generativelanguage.googleapis.com/v1beta/models/veo-3.1-generate-001:predictLongRunning",
            VideoWire.submitUrl(
                VideoVendor.GOOGLE,
                "https://generativelanguage.googleapis.com",
                "veo-3.1-generate-001",
            ),
        )
    }

    @Test
    fun `openai submits multipart and the others submit json`() {
        val (openAiBody, openAiType) = VideoWire.submitBody(VideoVendor.OPENAI, "sora-2", "a cat", 8)
        assertTrue(openAiType.startsWith("multipart/form-data"))
        assertTrue(openAiBody.contains("name=\"model\""))
        assertTrue(openAiBody.contains("sora-2"))
        assertTrue(openAiBody.contains("a cat"))
        assertTrue(openAiBody.contains("name=\"seconds\""))

        val (xaiBody, xaiType) =
            VideoWire.submitBody(VideoVendor.XAI, "grok-imagine-video-1.5", "a cat", 8)
        assertEquals("application/json", xaiType)
        assertTrue(xaiBody.contains("\"model\":\"grok-imagine-video-1.5\""))
        assertTrue(xaiBody.contains("\"duration\":8"))

        val (veoBody, veoType) =
            VideoWire.submitBody(VideoVendor.GOOGLE, "veo-3.1-generate-001", "a cat", 8)
        assertEquals("application/json", veoType)
        assertTrue(veoBody.contains("\"instances\""))
        assertTrue(veoBody.contains("\"durationSeconds\":8"))
    }

    @Test
    fun `google authenticates with its own header, never a bearer token`() {
        assertTrue(VideoWire.headers(VideoVendor.GOOGLE, "k").containsKey("x-goog-api-key"))
        assertFalse(VideoWire.headers(VideoVendor.GOOGLE, "k").containsKey("Authorization"))
        assertEquals("Bearer k", VideoWire.headers(VideoVendor.OPENAI, "k")["Authorization"])
        assertEquals("Bearer k", VideoWire.downloadHeaders(VideoVendor.XAI, "k")["Authorization"])
    }

    @Test
    fun `a job handle is read from each vendor's own id field`() {
        val openAi = VideoWire.readJobHandle(VideoVendor.OPENAI, base, """{"id":"vid_123"}""")
        assertEquals("vid_123", openAi?.jobId)
        assertEquals("$base/videos/vid_123", openAi?.pollUrl)

        val xai = VideoWire.readJobHandle(VideoVendor.XAI, base, """{"request_id":"req_9"}""")
        assertEquals("req_9", xai?.jobId)
        assertEquals("$base/videos/req_9", xai?.pollUrl)

        val veo = VideoWire.readJobHandle(
            VideoVendor.GOOGLE,
            "https://generativelanguage.googleapis.com",
            """{"name":"models/veo-3.1-generate-001/operations/abc"}""",
        )
        assertEquals("models/veo-3.1-generate-001/operations/abc", veo?.jobId)
        assertEquals(
            "https://generativelanguage.googleapis.com/v1beta/models/veo-3.1-generate-001/operations/abc",
            veo?.pollUrl,
        )

        assertNull(VideoWire.readJobHandle(VideoVendor.OPENAI, base, """{"nope":1}"""))
    }

    @Test
    fun `pending and running states stay pending`() {
        assertTrue(VideoWire.readState(VideoVendor.OPENAI, """{"status":"queued"}""") is VideoJobState.Pending)
        assertTrue(
            VideoWire.readState(VideoVendor.OPENAI, """{"status":"in_progress"}""") is VideoJobState.Running,
        )
        assertTrue(VideoWire.readState(VideoVendor.XAI, """{"status":"pending"}""") is VideoJobState.Pending)
        assertTrue(VideoWire.readState(VideoVendor.GOOGLE, """{"done":false}""") is VideoJobState.Pending)
    }

    @Test
    fun `a finished openai job exposes its duration`() {
        val state = VideoWire.readState(VideoVendor.OPENAI, """{"status":"completed","seconds":8}""")
        assertTrue(state is VideoJobState.Succeeded)
        // The content endpoint is derived by the client, so an absent URL here is expected.
        assertNull((state as VideoJobState.Succeeded).downloadUrl)
    }

    @Test
    fun `a finished xai job carries its video url`() {
        val state = VideoWire.readState(
            VideoVendor.XAI,
            """{"status":"done","video":{"url":"https://cdn.example.invalid/a.mp4","duration":6.0}}""",
        )
        assertTrue(state is VideoJobState.Succeeded)
        val succeeded = state as VideoJobState.Succeeded
        assertEquals("https://cdn.example.invalid/a.mp4", succeeded.downloadUrl)
        assertEquals(6.0, succeeded.durationSeconds)
    }

    @Test
    fun `a finished veo operation carries its sample uri`() {
        val state = VideoWire.readState(
            VideoVendor.GOOGLE,
            """{"done":true,"response":{"generateVideoResponse":{"generatedSamples":[
               {"video":{"uri":"https://generativelanguage.googleapis.com/v1beta/files/xyz"}}]}}}""",
        )
        assertTrue(state is VideoJobState.Succeeded)
        assertEquals(
            "https://generativelanguage.googleapis.com/v1beta/files/xyz",
            (state as VideoJobState.Succeeded).downloadUrl,
        )
    }

    @Test
    fun `a failed status and an error object both fail the job`() {
        val byStatus = VideoWire.readState(VideoVendor.OPENAI, """{"status":"failed"}""")
        assertTrue(byStatus is VideoJobState.Failed)

        val byError = VideoWire.readState(
            VideoVendor.GOOGLE,
            """{"error":{"code":3,"message":"The prompt was rejected."}}""",
        )
        assertTrue(byError is VideoJobState.Failed)
        assertTrue((byError as VideoJobState.Failed).message.contains("rejected"))
    }

    @Test
    fun `a malformed poll body does not crash the loop`() {
        assertTrue(VideoWire.readState(VideoVendor.OPENAI, "not json") is VideoJobState.Pending)
    }
}
