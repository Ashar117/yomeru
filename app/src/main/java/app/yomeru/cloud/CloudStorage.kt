package app.yomeru.cloud

import androidx.compose.runtime.Composable
import com.hippo.unifile.UniFile
import dev.icerock.moko.resources.StringResource
import java.io.IOException
import java.io.OutputStream

/**
 * A file in the cloud. [path] starts in Yomeru's own folder, [id] is whatever the storage finds the file by, and
 * [modified] is the time the cloud got it, never a phone's time.
 */
data class CloudFile(val path: String, val size: Long, val modified: Long, val id: String = path)

/**
 * Where an account keeps its library.
 *
 * To add another kind of account, implement this and put it into [CloudAccount.storages]. Everything else, from the
 * sync to the settings screen, only knows this interface.
 *
 * The functions that talk to the cloud throw an [IOException] with a message the user can read.
 */
interface CloudStorage {

    /** Remembers the choice in the settings, so it must stay the same. */
    val id: String

    /** How the user signs in, like "I have an account". */
    val title: StringResource

    /** What the user needs for it. */
    val summary: StringResource

    /** What somebody without an account gets here, or null if signing in is the same as signing up. */
    val signUp: StringResource? get() = null

    /**
     * Asks the user for whatever is needed, and shows what goes wrong. With [isNew] the user has no account yet. This
     * runs on the main thread, where Android lets nobody talk to the cloud.
     */
    @Composable
    fun SignIn(isNew: Boolean, onSignedIn: (account: String) -> Unit, onDismiss: () -> Unit)

    suspend fun list(): List<CloudFile>

    /** [old] is what the cloud has under this path so far. The new file appears only when it is complete. */
    suspend fun upload(path: String, content: UniFile, old: CloudFile? = null)

    suspend fun download(file: CloudFile, to: OutputStream)

    suspend fun delete(file: CloudFile)

    /** Forgets what is still in memory. [CloudAccount] takes care of the settings. */
    suspend fun signOut() = Unit
}

/** The account doesn't let Yomeru in any more. Only the user can change that. */
class SignInNeededException(message: String) : IOException(message)

/** The cloud doesn't let anybody into this account for a while, not even with the right password. */
class TooManyTriesException(message: String) : IOException(message)
