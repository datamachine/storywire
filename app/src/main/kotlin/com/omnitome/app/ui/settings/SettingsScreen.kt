package com.omnitome.app.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.omnitome.app.di.AppContainer
import com.omnitome.app.ui.connection.ConnectionScreen
import com.omnitome.app.ui.connection.ConnectionViewModel
import com.omnitome.app.ui.formatSpeed
import com.omnitome.data.local.ThemeMode
import com.omnitome.app.ui.downloads.formatOfflineBytes
import com.omnitome.model.OfflineDownloadState

private val SPEED_OPTIONS = listOf(0.75f, 1.0f, 1.1f, 1.2f, 1.25f, 1.5f, 1.75f, 2.0f)
private val SKIP_OPTIONS_MS = listOf(10_000L, 15_000L, 30_000L, 60_000L)
private val THEME_OPTIONS = listOf(
    ThemeMode.SYSTEM to "System",
    ThemeMode.LIGHT to "Light",
    ThemeMode.DARK to "Dark",
)

internal fun exportRecordsDescription(): String =
    "Includes books in your library and removed books; audio files are not included."

internal fun contextRewindLabel(): String = "Context rewind"

internal fun contextRewindDescription(): String =
    "Replay a little audio when you return after a break"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    container: AppContainer,
    onBack: () -> Unit,
    onOpenRecords: () -> Unit = {},
    onExportRecords: () -> Unit = {},
    onOpenDownloads: () -> Unit = {},
    onOpenRemoteLibrary: () -> Unit = {},
) {
    val vm: SettingsViewModel = viewModel(factory = SettingsViewModel.factory)
    val speed by vm.defaultSpeed.collectAsStateWithLifecycle()
    val skipMs by vm.skipIntervalMs.collectAsStateWithLifecycle()
    val theme by vm.theme.collectAsStateWithLifecycle()
    val resetSleepTimerOnMovement by vm.resetSleepTimerOnMovement.collectAsStateWithLifecycle()
    val contextRewindEnabled by vm.contextRewindEnabled.collectAsStateWithLifecycle()
    val connectionVm: ConnectionViewModel = viewModel(factory = ConnectionViewModel.factory)
    val connectionState by connectionVm.connection.collectAsStateWithLifecycle()
    val server by connectionVm.server.collectAsStateWithLifecycle()
    val username by connectionVm.username.collectAsStateWithLifecycle()
    val password by connectionVm.password.collectAsStateWithLifecycle()
    val cleartextAcknowledged by connectionVm.cleartextAcknowledged.collectAsStateWithLifecycle()
    val downloads by container.offlineDownloadRepository.observeDownloads().collectAsStateWithLifecycle(emptyList())

    var showClearConfirm by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize()
                .padding(padding)
                .consumeWindowInsets(padding)
                .windowInsetsPadding(WindowInsets.navigationBars)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
        ) {
            SectionHeader("Playback")
            DropdownSetting(
                label = "Default speed",
                value = formatSpeed(speed),
            ) { close ->
                SPEED_OPTIONS.forEach { option ->
                    DropdownMenuItem(
                        text = { Text(formatSpeed(option)) },
                        onClick = { vm.setDefaultSpeed(option); close() },
                    )
                }
            }
            DropdownSetting(
                label = "Skip interval",
                value = "${skipMs / 1000} seconds",
            ) { close ->
                SKIP_OPTIONS_MS.forEach { option ->
                    DropdownMenuItem(
                        text = { Text("${option / 1000} seconds") },
                        onClick = { vm.setSkipIntervalMs(option); close() },
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Reset sleep timer on movement", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "Restart the timer when the phone moves",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = resetSleepTimerOnMovement,
                    onCheckedChange = vm::setResetSleepTimerOnMovement,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(contextRewindLabel(), style = MaterialTheme.typography.bodyLarge)
                    Text(
                        contextRewindDescription(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = contextRewindEnabled,
                    onCheckedChange = vm::setContextRewindEnabled,
                )
            }

            HorizontalDivider(Modifier.padding(vertical = 12.dp))

            SectionHeader("Audiobookshelf")
            ConnectionScreen(
                state = connectionState,
                server = server,
                username = username,
                password = password,
                cleartextAcknowledged = cleartextAcknowledged,
                onServerChanged = connectionVm::setServer,
                onUsernameChanged = connectionVm::setUsername,
                onPasswordChanged = connectionVm::setPassword,
                onCleartextAcknowledgedChanged = connectionVm::setCleartextAcknowledged,
                onConnect = connectionVm::connect,
                onDisconnect = connectionVm::disconnect,
                onBrowseLibrary = onOpenRemoteLibrary,
            )

            HorizontalDivider(Modifier.padding(vertical = 12.dp))

            SectionHeader("Downloads & storage")
            val partialDownloads = downloads.count {
                it.state != OfflineDownloadState.DOWNLOADED && it.state != OfflineDownloadState.REMOVING
            }
            val partialLabel = if (partialDownloads == 1) "1 partial download" else "$partialDownloads partial downloads"
            Text(
                "${formatOfflineBytes(container.offlineDownloadRepository.offlineBytes())} stored · " +
                    "$partialLabel · " +
                    "${downloads.count { it.state == OfflineDownloadState.DOWNLOADED }} books available offline",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            SettingsNavigationRow(
                label = "Manage downloads",
                description = "Review offline books and partial transfers",
                onClick = onOpenDownloads,
            )

            HorizontalDivider(Modifier.padding(vertical = 12.dp))

            SectionHeader("Appearance")
            DropdownSetting(label = "Theme", value = THEME_OPTIONS.first { it.first == theme }.second) { close ->
                THEME_OPTIONS.forEach { (mode, label) ->
                    DropdownMenuItem(
                        text = { Text(label) },
                        onClick = { vm.setTheme(mode); close() },
                    )
                }
            }

            HorizontalDivider(Modifier.padding(vertical = 12.dp))

            SectionHeader("Personal records")
            SettingsNavigationRow(
                label = "Saved records",
                description = "Bookmarks and history from removed books",
                onClick = onOpenRecords,
            )
            TextButton(onClick = onExportRecords, modifier = Modifier.fillMaxWidth()) {
                Text("Export bookmarks & history")
            }
            Text(
                exportRecordsDescription(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            HorizontalDivider(Modifier.padding(vertical = 12.dp))

            Column(
                Modifier.fillMaxWidth().clickable { showClearConfirm = true }.padding(vertical = 12.dp),
            ) {
                Text("Clear library", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.error)
                Text(
                    "Removes all imported books and their progress",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            HorizontalDivider(Modifier.padding(vertical = 12.dp))

            SectionHeader("About")
            Text(
                "Omnitome 0.1.0",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            title = { Text("Clear library?") },
            text = { Text("All imported books and their progress will be removed.") },
            confirmButton = {
                TextButton(onClick = {
                    vm.clearLibrary()
                    showClearConfirm = false
                }) { Text("Clear", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun SectionHeader(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 12.dp, bottom = 4.dp),
    )
}

@Composable
private fun SettingsNavigationRow(
    label: String,
    description: String,
    onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            Text(
                description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Icon(
            Icons.AutoMirrored.Filled.ArrowForward,
            contentDescription = "Open $label",
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun DropdownSetting(
    label: String,
    value: String,
    menuContent: @Composable androidx.compose.foundation.layout.ColumnScope.(close: () -> Unit) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().clickable { expanded = true }.padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Icon(
            Icons.Filled.ArrowDropDown,
            contentDescription = null,
            modifier = Modifier.size(20.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            menuContent { expanded = false }
        }
    }
    Spacer(Modifier.height(0.dp))
}
