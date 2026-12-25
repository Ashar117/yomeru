package tachiyomi.core.common.storage

import android.content.Context
import androidx.core.net.toUri
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.i18n.MR
import java.io.File

class AndroidStorageFolderProvider(
    private val context: Context,
) : FolderProvider {

    /** Yomeru's own folder. It needs no permission and no question, but Android deletes it together with the app. */
    override fun directory(): File {
        return File(context.getExternalFilesDir(null) ?: context.filesDir, context.stringResource(MR.strings.app_name))
            .apply { mkdirs() }
    }

    override fun path(): String {
        return directory().toUri().toString()
    }
}
