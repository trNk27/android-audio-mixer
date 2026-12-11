package com.audiomixer.app

import android.content.Context
import android.net.Uri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class DeckState(
    val title: String? = null,
    val source: String? = null,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val durationMs: Long = 0L,
    val isSeekable: Boolean = false,
    /** Fader position 0..1 (not the raw gain; see [MixerService.applyGains]). */
    val volume: Float = 0.8f,
    val muted: Boolean = false,
    val loop: Boolean = true,
    val error: String? = null,
)

/**
 * One playback channel. Each deck owns its own ExoPlayer; Android mixes the
 * two output streams together, and the service sets each player's gain.
 */
class Deck(
    context: Context,
    val label: String,
    private val onChanged: () -> Unit,
) {
    val player: ExoPlayer = ExoPlayer.Builder(context)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                .build(),
            // Do not manage audio focus: otherwise each deck would pause the other.
            /* handleAudioFocus = */ false,
        )
        .setHandleAudioBecomingNoisy(true) // pause when headphones are unplugged
        .setWakeMode(C.WAKE_MODE_NETWORK)  // keep playing with the screen off
        .build()

    private val _state = MutableStateFlow(DeckState())
    val state: StateFlow<DeckState> = _state.asStateFlow()

    init {
        player.repeatMode = Player.REPEAT_MODE_ONE
        player.addListener(object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                sync()
            }

            override fun onPlayerError(error: PlaybackException) {
                _state.update { it.copy(error = error.localizedMessage ?: error.errorCodeName) }
            }
        })
    }

    private fun sync() {
        val duration = player.duration
        _state.update {
            it.copy(
                isPlaying = player.playWhenReady && player.playbackState != Player.STATE_ENDED,
                isBuffering = player.playbackState == Player.STATE_BUFFERING,
                durationMs = if (duration == C.TIME_UNSET) 0L else duration,
                isSeekable = player.isCurrentMediaItemSeekable,
            )
        }
        onChanged()
    }

    val hasMedia: Boolean get() = player.mediaItemCount > 0

    /** True while the deck wants to produce sound (used to keep the service in the foreground). */
    val isActive: Boolean
        get() = player.playWhenReady &&
            player.playbackState != Player.STATE_ENDED &&
            player.playbackState != Player.STATE_IDLE

    fun load(uri: Uri, title: String, startPositionMs: Long = 0L, play: Boolean = false) {
        _state.update { it.copy(title = title, source = uri.toString(), error = null) }
        player.setMediaItem(MediaItem.fromUri(uri), startPositionMs)
        player.prepare()
        player.playWhenReady = play
        onChanged()
    }

    fun play() {
        if (!hasMedia) return
        _state.update { it.copy(error = null) }
        when (player.playbackState) {
            Player.STATE_ENDED -> player.seekTo(0)
            Player.STATE_IDLE -> player.prepare() // retry after an error
        }
        player.play()
    }

    fun pause() = player.pause()

    fun togglePlay() = if (player.playWhenReady && player.playbackState != Player.STATE_ENDED) pause() else play()

    fun restart() {
        if (!hasMedia) return
        player.seekTo(0)
        play()
    }

    fun seekTo(positionMs: Long) = player.seekTo(positionMs)

    fun setVolume(value: Float) {
        _state.update { it.copy(volume = value.coerceIn(0f, 1f)) }
        onChanged()
    }

    fun setMuted(muted: Boolean) {
        _state.update { it.copy(muted = muted) }
        onChanged()
    }

    fun setLoop(loop: Boolean) {
        player.repeatMode = if (loop) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        _state.update { it.copy(loop = loop) }
        onChanged()
    }

    fun release() = player.release()
}
