package uk.jnna.chat.api.util

import uk.jnna.chat.util.AttachmentFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import kotlin.coroutines.coroutineContext

/** Metadata of one generated video that is already durable on disk. */
data class PersistedGeneratedVideo(
    val path: String,
    val mimeType: String,
    val sizeBytes: Long,
    val sha256: String,
)

/**
 * Writes model-returned video bytes into app-private storage and registers their ownership.
 *
 * Same contract as [GeneratedImageStore]: [persist] either returns a fully written,
 * ownership-registered file, or throws having deleted every partial artifact — a caller can never
 * emit a half-finished event, and bytes stay out of Room.
 *
 * It is a separate class rather than a mode of the image store on purpose: the size ceiling is an
 * order of magnitude larger, the sniffed container is a video type, and no pixel bounds are read
 * (the app never decodes a video to measure it, so a wrong dimension would be a lie on the card).
 */
class GeneratedVideoStore(
    private val filesDir: File,
    private val maxBytes: Long = DEFAULT_MAX_BYTES,
) {

    /**
     * Persists [bytes] as `vid_${UUID}.${ext}` and registers the file to [owner].
     *
     * @throws IllegalArgumentException when the payload is empty or larger than [maxBytes].
     */
    suspend fun persist(
        bytes: ByteArray,
        owner: Any,
        mimeType: String = DEFAULT_MIME_TYPE,
    ): PersistedGeneratedVideo = withContext(Dispatchers.IO) {
        require(bytes.isNotEmpty()) { "Generated video payload is empty" }
        require(bytes.size.toLong() <= maxBytes) {
            "Generated video payload of ${bytes.size} bytes exceeds the $maxBytes byte limit"
        }
        val resolvedMimeType = sniffMimeType(bytes) ?: mimeType
        val target = File(filesDir, "vid_${UUID.randomUUID()}.${extensionFor(resolvedMimeType)}")
        var retained = false
        try {
            val parent = target.parentFile
            if (parent != null && !parent.isDirectory && !parent.mkdirs()) {
                error("Unable to create the generated video directory")
            }
            target.outputStream().use { stream -> stream.write(bytes) }
            // A short write must never be reported as a complete video.
            check(target.length() == bytes.size.toLong()) { "Generated video write was truncated" }

            AttachmentFiles.retainLivePath(owner, target.absolutePath)
            retained = true
            coroutineContext.ensureActive()

            PersistedGeneratedVideo(
                path = target.absolutePath,
                mimeType = resolvedMimeType,
                sizeBytes = target.length(),
                sha256 = target.sha256Hex(),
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
     * Drops one video this store registered to [owner]: releases the ownership claim first, then
     * deletes the file. Best effort — a file that is already gone is not an error.
     */
    fun discard(path: String, owner: Any) {
        val file = File(path.removePrefix("file://"))
        runCatching { AttachmentFiles.releaseLivePath(owner, file.absolutePath) }
        runCatching { file.delete() }
    }

    companion object {
        const val DEFAULT_MIME_TYPE: String = "video/mp4"

        /**
         * A 12 s 1080p clip is already tens of megabytes, and Veo's 4k tier more: 64 MB (the image
         * ceiling) would refuse a job the vendor happily billed for.
         */
        const val DEFAULT_MAX_BYTES: Long = 512L * 1024L * 1024L

        /**
         * Best-effort container sniffing so the recorded MIME type describes the bytes actually
         * written. Only the containers this app can play are recognised; anything else falls back to
         * the caller-supplied type.
         */
        fun sniffMimeType(bytes: ByteArray): String? = when {
            // ISO base media file format: `ftyp` at offset 4.
            bytes.size >= 12 &&
                bytes[4] == 0x66.toByte() && bytes[5] == 0x74.toByte() &&
                bytes[6] == 0x79.toByte() && bytes[7] == 0x70.toByte() -> "video/mp4"
            bytes.size >= 4 &&
                bytes[0] == 0x1A.toByte() && bytes[1] == 0x45.toByte() &&
                bytes[2] == 0xDF.toByte() && bytes[3] == 0xA3.toByte() -> "video/webm"
            else -> null
        }

        private fun extensionFor(mimeType: String): String = when (mimeType) {
            "video/webm" -> "webm"
            "video/quicktime" -> "mov"
            else -> "mp4"
        }
    }
}
