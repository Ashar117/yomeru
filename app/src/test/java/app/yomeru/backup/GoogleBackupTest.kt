package app.yomeru.backup

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class GoogleBackupTest {

    @Test
    fun `a file that Android put back is not from 1970`(@TempDir dir: File) {
        val file = File(dir, "library.tachibk").apply { createNewFile() }
        // Twice, once, never
        for (time in listOf(1_798_236L, 1_798_236_000L, 1_798_236_000_000L)) {
            file.setLastModified(time)
            GoogleBackup.timeOf(file) shouldBe 1_798_236_000_000L
        }
    }
}
