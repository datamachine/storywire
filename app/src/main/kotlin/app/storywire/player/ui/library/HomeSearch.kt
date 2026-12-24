package app.storywire.player.ui.library

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.storywire.player.catalog.ListeningBook
import app.storywire.player.catalog.homeSearch
import app.storywire.player.di.AppContainer
import app.storywire.player.ui.components.CoverImage
import app.storywire.player.ui.remote.RemoteLibraryViewModel
import app.storywire.player.ui.remote.rememberBookOpener
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun HomeSearchField(query: String, onChange: (String) -> Unit) {
    val focus = LocalFocusManager.current
    BackHandler(enabled = query.isNotEmpty()) {
        focus.clearFocus()
        onChange("")
    }
    LibrarySearchField(
        query, onChange, "Search books, authors, or series",
        modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 4.dp),
        clearLabel = "Clear library search",
    )
}

@Composable
internal fun LibrarySearchField(
    query: String,
    onChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    clearLabel: String = "Clear search",
) {
    val focus = LocalFocusManager.current
    fun clear() {
        focus.clearFocus()
        onChange("")
    }
    TextField(
        value = query,
        onValueChange = onChange,
        modifier = modifier.fillMaxWidth(),
        singleLine = true,
        shape = MaterialTheme.shapes.medium,
        colors = TextFieldDefaults.colors(
            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
        ),
        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
        placeholder = { Text(placeholder, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        trailingIcon = if (query.isNotEmpty()) {
            { IconButton(onClick = ::clear) { Icon(Icons.Filled.Clear, clearLabel) } }
        } else null,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
    )
}

@Composable
internal fun HomeSearchResults(
    container: AppContainer,
    query: String,
    onOpen: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val vm: RemoteLibraryViewModel = viewModel(factory = RemoteLibraryViewModel.factory)
    val catalog by vm.catalog.collectAsStateWithLifecycle()
    val books by container.listening.books.collectAsStateWithLifecycle()
    val openRemote = rememberBookOpener(vm, onOpen)
    val focus = LocalFocusManager.current
    key(query.trim()) {
        val matches by produceState<List<ListeningBook>?>(null, books) {
            val snapshot = books
            value = withContext(Dispatchers.Default) { homeSearch(snapshot, query) }
        }
        val results = matches
        LazyColumn(modifier.imePadding(), contentPadding = PaddingValues(vertical = 8.dp)) {
            if (results == null || (results.isEmpty() && (catalog.isLoading || catalog.isSyncing))) {
                item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            } else if (results.isEmpty()) {
                item { Text("No matches. Try another title or author.", Modifier.padding(20.dp)) }
            } else {
                items(results, key = { it.item.id }) { book ->
                    val id = book.item.id
                    val summary = book.summary
                    val cover = (book.device?.coverUri ?: catalog.coverUris[id])?.let(Uri::parse)
                    LaunchedEffect(id) {
                        if (summary != null && cover == null) {
                            kotlinx.coroutines.delay(180L)
                            vm.loadCover(summary)
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable {
                            focus.clearFocus()
                            if (summary == null) onOpen(id) else openRemote(summary)
                        }.padding(horizontal = 16.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CoverImage(cover, book.item.title, Modifier.size(64.dp))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(book.item.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            book.author?.let {
                                Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            val source = if (book.state?.downloaded == true) "Downloaded" else book.remote?.libraryName
                            val info = listOfNotNull(book.series, source).joinToString(" · ")
                            if (info.isNotBlank()) Text(info, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
                        }
                    }
                }
            }
        }
    }
}
