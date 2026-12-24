package app.storywire.player.ui.navigation

import android.net.Uri
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import app.storywire.player.catalog.BookView
import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.LibraryBooks
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.ui.text.style.TextOverflow
import app.storywire.player.di.AppContainer
import app.storywire.player.ui.details.BookDetailsScreen
import app.storywire.player.ui.library.LibraryScreen
import app.storywire.player.ui.player.MiniPlayer
import app.storywire.player.ui.player.PlayerScreen
import app.storywire.player.ui.remote.RemoteLibraryScreen
import app.storywire.player.ui.downloads.DownloadsScreen
import app.storywire.player.ui.records.BookmarksScreen
import app.storywire.player.ui.records.ArchiveScreen
import app.storywire.player.ui.records.HistoryScreen
import app.storywire.player.ui.records.RecordLinkScreen
import app.storywire.player.ui.records.RetainedRecordsScreen
import app.storywire.player.ui.settings.SettingsScreen
import app.storywire.player.ui.connection.RemoteSourcesScreen

object Routes {
    const val LIBRARY = "library"
    const val BOOK_DETAILS = "book/{bookId}"
    const val BOOKMARKS = "book/{bookId}/bookmarks"
    const val HISTORY = "book/{bookId}/history"
    const val RECORD_BOOKMARKS = "record/{recordBookId}/bookmarks"
    const val RECORD_HISTORY = "record/{recordBookId}/history"
    const val RETAINED_RECORDS = "retained-records"
    const val ARCHIVE = "archive?recordBookId={recordBookId}"
    const val RECORD_LINK = "record/{recordBookId}/link"
    const val PLAYER = "player"
    const val SETTINGS = "settings"
    const val REMOTE_LIBRARY = "remote-library"
    const val GROUP_QUERY = "?group={group}"
    fun libraryRoute(shelf: BookView?): String {
        if (shelf == null) return REMOTE_LIBRARY
        val route = "$REMOTE_LIBRARY/${shelf.name}"
        return if (shelf == BookView.AUTHORS || shelf == BookView.SERIES) route + GROUP_QUERY else route
    }

    fun group(view: BookView, name: String) = "$REMOTE_LIBRARY/${view.name}?group=${Uri.encode(name)}"
    val later = "$REMOTE_LIBRARY/LATER"
    val activity = "$REMOTE_LIBRARY/HISTORY"
    const val DOWNLOADS = "downloads"
    const val PLEX_SETUP = "plex-setup"
    const val REMOTE_SOURCES = "remote-sources"
    const val DOWNLOAD_SIGN_IN = "$REMOTE_SOURCES/sign-in/{connectionId}"
    fun downloadSignIn(id: String) = "$REMOTE_SOURCES/sign-in/${Uri.encode(id)}"

    fun bookDetails(id: String) = "book/$id"
    fun bookmarks(catalogBookId: String) = "book/$catalogBookId/bookmarks"
    fun history(catalogBookId: String) = "book/$catalogBookId/history"
    fun recordBookmarks(recordBookId: String) = "record/$recordBookId/bookmarks"
    fun recordHistory(recordBookId: String) = "record/$recordBookId/history"
    fun archive(recordBookId: String? = null) = recordBookId?.let { "archive?recordBookId=$it" } ?: "archive"
    fun recordLink(recordBookId: String) = "record/$recordBookId/link"
}

