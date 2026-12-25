package tachiyomi.data.release

import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldEndWith
import io.kotest.matchers.string.shouldStartWith
import org.junit.jupiter.api.Test
import tachiyomi.domain.release.model.Release
import java.io.File

class ReleaseServiceImplTest {

    // The app of everybody reads this file, so a line it can't read has to show up here
    @Test
    fun `The first version in the README of this repository can be read`() {
        val readme = File("../README.md").readText()
        val newest = readme.substringAfter("\n## Versions\n").lines().first { it.startsWith("- ") }

        val release = parseReadme(readme, REPOSITORY)

        release shouldNotBe null
        newest shouldStartWith "- **${release!!.version}**, "
        release.info.first().isUpperCase() shouldBe true
        release.info shouldEndWith "."
        release.downloadLink shouldStartWith "https://github.com/$REPOSITORY/"
        release.downloadLink shouldEndWith "/Yomeru-${release.version}.apk"
    }

    @Test
    fun `The first line with an app from the repository counts`() {
        val page = "https://github.com/$REPOSITORY"
        val readme = """
            - **2.1.0**, 1 May 2027: no app yet. [Code]($page/tree/1234567)
            - **2.0.1**, 1 April 2027: from somebody else. [App](https://github.com/somebody/yomeru/raw/a.apk)
            - **2.0.0**, 1 March 2027: one thing: it is faster. [App]($page/releases/download/v2/a.apk), [code]($page)
            - **1.9.0**, 1 February 2027: older. [App]($page/raw/downloads/b.apk), [code]($page)
        """.trimIndent()

        parseReadme(readme, REPOSITORY) shouldBe Release(
            version = "2.0.0",
            info = "One thing: it is faster.",
            releaseLink = "$page#versions",
            downloadLink = "$page/releases/download/v2/a.apk",
        )
    }

    @Test
    fun `A link can't lead out of the repository`() {
        val page = "https://github.com/$REPOSITORY"
        isDownloadFrom(REPOSITORY, "$page/raw/downloads/a.apk") shouldBe true
        listOf(
            "$page/../../somebody/yomeru/raw/a.apk",
            "$page/%2e%2e/%2e%2e/somebody/yomeru/raw/a.apk",
            "${page}s/raw/a.apk",
            "https://github.com@example.org/$REPOSITORY/a.apk",
            "http://github.com/$REPOSITORY/a.apk",
            "https://github.com:444/$REPOSITORY/a.apk",
            "",
        ).forEach { isDownloadFrom(REPOSITORY, it) shouldBe false }
    }

    @Test
    fun `A README without versions has no release`() {
        parseReadme("# Yomeru\n\n- **Reader:** scrolls.\n", REPOSITORY) shouldBe null
    }

    private companion object {
        const val REPOSITORY = "Ashar117/yomeru"
    }
}
