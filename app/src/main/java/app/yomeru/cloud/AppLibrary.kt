package app.yomeru.cloud

import android.content.Context
import android.net.Uri
import eu.kanade.tachiyomi.data.backup.BackupNotifier
import eu.kanade.tachiyomi.data.backup.BackupProtoMigration
import eu.kanade.tachiyomi.data.backup.BackupProtoReader
import eu.kanade.tachiyomi.data.backup.create.BackupCreator
import eu.kanade.tachiyomi.data.backup.create.BackupOptions
import eu.kanade.tachiyomi.data.backup.create.creators.CategoriesBackupCreator
import eu.kanade.tachiyomi.data.backup.create.creators.MangaBackupCreator
import eu.kanade.tachiyomi.data.backup.models.BackupCategory
import eu.kanade.tachiyomi.data.backup.models.BackupExtensionStore
import eu.kanade.tachiyomi.data.backup.models.BackupManga
import eu.kanade.tachiyomi.data.backup.restore.BackupRestorer
import eu.kanade.tachiyomi.data.backup.restore.RestoreOptions
import eu.kanade.tachiyomi.data.backup.restore.restorers.CategoriesRestorer
import eu.kanade.tachiyomi.data.backup.restore.restorers.ExtensionStoreRestorer
import eu.kanade.tachiyomi.data.backup.restore.restorers.MangaRestorer
import eu.kanade.tachiyomi.data.download.DownloadManager
import eu.kanade.tachiyomi.ui.reader.quote.quoteManager
import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoBuf
import kotlinx.serialization.protobuf.ProtoNumber
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.category.interactor.DeleteCategory
import tachiyomi.domain.category.model.Category
import tachiyomi.domain.category.repository.CategoryRepository
import tachiyomi.domain.manga.interactor.GetLibraryManga
import tachiyomi.domain.manga.interactor.GetMangaByUrlAndSourceId
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.repository.MangaRepository
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.domain.translation.repository.TranslatedChapterRepository
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File
import java.nio.ByteBuffer
import java.security.MessageDigest

/** The library of this app. Its files are ordinary full backups, which can also be restored by hand. */
class AppLibrary(private val context: Context) : Library {

    private val parser: ProtoBuf = Injekt.get()
    private val mangaRepository: MangaRepository = Injekt.get()
    private val categoryRepository: CategoryRepository = Injekt.get()
    private val getMangaByUrlAndSourceId: GetMangaByUrlAndSourceId = Injekt.get()

    /** The part of an entry that says which one it is. */
    @Serializable
    private data class Key(@ProtoNumber(1) val source: Long, @ProtoNumber(2) val url: String)

    private class Contents {
        val hashes = linkedMapOf<Key, Long>()
        val sizes = mutableMapOf<Key, Int>()
        val categories = mutableListOf<BackupCategory>()
        val stores = mutableListOf<BackupExtensionStore>()
    }

    override suspend fun isEmpty() = mangaRepository.getFavoritesCount() == 0L

    override suspend fun write(file: File) {
        // It only writes to a file that exists.
        file.writeBytes(ByteArray(0))
        BackupCreator(context, isAutoBackup = false).backup(Uri.fromFile(file), BackupOptions(privateSettings = true))
    }

    override suspend fun fingerprint(file: File): String {
        // A sum, because the settings come in any order.
        var sum = 0L
        read(file) { number, data -> sum += hash(data) * number }
        return sum.toString()
    }

    override suspend fun restore(file: File) {
        BackupRestorer(context, BackupNotifier(context), isSync = true).restore(Uri.fromFile(file), RestoreOptions())
    }