@Composable
fun StorywireApp(container: AppContainer) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route

    LaunchedEffect(Unit) {
        container.restoreLastBook()
    }

    Scaffold(
        bottomBar = {
            if (currentRoute != Routes.PLAYER) {
                Column {
                    MiniPlayer(
                        container = container,
                        onOpen = { navController.navigate(Routes.PLAYER) },
                    )
                    NavigationBar {
                        val tabs = listOf(
                            Triple(Routes.LIBRARY, "Home", Icons.Filled.Home),
                            Triple(Routes.REMOTE_LIBRARY, "Library", Icons.AutoMirrored.Filled.LibraryBooks),
                            Triple(Routes.later, "Listen Later", Icons.Filled.Bookmark),
                            Triple(Routes.DOWNLOADS, "Downloads", Icons.Filled.Download),
                            Triple(Routes.activity, "History", Icons.Filled.History),
                        )
                        for ((route, label, icon) in tabs) {
                            NavigationBarItem(
                                selected = route == currentRoute ||
                                    (route == Routes.REMOTE_LIBRARY && currentRoute?.endsWith(Routes.GROUP_QUERY) == true),
                                icon = { Icon(icon, null) },
                                label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall) },
                                onClick = {
                                    if (route != currentRoute) navController.navigate(route) {
                                        popUpTo(Routes.LIBRARY) { saveState = tabs.any { it.first == currentRoute } }
                                        launchSingleTop = true
                                        restoreState = route != Routes.LIBRARY
                                    }
                                },
                            )
                        }
                    }
                }
            }
        },
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = Routes.LIBRARY,
            modifier = Modifier
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding),
        ) {
            composable(Routes.LIBRARY) {
                    LibraryScreen(
                        container = container,
                        onBookClick = { id -> navController.navigate(Routes.bookDetails(id)) },
                        onSettingsClick = { navController.navigate(Routes.SETTINGS) },
                        onHistory = { navController.navigate(Routes.history(it)) },
                        onOpenPlayer = { navController.navigate(Routes.PLAYER) { launchSingleTop = true } },
                        onPlexClick = { navController.navigate(Routes.PLEX_SETUP) },
                        onRecent = { navController.navigate("${Routes.REMOTE_LIBRARY}/${it.name}") },
                        onRemoteSourcesClick = { navController.navigate(Routes.REMOTE_SOURCES) },
                        onRemoteLibraryClick = { navController.navigate(Routes.REMOTE_LIBRARY) },
                        onDownloadsClick = { navController.navigate(Routes.DOWNLOADS) },
                    )
            }
            composable(Routes.BOOK_DETAILS) { entry ->
                val bookId = entry.arguments?.getString("bookId").orEmpty()
                BookDetailsScreen(
                    container = container,
                    bookId = bookId,
                    onLibraryGroup = { view, name -> navController.navigate(Routes.group(view, name)) },
                    onBack = { navController.popBackStack() },
                    onPlay = {
                        if (navController.previousBackStackEntry?.destination?.route == Routes.PLAYER) {
                            navController.popBackStack()
                        } else {
                            navController.navigate(Routes.PLAYER)
                        }
                    },
                    onBookmarks = { navController.navigate(Routes.bookmarks(bookId)) },
                    onHistory = { navController.navigate(Routes.history(bookId)) },
                    onDownloadSignIn = { navController.navigate(Routes.downloadSignIn(it)) },
                )
            }
            composable(Routes.BOOKMARKS) { entry ->
                val bookId = entry.arguments?.getString("bookId").orEmpty()
                BookmarksScreen(
                    container = container,
                    catalogBookId = bookId,
                    onBack = { navController.popBackStack() },
                    onOpenPlayer = { navController.navigate(Routes.PLAYER) },
                    onOpenRecord = { id -> navController.navigate(Routes.recordBookmarks(id)) },
                )
            }
            composable(Routes.RECORD_BOOKMARKS) { entry ->
                val recordBookId = entry.arguments?.getString("recordBookId").orEmpty()
                BookmarksScreen(
                    container = container,
                    recordBookId = recordBookId,
                    onBack = { navController.popBackStack() },
                    onOpenPlayer = { navController.navigate(Routes.PLAYER) },
                )
            }
            composable(Routes.HISTORY) { entry ->
                val bookId = entry.arguments?.getString("bookId").orEmpty()
                HistoryScreen(
                    container = container,
                    catalogBookId = bookId,
                    onBack = { navController.popBackStack() },
                    onOpenPlayer = { navController.navigate(Routes.PLAYER) },
                    onRelinkRecord = { id -> navController.navigate(Routes.recordLink(id)) },
                )
            }
            composable(Routes.RECORD_HISTORY) { entry ->
                val recordBookId = entry.arguments?.getString("recordBookId").orEmpty()
                HistoryScreen(
                    container = container,
                    recordBookId = recordBookId,
                    onBack = { navController.popBackStack() },
                    onOpenPlayer = { navController.navigate(Routes.PLAYER) },
                    onRelinkRecord = { id -> navController.navigate(Routes.recordLink(id)) },
                )
            }
            composable(Routes.PLAYER) {
                PlayerScreen(
                    onBookDetails = { id -> navController.navigate(Routes.bookDetails(id)) },
                    onLibrary = {
                        if (!navController.popBackStack(Routes.REMOTE_LIBRARY, inclusive = false)) {
                            navController.navigate(Routes.REMOTE_LIBRARY) { popUpTo(Routes.LIBRARY) }
                        }
                    },
                    container = container,
                    onBack = { navController.popBackStack() },
                    onOpenBookmarks = {
                        container.playbackController.currentBook.value?.id?.let { bookId ->
                            navController.navigate(Routes.bookmarks(bookId))
                        }
                    },
                    onOpenHistory = {
                        container.playbackController.currentBook.value?.id?.let { bookId ->
                            navController.navigate(Routes.history(bookId))
                        }
                    },
                )
            }
            composable(Routes.SETTINGS) {
                SettingsScreen(
                    container = container,
                    onBack = { navController.popBackStack() },
                    onOpenRecords = { navController.navigate(Routes.RETAINED_RECORDS) },
                    onExportRecords = { navController.navigate(Routes.archive()) },
                    onOpenDownloads = { navController.navigate(Routes.DOWNLOADS) },
                    onOpenRemoteLibrary = { navController.navigate(Routes.REMOTE_LIBRARY) },
                    onOpenRemoteSources = { navController.navigate(Routes.REMOTE_SOURCES) },
                )
            }
            composable(Routes.PLEX_SETUP) {
                RemoteSourcesScreen(
                    container = container,
                    onBack = { navController.popBackStack() },
                    onBrowseLibrary = { navController.navigate(Routes.REMOTE_LIBRARY) },
                    startPlex = true,
                )
            }
            composable(Routes.DOWNLOAD_SIGN_IN) { entry ->
                RemoteSourcesScreen(
                    container = container,
                    onBack = { navController.popBackStack() },
                    onBrowseLibrary = { navController.navigate(Routes.REMOTE_LIBRARY) },
                    signInConnectionId = entry.arguments?.getString("connectionId"),
                )
            }
            composable(Routes.REMOTE_SOURCES) {
                RemoteSourcesScreen(
                    container = container,
                    onBack = { navController.popBackStack() },
                    onBrowseLibrary = { navController.navigate(Routes.REMOTE_LIBRARY) },
                )
            }
            composable(Routes.RETAINED_RECORDS) {
                RetainedRecordsScreen(
                    container = container,
                    onBack = { navController.popBackStack() },
                    onOpenHistory = { id -> navController.navigate(Routes.recordHistory(id)) },
                    onOpenBookmarks = { id -> navController.navigate(Routes.recordBookmarks(id)) },
                    onOpenLink = { id -> navController.navigate(Routes.recordLink(id)) },
                    onOpenArchive = { id -> navController.navigate(Routes.archive(id)) },
                )
            }
            composable(Routes.ARCHIVE) { entry ->
                ArchiveScreen(
                    container = container,
                    recordBookId = entry.arguments?.getString("recordBookId"),
                    onBack = { navController.popBackStack() },
                    onOpenUnmatched = { navController.navigate(Routes.RETAINED_RECORDS) },
                )
            }
            composable(Routes.RECORD_LINK) { entry ->
                RecordLinkScreen(
                    container = container,
                    recordBookId = entry.arguments?.getString("recordBookId").orEmpty(),
                    onBack = { navController.popBackStack() },
                    onLinked = {
                        if (navController.previousBackStackEntry?.destination?.route == Routes.RECORD_HISTORY) {
                            navController.popBackStack(Routes.RECORD_HISTORY, inclusive = true)
                        } else {
                            navController.popBackStack()
                        }
                    },
                )
            }
            (listOf(null) + BookView.entries).forEach { shelf ->
                composable(Routes.libraryRoute(shelf)) { entry ->
                    RemoteLibraryScreen(
                        container = container,
                        initialShelf = shelf,
                        initialGroup = entry.arguments?.getString("group"),
                        onHistory = { navController.navigate(Routes.history(it)) },
                        onBack = { navController.popBackStack() },
                        onOpenSettings = { navController.navigate(Routes.SETTINGS) },
                        onOpenBook = { id -> navController.navigate(Routes.bookDetails(id)) },
                    )
                }
            }
            composable(Routes.DOWNLOADS) {
                DownloadsScreen(
                    container = container,
                    onBack = { navController.popBackStack() },
                    onBookClick = { id -> navController.navigate(Routes.bookDetails(id)) },
                    onDownloadSignIn = { navController.navigate(Routes.downloadSignIn(it)) },
                )
            }
        }
    }
}
