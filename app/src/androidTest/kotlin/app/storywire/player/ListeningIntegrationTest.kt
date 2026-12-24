package app.storywire.player

import android.content.ComponentName
import android.media.browse.MediaBrowser
import androidx.test.platform.app.InstrumentationRegistry
import app.storywire.player.backup.ListeningBackup
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ListeningIntegrationTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val targetApp = instrumentation.targetContext.applicationContext as StorywireApplication

    @Test
    fun fullBackupCanBePreviewedAndCancelled() = runBlocking {
        val backup = ListeningBackup(targetApp.container)
        val out = ByteArrayOutputStream()
        backup.write(out)
        val stage = backup.stage(out.toByteArray().inputStream())
        assertNotNull(backup.preview)
        assertNotNull(backup.stagedDocument(stage.id))
        backup.discard(stage.id)
        assertEquals(null, backup.preview)
    }

    @Test
    fun fullRestoreHonorsSettingsChoiceAndRestoresPerBookSpeed() = runBlocking {
        val fixture = InstrumentationRegistry.getArguments().getString("fixtureTitle") ?: return@runBlocking
        val book = targetApp.container.libraryRepository.observeBooks().first().single { it.title == fixture }
        val prefs = targetApp.container.preferencesStore.books
        val old = prefs.speedOverride(book.id)
        val library = targetApp.container.listening
        val original = library.settings.value
        val profile = app.storywire.player.catalog.BookProfile(
            tags = listOf("reviewed"), number = 1.5, editionGroup = "Test",
            audio = app.storywire.model.ListeningAudio(mono = true),
            notes = listOf(app.storywire.player.catalog.StoryNote("note", "Hero", "A visitor", 1000L)),
        )
        try {
            val backup = ListeningBackup(targetApp.container)
            val out = ByteArrayOutputStream()
            prefs.setSpeed(book.id, 1.25f)
            library.update { it.copy(profiles = it.profiles + (book.id to profile)) }
            backup.write(out)
            prefs.setSpeed(book.id, 1.75f)
            library.update { original }
            for (useSettings in listOf(false, true)) {
                val stage = backup.stage(out.toByteArray().inputStream())
                assertTrue(requireNotNull(backup.preview).matched > 0)
                backup.restoreSettings = useSettings
                assertEquals(0L, backup.commit(stage.id).conflicting)
                assertEquals(if (useSettings) 1.25f else 1.75f, prefs.speedOverride(book.id))
                assertEquals(if (useSettings) profile else profile.copy(audio = null), library.settings.value.profiles[book.id])
            }
        } finally {
            prefs.setSpeed(book.id, old)
            library.update { original }
        }
    }

    @Test
    fun widgetLayoutInflatesInRemoteViews() {
        instrumentation.runOnMainSync {
            val views = android.widget.RemoteViews(targetApp.packageName, R.layout.listening_widget)
            val layout = views.apply(targetApp, android.widget.FrameLayout(targetApp))
            assertNotNull(layout.findViewById<android.view.View>(R.id.toggle))
        }
    }

    @Test
    fun platformBrowserCanOpenLibrary() {
        val done = CountDownLatch(1)
        var ids = emptyList<String?>()
        lateinit var browser: MediaBrowser
        instrumentation.runOnMainSync {
            browser = MediaBrowser(targetApp, ComponentName(targetApp, "app.storywire.playback.PlaybackService"),
                object : MediaBrowser.ConnectionCallback() {
                    override fun onConnected() {
                        browser.subscribe(browser.root, object : MediaBrowser.SubscriptionCallback() {
                            override fun onChildrenLoaded(parentId: String, children: MutableList<MediaBrowser.MediaItem>) {
                                ids = children.map { it.mediaId }
                                done.countDown()
                            }
                        })
                    }

                    override fun onConnectionFailed() = done.countDown()
                }, null)
            browser.connect()
        }
        try {
            assertTrue(done.await(10, TimeUnit.SECONDS))
            assertEquals(listOf("continue", "offline", "queue", "favorites", "recent", "authors", "series"), ids)
            val fixture = InstrumentationRegistry.getArguments().getString("fixtureTitle")
            if (fixture != null) {
                val book = runBlocking {
                    targetApp.container.libraryRepository.observeBooks().first().single { it.title == fixture }
                }
                val controller = android.media.session.MediaController(targetApp, browser.sessionToken)
                controller.transportControls.playFromMediaId("book/${book.id}", null)
                val timeout = System.currentTimeMillis() + 10_000
                while (System.currentTimeMillis() < timeout &&
                    controller.playbackState?.state != android.media.session.PlaybackState.STATE_PLAYING
                ) Thread.sleep(100L)
                try {
                    assertEquals(android.media.session.PlaybackState.STATE_PLAYING, controller.playbackState?.state)
                    assertEquals(book.title, controller.metadata?.getString(android.media.MediaMetadata.METADATA_KEY_ALBUM))
                } finally {
                    controller.transportControls.pause()
                }
            }
        } finally {
            instrumentation.runOnMainSync { browser.disconnect() }
        }
    }
}
