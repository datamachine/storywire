package com.omnitome.app.ui.player

import androidx.compose.material3.Text
import androidx.compose.runtime.*
import com.omnitome.app.catalog.ListeningCatalog
import com.omnitome.app.catalog.changeBook
import com.omnitome.app.ui.components.SwitchSetting
import com.omnitome.app.ui.remote.Editor
import com.omnitome.app.ui.remote.Picker
import com.omnitome.model.ListeningAudio

private enum class Scope(val label: String) {
    BOOK("This book"), DEFAULT("Device default"), RESET("Use device default"),
}

private val presets = mapOf(
    "Original" to ListeningAudio(),
    "Bedtime" to ListeningAudio(evenVolume = true, gainDb = -6),
    "Driving" to ListeningAudio(clarity = true, evenVolume = true),
    "Study" to ListeningAudio(clarity = true, shortenSilence = true),
    "One earbud" to ListeningAudio(mono = true),
)

@Composable
internal fun AudioDialog(library: ListeningCatalog, id: String, close: () -> Unit) {
    val initial = remember { library.settings.value }
    val override = initial.profiles[id]?.audio
    var scope by remember { mutableStateOf(Scope.BOOK) }
    var draft by remember { mutableStateOf(override ?: initial.audio) }
    Editor("Listening profile", close, {
        library.update { settings ->
            when (scope) {
                Scope.BOOK -> settings.changeBook(id) { it.copy(audio = draft) }
                Scope.DEFAULT -> settings.copy(audio = draft)
                Scope.RESET -> settings.changeBook(id) { it.copy(audio = null) }
            }
        }
    }) {
        Picker(scope.label, Scope.entries, { it.label }) {
            scope = it
            draft = if (it == Scope.BOOK) override ?: initial.audio else initial.audio
        }
        Text(when (scope) {
            Scope.RESET -> "Save to remove this book’s override."
            Scope.DEFAULT -> if (override == null) "Applies to books without overrides."
                else "This book has an override. Changing the default will leave it in place."
            Scope.BOOK -> if (override == null) "Currently using the device default. Save to customize this book."
                else "This book has its own settings."
        })
        if (scope != Scope.RESET) {
            val name = presets.entries.find { it.value == draft }?.key ?: "Custom"
            Picker(name, presets.keys.toList(), { it }) { draft = presets.getValue(it) }
            SwitchSetting("Speech clarity", draft.clarity) { draft = draft.copy(clarity = it) }
            SwitchSetting("Even out volume", draft.evenVolume) { draft = draft.copy(evenVolume = it) }
            SwitchSetting("Mono", draft.mono) { draft = draft.copy(mono = it) }
            SwitchSetting("Shorten long silences", draft.shortenSilence) { draft = draft.copy(shortenSilence = it) }
            Text("Shortens long stretches of near-silence. Dramatic pauses may sound different.")
            Picker("Gain · ${draft.gainDb} dB", (-12..6 step 3).toList(), { "$it dB" }) {
                draft = draft.copy(gainDb = it)
            }
            Text("Lower the listening volume before increasing gain.")
        }
    }
}
