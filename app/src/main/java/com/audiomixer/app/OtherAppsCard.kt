package com.audiomixer.app

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Slider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

@Composable
fun OtherAppsCard() {
    val context = LocalContext.current
    val status by FocusControl.status.collectAsStateWithLifecycle()
    val apps by FocusControl.apps.collectAsStateWithLifecycle()
    val message by FocusControl.message.collectAsStateWithLifecycle()
    val volumeReady by FocusControl.volumeReady.collectAsStateWithLifecycle()
    var showPicker by remember { mutableStateOf(false) }
    var helperStatus by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(volumeReady) {
        while (volumeReady) {
            helperStatus = FocusControl.volumeStatus()
            delay(2000)
        }
        helperStatus = null
    }

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Other apps", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(
                "Mix the volume of other apps and let them play together, for example YouTube " +
                    "with Spotify. This needs Shizuku, which you start via Wireless debugging.",
                style = MaterialTheme.typography.bodyMedium,
            )

            when (status) {
                FocusControl.Status.NOT_INSTALLED -> {
                    Hint("1. Install Shizuku from the Play Store.\n2. Turn on Developer options → Wireless debugging.\n3. Open Shizuku and start it (\"Start via Wireless debugging\").\n4. Come back here.")
                    Button(onClick = {
                        val pkg = FocusControl.SHIZUKU_PACKAGE
                        try {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$pkg")))
                        } catch (e: ActivityNotFoundException) {
                            context.startActivity(
                                Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=$pkg")),
                            )
                        }
                    }) { Text("Get Shizuku") }
                }

                FocusControl.Status.NOT_RUNNING -> {
                    Hint("Shizuku isn't running. Open it and start it via Wireless debugging (Wi-Fi must be on). You have to do this again after each reboot.")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { FocusControl.openShizuku(context) }) { Text("Open Shizuku") }
                        OutlinedButton(onClick = { FocusControl.refresh() }) { Text("Check again") }
                    }
                }

                FocusControl.Status.UNSUPPORTED -> {
                    Hint("Your Shizuku version is too old. Please update it.")
                }

                FocusControl.Status.NO_PERMISSION -> {
                    Hint("Shizuku is running. Allow Audio Mixer to use it.")
                    Button(onClick = { FocusControl.requestPermission() }) { Text("Allow in Shizuku") }
                }

                FocusControl.Status.READY -> {
                    if (apps.isEmpty()) {
                        Hint("No apps in the list yet. Add one below.")
                    }
                    apps.forEach { app ->
                        AppRow(app, volumeReady)
                        HorizontalDivider()
                    }
                    Hint(
                        when {
                            !volumeReady -> "Volume control: starting helper…"
                            helperStatus != null -> "Volume control: $helperStatus"
                            else -> "Volume control: ready"
                        },
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { showPicker = true }) {
                            Icon(Icons.Filled.Add, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Add app")
                        }
                        if (apps.any { it.blocked == true || it.volume < 1f }) {
                            TextButton(onClick = { FocusControl.resetAll() }) { Text("Reset all") }
                        }
                    }
                    Hint(
                        "Switch: turn it on for the app you start second, so it doesn't pause the " +
                            "first one. If that app then refuses to play, try the switch on the other " +
                            "app instead. Volume sliders lower an app relative to the phone's media " +
                            "volume; they keep working after you close Audio Mixer until the phone restarts.",
                    )
                }
            }

            message?.let {
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
        }
    }

    if (showPicker) {
        AppPickerDialog(
            onDismiss = { showPicker = false },
            onPick = {
                showPicker = false
                FocusControl.addApp(it)
            },
        )
    }
}

@Composable
private fun AppRow(app: FocusControl.AppEntry, volumeReady: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(app.label, style = MaterialTheme.typography.bodyLarge)
            Text(
                when (app.blocked) {
                    true -> "Won't pause other audio"
                    false -> "Normal (pauses other audio)"
                    null -> "Unknown"
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (app.blocked == true) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (app.busy) {
            CircularProgressIndicator(Modifier.width(24.dp).height(24.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(12.dp))
        }
        Switch(
            checked = app.blocked == true,
            onCheckedChange = { FocusControl.setBlocked(app.packageName, it) },
            enabled = !app.busy,
        )
        IconButton(onClick = { FocusControl.removeApp(app.packageName) }, enabled = !app.busy) {
            Icon(Icons.Filled.Close, contentDescription = "Remove ${app.label}")
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Volume", style = MaterialTheme.typography.labelLarge, modifier = Modifier.width(64.dp))
        Slider(
            value = app.volume,
            onValueChange = { FocusControl.setVolume(app.packageName, it) },
            enabled = volumeReady,
            modifier = Modifier.weight(1f),
        )
        Text(
            "${(app.volume * 100).roundToInt()}%",
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.width(44.dp).padding(start = 8.dp),
        )
    }
}

@Composable
private fun AppPickerDialog(onDismiss: () -> Unit, onPick: (String) -> Unit) {
    var query by remember { mutableStateOf("") }
    val installed by produceState<List<FocusControl.InstalledApp>?>(initialValue = null) {
        value = FocusControl.installedApps()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add app") },
        text = {
            Column {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    placeholder = { Text("Search") },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                val list = installed
                if (list == null) {
                    CircularProgressIndicator()
                } else {
                    val filtered = list.filter {
                        query.isBlank() || it.label.contains(query, ignoreCase = true) ||
                            it.packageName.contains(query, ignoreCase = true)
                    }
                    LazyColumn(Modifier.height(360.dp)) {
                        items(filtered, key = { it.packageName }) { app ->
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .clickable { onPick(app.packageName) }
                                    .padding(vertical = 10.dp),
                            ) {
                                Text(app.label, style = MaterialTheme.typography.bodyLarge)
                                Text(app.packageName, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            HorizontalDivider()
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
