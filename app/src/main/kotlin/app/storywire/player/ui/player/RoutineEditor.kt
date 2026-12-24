package app.storywire.player.ui.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.storywire.player.catalog.*
import app.storywire.player.di.AppContainer
import app.storywire.player.ui.components.SwitchSetting
import app.storywire.player.ui.formatSpeed
import app.storywire.player.ui.remote.Editor
import app.storywire.player.ui.remote.Picker

@Composable
internal fun DimPlayer(enabled: Boolean) {
    val view = LocalView.current
    DisposableEffect(view, enabled) {
        val window = (view.context as? android.app.Activity)?.window
        val original = window?.attributes?.screenBrightness
        if (enabled && window != null) window.attributes = window.attributes.apply {
            screenBrightness = if (screenBrightness < 0f) 0.03f else minOf(screenBrightness, 0.03f)
        }
        onDispose {
            if (enabled && window != null && original != null) {
                window.attributes = window.attributes.apply { screenBrightness = original }
            }
        }
    }
}

@Composable
internal fun RoutineEditor(container: AppContainer, id: String?, close: () -> Unit) {
    val library = container.listening
    val initial = remember(id) { library.settings.value }
    var controls by remember(id) { mutableStateOf(initial.controls(id)) }
    var custom by remember(id) { mutableStateOf(id == null || controls.routine != null) }
    var routine by remember(id) { mutableStateOf(initial.routine(id)) }
    val shake by remember { container.preferencesStore.shakeSettings }.collectAsStateWithLifecycle(initialValue = null)
    val valid = !custom || !routine.scheduled || routine.startHour != routine.endHour
    Editor(if (id == null) "Bedtime defaults" else "Book preferences", close, if (!valid) null else ({
        library.update { settings ->
            if (id == null) settings.copy(bedtime = routine)
            else settings.changeBook(id) {
                it.copy(controls = controls.copy(routine = routine.takeIf { custom }).takeUnless { value -> value == BookControls() })
            }
        }
    })) {
        if (id != null) {
            Text("Skip intervals", style = MaterialTheme.typography.titleMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                fun interval(ms: Long?) = if (ms == null) "Default" else "${ms / 1000}s"
                val choices = listOf(null, 10_000L, 15_000L, 30_000L, 60_000L)
                Picker("Back · ${interval(controls.backMs)}", choices, ::interval) { controls = controls.copy(backMs = it) }
                Picker("Forward · ${interval(controls.forwardMs)}", choices, ::interval) { controls = controls.copy(forwardMs = it) }
            }
            shake?.let { defaults ->
                SwitchSetting("Separate shake settings", controls.shake != null,
                    "Adjust this book’s shake options in the Timer menu.") {
                    controls = controls.copy(shake = if (it) defaults else null)
                }
            }
            HorizontalDivider()
            SwitchSetting("Customize bedtime for this book", custom, "Otherwise use the bedtime defaults in Settings.") {
                custom = it
            }
        }
        if (custom) {
            Picker("Widget timer · ${routine.favoriteMinutes} min", TIMER_OPTIONS_MINUTES, { "$it min" }) {
                routine = routine.copy(favoriteMinutes = it)
            }
            SwitchSetting("Extend with headset", routine.headset, "While a timer is active, the Next media key adds 5 minutes.") {
                routine = routine.copy(headset = it)
            }
            SwitchSetting("Scheduled bedtime", routine.scheduled, "Changes the player during these hours. Start a sleep timer separately.") {
                routine = routine.copy(scheduled = it)
            }
            if (routine.scheduled) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    fun hour(value: Int) = value.toString().padStart(2, '0') + ":00"
                    Picker("From ${hour(routine.startHour)}", (0..23).toList(), ::hour) { routine = routine.copy(startHour = it) }
                    Picker("Until ${hour(routine.endHour)}", (0..23).toList(), ::hour) { routine = routine.copy(endHour = it) }
                }
                if (!valid) Text("Choose different start and end hours.", color = MaterialTheme.colorScheme.error)
                SwitchSetting("Extra-dim player", routine.dim) { routine = routine.copy(dim = it) }
                fun speed(value: Float?) = value?.let(::formatSpeed) ?: "Normal speed"
                Picker("Bedtime · ${speed(routine.speed)}", listOf(null) + SPEED_OPTIONS, ::speed) {
                    routine = routine.copy(speed = it)
                }
                Picker("Player volume · ${routine.volumePercent}%", listOf(25, 50, 75, 100), { "$it%" }) {
                    routine = routine.copy(volumePercent = it)
                }
                Text("Normal speed and volume return when bedtime ends. Phone volume stays unchanged.")
            }
        }
        if (id != null) TextButton(onClick = {
            controls = BookControls()
            routine = initial.bedtime
            custom = false
        }) { Text("Reset skip and bedtime preferences") }
    }
}
