package eu.kanade.tachiyomi.ui.more

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.Navigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.more.onboarding.Guides
import eu.kanade.presentation.util.Screen
import eu.kanade.tachiyomi.ui.home.HomeScreen
import eu.kanade.tachiyomi.ui.library.ImportEpubScreen
import eu.kanade.tachiyomi.ui.setting.SettingsScreen
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.i18n.stringResource

/** Where everything is, for later. The first start only shows the first steps. */
class HelpScreen : Screen() {

    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val scope = rememberCoroutineScope()

        Scaffold(
            topBar = { AppBar(title = stringResource(MR.strings.label_help), navigateUp = navigator::pop) },
        ) { contentPadding ->
            Box(Modifier.verticalScroll(rememberScrollState()).padding(contentPadding)) {
                guides(navigator, scope, leave = navigator::pop).AllRows()
            }
        }
    }
}

/** [leave] closes the page with the guide before the place opens. */
internal fun guides(navigator: Navigator, scope: CoroutineScope, leave: () -> Unit) = Guides(
    onImport = {
        leave()
        navigator.push(ImportEpubScreen())
    },
    onFindOnline = {
        leave()
        scope.launch { HomeScreen.openTab(HomeScreen.Tab.Browse(toExtensions = true, isNovel = true)) }
    },
    onOpenAccount = {
        leave()
        navigator.push(SettingsScreen(SettingsScreen.Destination.Account))
    },
    onConnectAi = {
        leave()
        navigator.push(SettingsScreen(SettingsScreen.Destination.Ai))
    },
)
