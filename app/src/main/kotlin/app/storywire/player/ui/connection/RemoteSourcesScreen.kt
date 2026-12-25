package app.storywire.player.ui.connection

import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material3.HorizontalDivider
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.storywire.data.remote.RemoteConnectionConfig
import app.storywire.model.source.RemoteProvider
import app.storywire.player.di.AppContainer
import app.storywire.player.ui.components.BookTool
import app.storywire.player.ui.components.PrimaryAction
import app.storywire.player.ui.components.SecondaryAction
import app.storywire.player.ui.components.SwitchSetting

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RemoteSourcesScreen(
    container: AppContainer,
    onBack: () -> Unit,
    onBrowseLibrary: () -> Unit,
    startPlex: Boolean = false,
    signInConnectionId: String? = null,
) {
    val vm: RemoteSourcesViewModel = viewModel(factory = RemoteSourcesViewModel.factory)
    val state by vm.state.collectAsStateWithLifecycle()
    var launched by rememberSaveable { mutableStateOf(false) }
    var signInId by rememberSaveable { mutableStateOf(signInConnectionId) }
    val source = state.rows.firstOrNull { it.connectionId == signInId }?.status?.config
    LaunchedEffect(startPlex, source?.connectionId) {
        if (!launched && (startPlex || (signInConnectionId != null && source != null))) {
            launched = true
            if (startPlex || source?.provider == RemoteProvider.PLEX) vm.startPlex()
            else vm.showAudiobookshelfForm()
        }
    }
    var removeId by remember { mutableStateOf<String?>(null) }
    var renameRow by remember { mutableStateOf<RemoteSourceRow?>(null) }

    Scaffold(topBar = { TopAppBar(title = { Text("Remote sources") }, navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } }) }) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("Connect Audiobookshelf or Plex servers. Each source keeps its own libraries and sign-in.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            state.rows.forEach { row ->
                SourceRow(
                    row = row,
                    onBrowse = onBrowseLibrary,
                    onRename = { renameRow = row },
                    onReconnect = {
                        if (row.status.authState == app.storywire.player.di.RemoteConnectionAuthState.NEEDS_SIGN_IN) {
                            signInId = row.connectionId
                            if (row.status.config.provider == RemoteProvider.PLEX) vm.startPlex()
                            else vm.showAudiobookshelfForm()
                        } else vm.reconnect(row.connectionId)
                    },
                    onRemove = { removeId = row.connectionId },
                    onSetLibraryEnabled = { libraryId, enabled -> vm.setLibraryEnabled(row.connectionId, libraryId, enabled) },
                    onSetProgressSyncEnabled = { enabled -> vm.setProgressSyncEnabled(row.connectionId, enabled) },
                )
            }
            if (state.rows.isEmpty()) Text("No remote sources yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            SecondaryAction(onClick = { signInId = null; vm.showAudiobookshelfForm() }, enabled = !state.isBusy, modifier = Modifier.fillMaxWidth()) { Text("Add Audiobookshelf") }
            SecondaryAction(onClick = vm::startPlex, enabled = !state.isBusy, modifier = Modifier.fillMaxWidth()) { Text("Add Plex") }
            if (state.addMode == null) {
                state.errorMessage?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
            if (state.isBusy) Row(verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.padding(end = 8.dp)); Text("Updating sources…") }
        }
    }

    when (state.addMode) {
        AddSourceMode.AUDIOBOOKSHELF -> AudiobookshelfAddDialog(
            onDismiss = vm::dismissAdd,
            onAdd = vm::addAudiobookshelf,
            source = source?.takeIf { it.provider == RemoteProvider.AUDIOBOOKSHELF },
            errorMessage = state.errorMessage,
            busy = state.isBusy,
            onFieldChanged = vm::clearError,
        )
        AddSourceMode.PLEX -> PlexServerDialog(state.plexServers, state.isBusy, state.errorMessage, onDismiss = vm::dismissAdd, onSelect = vm::selectPlexServer)
        null -> Unit
    }
    removeId?.let { id ->
        AlertDialog(
            onDismissRequest = { removeId = null },
            title = { Text("Remove source?") },
            text = { Text(remoteSourceRemovalDescription()) },
            confirmButton = { TextButton(onClick = { vm.remove(id); removeId = null }) { Text("Remove", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { removeId = null }) { Text("Cancel") } },
        )
    }
    renameRow?.let { row -> RenameDialog(row.label, onDismiss = { renameRow = null }, onSave = { label -> vm.rename(row.connectionId, label); renameRow = null }) }
}

