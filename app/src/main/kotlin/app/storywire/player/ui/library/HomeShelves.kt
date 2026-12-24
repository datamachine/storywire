package app.storywire.player.ui.library

import androidx.compose.runtime.getValue
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.storywire.player.ui.components.CoverImage
import app.storywire.player.ui.remote.RemoteLibraryViewModel
import app.storywire.player.ui.remote.rememberBookOpener
import app.storywire.player.di.AppContainer
import app.storywire.player.catalog.BookView
import app.storywire.player.catalog.ListeningBook
import app.storywire.player.catalog.shelfBooks

@Composable
internal fun HomeShelves(
    container: AppContainer,
    onSeeAll: (BookView) -> Unit,
    onOpen: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val vm: RemoteLibraryViewModel = viewModel(factory = RemoteLibraryViewModel.factory)
    val catalog by vm.catalog.collectAsStateWithLifecycle()
    val openBook = rememberBookOpener(vm, onOpen)
    val titles by container.listening.books.collectAsStateWithLifecycle()
    val rows by androidx.compose.runtime.produceState<List<Pair<BookView, List<ListeningBook>>>>(emptyList(), titles) {
        val snapshot = titles
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            listOf(BookView.NEXT, BookView.ADDED, BookView.RELEASED, BookView.LATER, BookView.MORE, BookView.REDISCOVER)
                .map { it to shelfBooks(snapshot, it).take(12) }
        }
    }

    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (rows.all { it.second.isEmpty() }) {
            if (catalog.isSyncing || catalog.isLoading) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            } else {
                if (titles.isEmpty()) TextButton(onClick = vm::refresh) { Text("Refresh books") }
            }
        }
        for ((shelf, books) in rows) {
            if (books.isEmpty()) continue
            key(shelf) {
                CoverRow(
                    shelf = shelf,
                    books = books,
                    covers = catalog.coverUris,
                    onSeeAll = { onSeeAll(shelf) },
                    loadCover = { it.summary?.let(vm::loadCover) },
                    onSelect = { it.summary?.let(openBook) ?: onOpen(it.item.id) },
                )
            }
        }
    }

}

@Composable
private fun CoverRow(
    shelf: BookView,
    books: List<ListeningBook>,
    covers: Map<String, String>,
    onSeeAll: () -> Unit,
    loadCover: (ListeningBook) -> Unit,
    onSelect: (ListeningBook) -> Unit,
) {
    Column {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(shelf.label, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            TextButton(onClick = onSeeAll) { Text("See all") }
        }
        if (shelf == BookView.NEXT && books.size == 1) {
            val book = books.single()
            val id = book.item.id
            LaunchedEffect(id) { loadCover(book) }
            Row(
                Modifier.fillMaxWidth().clickable { onSelect(book) },
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CoverImage((book.device?.coverUri ?: covers[id])?.let(Uri::parse), book.item.title, Modifier.width(108.dp).aspectRatio(1f))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("${book.series} · Book ${book.position.toString().removeSuffix(".0")}",
                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    Text(book.item.title, style = MaterialTheme.typography.titleMedium)
                    book.author?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                }
            }
            return@Column
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            // Leave the next book partially visible to suggest swiping.
            val width = ((maxWidth - 24.dp) / 2.5f).coerceIn(108.dp, 168.dp)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(books, key = { it.item.id }) { book ->
                    val id = book.item.id
                    LaunchedEffect(id) { loadCover(book) }
                    Column(Modifier.width(width).clickable { onSelect(book) }) {
                        CoverImage((book.device?.coverUri ?: covers[id])?.let(Uri::parse), book.item.title, Modifier.fillMaxWidth().aspectRatio(1f))
                        Text(
                            book.item.title, Modifier.padding(top = 8.dp),
                            style = MaterialTheme.typography.titleSmall,
                            minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        )
                        if (shelf == BookView.NEXT) {
                            Text("${book.series} #${book.position.toString().removeSuffix(".0")}",
                                style = MaterialTheme.typography.labelSmall, maxLines = 2)
                        }
                        Text(
                            book.author.orEmpty(), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}
