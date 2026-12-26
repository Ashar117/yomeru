package eu.kanade.tachiyomi.data.updater

import eu.kanade.domain.base.BasePreferences
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.InMemoryPreferenceStore
import tachiyomi.domain.release.interactor.GetApplicationRelease
import tachiyomi.domain.release.model.Release
import tachiyomi.domain.release.service.ReleaseService

class AppUpdateCheckerTest {

    private val store = InMemoryPreferenceStore()
    private val nextMessage = store.getLong("next", 0)
    private val messages = store.getBoolean("messages", true)
    private val hasStarted = store.getBoolean("onboarding", true)
    private var newest = "98.0"

    private val checker = AppUpdateChecker(
        GetApplicationRelease(
            object : ReleaseService {
                override suspend fun latest(arguments: GetApplicationRelease.Arguments) = Release(newest, "", "", "")
            },
        ),
        mockk<BasePreferences> {
            every { nextAppUpdateMessage } returns nextMessage
            every { toldAppVersion } returns store.getString("told", "")
            every { appUpdateMessages } returns messages
            every { shownOnboardingFlow } returns hasStarted
            every { skippedAppVersion } returns store.getString("skipped", "")
        },
    )

    private fun tellsAboutIt(isAsked: Boolean = false) = runBlocking {
        checker.checkForUpdate(forceCheck = isAsked) is GetApplicationRelease.Result.NewUpdate
    }

    private fun waitDays(days: Int) = nextMessage.set(nextMessage.get() - days * 24 * 60 * 60 * 1000L)

    @Test
    fun `it comes back until somebody answers, then three days of peace`() {
        tellsAboutIt() shouldBe true
        tellsAboutIt() shouldBe true
        checker.remindLater("98.0")
        tellsAboutIt() shouldBe false
        waitDays(2)
        tellsAboutIt() shouldBe false
        waitDays(1)
        tellsAboutIt() shouldBe true
        // Somebody who asks always gets an answer.
        tellsAboutIt(isAsked = true) shouldBe true
    }

    @Test
    fun `a version that is out a minute later is told at once`() {
        newest = "0.1"
        tellsAboutIt() shouldBe false
        newest = "98.0"
        tellsAboutIt() shouldBe true
        checker.remindLater("98.0")
        newest = "99.0"
        tellsAboutIt() shouldBe true
        checker.remindLater("99.0")
        tellsAboutIt() shouldBe false
    }

    @Test
    fun `a skipped version stays quiet, the next one doesn't`() {
        tellsAboutIt() shouldBe true
        checker.skip("98.0")
        tellsAboutIt() shouldBe false
        tellsAboutIt(isAsked = true) shouldBe true
        newest = "99.0"
        tellsAboutIt() shouldBe true
    }

    @Test
    fun `later takes a skip back`() {
        tellsAboutIt() shouldBe true
        checker.skip("98.0")
        checker.remindLater("98.0")
        tellsAboutIt() shouldBe false
        waitDays(3)
        tellsAboutIt() shouldBe true
    }

    @Test
    fun `nothing without the messages, and nothing before the first page is done`() {
        messages.set(false)
        tellsAboutIt() shouldBe false
        messages.set(true)
        hasStarted.set(false)
        tellsAboutIt() shouldBe false
    }
}
