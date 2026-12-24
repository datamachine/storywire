package app.storywire.player.ui.remote

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.storywire.player.catalog.*
import app.storywire.player.ui.components.PrimaryAction
import app.storywire.player.ui.components.SwitchSetting
import app.storywire.player.ui.formatDurationReadable

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun Editor(title: String, close: () -> Unit, save: (() -> Unit)?, content: @Composable () -> Unit) {
    ModalBottomSheet(
        onDismissRequest = close,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge)
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                ProvideTextStyle(MaterialTheme.typography.bodyMedium) { content() }
            }
            HorizontalDivider()
            Row(
                Modifier.fillMaxWidth().padding(vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                TextButton(onClick = close, modifier = Modifier.weight(1f)) { Text("Cancel") }
                PrimaryAction(
                    enabled = save != null,
                    onClick = { save?.invoke(); close() },
                    modifier = Modifier.weight(1f),
                ) { Text("Save") }
            }
        }
    }
}

@Composable
private fun Field(label: String, value: String, change: (String) -> Unit) {
    OutlinedTextField(value, change, Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.small, label = { Text(label) }, singleLine = true)
}

@Composable
internal fun NumberField(label: String, value: Int?, max: Int = 99999, change: (Int?) -> Unit) {
    Field(label, value?.toString().orEmpty()) {
        if (it.isBlank()) change(null) else it.toIntOrNull()?.takeIf { n -> n in 0..max }?.let(change)
    }
}

@Composable
internal fun OrganizeBook(library: ListeningCatalog, id: String, profile: BookProfile) {
    var open by remember(id) { mutableStateOf(false) }
    TextButton(onClick = { open = true }) {
        Text("Organize")
    }
    if (!open) return
    var draft by remember { mutableStateOf(profile) }
    var shelves by remember { mutableStateOf(profile.shelves.joinToString(", ")) }
    var tags by remember { mutableStateOf(profile.tags.joinToString(", ")) }
    var number by remember { mutableStateOf(profile.number?.toString().orEmpty()) }
    fun names(raw: String) = raw.split(',').map(String::trim).filter(String::isNotEmpty).distinctBy { it.lowercase() }
    val valid = number.isBlank() || number.toDoubleOrNull()?.isFinite() == true
    Editor("Organize book", { open = false }, if (!valid) null else ({
        val result = draft.copy(shelves = names(shelves), tags = names(tags), series = draft.series.trim(), number = number.toDoubleOrNull())
        library.update { it.copy(profiles = it.profiles + (id to result)) }
    })) {
        Field("Shelves, comma separated", shelves) { shelves = it }
        Field("Tags, comma separated", tags) { tags = it }
        Field("Edition group", draft.editionGroup) { draft = draft.copy(editionGroup = it) }
        Text("Give copies the same group name to compare them in Library → Editions. Each keeps its own position.")
        Picker(if (draft.rating == 0) "No rating" else "★".repeat(draft.rating), (0..5).toList(),
            { if (it == 0) "No rating" else "★".repeat(it) }) { draft = draft.copy(rating = it) }
        OutlinedTextField(draft.review, { draft = draft.copy(review = it) }, Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.small, label = { Text("Private review") })
        Text("Leave either field blank to use the original series information.")
        Field("Series", draft.series) { draft = draft.copy(series = it) }
        Field("Book number (e.g. 2.5)", number) { number = it }
        if (!valid) Text("Enter a number or clear the field.")
        SwitchSetting("Hidden", draft.hidden) { draft = draft.copy(hidden = it) }
        SwitchSetting("Abandoned", draft.abandoned) { draft = draft.copy(abandoned = it) }
        SwitchSetting("Keep offline copy", draft.pinned) { draft = draft.copy(pinned = it) }
        Text("Find hidden or abandoned titles in the Library menu. Keeping a copy excludes it from automatic cleanup.")
    }
}

