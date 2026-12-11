package com.audiomixer.app

import android.media.AudioPlaybackConfiguration
import android.os.IBinder
import java.lang.reflect.Method
import java.util.concurrent.ConcurrentHashMap
import kotlin.system.exitProcess

/**
 * Per-app volume for *other* apps. This class does not run in the app's own
 * process: Shizuku starts it in a separate process that has shell (ADB)
 * rights, so it holds MODIFY_AUDIO_ROUTING.
 *
 * With that permission, AudioService.getActivePlaybackConfigurations() also
 * returns a handle to each app's player. PlayerProxy.setVolume() then sets a
 * volume multiplier on that player, separate from the app's own volume (the
 * system uses the same mechanism for ducking). New players appear whenever an
 * app recreates its audio output, so the list is checked twice a second.
 */
class VolumeUserService : IVolumeService.Stub() {

    private val lock = Any()
    private val targets = ConcurrentHashMap<Int, Float>()  // uid -> gain
    private val applied = HashMap<Int, Float>()            // player id -> gain last applied

    @Volatile
    private var lastStatus = "starting"

    private val audioService: Any
    private val getConfigs: Method
    private val getClientUid: Method = AudioPlaybackConfiguration::class.java.getMethod("getClientUid")
    private val getPlayerId: Method = AudioPlaybackConfiguration::class.java.getMethod("getPlayerInterfaceId")
    private val getPlayerProxy: Method = AudioPlaybackConfiguration::class.java.getMethod("getPlayerProxy")
    private val setVolume: Method =
        Class.forName("android.media.PlayerProxy").getMethod("setVolume", Float::class.javaPrimitiveType)

    init {
        val binder = Class.forName("android.os.ServiceManager")
            .getMethod("getService", String::class.java)
            .invoke(null, "audio") as IBinder
        audioService = Class.forName("android.media.IAudioService\$Stub")
            .getMethod("asInterface", IBinder::class.java)
            .invoke(null, binder)!!
        getConfigs = Class.forName("android.media.IAudioService").getMethod("getActivePlaybackConfigurations")

        Thread({
            while (true) {
                try {
                    synchronized(lock) { applyNow() }
                } catch (t: Throwable) {
                    lastStatus = "error: ${t.cause ?: t}"
                }
                try {
                    Thread.sleep(500)
                } catch (_: InterruptedException) {
                }
            }
        }, "app-volume").apply { isDaemon = true }.start()
    }

    override fun destroy() {
        exitProcess(0)
    }

    override fun setAppVolume(uid: Int, gain: Float) {
        targets[uid] = gain.coerceIn(0f, 1f)
        try {
            synchronized(lock) { applyNow() }
        } catch (t: Throwable) {
            lastStatus = "error: ${t.cause ?: t}"
        }
    }

    override fun status(): String = lastStatus

    private fun applyNow() {
        @Suppress("UNCHECKED_CAST")
        val configs = getConfigs.invoke(audioService) as List<AudioPlaybackConfiguration>
        val seen = HashSet<Int>()
        var controlled = 0
        for (config in configs) {
            val uid = getClientUid.invoke(config) as Int
            val gain = targets[uid] ?: continue
            val playerId = getPlayerId.invoke(config) as Int
            seen += playerId
            controlled++
            if (applied[playerId] == gain) continue
            val proxy = getPlayerProxy.invoke(config) ?: continue
            try {
                setVolume.invoke(proxy, gain)
                applied[playerId] = gain
            } catch (_: Exception) {
                // The player was released in the meantime.
            }
        }
        applied.keys.retainAll(seen)
        lastStatus = "controlling $controlled audio stream${if (controlled == 1) "" else "s"}"
    }
}
