package com.audiomixer.app

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MixerScreen(service: MixerService) {
    Scaffold(
        topBar = { TopAppBar(title = { Text("Audio Mixer") }) },
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            service.decks.forEachIndexed { index, deck ->
                DeckCard(service, index, deck)
            }
            MasterCard(service)
            OtherAppsCard()
            Spacer(Modifier.size(8.dp))
        }
    }
}

@Composable
private fun DeckCard(service: MixerService, index: Int, deck: Deck) {
    val state by deck.state.collectAsStateWithLifecycle()
    val mix by service.mix.collectAsStateWithLifecycle()
    var showUrlDialog by remember { mutableStateOf(false) }

    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) service.loadFile(index, uri)
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (index == 0) MaterialTheme.colorScheme.primaryContainer
            else MaterialTheme.colorScheme.tertiaryContainer,
        ),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Deck ${deck.label}",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.width(12.dp))
                Text(
                    state.title ?: "No audio loaded",
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }

            state.error?.let {
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = { pickFile.launch(arrayOf("audio/*", "video/*")) }) {
                    Icon(Icons.Filled.FolderOpen, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Open file")
                }
                OutlinedButton(onClick = { showUrlDialog = true }) {
                    Icon(Icons.Filled.Link, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Stream URL")
                }
            }

            PositionBar(deck, state)

            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { deck.restart() }, enabled = deck.hasMedia) {
                    Icon(Icons.Filled.Replay, contentDescription = "Restart")
                }
                FilledIconButton(
                    onClick = { deck.togglePlay() },
                    enabled = deck.hasMedia,
                    modifier = Modifier.size(56.dp),
                ) {
                    Icon(
                        if (state.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        contentDescription = if (state.isPlaying) "Pause" else "Play",
                        modifier = Modifier.size(32.dp),
                    )
                }
                IconToggleButton(checked = state.loop, onCheckedChange = { deck.setLoop(it) }) {
                    Icon(
                        if (state.loop) Icons.Filled.RepeatOne else Icons.Filled.Repeat,
                        contentDescription = if (state.loop) "Loop on" else "Loop off",
                        tint = if (state.loop) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconToggleButton(checked = state.muted, onCheckedChange = { deck.setMuted(it) }) {
                    Icon(
                        if (state.muted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                        contentDescription = if (state.muted) "Unmute" else "Mute",
                        tint = if (state.muted) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.weight(1f))
                // Output level after mute, crossfader and master, for orientation.
                val out = remember(state, mix) { service.effectiveGain(index) }
                Text(
                    "out ${(out * 100).roundToInt()}%",
                    style = MaterialTheme.typography.labelMedium,
                )
            }

            LabeledSlider(
                label = "Volume",
                value = state.volume,
                onValueChange = { deck.setVolume(it) },
            )
        }
    }

    if (showUrlDialog) {
        UrlDialog(
            onDismiss = { showUrlDialog = false },
            onConfirm = { url ->
                showUrlDialog = false
                service.loadUrl(index, url)
            },
        )
    }
}

@Composable
private fun PositionBar(deck: Deck, state: DeckState) {
    var position by remember { mutableLongStateOf(0L) }
    var dragging by remember { mutableStateOf<Float?>(null) }

    LaunchedEffect(deck) {
        while (true) {
            position = deck.player.currentPosition
            delay(200)
        }
    }

    if (state.isBuffering) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
    }

    if (state.durationMs > 0 && state.isSeekable) {
        val duration = state.durationMs.toFloat()
        Slider(
            value = (dragging ?: position.toFloat()).coerceIn(0f, duration),
            valueRange = 0f..duration,
            onValueChange = { dragging = it },
            onValueChangeFinished = {
                dragging?.let { deck.seekTo(it.toLong()) }
                dragging = null
            },
        )
        Row {
            Text(formatTime(dragging?.toLong() ?: position), style = MaterialTheme.typography.labelSmall)
            Spacer(Modifier.weight(1f))
            Text(formatTime(state.durationMs), style = MaterialTheme.typography.labelSmall)
        }
    } else if (deck.hasMedia) {
        Text(
            "Live stream · ${formatTime(position)}",
            style = MaterialTheme.typography.labelSmall,
        )
    }
}

@Composable
private fun MasterCard(service: MixerService) {
    val mix by service.mix.collectAsStateWithLifecycle()

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Mixer", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)

            Text("Crossfader", style = MaterialTheme.typography.labelLarge)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("A", fontWeight = FontWeight.Bold)
                Slider(
                    value = mix.crossfader,
                    onValueChange = { service.setCrossfader(it) },
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 12.dp),
                )
                Text("B", fontWeight = FontWeight.Bold)
            }
            Row {
                TextButton(onClick = { service.setCrossfader(0f) }) { Text("A only") }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { service.setCrossfader(0.5f) }) { Text("Center") }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { service.setCrossfader(1f) }) { Text("B only") }
            }

            LabeledSlider(
                label = "Master",
                value = mix.master,
                onValueChange = { service.setMaster(it) },
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { service.playAll() }, modifier = Modifier.weight(1f)) {
                    Text("Play both")
                }
                OutlinedButton(onClick = { service.pauseAll() }, modifier = Modifier.weight(1f)) {
                    Text("Pause both")
                }
            }
            OutlinedButton(onClick = { service.restartAll() }, modifier = Modifier.fillMaxWidth()) {
                Text("Restart both together")
            }
        }
    }
}

@Composable
private fun LabeledSlider(label: String, value: Float, onValueChange: (Float) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.labelLarge, modifier = Modifier.width(64.dp))
        Slider(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier.weight(1f),
        )
        Text(
            "${(value * 100).roundToInt()}%",
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.width(44.dp).padding(start = 8.dp),
        )
    }
}

@Composable
private fun UrlDialog(onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var text by remember { mutableStateOf("https://") }
    val valid = text.startsWith("http://") || text.startsWith("https://")
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Stream URL") },
        text = {
            Column {
                Text(
                    "Direct link to an audio file or stream (MP3, AAC, OGG, internet radio, HLS .m3u8…).",
                    style = MaterialTheme.typography.bodySmall,
                )
                Spacer(Modifier.size(8.dp))
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(text) }, enabled = valid && text.length > 8) { Text("Load") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

private fun formatTime(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}
