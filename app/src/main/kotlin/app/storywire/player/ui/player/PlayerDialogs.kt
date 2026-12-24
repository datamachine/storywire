package app.storywire.player.ui.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import kotlin.math.roundToInt
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.storywire.player.ui.formatSpeed
import app.storywire.player.ui.formatTime
import app.storywire.model.Book
import app.storywire.model.ShakeSensitivity
import app.storywire.model.ShakeSettings

private const val SPEED_STEP = 5 // hundredths of normal speed

internal fun adjacentSpeedHundredths(current: Int, increase: Boolean): Int =
    if (increase) (current / SPEED_STEP + 1) * SPEED_STEP else (current - 1) / SPEED_STEP * SPEED_STEP

internal val SPEED_OPTIONS = listOf(0.75f, 1.0f, 1.1f, 1.2f, 1.25f, 1.5f, 1.75f, 2.0f)
internal val SPEED_PRESETS = listOf(1.0f, 1.25f, 1.5f, 1.75f, 2.0f)
internal val TIMER_OPTIONS_MINUTES = listOf(5, 10, 15, 30, 60)

internal fun chapterSheetInitialIndex(
    useParts: Boolean,
    currentIndex: Int?,
    currentPartIndex: Int,
    entryCount: Int,
): Int {
    if (entryCount <= 0) return 0
    val index = if (useParts) currentPartIndex else currentIndex ?: 0
    return index.coerceIn(0, entryCount - 1)
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
internal fun ChaptersDialog(
    book: Book,
    currentIndex: Int?,
    currentPartIndex: Int,
    onPart: (Int) -> Unit,
    onSeek: (Long) -> Unit,
    onDismiss: () -> Unit,
) {
    val useParts = usesParts(book)
    val entries = if (!useParts) book.chapters
    else book.parts.mapIndexed { i, part ->
        app.storywire.model.Chapter(
            id = part.id,
            title = part.title,
            startMs = book.wholeBookPosition(i, 0L),
            endMs = book.wholeBookPosition(i, part.durationMs.coerceAtLeast(0L)),
        )
    }
    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = chapterSheetInitialIndex(
            useParts = useParts,
            currentIndex = currentIndex,
            currentPartIndex = currentPartIndex,
            entryCount = entries.size,
        ).let { (it - 1).coerceAtLeast(0) },
    )
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        val heading = if (useParts) "Parts" else "Chapters"
        SheetHeader(title = "$heading (${entries.size})", onDismiss = onDismiss)
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxWidth().heightIn(max = 540.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 24.dp),
        ) {
            itemsIndexed(entries, key = { _, e -> e.id }) { index, entry ->
                val selected = index == if (useParts) currentPartIndex else currentIndex
                Surface(
                    onClick = { if (useParts) onPart(index) else onSeek(entry.startMs) },
                    shape = MaterialTheme.shapes.small,
                    color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("${index + 1}", modifier = Modifier.width(32.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Column(Modifier.weight(1f)) {
                            Text(
                                entry.title,
                                style = MaterialTheme.typography.bodyLarge,
                                color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val duration = (entry.endMs - entry.startMs).coerceAtLeast(0L)
                            if (duration > 0L) {
                                Text(
                                    formatTime(duration),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        if (selected) Icon(Icons.Filled.Check, contentDescription = "Current chapter", tint = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
    }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
internal fun SpeedDialog(current: Float, bedtime: Boolean, onSelect: (Float?) -> Unit, onDismiss: () -> Unit) {
    OptionsSheet(if (bedtime) "Bedtime speed" else "Playback speed", onDismiss) {
        val range = if (bedtime) 50..300 else 25..400
        var hundredths by remember { mutableIntStateOf((current * 100).roundToInt().coerceIn(range)) }
        val label = formatSpeed(hundredths / 100f)
        fun adjust(increase: Boolean) {
            hundredths = adjacentSpeedHundredths(hundredths, increase).coerceIn(range)
            onSelect(hundredths / 100f)
        }
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = { adjust(increase = false) }, enabled = hundredths > range.first) {
                Icon(Icons.Filled.Remove, "Decrease speed by 0.05×")
            }
            Text(label, style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f))
            IconButton(onClick = { adjust(increase = true) }, enabled = hundredths < range.last) {
                Icon(Icons.Filled.Add, "Increase speed by 0.05×")
            }
        }
        Column {
            Slider(
                value = hundredths.toFloat(),
                onValueChange = { hundredths = it.roundToInt() },
                onValueChangeFinished = { onSelect(hundredths / 100f) },
                valueRange = range.first.toFloat()..range.last.toFloat(),
                steps = (range.last - range.first) / SPEED_STEP - 1,
                modifier = Modifier.semantics {
                    contentDescription = "Adjust playback speed"
                    stateDescription = label
                },
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(formatSpeed(range.first / 100f))
                Text(formatSpeed(range.last / 100f))
            }
        }
        OptionGrid(
            options = SPEED_PRESETS,
            label = { formatSpeed(it) },
            isSelected = { hundredths == (it * 100).roundToInt() },
        ) { preset ->
            hundredths = (preset * 100).roundToInt().coerceIn(range)
            onSelect(hundredths / 100f)
        }
        TextButton(onClick = { onSelect(null) }, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Filled.Restore, contentDescription = null, modifier = Modifier.size(20.dp))
            Text(if (bedtime) "Use normal speed at bedtime" else "Use default speed for this book", Modifier.padding(start = 8.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OptionsSheet(title: String, onDismiss: () -> Unit, content: @Composable () -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        SheetHeader(title, onDismiss)
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp).padding(top = 8.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            content()
        }
    }
}

@Composable
private fun <T> OptionGrid(
    options: List<T>,
    label: (T) -> String,
    isSelected: (T) -> Boolean,
    onSelect: (T) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val available = maxWidth / LocalDensity.current.fontScale
        val columns = when {
            available < 176.dp -> 1
            options.size == 8 && available >= 280.dp -> 4
            options.size == 5 && available >= 344.dp -> 5
            options.size == 4 && available >= 324.dp -> 4
            options.size % 2 == 1 && available >= 240.dp -> 3
            else -> 2
        }
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            maxItemsInEachRow = columns,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            options.forEach { option ->
                val selected = isSelected(option)
                Surface(
                    onClick = { onSelect(option) },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                        .semantics { this.selected = selected },
                    shape = MaterialTheme.shapes.small,
                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest,
                ) {
                    Box(Modifier.padding(4.dp), contentAlignment = Alignment.Center) {
                        Text(label(option), style = MaterialTheme.typography.titleSmall, textAlign = TextAlign.Center)
                    }
                }
            }
        }
    }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
private fun SheetHeader(title: String, onDismiss: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 4.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
        IconButton(onClick = onDismiss) {
            Icon(Icons.Filled.Close, contentDescription = "Close")
        }
    }
}

@Composable
internal fun TimerDialog(
    favoriteMinutes: Int,
    boundaries: List<Long>,
    useParts: Boolean,
    onBoundary: (Long) -> Unit,
    separateShake: Boolean,
    onPreferences: () -> Unit,
    settings: ShakeSettings?,
    onSettings: (ShakeSettings) -> Unit,
    inGrace: Boolean,
    remainingMs: Long,
    isStartPending: Boolean,
    onSelect: (Int) -> Unit,
    onExtend: () -> Unit,
    onCancelTimer: () -> Unit,
    onRecovery: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    OptionsSheet("Sleep timer", onDismiss) {
        if (remainingMs > 0L || isStartPending || inGrace) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                val status = when {
                    inGrace -> "Listening for shakes"
                    isStartPending -> "Starting…"
                    else -> "${formatTime(remainingMs)} left"
                }
                Text(status, Modifier.padding(vertical = 12.dp), style = MaterialTheme.typography.titleMedium)
                if (remainingMs > 0L) {
                    TextButton(onClick = onExtend) { Text("+5 min") }
                }
                TextButton(onClick = onCancelTimer) {
                    Text(if (inGrace) "Stop listening for shakes" else "Cancel timer")
                }
            }
            TimerHint("Changes below apply to the next timer.")
        }
        OptionGrid(TIMER_OPTIONS_MINUTES, { "$it min" }, { false }, onSelect)
        if (boundaries.isNotEmpty()) {
            val unit = if (useParts) "part" else "chapter"
            Text("Stop at the end of", style = MaterialTheme.typography.titleSmall)
            OptionGrid((1..minOf(3, boundaries.size)).toList(), {
                if (it == 1) "This $unit" else "$it ${unit}s"
            }, { false }) { onBoundary(boundaries[it - 1]) }
        }
        TimerHint("Starting a timer saves your place. Audio fades during the last 30 seconds.")
        if (onRecovery != null) {
            TextButton(onClick = onRecovery) { Text("Find my place") }
        }
        TextButton(onClick = onPreferences) { Text("Book preferences · Widget timer $favoriteMinutes min") }
        settings?.let {
            HorizontalDivider()
            TimerHint(if (separateShake) "Shake settings for this book" else "Shake settings for all books")
            ShakeOptions(it, onSettings)
        }
    }
}

@Composable
private fun TimerHint(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

internal fun usesParts(book: Book): Boolean = book.chapters.isEmpty() ||
    (book.parts.size > 1 && book.chapters.size == book.parts.size && book.chapters.map { it.title } == book.parts.map { it.title })

@Composable
private fun ShakeOptions(settings: ShakeSettings, onSettings: (ShakeSettings) -> Unit) {
    TimerSwitch("Shake to extend", settings.enabled) { onSettings(settings.copy(enabled = it)) }
    if (!settings.enabled) return

    Text("Extension", style = MaterialTheme.typography.titleSmall)
    OptionGrid(
        ShakeSettings.extensions,
        { if (it == 0) "Restart" else "+$it min" },
        { it == settings.extraMinutes },
    ) { onSettings(settings.copy(extraMinutes = it)) }
    Text("Sensitivity", style = MaterialTheme.typography.titleSmall)
    OptionGrid(
        ShakeSensitivity.entries,
        { it.name.lowercase().replaceFirstChar { letter -> letter.uppercase() } },
        { it == settings.sensitivity },
    ) { onSettings(settings.copy(sensitivity = it)) }
    TimerSwitch("Vibrate on extension", settings.vibrate) { onSettings(settings.copy(vibrate = it)) }
    TimerSwitch("Shake to resume within 30 seconds", settings.resumeAfterExpiry) {
        onSettings(settings.copy(resumeAfterExpiry = it))
    }
}

@Composable
private fun TimerSwitch(label: String, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(enabled, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, modifier = Modifier.weight(1f).padding(end = 16.dp))
        Switch(checked = enabled, onCheckedChange = null)
    }
}
