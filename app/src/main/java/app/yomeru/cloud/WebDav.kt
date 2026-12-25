package app.yomeru.cloud

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.hippo.unifile.UniFile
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

    private var files: WebDavFiles? = null

    private fun files() = files
        ?: WebDavFiles(preferences.address.get(), preferences.user.get(), preferences.password.get()).also {
            files = it
        }

    @Composable
    override fun SignIn(onSignedIn: (String) -> Unit, onDismiss: () -> Unit) {
        val scope = rememberCoroutineScope()
        val uriHandler = LocalUriHandler.current
        var address by rememberSaveable { mutableStateOf(preferences.address.get()) }
        var user by rememberSaveable { mutableStateOf(preferences.user.get()) }
        var password by remember { mutableStateOf("") }
        var isSigningIn by remember { mutableStateOf(false) }
        var problem by remember { mutableStateOf<String?>(null) }

        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(stringResource(title)) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(stringResource(TDMR.strings.cloud_webdav_help))
                    OutlinedTextField(
                        value = user,
                        onValueChange = { user = it },
                        label = { Text(stringResource(TDMR.strings.cloud_webdav_user)) },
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
                    OutlinedTextField(
                        value = address,
                        onValueChange = { address = it },
                        label = { Text(stringResource(TDMR.strings.cloud_webdav_address)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    problem?.let { Text(text = it, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !isSigningIn && address.isNotBlank() && user.isNotBlank() && password.isNotEmpty(),
                    onClick = {
                        isSigningIn = true
                        problem = null
                        scope.launch {
                            try {
                                val login = withIOContext {
                                    WebDavFiles(address.trim(), user.trim(), password).also { it.list() }
                                }
                                preferences.address.set(address.trim())
                                preferences.user.set(user.trim())
                                preferences.password.set(password)
                                files = login
                                onSignedIn("${user.trim()} · ${address.trim().substringAfter("://")}")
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

    private companion object {
        const val HELP_URL = "https://github.com/Ashar117/yomeru#account-and-sync"
    }
}
