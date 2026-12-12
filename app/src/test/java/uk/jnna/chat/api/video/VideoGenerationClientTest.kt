package uk.jnna.chat.api.video

import android.content.Context
import android.content.pm.ApplicationInfo
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import uk.jnna.chat.api.GenerationError
import uk.jnna.chat.api.HttpClient
import uk.jnna.chat.api.StreamEvent
import uk.jnna.chat.api.VideoGenerated
import uk.jnna.chat.api.VideoJobUnsettled
import uk.jnna.chat.api.VideoProgress
import uk.jnna.chat.api.util.GeneratedVideoStore
import uk.jnna.chat.util.DebugLog
import java.io.File
import java.security.MessageDigest

/**
 * W6 · G15: submit → poll → download → persist, and the ways it must fail closed.
 */
class VideoGenerationClientTest {

    @get:Rule
    val folder = TemporaryFolder()

    @Before
    fun disableAndroidLoggingForJvmTests() {
        val context = mockk<Context>()
        every { context.applicationInfo } returns ApplicationInfo().apply { flags = 0 }
        DebugLog.forceEnabled = false
        DebugLog.init(context)
    }

    private val baseUrl = "https://api.example.invalid/v1"
    private val videoBytes = byteArrayOf(0, 0, 0, 0x18, 0x66, 0x74, 0x79, 0x70, 1, 2, 3, 4)
    private val owner = Any()

    private class FakeTransport(
        private val onPost: (String, String) -> HttpClient.TextResponse,
        private val onGet: (String) -> HttpClient.TextResponse,
        private val onBytes: (String) -> ByteArray?,
    ) : VideoGenerationTransport {
        val postedUrls = mutableListOf<String>()
        val postedBodies = mutableListOf<String>()
        val polledUrls = mutableListOf<String>()
        val downloadedUrls = mutableListOf<String>()
        val providerIds = mutableListOf<String?>()

        override fun post(
            url: String,
            body: String,
            contentType: String,
            headers: Map<String, String>,
            callTimeoutMillis: Long,
            providerId: String?,
        ): HttpClient.TextResponse {
            postedUrls += url
            postedBodies += body
            providerIds += providerId
            return onPost(url, body)
        }

        override fun get(
            url: String,
            headers: Map<String, String>,
            callTimeoutMillis: Long,
            providerId: String?,
        ): HttpClient.TextResponse {
            polledUrls += url
            providerIds += providerId
            return onGet(url)
        }

        override fun getBytes(
            url: String,
            headers: Map<String, String>,
            callTimeoutMillis: Long,
            readTimeoutMillis: Long,
            providerId: String?,
        ): ByteArray? {
            downloadedUrls += url
            providerIds += providerId
            return onBytes(url)
        }
    }

    private fun client(
        transport: VideoGenerationTransport,
        baseUrl: String = this.baseUrl,
        pollIntervalMillis: Long = 1L,
        jobCeilingMillis: Long = 60_000L,
    ) = VideoGenerationClient(
        providerName = "test",
        baseUrl = baseUrl,
        apiKey = "key",
        store = GeneratedVideoStore(filesDir = folder.root),
        transport = transport,
        pollIntervalMillis = pollIntervalMillis,
        jobCeilingMillis = jobCeilingMillis,
        progressIntervalMillis = 60_000L,
    )

    private fun request(modelId: String = "sora-2", seconds: Int = 8) = VideoGenerationRequest(
        modelId = modelId,
        prompt = "a red bicycle",
        owner = owner,
        streamKey = "video_test",
        seconds = seconds,
    )

