package com.indian.iptv.remote.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.indian.iptv.remote.data.RemoteApi
import com.indian.iptv.remote.data.RemoteApp
import kotlinx.coroutines.launch

/** Browse and open the launchable apps installed on the paired TV. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppsScreen(api: RemoteApi?, onConnect: () -> Unit) {
    val scope = rememberCoroutineScope()
    var apps by remember { mutableStateOf<List<RemoteApp>>(emptyList()) }
    var query by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var refreshKey by remember { mutableIntStateOf(0) }
    var launching by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(api, refreshKey) {
        val client = api ?: return@LaunchedEffect
        loading = true
        runCatching { client.apps() }
            .onSuccess { apps = it; message = if (it.isEmpty()) "No launchable apps found." else null }
            .onFailure { message = it.message }
        loading = false
    }

    fun launch(app: RemoteApp) {
        val client = api ?: return
        scope.launch {
            launching = app.packageName
            runCatching { client.launchApp(app.packageName) }
                .onSuccess { ok ->
                    message = if (ok) "Opening ${app.label} on the TV…" else "Couldn't open ${app.label}."
                }
                .onFailure { message = it.message }
            launching = null
        }
    }

    val visible = remember(apps, query) {
        val term = query.trim()
        if (term.isEmpty()) apps else apps.filter {
            it.label.contains(term, true) || it.packageName.contains(term, true)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Apps on your TV") },
                actions = {
                    IconButton(onClick = { refreshKey++ }) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Refresh apps")
                    }
                },
            )
        },
    ) { padding ->
        if (api == null) {
            Column(Modifier.padding(24.dp)) {
                Text("Connect to your TV first.")
                Button(onClick = onConnect) { Text("Open Connect") }
            }
            return@Scaffold
        }
        Column(Modifier.fillMaxSize().padding(padding)) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                singleLine = true,
                label = { Text("Find an app") },
            )
            message?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
            if (loading) CircularProgressIndicator(Modifier.padding(16.dp))
            LazyColumn(Modifier.fillMaxSize()) {
                items(visible, key = { "${it.packageName}/${it.activityName}" }) { app ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { launch(app) }
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier
                                .size(44.dp)
                                .background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(10.dp)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Filled.Apps, contentDescription = null)
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                app.label,
                                style = MaterialTheme.typography.bodyLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                app.packageName,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (launching == app.packageName) {
                                Text(
                                    "Opening on the TV…",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
