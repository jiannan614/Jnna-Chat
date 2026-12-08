package uk.jnna.chat.api.util

import uk.jnna.chat.util.AttachmentFiles
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import kotlin.coroutines.coroutineContext

/** Pixel bounds of a persisted image; absent when the bytes cannot be decoded. */
data class GeneratedImageBounds(val width: Int, val height: Int)

/**
 * Reads the pixel bounds of an already persisted file without decoding its pixels.
 *
 * Injectable so the store stays a plain JVM object in unit tests; production uses
 * [BitmapGeneratedImageBoundsReader], the same bounds-only decode `ImageProcessor.measurePixels`
 * performs.
 */
fun interface GeneratedImageBoundsReader {
    fun read(file: File): GeneratedImageBounds?
}

/** Bounds-only `BitmapFactory` decode; never allocates the bitmap. */
object BitmapGeneratedImageBoundsReader : GeneratedImageBoundsReader {
    override fun read(file: File): GeneratedImageBounds? = try {
        val options = android.graphics.BitmapFactory.Options().apply {
            inJustDecodeBounds = true
        }
        file.inputStream().use { stream ->
            android.graphics.BitmapFactory.decodeStream(stream, null, options)
        }
        if (options.outWidth > 0 && options.outHeight > 0) {
            GeneratedImageBounds(options.outWidth, options.outHeight)
        } else {
            null
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }
}

/** Metadata of one generated image that is already durable on disk. */
data class PersistedGeneratedImage(
    val path: String,
    val mimeType: String,
    val sizeBytes: Long,
    val width: Int?,
    val height: Int?,
    val sha256: String,
)

/**
 * Writes model-returned image bytes into app-private storage and registers their ownership.
 *
 * Contract: [persist] either returns a fully written, ownership-registered file, or throws having
 * deleted every partial artifact it created. A caller therefore never observes a half-written file
 * and can never emit a half-finished event. Bytes stay out of Room — only the returned metadata
 * travels into the message.
 *
 * All disk work runs on [Dispatchers.IO]; nothing here may be called from the UI thread expecting
 * a cheap answer.
 */
class GeneratedImageStore(
    private val filesDir: File,
    private val boundsReader: GeneratedImageBoundsReader = BitmapGeneratedImageBoundsReader,
    private val maxBytes: Long = DEFAULT_MAX_BYTES,
) {

    /**
     * Persists [bytes] as `gen_${UUID}.${ext}` and registers the file to [owner].
     *
     * The extension follows the sniffed container, not a fixed `.png`: a JPEG payload written as
     * `.png` makes every later reader (viewer, share sheet, MIME sniffing) guess wrong. [mimeType]
     * is only the fallback for payloads no signature matches.
     *
     * @throws IllegalArgumentException when the payload is empty or larger than [maxBytes].
     */
    suspend fun persist(
        bytes: ByteArray,
        owner: Any,
        mimeType: String = DEFAULT_MIME_TYPE,
    ): PersistedGeneratedImage = withContext(Dispatchers.IO) {
        require(bytes.isNotEmpty()) { "Generated image payload is empty" }
        require(bytes.size.toLong() <= maxBytes) {
            "Generated image payload of ${bytes.size} bytes exceeds the $maxBytes byte limit"
        }
        val resolvedMimeType = sniffMimeType(bytes) ?: mimeType
        val target = File(filesDir, "gen_${UUID.randomUUID()}.${extensionFor(resolvedMimeType)}")
        var retained = false
        try {
            coroutineContext.ensureActive()
            val parent = target.parentFile
            if (parent != null && !parent.isDirectory && !parent.mkdirs()) {
                error("Unable to create the generated image directory")
            }
            target.outputStream().use { stream -> stream.write(bytes) }
            // A short write must never be reported as a complete image.
            check(target.length() == bytes.size.toLong()) { "Generated image write was truncated" }

            AttachmentFiles.retainLivePath(owner, target.absolutePath)
            retained = true
            coroutineContext.ensureActive()

            val sha256 = target.sha256Hex()
            val bounds = boundsReader.read(target)
            coroutineContext.ensureActive()

            PersistedGeneratedImage(
                path = target.absolutePath,
                mimeType = resolvedMimeType,
                sizeBytes = target.length(),
                width = bounds?.width,
                height = bounds?.height,
                sha256 = sha256,
            )
        } catch (failure: Throwable) {
            if (retained) {
                runCatching { AttachmentFiles.releaseLivePath(owner, target.absolutePath) }
            }
            runCatching { target.delete() }
            throw failure
        }
    }

    /**
     * Drops one image this store registered to [owner]: releases the ownership claim first, then
     * deletes the file. Best effort — a file that is already gone is not an error.
     */
    fun discard(path: String, owner: Any) {
        val file = File(path.removePrefix("file://"))
        runCatching { AttachmentFiles.releaseLivePath(owner, file.absolutePath) }
        runCatching { file.delete() }
    }

    companion object {
        const val DEFAULT_MIME_TYPE: String = "image/png"
        const val DEFAULT_MAX_BYTES: Long = 64L * 1024L * 1024L

        /**
         * Best-effort content sniffing so the recorded [PersistedGeneratedImage.mimeType] describes
         * the bytes actually written. Unknown payloads fall back to [DEFAULT_MIME_TYPE].
         */
        fun sniffMimeType(bytes: ByteArray): String? = when {
            bytes.size >= 8 &&
                bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() &&
                bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte() -> "image/png"
            bytes.size >= 3 &&
                bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() &&
                bytes[2] == 0xFF.toByte() -> "image/jpeg"
            bytes.size >= 12 &&
                bytes.copyOfRange(0, 4).contentEquals(byteArrayOf(0x52, 0x49, 0x46, 0x46)) &&
                bytes.copyOfRange(8, 12).contentEquals(byteArrayOf(0x57, 0x45, 0x42, 0x50)) -> "image/webp"
            bytes.size >= 6 &&
                bytes.copyOfRange(0, 3).contentEquals(byteArrayOf(0x47, 0x49, 0x46)) -> "image/gif"
            else -> null
        }

        /**
         * File extension for a recorded MIME type. Unknown types keep `png` rather than inventing
         * an extension the platform cannot map back to a decoder.
         */
        private fun extensionFor(mimeType: String): String = when (mimeType) {
            "image/jpeg" -> "jpg"
            "image/webp" -> "webp"
            "image/gif" -> "gif"
            else -> "png"
        }
    }
}

/** Lowercase hex SHA-256 of a file's bytes, streamed so a large image never lands in memory twice. */
internal fun File.sha256Hex(): String {
    val digest = MessageDigest.getInstance("SHA-256")
    inputStream().use { stream ->
        val buffer = ByteArray(SHA256_BUFFER_BYTES)
        while (true) {
            val read = stream.read(buffer)
            if (read < 0) break
            if (read == 0) continue
            digest.update(buffer, 0, read)
        }
    }
    return digest.digest().toHexString()
}

private const val SHA256_BUFFER_BYTES = 64 * 1024

private fun ByteArray.toHexString(): String {
    val digits = "0123456789abcdef"
    val out = StringBuilder(size * 2)
    forEach { byte ->
        val value = byte.toInt() and 0xFF
        out.append(digits[value ushr 4])
        out.append(digits[value and 0x0F])
    }
    return out.toString()
}