    private fun ok(body: String) = HttpClient.TextResponse(code = 200, body = body, isSuccessful = true)

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    @Test
    fun `a finished job is downloaded, persisted and announced once`() = runBlocking {
        val transport = FakeTransport(
            onPost = { _, _ -> ok("""{"id":"vid_1"}""") },
            onGet = { ok("""{"status":"completed","seconds":8}""") },
            onBytes = { videoBytes },
        )

        val events = client(transport).generate(request()).toList()

        val generated = events.filterIsInstance<VideoGenerated>().single()
        assertEquals("video_test", generated.streamKey)
        assertEquals("video/mp4", generated.mimeType)
        assertEquals(videoBytes.size.toLong(), generated.sizeBytes)
        assertEquals(sha256Hex(videoBytes), generated.sha256)
        assertTrue(File(generated.path).exists())
        assertTrue(generated.path.substringAfterLast(File.separatorChar).startsWith("vid_"))
        assertTrue(events.none { it is StreamEvent.Error })
        // OpenAI has no URL in the job: the content endpoint is derived from the job id.
        assertEquals("$baseUrl/videos/vid_1/content", transport.downloadedUrls.single())
    }

    @Test
    fun `the job is polled until it settles`() = runBlocking {
        var polls = 0
        val transport = FakeTransport(
            onPost = { _, _ -> ok("""{"id":"vid_1"}""") },
            onGet = {
                polls++
                if (polls < 3) ok("""{"status":"in_progress"}""") else ok("""{"status":"completed"}""")
            },
            onBytes = { videoBytes },
        )

        val events = client(transport).generate(request()).toList()

        assertEquals(3, transport.polledUrls.size)
        assertEquals(1, events.filterIsInstance<VideoGenerated>().size)
        assertTrue(events.any { it is VideoProgress })
    }

    @Test
    fun `a job still rendering at the ceiling stays resumable instead of failing`() = runBlocking {
        // 决定 Q: the ceiling is not a failure. The vendor is still working, the job id is still
        // valid, and telling the user it failed would invite a resubmit that bills them twice.
        val transport = FakeTransport(
            onPost = { _, _ -> ok("""{"id":"vid_1"}""") },
            onGet = { ok("""{"status":"in_progress"}""") },
            onBytes = { videoBytes },
        )

        val events = client(transport, jobCeilingMillis = 30L).generate(request()).toList()

        assertTrue(events.none { it is VideoGenerated })
        assertTrue("the ceiling must not produce an error", events.none { it is StreamEvent.Error })
        val unsettled = events.filterIsInstance<VideoJobUnsettled>().single()
        assertEquals("vid_1", unsettled.jobId)
        assertEquals("OPENAI", unsettled.vendor)
        assertEquals("$baseUrl/videos/vid_1", unsettled.pollUrl)
        assertEquals("sora-2", unsettled.modelId)
        // Nothing was downloaded or written: the job is still the vendor's.
        assertEquals(0, folder.root.listFiles()?.size ?: 0)
    }

    @Test
    fun `a failed job surfaces the vendor wording and its usage`() = runBlocking {
        val transport = FakeTransport(
            onPost = { _, _ -> ok("""{"id":"vid_1"}""") },
            onGet = {
                ok(
                    """{"status":"failed","failure_reason":"content policy",""" +
                        """"usage":{"seconds":4}}""",
                )
            },
            onBytes = { videoBytes },
        )

        val events = client(transport).generate(request()).toList()

        val error = events.filterIsInstance<StreamEvent.Error>().single().error as GenerationError.Api
        assertTrue(error.message.contains("content policy"))
        assertTrue("the billed usage must be visible: ${error.message}", error.message.contains("usage:"))
        assertTrue(error.message.contains("seconds"))
    }

    @Test
    fun `a rejected submit keeps the vendor error and names the url`() = runBlocking {
        val transport = FakeTransport(
            onPost = { _, _ ->
                HttpClient.TextResponse(
                    code = 400,
                    body = """{"error":{"message":"bad seconds","code":"invalid_seconds"}}""",
                    isSuccessful = false,
                )
            },
            onGet = { error("must not poll") },
            onBytes = { null },
        )

        val events = client(transport).generate(request()).toList()

        val error = events.filterIsInstance<StreamEvent.Error>().single().error as GenerationError.Api
        assertEquals("invalid_seconds", error.code)
        assertTrue(error.message.startsWith("bad seconds"))
        assertTrue(error.message.contains("$baseUrl/videos"))
        assertTrue(transport.polledUrls.isEmpty())
    }

