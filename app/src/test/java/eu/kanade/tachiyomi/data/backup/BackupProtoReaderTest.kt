package eu.kanade.tachiyomi.data.backup

import android.content.Context
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import okio.Buffer
import okio.ByteString.Companion.decodeHex
import okio.GzipSink
import okio.buffer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.IOException

class BackupProtoReaderTest {

    /** How many fields of a zipped backup arrive, and with which error it ends. */
    private fun read(content: Sequence<ByteArray>): Pair<Int, Throwable?> {
        val file = Buffer()
        GzipSink(file).buffer().use { out -> content.forEach { out.write(it) } }
        assertTrue(file.size < 2_000_000)
        val context = mockk<Context>(relaxed = true) {
            every { contentResolver.openInputStream(any()) } returns file.inputStream()
        }
        var fields = 0
        val error = runCatching {
            runBlocking { BackupProtoReader(context).read(mockk()) { _, _ -> fields++ } }
        }.exceptionOrNull()
        return fields to error
    }

    @Test
    fun `a big library is read to the end`() {
        // A library entry of 5 bytes
        val entry = "0a05".decodeHex().toByteArray() + ByteArray(5)
        assertEquals(200_000 to null, read(generateSequence { entry }.take(200_000)))
    }

    @Test
    fun `a small file that unpacks to gigabytes is given up`() {
        // Settings of 1,000,000 bytes each, and one of 1,500,000,000 bytes
        val setting = "c206c0843d".decodeHex().toByteArray() + ByteArray(1_000_000)
        val (fields, error) = read(generateSequence { setting }.take(100))
        assertEquals(63, fields)
        assertTrue(error is IOException)

        val huge = "c20680dea0cb05".decodeHex()
        val (none, reason) = read(sequenceOf(huge.toByteArray()) + generateSequence { ByteArray(1_000_000) }.take(200))
        assertEquals(0, none)
        assertTrue(reason is IOException)
    }
}
