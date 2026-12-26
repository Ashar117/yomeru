package app.yomeru.pdf

import android.content.Context
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import app.yomeru.cloud.FolderEntry
import app.yomeru.cloud.files
import eu.kanade.domain.manga.interactor.BOOK_EXTENSION
import eu.kanade.domain.manga.interactor.ParseEpubPreview
import eu.kanade.tachiyomi.data.epub.EpubImportJob
import eu.kanade.tachiyomi.ui.library.novelsOf
import kotlinx.coroutines.sync.Mutex
import logcat.LogPriority
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.util.lang.launchIO
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.storage.service.StorageManager
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.IOException

/**
 * Books that somebody copies into the folder "import" get into the library the next time the app is opened. The files
 * stay where they are, because nobody said that they may be deleted.
 */
class ImportFolder(private val context: Context) : DefaultLifecycleObserver {

    private val tries = Tries(Injekt.get())
    private val lock = Mutex()

    override fun onStart(owner: LifecycleOwner) {
        owner.lifecycleScope.launchIO {
            if (!lock.tryLock()) return@launchIO
            try {
                importNew()
            } catch (e: IOException) {
                logcat(LogPriority.ERROR, e) { "Couldn't read the import folder" }
            } finally {
                lock.unlock()
            }
        }
    }

    private fun importNew() {
        if (EpubImportJob.progress.value != null) return
        val folder = Injekt.get<StorageManager>().getImportDirectory() ?: return
        val books = booksIn(mapOf("import" to folder).files())
        val new = tries.next(books.keys)
        if (new.isEmpty()) return
        val names = new.associateBy { books.getValue(it).file.uri }
        val parsed = names.map { (uri, name) ->
            tries.begin(listOf(name))
            ParseEpubPreview().parseSelected(context, listOf(uri)).also {
                if (it.files.isEmpty()) tries.done(listOf(name)) else tries.survived(name)
            }
        }
        fun namesOf(novel: EpubImportJob.Novel) = novel.files.mapNotNull { names[it.uri] }
        EpubImportJob.start(
            context,
            novelsOf(parsed.flatMap { it.files }),
            errors = parsed.flatMap { it.errors },
            onStart = { tries.begin(namesOf(it)) },
            onDone = { tries.done(namesOf(it)) },
        )
    }
}

/**
 * Remembers which books are done. Android may close the app in the middle of an import, so a book gets a second try. Not
 * a third, because it may be the book that crashes the app.
 */
internal class Tries(store: PreferenceStore) {

    private val known = store.getStringSet(Preference.appStateKey("import_folder_known"), emptySet())
    private val tried = store.getStringSet(Preference.appStateKey("import_folder_tried"), emptySet())

    /** Which of [books], and these are all that are there, need an import. */
    fun next(books: Set<String>): Set<String> {
        listOf(known, tried).forEach { it.set(it.get() intersect books) }
        return books - known.get()
    }

    /** The app opens them now. If it doesn't get to the end twice, that was it. */
    fun begin(books: Collection<String>) {
        known.set(known.get() + (books intersect tried.get()))
        tried.set(tried.get() + books)
    }

    fun survived(book: String) = tried.set(tried.get() - book)

    fun done(books: Collection<String>) = known.set(known.get() + books)
}

/** The later one makes the better book. */
private val FORMATS = listOf("pdf", "txt", "prc", "mobi", "azw", "azw3", "epub")

/**
 * By a name that changes with the file, so a book that was still being copied is taken again once it is complete. Calibre
 * keeps the same book in several formats next to each other, and one of them is enough.
 */
internal fun booksIn(files: Map<String, FolderEntry>): Map<String, FolderEntry> = files
    .filterKeys { it.endsWith(".epub", ignoreCase = true) || BOOK_EXTENSION.containsMatchIn(it) }
    .entries.groupBy { (path) -> path.substringBeforeLast('.') }.values
    .map { same -> same.maxBy { (path) -> FORMATS.indexOf(path.substringAfterLast('.').lowercase()) } }
    .associate { (path, file) -> "$path ${file.stamp.size} ${file.stamp.modified}" to file }