    @Test
    fun `a download failure persists nothing`() = runBlocking {
        val transport = FakeTransport(
            onPost = { _, _ -> ok("""{"id":"vid_1"}""") },
            onGet = { ok("""{"status":"completed"}""") },
            onBytes = { null },
        )

        val events = client(transport).generate(request()).toList()

        assertTrue(events.none { it is VideoGenerated })
        val error = events.filterIsInstance<StreamEvent.Error>().single().error as GenerationError.Api
        assertEquals("video_download_failed", error.type)
        assertEquals(0, folder.root.listFiles()?.size ?: 0)
    }

    @Test
    fun `a clip length outside the suggested range still reaches the vendor`() = runBlocking {
        // 决定 Y: the UI shapes the input to an integer and nothing else. A length the app would not
        // have suggested is still sent, because the vendor is the only authority on what it accepts
        // and its own 4xx is the answer the user can act on.
        val transport = FakeTransport(
            onPost = { _, _ ->
                HttpClient.TextResponse(
                    code = 400,
                    body = """{"error":{"message":"bad seconds","code":"invalid_seconds"}}""",
                    isSuccessful = false,
                )
            },
            onGet = { error("must not poll") },
            onBytes = { null },
        )

        val events = client(transport).generate(request(seconds = 90)).toList()

        assertEquals(1, transport.postedUrls.size)
        val error = events.filterIsInstance<StreamEvent.Error>().single().error
        assertTrue(error is GenerationError.Api)
        assertEquals("invalid_seconds", (error as GenerationError.Api).code)
    }

    @Test
    fun `an odd clip length is passed straight through to the vendor`() = runBlocking {
        // 决定 R: the local whitelist is gone. Vendors decide which lengths they accept, so a value
        // in the legal range must reach them and their own 4xx is what the user reads.
        val transport = FakeTransport(
            onPost = { _, _ -> ok("""{"id":"vid_1"}""") },
            onGet = { ok("""{"status":"completed"}""") },
            onBytes = { videoBytes },
        )

        val events = client(transport).generate(request(seconds = 7)).toList()

        assertEquals(1, events.filterIsInstance<VideoGenerated>().size)
        assertEquals(1, transport.postedUrls.size)
    }

    @Test
    fun `a blank prompt is refused before any network call`() = runBlocking {
        val transport = FakeTransport(
            onPost = { _, _ -> error("must not be called") },
            onGet = { error("must not be called") },
            onBytes = { null },
        )

        val events = client(transport).generate(
            VideoGenerationRequest(
                modelId = "sora-2",
                prompt = "   ",
                owner = owner,
                streamKey = "video_test",
            ),
        ).toList()

        assertTrue(transport.postedUrls.isEmpty())
        assertTrue(events.filterIsInstance<StreamEvent.Error>().single().error is GenerationError.Configuration)
    }

    @Test
    fun `a submit response without a job id is reported, not polled`() = runBlocking {
        val transport = FakeTransport(
            onPost = { _, _ -> ok("""{"unexpected":true}""") },
            onGet = { error("must not poll") },
            onBytes = { null },
        )

        val events = client(transport).generate(request()).toList()

        assertTrue(transport.polledUrls.isEmpty())
        val error = events.filterIsInstance<StreamEvent.Error>().single().error as GenerationError.Api
        assertEquals("video_submit_unrecognised", error.type)
    }

    @Test
    fun `an xai job downloads from the url it reports`() = runBlocking {
        val transport = FakeTransport(
            onPost = { _, _ -> ok("""{"request_id":"req_9"}""") },
            onGet = { ok("""{"status":"done","video":{"url":"https://cdn.example.invalid/a.mp4"}}""") },
            onBytes = { videoBytes },
        )

        val events = client(transport, baseUrl = "https://api.x.ai/v1").generate(
            request(modelId = "grok-imagine-video-1.5"),
        ).toList()

        assertEquals(1, events.filterIsInstance<VideoGenerated>().size)
        assertEquals("https://cdn.example.invalid/a.mp4", transport.downloadedUrls.single())
        assertTrue(transport.postedUrls.single().endsWith("/videos/generations"))
        assertFalse(transport.postedBodies.single().contains("multipart"))
    }
}
