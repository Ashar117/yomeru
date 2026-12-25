package eu.kanade.presentation.more.onboarding

import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.PersonAdd
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import app.yomeru.cloud.CloudAccount
import tachiyomi.core.common.util.lang.launchIO
import tachiyomi.i18n.novel.TDMR
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/** Every way to sign up and to sign in, or who is signed in. */
@Composable
internal fun SignInRows() {
    val scope = rememberCoroutineScope()
    val cloud = remember { Injekt.get<CloudAccount>() }
    val storage by cloud.preferences.storage.collectAsState()
    val account by cloud.preferences.account.collectAsState()
    var signingIn by rememberSaveable { mutableStateOf<String?>(null) }
    var isNew by rememberSaveable { mutableStateOf(false) }

    cloud.storages.find { it.id == signingIn }?.let {
        it.SignIn(
            isNew = isNew,
            onSignedIn = { account ->
                signingIn = null
                scope.launchIO { cloud.signIn(it, account) }
            },
            onDismiss = { signingIn = null },
        )
    }

    Column {
        if (storage.isNotEmpty()) {
            GuideRow(Icons.Outlined.CloudDone, account, stringResource(TDMR.strings.guide_signed_in))
        } else {
            cloud.storages.forEach { storage ->
                storage.signUp?.let {
                    GuideRow(
                        icon = Icons.Outlined.PersonAdd,
                        title = stringResource(TDMR.strings.cloud_sign_up),
                        summary = stringResource(it),
                    ) {
                        isNew = true
                        signingIn = storage.id
                    }
                }
                GuideRow(Icons.Outlined.AccountCircle, stringResource(storage.title), stringResource(storage.summary)) {
                    isNew = false
                    signingIn = storage.id
                }
            }
        }
    }
}
