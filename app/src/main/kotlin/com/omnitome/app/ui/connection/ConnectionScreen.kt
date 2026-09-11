package com.omnitome.app.ui.connection

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.omnitome.app.di.RemoteConnectionState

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
) {
    val isHttp = server.trimStart().lowercase().startsWith("http://")
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Text("Audiobookshelf", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(4.dp))
        if (state.isConnected && state.config != null) {
            Text(state.config.address.baseUrl, style = MaterialTheme.typography.bodyMedium)
            Text("Signed in as ${state.config.username}", style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = onDisconnect) { Text("Disconnect") }
        } else {
            Text(
                "Works with a Cloudflare Tunnel, direct LAN address, Tailscale, or another reachable HTTP(S) endpoint.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = server,
                onValueChange = onServerChanged,
                label = { Text("Server URL") },
                supportingText = { Text("A missing scheme defaults to HTTPS.") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = username,
                onValueChange = onUsernameChanged,
                label = { Text("Username") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = password,
                onValueChange = onPasswordChanged,
                label = { Text("Password") },
                visualTransformation = PasswordVisualTransformation(),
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
            Button(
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
}
