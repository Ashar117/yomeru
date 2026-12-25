package tachiyomi.domain.release.interactor

import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import tachiyomi.domain.release.model.Release
import tachiyomi.domain.release.service.ReleaseService

class GetApplicationReleaseTest {

    private lateinit var getApplicationRelease: GetApplicationRelease
    private lateinit var releaseService: ReleaseService

    @BeforeEach
    fun beforeEach() {
        releaseService = mockk()

        getApplicationRelease = GetApplicationRelease(releaseService)
    }

    @Test
    fun `When has update expect new update`() = runTest {
        val release = Release(
            "v2.0.0",
            "info",
            "http://example.com/release_link",
            "http://example.com/release_link.apk",
        )

        coEvery { releaseService.latest(any()) } returns release

        val result = getApplicationRelease.await(
            GetApplicationRelease.Arguments(
                versionName = "v1.0.0",
                repository = "test",
            ),
        )

        (result as GetApplicationRelease.Result.NewUpdate).release shouldBe GetApplicationRelease.Result.NewUpdate(
            release,
        ).release
    }

    @Test
    fun `When has no update expect no new update`() = runTest {
        val release = Release(
            "v1.0.0",
            "info",
            "http://example.com/release_link",
            "http://example.com/release_link.apk",
        )

        coEvery { releaseService.latest(any()) } returns release

        val result = getApplicationRelease.await(
            GetApplicationRelease.Arguments(
                versionName = "v2.0.0",
                repository = "test",
            ),
        )

        result shouldBe GetApplicationRelease.Result.NoNewUpdate
    }

    @Test
    fun `The first part that differs decides`() = runTest {
        isNew("1.1.0", installed = "1.0.3") shouldBe true
        isNew("1.0.3", installed = "1.1.0") shouldBe false
        isNew("1.1.1", installed = "1.1.0") shouldBe true
        isNew("1.10.0", installed = "1.9.9") shouldBe true
        isNew("1.9.9", installed = "1.10.0") shouldBe false
        isNew("1.1.1", installed = "1.1.1") shouldBe false
    }

    @Test
    fun `A missing part counts as 0`() = runTest {
        isNew("1.2", installed = "1.1.9") shouldBe true
        isNew("1.1.9", installed = "1.2") shouldBe false
        isNew("1.2.1", installed = "1.2") shouldBe true
        isNew("1.2", installed = "1.2.0") shouldBe false
        isNew("1.2.0", installed = "1.2") shouldBe false
    }

    @Test
    fun `The suffix of a debug build does not count`() = runTest {
        isNew("1.1.2", installed = "1.1.1-2045") shouldBe true
        isNew("1.1.1", installed = "1.1.1-2045") shouldBe false
    }

    private suspend fun isNew(version: String, installed: String): Boolean {
        coEvery { releaseService.latest(any()) } returns Release(
            version,
            "info",
            "http://example.com/release_link",
            "http://example.com/release_link.apk",
        )
        val result = getApplicationRelease.await(GetApplicationRelease.Arguments(installed, "test"))
        return result is GetApplicationRelease.Result.NewUpdate
    }
}
