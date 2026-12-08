package uk.jnna.chat.api.util

import uk.jnna.chat.util.AttachmentFiles
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest

class GeneratedImageStoreTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val bounds = GeneratedImageBoundsReader { GeneratedImageBounds(1024, 768) }

    private fun store(
        boundsReader: GeneratedImageBoundsReader = bounds,
        maxBytes: Long = GeneratedImageStore.DEFAULT_MAX_BYTES,
    ) = GeneratedImageStore(folder.root, boundsReader, maxBytes)

    private fun remainingFiles(): Int = folder.root.listFiles()?.size ?: 0

    @Test
    fun `persisted image is named gen_ png and carries a correct sha256`() = runBlocking {
        val bytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 1, 2, 3, 4)
        val owner = Any()

        val persisted = store().persist(bytes, owner)

        val file = File(persisted.path)
        assertTrue("file must exist", file.exists())
        assertTrue("name must start with gen_", file.name.startsWith("gen_"))
        assertTrue("name must end with .png", file.name.endsWith(".png"))
        assertEquals(bytes.size.toLong(), file.length())
        assertEquals(bytes.size.toLong(), persisted.sizeBytes)
        assertEquals(sha256Hex(bytes), persisted.sha256)
        assertEquals("image/png", persisted.mimeType)
        assertEquals(1024, persisted.width)
        assertEquals(768, persisted.height)
    }

    @Test
    fun `persisted image is registered to its owner and discard releases it`() = runBlocking {
        val owner = Any()
        val persisted = store().persist(byteArrayOf(1, 2, 3), owner)
        val file = File(persisted.path)

        assertFalse(
            "an owned file must survive a reference-aware sweep",
            AttachmentFiles.deleteIfUnowned(file),
        )

        store().discard(persisted.path, owner)

        assertFalse("discard must delete the file", file.exists())
    }

    @Test
    fun `empty payload is rejected and writes nothing`() {
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { store().persist(ByteArray(0), Any()) }
        }
        assertEquals(0, remainingFiles())
    }

    @Test
    fun `oversized payload is rejected before any file is created`() {
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { store(maxBytes = 4L).persist(ByteArray(5), Any()) }
        }
        assertEquals(0, remainingFiles())
    }

    @Test
    fun `a cancelled persist leaves no partial file behind`() {
        val cancelling = GeneratedImageBoundsReader {
            throw CancellationException("stop")
        }
        assertThrows(CancellationException::class.java) {
            runBlocking { store(boundsReader = cancelling).persist(byteArrayOf(1, 2, 3), Any()) }
        }
        assertEquals("a cancelled persist must not leak a half-written file", 0, remainingFiles())
    }

    @Test
    fun `undecodable bounds simply report no size`() = runBlocking {
        val persisted = store(boundsReader = { null }).persist(byteArrayOf(9, 9, 9), Any())
        assertNull(persisted.width)
        assertNull(persisted.height)
        assertTrue(File(persisted.path).exists())
    }

    @Test
    fun `the file extension follows the sniffed container`() = runBlocking {
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0, 1, 2)
        val webp = byteArrayOf(
            0x52, 0x49, 0x46, 0x46, 0, 0, 0, 0, 0x57, 0x45, 0x42, 0x50, 1, 2,
        )

        val persistedJpeg = store().persist(jpeg, Any())
        val persistedWebp = store().persist(webp, Any())

        assertTrue(File(persistedJpeg.path).name.endsWith(".jpg"))
        assertEquals("image/jpeg", persistedJpeg.mimeType)
        assertTrue(File(persistedWebp.path).name.endsWith(".webp"))
        assertEquals("image/webp", persistedWebp.mimeType)
    }

    @Test
    fun `an unrecognised payload keeps the png extension`() = runBlocking {
        val persisted = store().persist(byteArrayOf(9, 9, 9), Any())

        assertTrue(File(persisted.path).name.endsWith(".png"))
        assertEquals("image/png", persisted.mimeType)
    }

    @Test
    fun `mime sniffing recognises the common image containers`() {
        assertEquals("image/png", GeneratedImageStore.sniffMimeType(pngHeader()))
        assertEquals(
            "image/jpeg",
            GeneratedImageStore.sniffMimeType(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0)),
        )
        assertEquals(
            "image/webp",
            GeneratedImageStore.sniffMimeType(
                byteArrayOf(0x52, 0x49, 0x46, 0x46, 0, 0, 0, 0, 0x57, 0x45, 0x42, 0x50)
            ),
        )
        assertEquals(
            "image/gif",
            GeneratedImageStore.sniffMimeType(byteArrayOf(0x47, 0x49, 0x46, 0x38, 0x39, 0x61)),
        )
        assertNull(GeneratedImageStore.sniffMimeType(byteArrayOf(1, 2, 3, 4)))
    }

    private fun pngHeader(): ByteArray =
        byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }
}
