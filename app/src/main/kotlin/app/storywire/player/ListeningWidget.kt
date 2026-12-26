package app.storywire.player

import android.app.PendingIntent
import app.storywire.playback.sectionTitle
import app.storywire.playback.hasChapterNavigation
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import app.storywire.player.di.AppContainer
import app.storywire.player.catalog.routine
import app.storywire.player.ui.formatSpeed
import app.storywire.player.ui.formatTime
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class WidgetControl(val text: String, val description: String)

internal fun listeningWidgetLabels(
    backMs: Long,
    forwardMs: Long,
    isPlaying: Boolean,
    timerMs: Long,
    favoriteMinutes: Int,
): List<WidgetControl> {
    val backSeconds = backMs / 1000
    val forwardSeconds = forwardMs / 1000
    return listOf(
        WidgetControl("−$backSeconds", "Skip back $backSeconds seconds"),
        WidgetControl(
            if (isPlaying) "Pause" else "Play",
            if (isPlaying) "Pause playback" else "Start playback",
        ),
        WidgetControl("+$forwardSeconds", "Skip forward $forwardSeconds seconds"),
        WidgetControl("Mark", "Add bookmark"),
        if (timerMs > 0) {
            WidgetControl(formatTime(timerMs), "Sleep timer ${formatTime(timerMs)} remaining")
        } else {
            WidgetControl("$favoriteMinutes min", "Start a $favoriteMinutes minute sleep timer")
        },
    )
}

class ListeningWidget : AppWidgetProvider() {
    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) =
        onUpdate(context, manager, intArrayOf(id))

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val container = (context.applicationContext as StorywireApplication).container
        container.applicationScope.launch { update(container) }
    }

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        if (action !in actions) return super.onReceive(context, intent)
        val pending = goAsync()
        val container = (context.applicationContext as StorywireApplication).container
        container.applicationScope.launch {
            try {
                container.restoreLastBook()
                val player = container.playbackController
                if (player.currentBookId() != intent.getStringExtra("book")) return@launch
                when (action) {
                    "toggle" -> player.playPause()
                    "back" -> player.skip(-container.activeTransport.value.backMs)
                    "forward" -> player.skip(container.activeTransport.value.forwardMs)
                    "mark" -> player.captureBookmark(UUID.randomUUID().toString())
                    "timer" -> if (container.sleepTimer.isActive) container.cancelSleepTimer()
                        else container.startSleepTimer(container.listening.settings.value.routine(player.currentBookId()).favoriteMinutes * 60_000L)
                }
            } catch (_: Exception) {
                android.util.Log.w("Storywire", "Widget action unavailable")
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        private val actions = listOf("back", "toggle", "forward", "mark", "timer")

        fun observe(container: AppContainer) {
            val player = container.playbackController
            container.applicationScope.launch {
                combine(player.currentBook, player.state, container.sleepTimer.remainingMs, container.activeTransport, container.listening.settings) {
                    book, state, timer, transport, settings ->
                    listOf(book?.id, state.isPlaying, state.playbackSpeed, state.wholeBookPositionMs / 5_000, (timer + 999) / 1000, transport, settings.routine(book?.id).favoriteMinutes)
                }.distinctUntilChanged().collect { update(container) }
            }
        }

        private suspend fun update(container: AppContainer) = withContext(Dispatchers.IO) {
            val context = container.appContext
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, ListeningWidget::class.java))
            if (ids.isEmpty()) return@withContext
            val player = container.playbackController
            val active = player.currentBook.value
            val book = active ?: container.libraryRepository.observeBooks().first()
                .filter { it.progress?.hasStarted == true && it.progress?.isComplete == false }
                .maxByOrNull { it.lastPlayedAtMs ?: 0L }
            val state = player.state.value
            val position = if (active != null) state.wholeBookPositionMs else book?.progress?.positionMs ?: 0L
            val duration = book?.totalDurationMs ?: 0L
            val chapter = book?.takeIf { it.hasChapterNavigation() }?.let {
                val part = if (active != null) state.currentPartIndex else it.progress?.partIndex ?: it.partIndexForPosition(position)
                it.sectionTitle(part, it.chapters.indexOfLast { marker -> marker.startMs <= position }.takeIf { index -> index >= 0 })
            }
            val speed = if (active != null) state.playbackSpeed else book?.let { container.bookSpeed(it.id) } ?: 1f
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), flags)
            val timer = container.sleepTimer.remainingMs.value
            val prefs = container.activeTransport.value
            val labels = listeningWidgetLabels(
                backMs = prefs.backMs,
                forwardMs = prefs.forwardMs,
                isPlaying = state.isPlaying,
                timerMs = timer,
                favoriteMinutes = container.listening.settings.value.routine(book?.id).favoriteMinutes,
            )
            val buttons = listOf(R.id.back, R.id.toggle, R.id.forward, R.id.mark, R.id.timer)
            ids.forEach { id ->
                val large = manager.getAppWidgetOptions(id).getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT) >= 125
                val views = RemoteViews(context.packageName, R.layout.listening_widget)
                views.setViewVisibility(R.id.chapter, if (large && chapter != null) View.VISIBLE else View.GONE)
                views.setTextViewText(R.id.chapter, chapter)
                views.setTextViewText(R.id.title, book?.title ?: "Storywire")
                views.setTextViewText(R.id.position, if (book == null) "Open library" else
                    formatTime(position) + if (duration > 0) " / ${formatTime(duration)}" else "")
                if (large && duration > 0) {
                    val left = app.storywire.player.ui.listeningTimeMs(duration - position, speed)
                    views.setTextViewText(R.id.position, "${formatTime(left)} left · ${formatSpeed(speed)}")
                }
                views.setOnClickPendingIntent(R.id.open_book, open)
                views.setViewVisibility(R.id.progress, if (large && duration > 0) View.VISIBLE else View.GONE)
                views.setProgressBar(R.id.progress, 1000, (position * 1000 / duration.coerceAtLeast(1)).toInt(), false)
                views.setViewVisibility(R.id.cover, if (large) View.VISIBLE else View.GONE)
                if (large) {
                    val cover = book?.cover?.takeIf { it.scheme == "content" && it.authority == "${context.packageName}.fileprovider" }
                    val bitmap = cover?.let { uri ->
                        runCatching {
                            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
                            options.inSampleSize = (maxOf(options.outWidth, options.outHeight) / 160).coerceAtLeast(1)
                            options.inJustDecodeBounds = false
                            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
                        }.getOrNull()
                    }
                    if (bitmap != null) views.setImageViewBitmap(R.id.cover, bitmap)
                    else views.setImageViewResource(R.id.cover, R.drawable.storywire_mark)
                }
                buttons.forEachIndexed { index, button ->
                    views.setTextViewText(button, labels[index].text)
                    views.setContentDescription(button, labels[index].description)
                    val intent = Intent(context, ListeningWidget::class.java).setAction(actions[index]).putExtra("book", book?.id)
                    views.setOnClickPendingIntent(button, if (book == null) open else PendingIntent.getBroadcast(context, index, intent, flags))
                }
                manager.updateAppWidget(id, views)
            }
        }
    }
}
