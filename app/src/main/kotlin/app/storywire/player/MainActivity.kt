package app.storywire.player

import android.content.Intent
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.storywire.player.ui.navigation.StorywireApp
import app.storywire.player.ui.theme.StorywireTheme
import app.storywire.data.local.ThemeMode

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) playSearch(intent)

        val container = (application as StorywireApplication).container

        setContent {
            val themeMode by container.preferencesStore.theme
                .collectAsStateWithLifecycle(initialValue = ThemeMode.SYSTEM)
            val darkTheme = when (themeMode) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            // Keep system-bar icon contrast in sync with the app theme (the one-time
            // enableEdgeToEdge() call follows the *system* theme, not this in-app override).
            val view = LocalView.current
            SideEffect {
                val window = (view.context as? android.app.Activity)?.window ?: return@SideEffect
                WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = !darkTheme
                WindowCompat.getInsetsController(window, view).isAppearanceLightNavigationBars = !darkTheme
            }
            StorywireTheme(darkTheme = darkTheme) {
                StorywireApp(container = container)
            }
        }
    }


    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        playSearch(intent)
    }

    private fun playSearch(intent: Intent) {
        if (intent.action != "android.media.action.MEDIA_PLAY_FROM_SEARCH") return
        val app = application as StorywireApplication
        val query = intent.getStringExtra(android.app.SearchManager.QUERY)?.trim().orEmpty()
        lifecycleScope.launch {
            runCatching {
                app.container.restoreLastBook()
                if (query.isEmpty()) {
                    app.container.playbackController.play()
                } else {
                    val rows = app.container.listening.snapshots.first()
                    val match = rows.singleOrNull { it.item.title.equals(query, ignoreCase = true) }
                        ?: rows.singleOrNull { it.contains(query) } ?: return@launch
                    app.carSelection(match.item.id)?.let { app.container.playBook(it.book) }
                }
            }
        }
    }
}
