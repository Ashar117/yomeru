package eu.kanade.tachiyomi.ui.setting.track

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TrackLoginActivityTest {

    private val now = 1_700_000_000_000L

    @Test
    fun `a login that was not started in the app is refused`() {
        assertFalse(isLoginExpected(startedAt = 0L, now = now))
    }

    @Test
    fun `an answer counts for an hour`() {
        assertTrue(isLoginExpected(startedAt = now - 60_000, now = now))
        assertFalse(isLoginExpected(startedAt = now - 3_600_001, now = now))
    }
}
