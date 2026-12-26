package mihon.core.archive

import me.zhanghai.android.libarchive.Archive
import me.zhanghai.android.libarchive.ArchiveEntry
import me.zhanghai.android.libarchive.ArchiveException
import java.io.InputStream
import java.nio.ByteBuffer
import kotlin.concurrent.Volatile
import mihon.core.archive.ArchiveEntry as MihonArchiveEntry

internal class ArchiveInputStream(buffer: Long, size: Long) : InputStream() {
    private val lock = Any()

    @Volatile
    private var isClosed = false

    private val archive = Archive.readNew()

    init {
        try {
            Archive.setCharset(archive, Charsets.UTF_8.name().toByteArray())
            // Only what books and comics come in, because every other format is one more way to attack the app.
            Archive.readSupportFilterGzip(archive)
            Archive.readSupportFilterBzip2(archive)
            Archive.readSupportFilterXz(archive)
            Archive.readSupportFormatZip(archive)
            Archive.readSupportFormat7zip(archive)
            Archive.readSupportFormatRar(archive)
            Archive.readSupportFormatRar5(archive)
            Archive.readSupportFormatTar(archive)
            Archive.readOpenMemoryUnsafe(archive, buffer, size)
        } catch (e: ArchiveException) {
            close()
            throw e
        }
    }

    private val oneByte = ByteArray(1)

    override fun read(): Int = if (read(oneByte) == 1) oneByte[0].toUByte().toInt() else -1

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        // Not from the start of [b], because a text reader keeps the first half of a letter there
        val buffer = ByteBuffer.wrap(b, off, len)
        Archive.readData(archive, buffer)
        val read = buffer.position() - off
        return if (read == 0 && len > 0) -1 else read
    }

    override fun close() {
        synchronized(lock) {
            if (isClosed) return
            isClosed = true
        }

        Archive.readFree(archive)
    }

    fun getNextEntry(): MihonArchiveEntry? {
        return Archive.readNextHeader(archive).takeUnless { it == 0L }?.let { entry ->
            val name = ArchiveEntry.pathnameUtf8(entry) ?: ArchiveEntry.pathname(entry)?.decodeToString() ?: return null
            val isFile = ArchiveEntry.filetype(entry) == ArchiveEntry.AE_IFREG
            MihonArchiveEntry(name, isFile, ArchiveEntry.size(entry))
        }
    }
}