@Composable
private fun SourceRow(
    row: RemoteSourceRow,
    onBrowse: () -> Unit,
    onRename: () -> Unit,
    onReconnect: () -> Unit,
    onRemove: () -> Unit,
    onSetLibraryEnabled: (String, Boolean) -> Unit,
    onSetProgressSyncEnabled: (Boolean) -> Unit,
) {
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer, MaterialTheme.shapes.medium).padding(16.dp)) {
        Text(row.label, style = MaterialTheme.typography.titleMedium)
        Text("${row.providerLabel} · ${row.enabledLibraryDescription} · ${row.statusLabel}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        row.status.lastError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        if (row.supportsProgressSync) {
            SwitchSetting(
                label = "Sync progress with server",
                checked = row.syncProgress,
                description = "Pull and send listening position to this server. Conflicts ask before moving your place.",
                onChange = onSetProgressSyncEnabled,
            )
        }
        row.status.discoveredLibraries.forEach { library ->
            val checked = library.id in row.status.config.enabledLibraryIds
            Row(
                Modifier.fillMaxWidth().toggleable(
                    value = checked,
                    role = Role.Checkbox,
                    onValueChange = { onSetLibraryEnabled(library.id, it) },
                ).padding(vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Checkbox(checked = checked, onCheckedChange = null)
                Text(library.name)
            }
        }
        if (row.status.config.enabledLibraryIds.isNotEmpty()) {
            PrimaryAction(onClick = onBrowse, modifier = Modifier.fillMaxWidth()) { Text("Open library") }
        } else if (row.status.discoveredLibraries.isEmpty()) {
            Text("No libraries listed. Tap Reconnect to check again.")
        }
        Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
            BookTool(Icons.Filled.Edit, "Rename", onRename)
            BookTool(Icons.Filled.Refresh, if (row.statusLabel == "Needs sign-in") "Sign in" else "Reconnect", onReconnect)
            BookTool(Icons.Filled.Delete, "Remove", onRemove)
        }
    }
}

@Composable
private fun AudiobookshelfAddDialog(
    onDismiss: () -> Unit,
    onAdd: (String, String, String, String, Boolean) -> Unit,
    source: RemoteConnectionConfig?,
    errorMessage: String?,
    busy: Boolean,
    onFieldChanged: () -> Unit,
) {
    var server by rememberSaveable { mutableStateOf(source?.address.orEmpty()) }
    var username by rememberSaveable { mutableStateOf(source?.username.orEmpty()) }
    var password by rememberSaveable { mutableStateOf("") }
    var displayName by rememberSaveable { mutableStateOf(source?.displayName.orEmpty()) }
    var cleartext by rememberSaveable { mutableStateOf(false) }
    val isHttp = server.trimStart().lowercase().startsWith("http://")
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(if (source == null) "Add Audiobookshelf" else "Sign in to Audiobookshelf") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    server,
                    { server = it; onFieldChanged() },
                    shape = MaterialTheme.shapes.small,
                    label = { Text("Server URL") },
                    supportingText = { Text("Bare hostnames use HTTPS. Enter http:// for a plain-HTTP server.") },
                    singleLine = true,
                )
                OutlinedTextField(username, { username = it; onFieldChanged() }, shape = MaterialTheme.shapes.small, label = { Text("Username") }, singleLine = true)
                OutlinedTextField(password, { password = it; onFieldChanged() }, shape = MaterialTheme.shapes.small, label = { Text("Password") }, visualTransformation = PasswordVisualTransformation(), singleLine = true)
                OutlinedTextField(displayName, { displayName = it; onFieldChanged() }, shape = MaterialTheme.shapes.small, label = { Text("Display name") }, singleLine = true)
                if (isHttp) Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(cleartext, { cleartext = it; onFieldChanged() }); Text("I understand this sends credentials over HTTP.") }
                errorMessage?.let { message ->
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(message, modifier = Modifier.padding(12.dp), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        },
        confirmButton = {
            PrimaryAction(
                onClick = { onAdd(server, username, password, displayName, cleartext) },
                enabled = !busy && server.isNotBlank() && username.isNotBlank() && password.isNotBlank() && (!isHttp || cleartext),
            ) { Text(if (busy) "Connecting…" else "Connect") }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("Cancel") } },
    )
}

@Composable
private fun PlexServerDialog(
    servers: List<PlexSourceServer>,
    busy: Boolean,
    error: String?,
    onDismiss: () -> Unit,
    onSelect: (PlexSourceServer) -> Unit,
) {
    val connecting = busy && servers.isNotEmpty()
    var selected by remember { mutableStateOf<PlexSourceServer?>(null) }
    val colors = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = { if (!connecting) onDismiss() },
        title = { Text(if (servers.isEmpty()) "Sign in to Plex" else "Choose a Plex server") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (servers.isEmpty()) {
                    Text("Finish signing in to Plex. If the browser stays open, close it to return here.")
                } else {
                    Column(
                        Modifier.clip(MaterialTheme.shapes.medium).background(colors.surface),
                    ) {
                        servers.forEachIndexed { index, server ->
                            if (index > 0) {
                                HorizontalDivider(Modifier.padding(start = 48.dp), color = colors.outlineVariant)
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth()
                                    .clickable(enabled = !busy, role = Role.Button) {
                                        selected = server
                                        onSelect(server)
                                    }
                                    .padding(horizontal = 14.dp, vertical = 16.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Filled.Dns, null, Modifier.size(22.dp), tint = colors.primary)
                                Text(
                                    text = server.name,
                                    modifier = Modifier.weight(1f),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = colors.onSurface,
                                )
                                if (connecting && selected == server) {
                                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                                } else {
                                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = colors.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
                if (busy && servers.isEmpty()) CircularProgressIndicator(Modifier.padding(top = 12.dp))
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss, enabled = !connecting) { Text("Cancel") } },
    )
}

@Composable
private fun RenameDialog(initial: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var value by rememberSaveable { mutableStateOf(initial) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Rename source") }, text = { OutlinedTextField(value, { value = it }, shape = MaterialTheme.shapes.small, label = { Text("Display name") }) }, confirmButton = { PrimaryAction(onClick = { onSave(value) }, enabled = value.isNotBlank()) { Text("Save") } }, dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}