@Composable
internal fun QueueOptions(library: ListeningCatalog) {
    var open by remember { mutableStateOf(false) }
    TextButton(onClick = { open = true }) {
        Icon(Icons.Filled.Settings, null, Modifier.size(20.dp))
        Text("Queue settings", Modifier.padding(start = 8.dp))
    }
    if (!open) return
    var q by remember { mutableStateOf(library.settings.value.queue) }
    var budget by remember { mutableStateOf<Int?>(q.budgetMb) }
    Editor("Queue settings", { open = false }, if ((budget ?: 0) == 0) null else ({
        library.update { it.copy(queue = q.copy(budgetMb = budget!!)) }
    })) {
        SwitchSetting("Play next automatically", q.autoplay) { q = q.copy(autoplay = it) }
        Text("Continue with the next unfinished book, starting at the top if playing outside the queue. Sleep timers stop autoplay.")
        Picker(if (q.count == 0) "Download ahead · Off" else "Download ahead · ${q.count}", (0..10).toList(), { if (it == 0) "Off" else "Next $it" }) {
            q = q.copy(count = it)
        }
        SwitchSetting("Next in series at 80%", q.series) { q = q.copy(series = it) }
        Text("Automatic downloads require an unmetered network. All offline downloads count toward the limit.")
        NumberField("Offline limit (MiB)", budget) { budget = it }
        SwitchSetting("Clean up finished downloads", q.cleanupSince > 0) {
            q = q.copy(cleanupSince = if (it) System.currentTimeMillis() else 0)
        }
        Text("After seven days, remove unpinned automatic downloads last played at least a week ago. Manual downloads and imports stay.")
    }
}

@Composable
internal fun SmartOptions(library: ListeningCatalog) {
    val settings by library.settings.collectAsStateWithLifecycle()
    var original by remember { mutableStateOf<SmartShelf?>(null) }
    FlowRow {
        TextButton(onClick = { original = SmartShelf("") }) { Text("New smart shelf") }
        if (settings.rules.isNotEmpty()) Picker("Edit shelf", settings.rules, { it.name }) { original = it }
    }
    val old = original ?: return
    var rule by remember(old) { mutableStateOf(old) }
    val valid = rule.name.isNotBlank() && settings.rules.none { it != old && it.name.equals(rule.name.trim(), true) } &&
        (rule.minPercent ?: 0) <= (rule.maxPercent ?: 100) && (rule.minHours ?: 0) < (rule.maxHours ?: Int.MAX_VALUE)
    Editor("Smart shelf", { original = null }, if (!valid) null else ({
        library.update { it.copy(rules = it.rules - old + rule.copy(name = rule.name.trim())) }
    })) {
        Field("Unique shelf name", rule.name) { rule = rule.copy(name = it) }
        Text("Books must match every selected filter.")
        Picker(rule.status.label, Selection.entries, { it.label }) { rule = rule.copy(status = it) }
        SwitchSetting("Downloaded", rule.offline) { rule = rule.copy(offline = it) }
        SwitchSetting("Next in series", rule.next) { rule = rule.copy(next = it) }
        Field("Narrator contains", rule.narrator) { rule = rule.copy(narrator = it) }
        NumberField("At least (hours)", rule.minHours) { rule = rule.copy(minHours = it) }
        NumberField("Under (hours)", rule.maxHours) { rule = rule.copy(maxHours = it) }
        NumberField("Hours left under", rule.leftHours) { rule = rule.copy(leftHours = it) }
        NumberField("Minimum progress (%)", rule.minPercent, 100) { rule = rule.copy(minPercent = it) }
        NumberField("Maximum progress (%)", rule.maxPercent, 100) { rule = rule.copy(maxPercent = it) }
        NumberField("Inactive for days", rule.dormantDays) { rule = rule.copy(dormantDays = it) }
        NumberField("Added in last N days", rule.addedDays) { rule = rule.copy(addedDays = it) }
        if (old.name.isNotEmpty()) TextButton(onClick = {
            library.update { it.copy(rules = it.rules - old) }
            original = null
        }) { Text("Delete shelf") }
    }
}

@Composable
internal fun SeriesSummary(rows: List<ListeningBook>) {
    for (series in rows.groupBy { it.seriesKey }.values) {
        val source = series.first().remote
        val gaps = possibleGaps(series)
        val left = series.mapNotNull { it.remaining }
        Text(listOfNotNull(
            source?.let { remoteLibraryOriginLabel(it.connectionName, it.libraryName) } ?: "On this device",
            "${series.count { it.finished }} of ${series.size} finished",
            if (left.size == series.size) "${formatDurationReadable(left.sum())} left" else "Time left unknown",
            if (gaps.isEmpty()) null else "Possible gaps · ${gaps.joinToString()}",
        ).joinToString(" · "))
    }
}
