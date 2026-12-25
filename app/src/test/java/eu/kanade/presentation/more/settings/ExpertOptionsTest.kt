package eu.kanade.presentation.more.settings

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class ExpertOptionsTest {

    private fun item(title: String, isExpert: Boolean = false, enabled: Boolean = true) =
        Preference.PreferenceItem.TextPreference(title = title, enabled = enabled, isExpert = isExpert)

    private fun group(
        vararg items: Preference.PreferenceItem<out Any, out Any>,
        isExpert: Boolean = false,
        enabled: Boolean = true,
    ) = Preference.PreferenceGroup("group", enabled, isExpert, items.toList())

    @Test
    fun `leaves out the expert options of a page and of its groups`() {
        listOf(
            item("theme"),
            item("tablet layout", isExpert = true),
            group(item("font size"), item("rendering mode", isExpert = true)),
        ).withoutExpertOptions() shouldBe listOf(
            item("theme"),
            group(item("font size")),
        )
    }

    @Test
    fun `a group that has nothing left disappears with its header`() {
        listOf(
            group(item("user agent", isExpert = true), item("DNS", isExpert = true)),
            group(item("cookies"), isExpert = true),
        ).withoutExpertOptions() shouldBe emptyList()
    }

    @Test
    fun `a page without expert options stays as it is`() {
        val page = listOf(item("language"), group(item("app lock"), item("lock when idle", enabled = false)))
        page.withoutExpertOptions() shouldBe page
    }

    @Test
    fun `counts only what a person can see and change`() {
        val page = listOf(
            item("theme"),
            item("pure black", enabled = false),
            item("tablet layout", isExpert = true),
            group(
                item("font size"),
                item("rendering mode", isExpert = true),
                item("original fonts", isExpert = true, enabled = false),
                Preference.PreferenceItem.InfoPreference("explanation", isExpert = true),
            ),
            group(item("DNS"), item("user agent", isExpert = true), isExpert = true),
            group(item("flash"), isExpert = true, enabled = false),
        )
        page.countOptions() shouldBe 6
        page.withoutExpertOptions().countOptions() shouldBe 2
    }
}
