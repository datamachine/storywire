package app.storywire.player.ui.connection

import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import app.storywire.player.di.RemoteConnectionState
import app.storywire.player.ui.components.PrimaryAction

internal fun connectionPasswordKeyboardOptions() = KeyboardOptions(
    keyboardType = KeyboardType.Password,
    autoCorrectEnabled = false,
)

internal fun connectionPasswordVisualTransformation(passwordVisible: Boolean): VisualTransformation =
    if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation()

internal fun connectionPasswordVisibilityDescription(passwordVisible: Boolean): String =
    if (passwordVisible) "Hide password" else "Show password"

internal fun connectionIntroText(): String = "Connect to your audiobook server."

internal fun connectionHelpText(): String =
    "Use a reachable HTTPS server address. Cloudflare Tunnel, LAN, and Tailscale addresses are supported."

@Composable
fun ConnectionScreen(
    state: RemoteConnectionState,
    server: String,
    username: String,
    password: String,
    cleartextAcknowledged: Boolean,
    onServerChanged: (String) -> Unit,
    onUsernameChanged: (String) -> Unit,
    onPasswordChanged: (String) -> Unit,
    onCleartextAcknowledgedChanged: (Boolean) -> Unit,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    onBrowseLibrary: () -> Unit = {},
) {
    val isHttp = server.trimStart().lowercase().startsWith("http://")
    var passwordVisible by rememberSaveable { mutableStateOf(false) }
    var showHelp by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp).imePadding()) {
        val connected = state.connections.firstOrNull { it.authState == app.storywire.player.di.RemoteConnectionAuthState.CONNECTED }
        if (connected != null) {
            Text("Connected", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            Text(connected.config.address, style = MaterialTheme.typography.bodyMedium)
            Text("Signed in as ${connected.config.username.orEmpty()}", style = MaterialTheme.typography.bodySmall)
            Row {
                PrimaryAction(onClick = onBrowseLibrary) { Text("Open library") }
                TextButton(onClick = onDisconnect) { Text("Disconnect") }
            }
        } else {
            Text(
                connectionIntroText(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = { showHelp = true }) { Text("Connection help") }
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                shape = MaterialTheme.shapes.small,
                value = server,
                onValueChange = onServerChanged,
                label = { Text("Server URL") },
                supportingText = { Text("A missing scheme defaults to HTTPS.") },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                shape = MaterialTheme.shapes.small,
                value = username,
                onValueChange = onUsernameChanged,
                label = { Text("Username") },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                shape = MaterialTheme.shapes.small,
                value = password,
                onValueChange = onPasswordChanged,
                label = { Text("Password") },
                visualTransformation = connectionPasswordVisualTransformation(passwordVisible),
                keyboardOptions = connectionPasswordKeyboardOptions().copy(imeAction = ImeAction.Done),
                trailingIcon = {
                    IconButton(onClick = { passwordVisible = !passwordVisible }) {
                        Icon(
                            imageVector = if (passwordVisible) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                            contentDescription = connectionPasswordVisibilityDescription(passwordVisible),
                        )
                    }
                },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            if (isHttp) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = cleartextAcknowledged,
                        onCheckedChange = onCleartextAcknowledgedChanged,
                    )
                    Text("I understand this sends credentials over HTTP.")
                }
            }
            PrimaryAction(
                onClick = onConnect,
                enabled = !state.isBusy && server.isNotBlank() && username.isNotBlank() && password.isNotEmpty() &&
                    (!isHttp || cleartextAcknowledged),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(if (state.isBusy) "Connecting…" else "Connect")
            }
            state.errorMessage?.let {
                Spacer(Modifier.height(8.dp))
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
    if (showHelp) {
        AlertDialog(
            onDismissRequest = { showHelp = false },
            title = { Text("Connection help") },
            text = { Text(connectionHelpText()) },
            confirmButton = { TextButton(onClick = { showHelp = false }) { Text("Close") } },
        )
    }
}
