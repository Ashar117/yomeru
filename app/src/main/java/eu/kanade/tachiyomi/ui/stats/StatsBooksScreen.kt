package eu.kanade.tachiyomi.ui.stats

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.components.relativeDateText
import eu.kanade.presentation.more.stats.components.StatsBookItem
import eu.kanade.presentation.more.stats.components.readingTimeText
import eu.kanade.presentation.more.stats.titleRes
import eu.kanade.presentation.util.Screen
import eu.kanade.tachiyomi.ui.manga.MangaScreen
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import tachiyomi.domain.history.model.BookProgress
import tachiyomi.domain.history.model.BookState
import tachiyomi.domain.history.repository.HistoryRepository
import tachiyomi.i18n.novel.TDMR
import tachiyomi.presentation.core.components.FastScrollLazyColumn
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.pluralStringResource
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.EmptyScreen
import tachiyomi.presentation.core.screens.LoadingScreen
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

class StatsBooksScreen(private val bookState: BookState) : Screen() {

    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow

        val viewModel = viewModel<Model>(
            factory = Model.Factory,
            extras = CreationExtras {
                set(Model.STATE_KEY, bookState)
            },
        )
        val state by viewModel.books.collectAsState()

        Scaffold(
            topBar = { scrollBehavior ->
                AppBar(
                    title = stringResource(bookState.titleRes),
                    navigateUp = navigator::pop,
                    scrollBehavior = scrollBehavior,
                )
            },
        ) { contentPadding ->
            val books = state
            if (books == null) {
                LoadingScreen()
                return@Scaffold
            }
            if (books.isEmpty()) {
                EmptyScreen(
                    stringRes = TDMR.strings.stats_no_books,
                    modifier = Modifier.padding(contentPadding),
                )
                return@Scaffold
            }

            FastScrollLazyColumn(contentPadding = contentPadding) {
                items(books, key = { it.coverData.mangaId }) { book ->
                    StatsBookItem(
                        book = book,
                        details = details(book),
                        onClick = { navigator.push(MangaScreen(book.coverData.mangaId)) },
                        contentPadding = PaddingValues(
                            horizontal = MaterialTheme.padding.medium,
                            vertical = MaterialTheme.padding.small,
                        ),
                    )
                }
            }
        }
    }

    @Composable
    private fun details(book: BookProgress): String {
        val chapters = pluralStringResource(
            TDMR.plurals.stats_chapters,
            book.totalChapters.toInt(),
            book.readChapters,
            book.totalChapters,
        )
        return buildString {
            append(chapters)
            if (book.timeRead > 0) append(" • ", readingTimeText(book.timeRead))
            if (book.lastRead > 0) {
                append("\n", stringResource(TDMR.strings.stats_last_read, relativeDateText(book.lastRead)))
            }
        }
    }

    class Model(
        bookState: BookState,
        historyRepository: HistoryRepository = Injekt.get(),
    ) : ViewModel() {

        val books = historyRepository.getBooks(bookState)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(), null)

        companion object {
            val STATE_KEY = CreationExtras.Key<BookState>()

            val Factory = viewModelFactory {
                initializer {
                    Model(bookState = get(STATE_KEY)!!)
                }
            }
        }
    }
}
