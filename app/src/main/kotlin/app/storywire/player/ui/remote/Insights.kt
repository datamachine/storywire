package app.storywire.player.ui.remote

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.storywire.player.catalog.ListeningBook
import app.storywire.player.catalog.summarize
import app.storywire.player.di.AppContainer
import app.storywire.player.ui.formatDurationReadable
import java.text.DateFormat
import java.util.Calendar
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

@Composable
internal fun Insights(container: AppContainer, books: List<ListeningBook>) {
    var open by remember { mutableStateOf(false) }
    TextButton(onClick = { open = true }) {
        Icon(Icons.Filled.BarChart, null, Modifier.size(20.dp))
        Text("Listening insights", Modifier.padding(start = 8.dp))
    }
    if (!open) return
    var period by remember { mutableStateOf("Today") }
    var goal by remember { mutableStateOf(container.listening.settings.value.goal.takeIf { it > 0 }) }
    Editor("Listening insights", { open = false }, {
        container.listening.update { it.copy(goal = goal ?: 0) }
    }) {
        Picker(period, listOf("Today", "This week", "This month", "This year"), { it }) { period = it }
        val since = remember(period) {
            Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
                when (period) {
                    "This week" -> add(Calendar.DATE, -((get(Calendar.DAY_OF_WEEK) - firstDayOfWeek + 7) % 7))
                    "This month" -> set(Calendar.DAY_OF_MONTH, 1)
                    "This year" -> set(Calendar.DAY_OF_YEAR, 1)
                }
            }.timeInMillis
        }
        key(since) {
            val stats by remember(since, books) {
                container.libraryRepository.listeningEvents(since).map { summarize(it, books, since) }.flowOn(Dispatchers.Default)
            }.collectAsStateWithLifecycle(initialValue = null)
            stats?.let { s ->
                Text("${formatDurationReadable(s.elapsed)} listened · ${formatDurationReadable(s.covered)} of audio")
                Text("Estimates from saved history. Replays count again. Audio totals require known positions.")
                if (s.authors.isNotEmpty()) Text("Top authors · ${s.authors.joinToString()}")
                if (s.narrators.isNotEmpty()) Text("Top narrators · ${s.narrators.joinToString()}")
                if (period == "Today") {
                    NumberField("Daily goal in minutes (optional)", goal, 1440) { goal = it }
                    goal?.takeIf { it > 0 }?.let { Text("${s.elapsed / 60000} of $it minutes") }
                }
                val unique = s.completions.distinctBy { it.recordId }.size
                Text("$unique books finished · ${s.completions.size - unique} repeat finishes")
                val date = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                for (event in s.completions) Text("${event.title} · ${date.format(Date(event.atMs))}")
            }
        }
    }
}
