package uk.jnna.chat.api.openai

import android.content.Context
import android.content.pm.ApplicationInfo
import uk.jnna.chat.api.GenerationError
import uk.jnna.chat.api.HttpClient
import uk.jnna.chat.api.StreamEvent
import uk.jnna.chat.api.util.GeneratedImageBounds
import uk.jnna.chat.api.util.GeneratedImageBoundsReader
import uk.jnna.chat.api.util.GeneratedImageStore
import uk.jnna.chat.util.DebugLog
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
import java.io.File
import java.net.SocketTimeoutException
import java.security.MessageDigest

class OpenAiImagesClientTest {

    @get:Rule
    val folder = TemporaryFolder()

    @Before
    fun disableAndroidLoggingForJvmTests() {
        val context = mockk<Context>()
        every { context.applicationInfo } returns ApplicationInfo().apply { flags = 0 }
        DebugLog.forceEnabled = false
        DebugLog.init(context)
    }

    private val baseUrl = "https://images.example.invalid/v1"
    private val imageBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 7, 7, 7)
    private val owner = Any()

    private class FakeTransport(
        private val onPost: (String) -> HttpClient.TextResponse,
        private val onDownload: (String) -> ByteArray?,
    ) : OpenAiImagesTransport {
        val postedUrls = mutableListOf<String>()
        val postedBodies = mutableListOf<String>()
        val postTimeouts = mutableListOf<Long>()
        val downloadTimeouts = mutableListOf<Long>()
        val providerIds = mutableListOf<String?>()

        override fun post(
            url: String,
            body: String,
            headers: Map<String, String>,
            callTimeoutMillis: Long,
            providerId: String?,
        ): HttpClient.TextResponse {
            postedUrls += url
            postedBodies += body
            postTimeouts += callTimeoutMillis
            providerIds += providerId
            return onPost(url)
        }

        override fun getBytes(
            url: String,
            callTimeoutMillis: Long,
            readTimeoutMillis: Long,
            providerId: String?,
        ): ByteArray? {
            downloadTimeouts += readTimeoutMillis
            providerIds += providerId
            return onDownload(url)
        }
    }

    private fun client(
        transport: OpenAiImagesTransport,
        callTimeoutMillis: Long = OpenAiImagesClient.DEFAULT_CALL_TIMEOUT_MILLIS,
        baseUrl: String = this.baseUrl,
    ) = OpenAiImagesClient(
        providerName = "test",
        baseUrl = baseUrl,
        apiKey = "key",
        store = GeneratedImageStore(
            filesDir = folder.root,
            boundsReader = GeneratedImageBoundsReader { GeneratedImageBounds(512, 512) },
        ),
        transport = transport,
        callTimeoutMillis = callTimeoutMillis,
        progressIntervalMillis = 60_000L,
    )

    private fun qwenRequest(count: Int = 1) = OpenAiImagesRequest(
        modelId = "qwen-image-3.0",
        prompt = "一只戴宇航头盔的橘猫",
        count = count,
        owner = owner,
        streamKey = "image_test",
    )

    private fun notFound() = HttpClient.TextResponse(code = 404, body = "", isSuccessful = false)

    private fun request(count: Int = 1) = OpenAiImagesRequest(
        modelId = "gpt-image-1",
        prompt = "a red bicycle",
        count = count,
        owner = owner,
        streamKey = "image_test",
    )

    private fun ok(body: String) = HttpClient.TextResponse(code = 200, body = body, isSuccessful = true)

    private fun b64(bytes: ByteArray): String = java.util.Base64.getEncoder().encodeToString(bytes)

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    @Test
    fun `b64_json response yields a persisted image event`() = runBlocking {
        val transport = FakeTransport(
            onPost = { ok("""{"data":[{"b64_json":"${b64(imageBytes)}","revised_prompt":"a red bike"}]}""") },
            onDownload = { null },
        )

        val events = client(transport).generate(request()).toList()

        val progress = events.first()
        assertTrue(progress is StreamEvent.ImageProgress)
        val generated = events.filterIsInstance<StreamEvent.ImageGenerated>().single()
        assertEquals("image_test", generated.streamKey)
        assertEquals(0, generated.index)
        assertEquals("a red bike", generated.revisedPrompt)
        assertEquals("image/png", generated.mimeType)
        assertEquals(imageBytes.size.toLong(), generated.sizeBytes)
        assertEquals(sha256Hex(imageBytes), generated.sha256)
        assertEquals(512, generated.width)
        assertEquals(512, generated.height)
        assertTrue(File(generated.path).exists())
        assertTrue(generated.path.substringAfterLast(File.separatorChar).startsWith("gen_"))
        assertTrue(events.none { it is StreamEvent.Error })
    }

    @Test
    fun `url response is downloaded and persisted`() = runBlocking {
        val transport = FakeTransport(
            onPost = { ok("""{"data":[{"url":"https://cdn.example.invalid/a.png"}]}""") },
            onDownload = { imageBytes },
        )

        val events = client(transport).generate(request()).toList()

        val generated = events.filterIsInstance<StreamEvent.ImageGenerated>().single()
        assertEquals(sha256Hex(imageBytes), generated.sha256)
        assertTrue(File(generated.path).exists())
        assertEquals(1, transport.downloadTimeouts.size)
    }

    @Test
    fun `request body uses the OpenAI images shape`() = runBlocking {
        val transport = FakeTransport(
            onPost = { ok("""{"data":[{"b64_json":"${b64(imageBytes)}"}]}""") },
            onDownload = { null },
        )

        client(transport).generate(request()).toList()

        val body = transport.postedBodies.single()
        assertTrue(body.contains("\"model\":\"gpt-image-1\""))
        assertTrue(body.contains("\"prompt\":\"a red bicycle\""))
        assertTrue(body.contains("\"n\":1"))
        assertTrue(body.contains("\"size\":\"1024x1024\""))
        assertTrue(body.contains("\"response_format\":\"b64_json\""))
        assertEquals("$baseUrl/images/generations", transport.postedUrls.single())
    }

    @Test
    fun `download failure reports an error and persists nothing`() = runBlocking {
        val transport = FakeTransport(
            onPost = { ok("""{"data":[{"url":"https://cdn.example.invalid/a.png"}]}""") },
            onDownload = { null },
        )

        val events = client(transport).generate(request()).toList()

        assertTrue(events.none { it is StreamEvent.ImageGenerated })
        val error = events.filterIsInstance<StreamEvent.Error>().single().error
        assertTrue(error is GenerationError.Api)
        assertEquals("image_download_failed", (error as GenerationError.Api).type)
        assertEquals(0, folder.root.listFiles()?.size ?: 0)
    }

    @Test
    fun `timeout maps to the typed timeout error`() = runBlocking {
        val transport = FakeTransport(
            onPost = { throw SocketTimeoutException("timeout") },
            onDownload = { null },
        )

        val events = client(transport).generate(request()).toList()

        val error = events.filterIsInstance<StreamEvent.Error>().single().error
        assertEquals(GenerationError.Timeout, error)
        assertTrue(events.none { it is StreamEvent.ImageGenerated })
    }

    @Test
    fun `the image call uses its own timeout, never the chat budget`() = runBlocking {
        val transport = FakeTransport(
            onPost = { ok("""{"data":[{"b64_json":"${b64(imageBytes)}"}]}""") },
            onDownload = { null },
        )

        client(transport, callTimeoutMillis = 123_456L).generate(request()).toList()

        assertEquals(listOf(123_456L), transport.postTimeouts)
        assertFalse(
            "the chat first-token timeout must never be reused",
            transport.postTimeouts.contains(OpenAiImagesClient.DEFAULT_CALL_TIMEOUT_MILLIS),
        )
    }

    @Test
    fun `a request over the per-request image limit is rejected before any network call`() = runBlocking {
        val transport = FakeTransport(onPost = { error("must not be called") }, onDownload = { null })

        val events = client(transport).generate(request(count = 5)).toList()

        assertTrue(transport.postedUrls.isEmpty())
        val error = events.filterIsInstance<StreamEvent.Error>().single().error
        assertTrue(error is GenerationError.Configuration)
        assertTrue(events.none { it is StreamEvent.ImageProgress })
    }

    @Test
    fun `more returned images than requested are refused`() = runBlocking {
        val transport = FakeTransport(
            onPost = {
                ok(
                    """{"data":[{"b64_json":"${b64(imageBytes)}"},{"b64_json":"${b64(imageBytes)}"}]}"""
                )
            },
            onDownload = { null },
        )

        val events = client(transport).generate(request(count = 1)).toList()

        assertTrue(events.none { it is StreamEvent.ImageGenerated })
        assertTrue(events.filterIsInstance<StreamEvent.Error>().single().error is GenerationError.Api)
        assertEquals(0, folder.root.listFiles()?.size ?: 0)
    }

    @Test
    fun `a mid-request failure keeps announced images and drops unannounced ones`() = runBlocking {
        val transport = FakeTransport(
            onPost = {
                ok(
                    """{"data":[{"url":"https://cdn.example.invalid/a.png"},""" +
                        """{"url":"https://cdn.example.invalid/b.png"}]}"""
                )
            },
            onDownload = { url -> if (url.endsWith("a.png")) imageBytes else null },
        )

        val events = client(transport).generate(request(count = 2)).toList()

        assertEquals(1, events.filterIsInstance<StreamEvent.ImageGenerated>().size)
        assertEquals(1, events.filterIsInstance<StreamEvent.Error>().size)
        assertEquals(
            "only the announced image may remain on disk",
            1,
            folder.root.listFiles()?.size ?: 0,
        )
    }

    @Test
    fun `an http error body becomes a typed api error`() = runBlocking {
        val transport = FakeTransport(
            onPost = {
                HttpClient.TextResponse(
                    code = 400,
                    body = """{"error":{"message":"bad size","code":"invalid_size"}}""",
                    isSuccessful = false,
                )
            },
            onDownload = { null },
        )

        val events = client(transport).generate(request()).toList()

        val error = events.filterIsInstance<StreamEvent.Error>().single().error
        assertTrue(error is GenerationError.Api)
        // The message keeps the provider's wording and gains the URL that failed, because a
        // misconfigured base URL is the most common cause and the user has to see it.
        val api = error as GenerationError.Api
        assertTrue("provider wording first: ${api.message}", api.message.startsWith("bad size"))
        assertTrue("then the URL: ${api.message}", api.message.endsWith("(POST $baseUrl/images/generations)"))
    }

    @Test
    fun `image to image is not implemented in this build`() = runBlocking {
        val transport = FakeTransport(onPost = { error("must not be called") }, onDownload = { null })
        val events = client(transport).edit(request()).toList()
        assertTrue(events.filterIsInstance<StreamEvent.Error>().single().error is GenerationError.Configuration)
        assertTrue(transport.postedUrls.isEmpty())
    }

    // ---- DashScope: the 404 a misconfigured base URL produces -------------------------------

    @Test
    fun `a dashscope base url also tries the documented compatible path`() = runBlocking {
        val transport = FakeTransport(
            onPost = { url ->
                if (url.endsWith("/compatible-mode/v1/images/generations")) {
                    ok("""{"data":[{"url":"https://cdn.example.invalid/a.png"}]}""")
                } else {
                    notFound()
                }
            },
            onDownload = { imageBytes },
        )

        val events = client(transport, baseUrl = "https://dashscope.aliyuncs.com/api/v1")
            .generate(qwenRequest())
            .toList()

        assertEquals(1, events.filterIsInstance<StreamEvent.ImageGenerated>().size)
        assertTrue(
            "the saved base URL path is tried first",
            transport.postedUrls.first() == "https://dashscope.aliyuncs.com/api/v1/images/generations",
        )
        assertTrue(
            "then DashScope's own compatible path",
            transport.postedUrls.contains(
                "https://dashscope.aliyuncs.com/compatible-mode/v1/images/generations",
            ),
        )
    }

    @Test
    fun `qwen requests carry no response_format field`() = runBlocking {
        val transport = FakeTransport(
            onPost = { ok("""{"data":[{"url":"https://cdn.example.invalid/a.png"}]}""") },
            onDownload = { imageBytes },
        )

        client(transport, baseUrl = "https://dashscope.aliyuncs.com/compatible-mode/v1")
            .generate(qwenRequest())
            .toList()

        val body = transport.postedBodies.single()
        assertFalse(body.contains("response_format"))
        assertTrue(body.contains("\"n\":1"))
        assertTrue(body.contains("\"size\":\"1024x1024\""))
    }

    @Test
    fun `a 404 on every compatible path falls back to the native endpoint`() = runBlocking {
        val nativeBody =
            """{"output":{"choices":[{"message":{"content":[{"image":"https://cdn.example.invalid/a.png"}]}}]}}"""
        val transport = FakeTransport(
            onPost = { url ->
                if (url.endsWith("multimodal-generation/generation")) ok(nativeBody) else notFound()
            },
            onDownload = { imageBytes },
        )

        val events = client(transport, baseUrl = "https://dashscope.aliyuncs.com/api/v1")
            .generate(qwenRequest())
            .toList()

        assertEquals(1, events.filterIsInstance<StreamEvent.ImageGenerated>().size)
        assertTrue(events.none { it is StreamEvent.Error })
        assertTrue(
            transport.postedUrls.contains(
                "https://dashscope.aliyuncs.com/api/v1/services/aigc/multimodal-generation/generation",
            ),
        )
        val nativeRequestBody = transport.postedBodies.last()
        assertTrue(nativeRequestBody.contains("\"input\""))
        assertTrue(nativeRequestBody.contains("一只戴宇航头盔的橘猫"))
        // The native shape spells the size with `*`, not `x`.
        assertTrue(nativeRequestBody.contains("\"size\":\"1024*1024\""))
    }

    @Test
    fun `a native error body becomes a typed api error`() = runBlocking {
        val transport = FakeTransport(
            onPost = { url ->
                if (url.endsWith("multimodal-generation/generation")) {
                    ok("""{"code":"InvalidApiKey","message":"Invalid API-key provided."}""")
                } else {
                    notFound()
                }
            },
            onDownload = { null },
        )

        val events = client(transport, baseUrl = "https://dashscope.aliyuncs.com/api/v1")
            .generate(qwenRequest())
            .toList()

        val error = events.filterIsInstance<StreamEvent.Error>().single().error as GenerationError.Api
        assertEquals("InvalidApiKey", error.code)
        assertEquals("Invalid API-key provided.", error.message)
    }

    @Test
    fun `when nothing answers the error names every url that was tried`() = runBlocking {
        val transport = FakeTransport(onPost = { notFound() }, onDownload = { null })

        val events = client(transport, baseUrl = "https://dashscope.aliyuncs.com/api/v1")
            .generate(qwenRequest())
            .toList()

        val error = events.filterIsInstance<StreamEvent.Error>().single().error as GenerationError.Api
        assertEquals("image_endpoint_not_found", error.type)
        assertTrue(error.message.contains("https://dashscope.aliyuncs.com/api/v1/images/generations"))
        assertTrue(error.message.contains("compatible-mode/v1/images/generations"))
        assertTrue(error.message.contains("multimodal-generation/generation"))
        assertTrue(error.message.contains("https://dashscope.aliyuncs.com/compatible-mode/v1"))
    }

    @Test
    fun `a non-404 failure stops immediately and names the url`() = runBlocking {
        val transport = FakeTransport(
            onPost = {
                HttpClient.TextResponse(
                    code = 400,
                    body = """{"error":{"message":"bad size","code":"invalid_size"}}""",
                    isSuccessful = false,
                )
            },
            onDownload = { null },
        )

        val events = client(transport).generate(request()).toList()

        assertEquals(1, transport.postedUrls.size)
        val error = events.filterIsInstance<StreamEvent.Error>().single().error as GenerationError.Api
        assertEquals("bad size", error.message.substringBefore(" (POST"))
        assertTrue(error.message.contains("(POST $baseUrl/images/generations)"))
    }

    // ---- xAI: geometry is an aspect ratio, and `size` is rejected ----------------------------

    private fun xaiRequest(size: String = "1024x1024") = OpenAiImagesRequest(
        modelId = "grok-imagine-image",
        prompt = "a red bicycle",
        count = 1,
        size = size,
        owner = owner,
        streamKey = "image_test",
    )

    @Test
    fun `an xai host sends aspect_ratio and resolution instead of size`() = runBlocking {
        val transport = FakeTransport(
            onPost = { ok("""{"data":[{"b64_json":"${b64(imageBytes)}"}]}""") },
            onDownload = { null },
        )

        val events = client(transport, baseUrl = "https://api.x.ai/v1")
            .generate(xaiRequest(size = "1024x1792"))
            .toList()

        assertEquals(1, events.filterIsInstance<StreamEvent.ImageGenerated>().size)
        val body = transport.postedBodies.single()
        assertFalse("xAI rejects `size` outright", body.contains("\"size\""))
        assertTrue(body.contains("\"aspect_ratio\":\"9:16\""))
        assertTrue(body.contains("\"resolution\":\"1k\""))
        assertTrue(body.contains("\"response_format\":\"b64_json\""))
    }

    @Test
    fun `a square xai request stays square and a landscape one stays landscape`() = runBlocking {
        val transport = FakeTransport(
            onPost = { ok("""{"data":[{"b64_json":"${b64(imageBytes)}"}]}""") },
            onDownload = { null },
        )
        val xai = client(transport, baseUrl = "https://api.x.ai/v1")

        xai.generate(xaiRequest(size = "1024x1024")).toList()
        xai.generate(xaiRequest(size = "1792x1024")).toList()

        assertTrue(transport.postedBodies[0].contains("\"aspect_ratio\":\"1:1\""))
        assertTrue(transport.postedBodies[1].contains("\"aspect_ratio\":\"16:9\""))
    }

    @Test
    fun `an xai moderation block is reported as an error, not as a missing image`() = runBlocking {
        val transport = FakeTransport(
            onPost = { ok("""{"block_reason":"SAFETY"}""") },
            onDownload = { null },
        )

        val events = client(transport, baseUrl = "https://api.x.ai/v1")
            .generate(xaiRequest())
            .toList()

        assertTrue(events.none { it is StreamEvent.ImageGenerated })
        val error = events.filterIsInstance<StreamEvent.Error>().single().error as GenerationError.Api
        assertEquals("image_blocked", error.type)
        assertTrue(error.message.contains("SAFETY"))
        assertEquals(0, folder.root.listFiles()?.size ?: 0)
    }

    // ---- 决定 L: the vendor's own error text, plus one Chinese note for the account gate -----

    @Test
    fun `the verification gate keeps the vendor wording and adds the Chinese note`() = runBlocking {
        val transport = FakeTransport(
            onPost = {
                HttpClient.TextResponse(
                    code = 403,
                    body = """{"error":{"message":"Your organization must be verified to use this model.",""" +
                        """"code":"invalid_request_error","type":"invalid_request_error"}}""",
                    isSuccessful = false,
                )
            },
            onDownload = { null },
        )

        val events = client(transport).generate(request()).toList()

        val error = events.filterIsInstance<StreamEvent.Error>().single().error as GenerationError.Api
        assertEquals("invalid_request_error", error.code)
        assertTrue(
            "vendor wording stays first: ${error.message}",
            error.message.startsWith("Your organization must be verified"),
        )
        assertTrue(
            "the Chinese note is appended, never substituted: ${error.message}",
            error.message.contains("organization verification"),
        )
        assertTrue(error.message.contains("未验证"))
    }

    @Test
    fun `an unrelated error gains no note`() = runBlocking {
        val transport = FakeTransport(
            onPost = {
                HttpClient.TextResponse(
                    code = 400,
                    body = """{"error":{"message":"bad size","code":"invalid_size"}}""",
                    isSuccessful = false,
                )
            },
            onDownload = { null },
        )

        val events = client(transport).generate(request()).toList()

        val error = events.filterIsInstance<StreamEvent.Error>().single().error as GenerationError.Api
        assertFalse(error.message.contains("organization verification"))
    }
}
