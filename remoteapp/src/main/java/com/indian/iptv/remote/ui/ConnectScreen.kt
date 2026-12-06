package com.indian.iptv.remote.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.indian.iptv.remote.data.RemoteApi
import com.indian.iptv.remote.data.RemoteSettings
import kotlinx.coroutines.launch

/** Where the TV is and the token it expects, with a connection test. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConnectScreen(settings: RemoteSettings, onConnected: (String, String) -> Unit) {
    var host by remember { mutableStateOf(settings.host) }
    var token by remember { mutableStateOf(settings.token) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    Scaffold(topBar = { TopAppBar(title = { Text("Connect to your TV") }) }) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(padding)
                .padding(16.dp),
        ) {
            Text(
                "On the TV, open Indian IPTV → Settings → Remote control and switch " +
                    "Phone remote control on. It shows the address and the token.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(16.dp))
            OutlinedTextField(
                value = host,
                onValueChange = { host = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("TV address") },
                placeholder = { Text("192.168.1.19") },
            )
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = token,
                onValueChange = { token = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("Token") },
                placeholder = { Text("abc123xy") },
            )
            Spacer(Modifier.height(16.dp))
            Button(
                onClick = {
                    settings.host = host
                    settings.token = token
                    busy = true
                    status = null
                    scope.launch {
                        val result = runCatching { RemoteApi(host, token).status() }
                        busy = false
                        result.onSuccess {
                            status = "Connected."
                            onConnected(host.trim(), token.trim())
                        }.onFailure {
                            status = "Couldn't connect: ${it.message ?: "unknown error"}"
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = !busy && host.isNotBlank() && token.isNotBlank(),
            ) { Text(if (busy) "Connecting…" else "Save & connect") }
            status?.let {
                Spacer(Modifier.height(12.dp))
                Text(it, color = MaterialTheme.colorScheme.primary)
            }
            Spacer(Modifier.height(24.dp))
            Text(
                "Both devices must be on the same Wi-Fi, and the TV app (or its player) " +
                    "has to be open — the server runs inside it. The token is required " +
                    "for every request, so nobody else on your network can change the channel.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