    override suspend fun merge(base: File?, theirs: File) {
        val old = base?.let { scan(it) } ?: Contents()
        val new = scan(theirs)
        val own = CategoriesBackupCreator()()

        CategoriesRestorer()(new.categories.filter { category -> old.categories.none { it.key == category.key } })
        new.stores.filter { store -> old.stores.none { it.indexUrl == store.indexUrl } }
            .forEach { ExtensionStoreRestorer()(it) }

        // Every file has its own numbers for the categories.
        val numbers = (old.categories + new.categories + own).map { it.key }.distinct()
        val categories = numbers.mapIndexed { number, (name, type) ->
            BackupCategory(name = name, order = number.toLong(), contentType = type)
        }
        fun BackupManga.renumber(from: List<BackupCategory>) = apply {
            this.categories = this.categories.mapNotNull { order ->
                from.find { it.order == order }?.let { numbers.indexOf(it.key).toLong() }
            }
        }

        // An entry only has the numbers of its categories. If one of them means something else now, all can be different.
        fun Contents.numbers() = categories.map { it.order to it.key }.toSet()
        val isRenumbered = (old.numbers() - new.numbers()).isNotEmpty()
        val changed = new.hashes.filter { (key, hash) -> isRenumbered || old.hashes[key] != hash }.keys +
            (old.hashes.keys - new.hashes.keys)
        val mangaRestorer = MangaRestorer()
        // By size, because one entry can have more chapters than a hundred others.
        var size = 0
        changed.groupBy { key ->
            size += maxOf(old.sizes[key] ?: 0, new.sizes[key] ?: 0)
            size / MAX_IN_MEMORY
        }.values.forEach { chunk ->
            val keys = chunk.toSet()
            val entries = keys.mapNotNull { getMangaByUrlAndSourceId.await(it.url, it.source) }
            val here = MangaBackupCreator()(entries, BackupOptions())
                .associate { Key(it.source, it.url) to it.renumber(own) }
            val before = base?.let { entries(it, keys) }.orEmpty().onEach { it.value.renumber(old.categories) }
            val after = entries(theirs, keys).onEach { it.value.renumber(new.categories) }
            keys.forEach { key ->
                val merged = mergeEntry(before[key], here[key], after[key]) ?: return@forEach
                entries.find { it.url == key.url && it.source == key.source }
                    ?.takeIf { it.title != merged.title }
                    ?.let { moveFiles(it, merged.title) }
                mangaRestorer.restore(merged, categories, isMerged = true)
            }
        }

        mergeCategories(old.categories, own, new.categories)
        Injekt.get<GetLibraryManga>().refreshForced()
    }

    private suspend fun mergeCategories(
        old: List<BackupCategory>,
        own: List<BackupCategory>,
        new: List<BackupCategory>,
    ) {
        val before = old.associateBy { it.key }
        val after = new.associateBy { it.key }
        userCategories().forEach { category ->
            val was = before[category.key] ?: return@forEach
            val flags = after[category.key]?.flags
            if (flags != null) {
                pick(was.flags, category.flags, flags).takeIf { it != category.flags }
                    ?.let { categoryRepository.updateFlags(category.id, it) }
            } else if (mangaRepository.getFavoriteIdsForCategory(category.id).isEmpty()) {
                // Deleted there. With a book in it that was added here since, it stays.
                Injekt.get<DeleteCategory>().await(category.id)
            }
        }
        if (own.map { it.key } == old.map { it.key } && new.map { it.key } != old.map { it.key }) {
            val order = userCategories().sortedBy { category ->
                new.indexOfFirst { it.key == category.key }.takeIf { it >= 0 } ?: Int.MAX_VALUE
            }
            categoryRepository.updateAllOrders(order.map { it.id })
        }
    }

    private suspend fun userCategories() = categoryRepository.getAll().filterNot(Category::isSystemCategory)

    /** Downloads, highlights and translations are stored under the title. */
    private suspend fun moveFiles(manga: Manga, title: String) {
        val source = Injekt.get<SourceManager>().getOrStub(manga.source).toString()
        try {
            Injekt.get<DownloadManager>().renameManga(manga, title)
            context.quoteManager.renameNovel(source, manga.title, title)
            Injekt.get<TranslatedChapterRepository>().renameNovel(source, manga.title, title)
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e) { "Couldn't move the files of a renamed entry" }
        }
    }

    private suspend fun read(file: File, onField: suspend (number: Int, data: ByteArray) -> Unit) =
        BackupProtoReader(context).read(Uri.fromFile(file), onField)

    private suspend fun scan(file: File) = Contents().apply {
        read(file) { number, data ->
            when (number) {
                ENTRY -> key(data).let {
                    hashes[it] = hash(data)
                    sizes[it] = data.size
                }
                CATEGORY -> categories += parser.decodeFromByteArray(BackupCategory.serializer(), data)
                STORE -> stores += parser.decodeFromByteArray(BackupExtensionStore.serializer(), data)
            }
        }
        categories.sortBy { it.order }
    }

    private suspend fun entries(file: File, keys: Set<Key>): Map<Key, BackupManga> = buildMap {
        read(file) { number, data ->
            if (number != ENTRY) return@read
            val key = key(data)
            if (key in keys) {
                val entry = parser.decodeFromByteArray(
                    BackupManga.serializer(),
                    BackupProtoMigration.migrateManga(data),
                )
                // One bad entry must not stop the sync of all others.
                if (MangaRestorer.isSafe(entry)) put(key, entry)
            }
        }
    }

    private fun key(data: ByteArray) = parser.decodeFromByteArray(Key.serializer(), data)

    private fun hash(data: ByteArray) = ByteBuffer.wrap(MessageDigest.getInstance("SHA-256").digest(data)).long

    private val BackupCategory.key get() = name to contentType
    private val Category.key get() = name to contentType

    private companion object {
        // Field numbers in the backup format
        const val ENTRY = 1
        const val CATEGORY = 2
        const val STORE = 106

        /** In bytes of the file. In memory they need about ten times as much. */
        const val MAX_IN_MEMORY = 4_000_000
    }
}
