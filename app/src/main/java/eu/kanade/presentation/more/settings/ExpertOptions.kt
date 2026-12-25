package eu.kanade.presentation.more.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import eu.kanade.domain.base.BasePreferences
import eu.kanade.presentation.more.settings.widget.TextPreferenceWidget
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/** The page for somebody who just reads books. A group that has nothing left goes too, with its header. */
internal fun List<Preference>.withoutExpertOptions(): List<Preference> =
    filterNot { it.isExpert }.mapNotNull { preference ->
        if (preference !is Preference.PreferenceGroup) return@mapNotNull preference
        val items = preference.preferenceItems.filterNot { it.isExpert }
        preference.copy(preferenceItems = items).takeIf { items.isNotEmpty() }
    }

/** How many options the page shows. An explanation is none, and neither is what [Preference.enabled] hides. */
internal fun List<Preference>.countOptions(): Int = filter { it.enabled }
    .flatMap { (it as? Preference.PreferenceGroup)?.preferenceItems ?: listOf(it) }
    .count { it.enabled && it !is Preference.PreferenceItem.InfoPreference }

/** The quiet end of a page that hides something. */
@Composable
internal fun ShowExpertOptionsWidget(text: String, modifier: Modifier = Modifier) {
    val expertOptions = remember { Injekt.get<BasePreferences>().expertOptions }
    TextPreferenceWidget(
        modifier = modifier,
        subtitle = text,
        onPreferenceClick = { expertOptions.set(true) },
    )
}
