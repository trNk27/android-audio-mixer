package com.audiomixer.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.provider.OpenableColumns
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlin.math.PI
import kotlin.math.cos

data class MixState(
    /** 0 = only deck A, 0.5 = both at full level, 1 = only deck B. */
    val crossfader: Float = 0.5f,
    /** Master fader position 0..1. */
    val master: Float = 1f,
)

/**
 * Holds both decks so playback keeps running while the app is in the
 * background or the screen is off. The activity binds to it to drive the UI.
 */
class MixerService : Service() {

    inner class LocalBinder : Binder() {
        val service: MixerService get() = this@MixerService
    }

    private val binder = LocalBinder()
    private var boundClients = 0
    private var isForeground = false
    private var lastNotificationText: String? = null

    lateinit var decks: List<Deck>
        private set

    private val _mix = MutableStateFlow(MixState())
    val mix: StateFlow<MixState> = _mix.asStateFlow()

    private lateinit var prefs: SharedPreferences

    override fun onCreate() {
        super.onCreate()
        prefs = getSharedPreferences("mixer", MODE_PRIVATE)
        createNotificationChannel()
        decks = listOf(
            Deck(this, "A", ::onDeckChanged),
            Deck(this, "B", ::onDeckChanged),
        )
        restore()
        applyGains()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PAUSE_ALL -> pauseAll()
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder {
        boundClients++
        return binder
    }

    override fun onRebind(intent: Intent?) {
        boundClients++
    }

    override fun onUnbind(intent: Intent?): Boolean {
        boundClients = (boundClients - 1).coerceAtLeast(0)
        save()
        if (boundClients == 0 && !anyActive()) stopSelf()
        return true
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        save()
        if (!anyActive()) stopSelf()
    }

    override fun onDestroy() {
        save()
        decks.forEach { it.release() }
        super.onDestroy()
    }

    // ---------------------------------------------------------------- mixing

    fun setCrossfader(value: Float) {
        _mix.update { it.copy(crossfader = value.coerceIn(0f, 1f)) }
        applyGains()
    }

    fun setMaster(value: Float) {
        _mix.update { it.copy(master = value.coerceIn(0f, 1f)) }
        applyGains()
    }

    fun playAll() = decks.forEach { it.play() }

    fun pauseAll() = decks.forEach { it.pause() }

    /** Starts both decks from the beginning at the same moment. */
    fun restartAll() {
        decks.forEach { if (it.hasMedia) it.seekTo(0) }
        playAll()
    }

    /** Gain actually applied to a deck, 0..1, after fader, mute, crossfader and master. */
    fun effectiveGain(index: Int): Float {
        val deck = decks[index].state.value
        if (deck.muted) return 0f
        val mix = _mix.value
        val x = mix.crossfader
        // Both decks are at full level in the middle; each fades out (cosine
        // curve) over the opposite half of the crossfader travel.
        val cross = if (index == 0) {
            if (x <= 0.5f) 1f else cos((x - 0.5f) * PI).toFloat()
        } else {
            if (x >= 0.5f) 1f else cos((0.5f - x) * PI).toFloat()
        }
        return (faderToGain(deck.volume) * cross * faderToGain(mix.master)).coerceIn(0f, 1f)
    }

    private fun applyGains() {
        if (!::decks.isInitialized) return
        decks.forEachIndexed { i, deck -> deck.player.volume = effectiveGain(i) }
    }

    private fun onDeckChanged() {
        if (!::decks.isInitialized) return
        applyGains()
        updateForeground()
    }

    // --------------------------------------------------------------- loading

    fun loadFile(index: Int, uri: Uri) {
        try {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: SecurityException) {
            // Not persistable: it still works for this session.
        }
        decks[index].load(uri, displayName(uri))
        save()
    }

    fun loadUrl(index: Int, url: String) {
        val uri = Uri.parse(url.trim())
        val name = uri.lastPathSegment?.takeIf { it.isNotBlank() } ?: uri.host ?: url
        decks[index].load(uri, name)
        save()
    }

    private fun displayName(uri: Uri): String {
        try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val name = c.getString(0)
                    if (!name.isNullOrBlank()) return name
                }
            }
        } catch (_: Exception) {
        }
        return uri.lastPathSegment ?: uri.toString()
    }

    // ----------------------------------------------------------- persistence

    private fun save() {
        if (!::decks.isInitialized) return
        prefs.edit().apply {
            putFloat("crossfader", _mix.value.crossfader)
            putFloat("master", _mix.value.master)
            decks.forEachIndexed { i, deck ->
                val s = deck.state.value
                putString("deck${i}_source", s.source)
                putString("deck${i}_title", s.title)
                putFloat("deck${i}_volume", s.volume)
                putBoolean("deck${i}_muted", s.muted)
                putBoolean("deck${i}_loop", s.loop)
                putLong("deck${i}_position", if (deck.hasMedia) deck.player.currentPosition else 0L)
            }
        }.apply()
    }

    private fun restore() {
        _mix.value = MixState(
            crossfader = prefs.getFloat("crossfader", 0.5f),
            master = prefs.getFloat("master", 1f),
        )
        decks.forEachIndexed { i, deck ->
            deck.setVolume(prefs.getFloat("deck${i}_volume", 0.8f))
            deck.setMuted(prefs.getBoolean("deck${i}_muted", false))
            deck.setLoop(prefs.getBoolean("deck${i}_loop", true))
            val source = prefs.getString("deck${i}_source", null)
            if (source != null) {
                deck.load(
                    Uri.parse(source),
                    prefs.getString("deck${i}_title", null) ?: source,
                    startPositionMs = prefs.getLong("deck${i}_position", 0L),
                    play = false,
                )
            }
        }
    }

    // ---------------------------------------------------------- notification

    private fun anyActive() = ::decks.isInitialized && decks.any { it.isActive }

    private fun updateForeground() {
        if (anyActive()) {
            val text = notificationText()
            if (!isForeground) {
                ServiceCompat.startForeground(
                    this,
                    NOTIFICATION_ID,
                    buildNotification(text),
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                    } else {
                        0
                    },
                )
                isForeground = true
                lastNotificationText = text
            } else if (text != lastNotificationText) {
                getSystemService(NotificationManager::class.java)
                    .notify(NOTIFICATION_ID, buildNotification(text))
                lastNotificationText = text
            }
        } else if (isForeground) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            isForeground = false
            lastNotificationText = null
            if (boundClients == 0) stopSelf()
        }
    }

    private fun notificationText(): String =
        decks.filter { it.isActive }.joinToString("  •  ") { "${it.label}: ${it.state.value.title ?: "—"}" }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(CHANNEL_ID, "Playback", NotificationManager.IMPORTANCE_LOW).apply {
            description = "Shown while the mixer is playing"
            setShowBadge(false)
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun buildNotification(text: String): Notification {
        val openApp = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val pauseAll = PendingIntent.getService(
            this, 1,
            Intent(this, MixerService::class.java).setAction(ACTION_PAUSE_ALL),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Audio Mixer is playing")
            .setContentText(text)
            .setContentIntent(openApp)
            .addAction(0, "Pause all", pauseAll)
            .setOngoing(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "playback"
        private const val NOTIFICATION_ID = 1
        const val ACTION_PAUSE_ALL = "com.audiomixer.app.PAUSE_ALL"

        /** Maps a linear fader position to gain with a squared curve, closer to how loudness is heard. */
        fun faderToGain(fader: Float): Float = fader * fader
    }
}
