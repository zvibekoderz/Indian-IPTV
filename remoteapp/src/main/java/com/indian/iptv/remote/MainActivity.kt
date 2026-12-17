package com.indian.iptv.remote

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.indian.iptv.remote.data.RemoteApi
import com.indian.iptv.remote.data.RemoteSettings
import com.indian.iptv.remote.ui.AddonsScreen
import com.indian.iptv.remote.ui.AppsScreen
import com.indian.iptv.remote.ui.ChannelsScreen
import com.indian.iptv.remote.ui.ConnectScreen
import com.indian.iptv.remote.ui.RemoteScreen
import com.indian.iptv.remote.ui.RemoteTheme
import com.indian.iptv.remote.ui.TvSettingsScreen

/**
 * Phone remote for the Android TV app.
 *
 * Remote controls, channels, installed apps, add-ons and settings.
 * The Connect tab is shown first until a TV has been entered.
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            RemoteTheme { RemoteRoot() }
        }
    }
}

private enum class Tab { Remote, Channels, Apps, Addons, TvSettings, Connect }

@Composable
private fun RemoteRoot() {
    val context = LocalContext.current
    val settings = remember { RemoteSettings(context) }
    var host by remember { mutableStateOf(settings.host) }
    var token by remember { mutableStateOf(settings.token) }
    var tab by remember {
        mutableStateOf(if (settings.isConfigured) Tab.Remote else Tab.Connect)
    }
    val api = remember(host, token) {
        if (host.isNotBlank() && token.isNotBlank()) RemoteApi(host, token) else null
    }

    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f)) {
            when (tab) {
                Tab.Remote -> RemoteScreen(api = api, settings = settings, onConnect = { tab = Tab.Connect })
                Tab.Channels -> ChannelsScreen(api = api, onConnect = { tab = Tab.Connect })
                Tab.Apps -> AppsScreen(api = api, onConnect = { tab = Tab.Connect })
                Tab.Addons -> AddonsScreen(api = api, onConnect = { tab = Tab.Connect })
                Tab.TvSettings -> TvSettingsScreen(api = api, onConnect = { tab = Tab.Connect })
                Tab.Connect -> ConnectScreen(
                    settings = settings,
                    onConnected = { newHost, newToken ->
                        host = newHost
                        token = newToken
                        tab = Tab.Remote
                    },
                )
            }
        }
        NavigationBar {
            NavigationBarItem(
                selected = tab == Tab.Remote,
                onClick = { tab = Tab.Remote },
                icon = { Icon(Icons.Filled.PlayArrow, contentDescription = null) },
                label = { Text("Remote") },
            )
            NavigationBarItem(
                selected = tab == Tab.Channels,
                onClick = { tab = Tab.Channels },
                icon = { Icon(Icons.Filled.List, contentDescription = null) },
                label = { Text("Channels") },
            )
            NavigationBarItem(
                selected = tab == Tab.Apps,
                onClick = { tab = Tab.Apps },
                icon = { Icon(Icons.Filled.Apps, contentDescription = null) },
                label = { Text("Apps") },
            )
            NavigationBarItem(
                selected = tab == Tab.Addons,
                onClick = { tab = Tab.Addons },
                icon = { Icon(Icons.Filled.PlayArrow, contentDescription = null) },
                label = { Text("Add-ons") },
            )
            NavigationBarItem(
                selected = tab == Tab.TvSettings,
                onClick = { tab = Tab.TvSettings },
                icon = { Icon(Icons.Filled.Settings, contentDescription = null) },
                label = { Text("TV settings") },
            )
            NavigationBarItem(
                selected = tab == Tab.Connect,
                onClick = { tab = Tab.Connect },
                icon = { Icon(Icons.Filled.Settings, contentDescription = null) },
                label = { Text("Connect") },
            )
        }
    }
}
