package app.yomeru.cloud

import android.accounts.Account
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalUriHandler
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Scope
import com.hippo.unifile.UniFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import tachiyomi.core.common.util.lang.withIOContext
import tachiyomi.i18n.MR
import tachiyomi.i18n.novel.TDMR
import tachiyomi.presentation.core.i18n.stringResource
import java.io.IOException
import java.io.OutputStream

/**
 * One sign-in with a Google account. Yomeru can only see and change the files it created itself.
 *
 * Google recognizes the app by its package name and the key it is signed with, so there is no secret in here. The
 * README says how to register an own build.
 */
class GoogleDrive(context: Context, private val preferences: CloudPreferences) : CloudStorage {

    override val id = "google_drive"
    override val title = TDMR.strings.cloud_google
    override val summary = TDMR.strings.cloud_google_summary

    private val client by lazy { Identity.getAuthorizationClient(context) }
    private val files = DriveFiles(token = ::getToken)
    private var token: String? = null

    @Composable
    override fun SignIn(isNew: Boolean, onSignedIn: (String) -> Unit, onDismiss: () -> Unit) {
        val scope = rememberCoroutineScope()
        // Google's own screen is on top of this one, and Android may recreate this one meanwhile.
        var isAsking by rememberSaveable { mutableStateOf(false) }
        var problem by rememberSaveable { mutableStateOf<String?>(null) }

        suspend fun finish(result: AuthorizationResult) {
            val newToken = result.accessToken
            when {
                newToken == null || SCOPE.scopeUri !in result.grantedScopes ->
                    problem = "Yomeru can't keep your library in Google Drive without that permission."
                else -> {
                    val account = withIOContext { DriveFiles { newToken }.account() }
                    token = newToken
                    onSignedIn(account)
                }
            }
        }

        // Whatever goes wrong at Google, it must not take the app down.
        suspend fun tryTo(action: suspend () -> Unit) = try {
            action()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (e is ApiException && e.statusCode == CommonStatusCodes.CANCELED) onDismiss() else problem = explain(e)
        }

        val question = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
            // Without an answer the user just went back.
            val answer = it.data ?: return@rememberLauncherForActivityResult onDismiss()
            scope.launch { tryTo { finish(client.getAuthorizationResultFromIntent(answer)) } }
        }
        LaunchedEffect(Unit) {
            if (isAsking || problem != null) return@LaunchedEffect
            tryTo {
                val request = AuthorizationRequest.builder()
                    .setRequestedScopes(listOf(SCOPE))
                    .setPrompt(AuthorizationRequest.Prompt.SELECT_ACCOUNT)
                    .build()
                val result = client.authorize(request).await()
                val sender = result.pendingIntent?.intentSender
                if (sender == null) {
                    finish(result)
                } else {
                    isAsking = true
                    question.launch(IntentSenderRequest.Builder(sender).build())
                }
            }
        }

        problem?.let {
            val uriHandler = LocalUriHandler.current
            AlertDialog(
                onDismissRequest = onDismiss,
                title = { Text(stringResource(title)) },
                text = { Text(it) },
                confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(MR.strings.action_ok)) } },
                dismissButton = {
                    TextButton(onClick = {
                        uriHandler.openUri(HELP_URL)
                    }) { Text(stringResource(MR.strings.label_help)) }
                },
            )
        }
    }

    override suspend fun list() = files.list()

    override suspend fun upload(path: String, content: UniFile, old: CloudFile?) = files.upload(path, content, old)

    override suspend fun download(file: CloudFile, to: OutputStream) = files.download(file, to)

    override suspend fun delete(file: CloudFile) = files.delete(file)

    /** The permission stays, because Google would take it away from the user's other phones as well. */
    override suspend fun signOut() {
        val old = token ?: return
        token = null
        runCatching { client.clearToken(ClearTokenRequest.builder().setToken(old).build()).await() }
    }

    private suspend fun getToken(rejected: String?): String = try {
        if (rejected != null) {
            token = null
            client.clearToken(ClearTokenRequest.builder().setToken(rejected).build()).await()
        }
        token ?: client.authorize(
            AuthorizationRequest.builder()
                .setRequestedScopes(listOf(SCOPE))
                .setAccount(Account(preferences.account.get(), "com.google"))
                .build(),
        ).await().accessToken?.also { token = it } ?: throw SignInNeededException("Google wants you to sign in again")
    } catch (e: ApiException) {
        throw IOException(explain(e), e)
    }

    private fun explain(e: Exception): String {
        val code = (e as? ApiException)?.statusCode
        return when {
            e is IOException -> e.message ?: e.toString()
            // The second one is how Google says it to an app that asks for an account.
            code == CommonStatusCodes.DEVELOPER_ERROR || "28444" in e.message.orEmpty() ->
                "Google doesn't know this copy of Yomeru yet. That takes a one-time setup, which Help explains. " +
                    "The other way to sign in works without it."
            code == CommonStatusCodes.NETWORK_ERROR || code == CommonStatusCodes.TIMEOUT -> "No connection to Google"
            code in NO_PLAY_SERVICES ->
                "This phone has no up-to-date Google Play services. The other way to sign in works without them."
            else -> "Google sign-in failed: ${e.message ?: e}"
        }
    }

    companion object {
        /**
         * Google turns everybody away until somebody has registered the app, so until then nobody sees this way to sign
         * in. The README says how to register it. Then set this to true.
         */
        const val IS_REGISTERED = false

        val SCOPE = Scope("https://www.googleapis.com/auth/drive.file")
        const val HELP_URL = "https://github.com/Ashar117/yomeru#google-sign-in"

        val NO_PLAY_SERVICES = setOf(
            CommonStatusCodes.API_NOT_CONNECTED,
            ConnectionResult.SERVICE_MISSING,
            ConnectionResult.SERVICE_VERSION_UPDATE_REQUIRED,
            ConnectionResult.SERVICE_DISABLED,
            ConnectionResult.SERVICE_INVALID,
        )
    }
}
