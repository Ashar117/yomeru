package app.yomeru.cloud

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.hippo.unifile.UniFile
import dev.icerock.moko.resources.StringResource
import kotlinx.coroutines.launch
import tachiyomi.core.common.util.lang.withIOContext
import tachiyomi.i18n.MR
import tachiyomi.i18n.novel.TDMR
import tachiyomi.presentation.core.i18n.stringResource
import java.io.IOException
import java.io.OutputStream

/** Any cloud or server that speaks WebDAV. It needs an address, a user name and a password, but no setup of the app. */
class WebDav(private val preferences: CloudPreferences) : CloudStorage {

    override val id = "webdav"
    override val title = TDMR.strings.cloud_webdav
    override val summary = TDMR.strings.cloud_webdav_summary
    override val signUp = TDMR.strings.cloud_sign_up_summary

    private var files: WebDavFiles? = null

    private fun files() = files
        ?: WebDavFiles(preferences.address.get(), preferences.user.get(), preferences.password.get()).also {
            files = it
        }

    @Composable
    override fun SignIn(isNew: Boolean, onSignedIn: (String) -> Unit, onDismiss: () -> Unit) {
        val scope = rememberCoroutineScope()
        val uriHandler = LocalUriHandler.current
        var address by rememberSaveable { mutableStateOf(preferences.address.get()) }
        var user by rememberSaveable { mutableStateOf(preferences.user.get()) }
        var password by remember { mutableStateOf("") }
        // Koofr is right for nearly everybody, and then nobody has to know what an address is.
        var isKoofr by rememberSaveable { mutableStateOf(address == preferences.address.defaultValue()) }
        var isSigningIn by remember { mutableStateOf(false) }
        var problem by remember { mutableStateOf<String?>(null) }

        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(stringResource(if (isNew) TDMR.strings.cloud_sign_up else MR.strings.login)) },
            text = {
                // The message stays in sight, no matter how little room the keyboard leaves.
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(
                        modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (isKoofr && isNew) {
                            Text(stringResource(TDMR.strings.cloud_koofr_help))
                            OutlinedButton(
                                onClick = { uriHandler.openUri(KOOFR_URL) },
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text("1. " + stringResource(TDMR.strings.cloud_koofr_account)) }
                            OutlinedButton(
                                onClick = { uriHandler.openUri(KOOFR_PASSWORD_URL) },
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text("2. " + stringResource(TDMR.strings.cloud_koofr_password)) }
                            Text(stringResource(TDMR.strings.cloud_koofr_password_help))
                            Text("3. " + stringResource(TDMR.strings.cloud_koofr_paste))
                        } else if (isKoofr) {
                            Text(stringResource(TDMR.strings.cloud_koofr_sign_in))
                            OutlinedButton(
                                onClick = { uriHandler.openUri(KOOFR_PASSWORD_URL) },
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text(stringResource(TDMR.strings.cloud_koofr_password)) }
                            Text(stringResource(TDMR.strings.cloud_koofr_password_help))
                        } else {
                            Text(stringResource(TDMR.strings.cloud_webdav_help))
                        }
                        OutlinedTextField(
                            value = user,
                            onValueChange = { user = it },
                            label = {
                                Text(
                                    stringResource(
                                        if (isKoofr) TDMR.strings.cloud_koofr_user else TDMR.strings.cloud_webdav_user,
                                    ),
                                )
                            },
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Email,
                                imeAction = ImeAction.Next,
                            ),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                                .semantics { contentType = ContentType.Username + ContentType.EmailAddress },
                        )
                        OutlinedTextField(
                            value = password,
                            onValueChange = { password = it },
                            label = { Text(stringResource(TDMR.strings.cloud_webdav_password)) },
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Password,
                                imeAction = ImeAction.Next,
                            ),
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().semantics { contentType = ContentType.Password },
                        )
                        if (isKoofr) {
                            TextButton(onClick = { isKoofr = false }) {
                                Text(stringResource(TDMR.strings.cloud_webdav_other))
                            }
                        } else {
                            OutlinedTextField(
                                value = address,
                                onValueChange = { address = it },
                                label = { Text(stringResource(TDMR.strings.cloud_webdav_address)) },
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Uri,
                                    imeAction = ImeAction.Done,
                                ),
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        if (address.trim().startsWith("http://", ignoreCase = true)) {
                            Text(stringResource(TDMR.strings.cloud_webdav_http))
                        }
                    }
                    problem?.let {
                        Text(
                            text = it,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        )
                    }
                }
            },
            confirmButton = {
                // Koofr shows its passwords in groups of four, and whoever marks one by hand copies the gaps as well.
                val secret = if (isKoofr) password.filterNot(Char::isWhitespace) else password
                val mistake = koofrMistake(user, secret).takeIf { isKoofr }?.let { stringResource(it) }
                TextButton(
                    enabled = !isSigningIn && address.isNotBlank() && user.isNotBlank() && secret.isNotEmpty(),
                    onClick = {
                        if (mistake != null) {
                            problem = mistake
                            return@TextButton
                        }
                        isSigningIn = true
                        problem = null
                        scope.launch {
                            try {
                                val login = withIOContext {
                                    WebDavFiles(address.trim(), user.trim(), secret).also {
                                        if (it.isExposed()) throw IOException(EXPOSED)
                                        it.list()
                                    }
                                }
                                preferences.address.set(address.trim())
                                preferences.user.set(user.trim())
                                preferences.password.set(secret)
                                files = login
                                // Some addresses have the password in front of the server.
                                val server = address.trim().substringAfter("://").replace(Regex("^[^/]*@"), "")
                                onSignedIn("${user.trim()} · $server")
                            } catch (e: IOException) {
                                problem = e.message ?: e.toString()
                            } finally {
                                isSigningIn = false
                            }
                        }
                    },
                ) {
                    Text(stringResource(if (isSigningIn) MR.strings.logging_in else MR.strings.login))
                }
            },
            dismissButton = {
                TextButton(onClick = { uriHandler.openUri(HELP_URL) }) { Text(stringResource(MR.strings.label_help)) }
                TextButton(onClick = onDismiss) { Text(stringResource(MR.strings.action_cancel)) }
            },
        )
    }

    override suspend fun list() = files().list()

    override suspend fun upload(path: String, content: UniFile, old: CloudFile?) = files().upload(path, content)

    override suspend fun download(file: CloudFile, to: OutputStream) = files().download(file.path, to)

    override suspend fun delete(file: CloudFile) = files().delete(file.path)

    override suspend fun signOut() {
        files = null
    }

    private companion object {
        const val EXPOSED = "Everybody on the way could read your password, because this address starts with http. " +
            "Use one that starts with https."
        const val HELP_URL = "https://github.com/Ashar117/yomeru#account-and-sync"
        const val KOOFR_URL = "https://koofr.eu"
        const val KOOFR_PASSWORD_URL = "https://app.koofr.net/app/admin/preferences/password"
    }
}

/** What Koofr refuses for sure. Asking it anyway would be a wrong try, and after a few of them it locks the account. */
internal fun koofrMistake(user: String, password: String): StringResource? = when {
    '@' !in user -> TDMR.strings.cloud_koofr_no_email
    password.length < 16 -> TDMR.strings.cloud_koofr_no_app_password
    else -> null
}
