package com.audiomixer.app

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.ParcelFileDescriptor
import androidx.core.content.pm.PackageInfoCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.shizuku.server.IShizukuService
import rikka.shizuku.Shizuku

/**
 * Control over other apps (YouTube, Spotify, ...), through Shizuku:
 *
 * 1. Volume per app: done by [VolumeUserService], which Shizuku runs with shell rights.
 * 2. Playing at the same time: done by denying them
 * the TAKE_AUDIO_FOCUS app-op, so they can no longer make the app that is
 * already playing pause. Changing an app-op of another app needs shell (ADB)
 * rights, which Shizuku provides.
 *
 * Equivalent to: adb shell cmd appops set <package> TAKE_AUDIO_FOCUS ignore
 */
object FocusControl {

    const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
    private const val PERMISSION_REQUEST_CODE = 4711
    private const val OP = "TAKE_AUDIO_FOCUS"

    private val SUGGESTED_APPS = listOf(
        "com.google.android.youtube",
        "com.google.android.apps.youtube.music",
        "com.spotify.music",
    )

    enum class Status { NOT_INSTALLED, NOT_RUNNING, UNSUPPORTED, NO_PERMISSION, READY }

    data class AppEntry(
        val packageName: String,
        val label: String,
        /** true = this app can no longer pause other apps; null = unknown. */
        val blocked: Boolean? = null,
        val busy: Boolean = false,
        val uid: Int = -1,
        /** Volume fader position 0..1 (1 = unchanged). */
        val volume: Float = 1f,
    )

    data class InstalledApp(val packageName: String, val label: String)

    private lateinit var appContext: Context
    private lateinit var prefs: SharedPreferences
    private val scope = MainScope()

    private val _status = MutableStateFlow(Status.NOT_RUNNING)
    val status: StateFlow<Status> = _status.asStateFlow()

    private val _apps = MutableStateFlow<List<AppEntry>>(emptyList())
    val apps: StateFlow<List<AppEntry>> = _apps.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    /** True when the volume helper process is connected. */
    private val _volumeReady = MutableStateFlow(false)
    val volumeReady: StateFlow<Boolean> = _volumeReady.asStateFlow()

    @Volatile
    private var volumeService: IVolumeService? = null
    private var volumeBindRequested = false
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val volumeDispatcher = Dispatchers.IO.limitedParallelism(1)

    private val volumeConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            if (binder == null || !binder.pingBinder()) return
            volumeService = IVolumeService.Stub.asInterface(binder)
            _volumeReady.value = true
            // Re-send every saved volume (the helper may have been restarted).
            _apps.value.forEach { sendVolume(it) }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            volumeService = null
            _volumeReady.value = false
            volumeBindRequested = false
        }
    }

    private val binderReceived = Shizuku.OnBinderReceivedListener { refresh() }
    private val binderDead = Shizuku.OnBinderDeadListener {
        volumeService = null
        _volumeReady.value = false
        volumeBindRequested = false
        refresh()
    }
    private val permissionResult = Shizuku.OnRequestPermissionResultListener { _, _ -> refresh() }

    fun init(context: Context) {
        if (::appContext.isInitialized) return
        appContext = context.applicationContext
        prefs = appContext.getSharedPreferences("focus_control", Context.MODE_PRIVATE)

        val saved = prefs.getStringSet("packages", null)
        val packages = saved ?: SUGGESTED_APPS.filter { isInstalled(it) }.toSet()
        _apps.value = packages.filter { isInstalled(it) }
            .map { newEntry(it) }
            .sortedBy { it.label.lowercase() }

        Shizuku.addBinderReceivedListenerSticky(binderReceived)
        Shizuku.addBinderDeadListener(binderDead)
        Shizuku.addRequestPermissionResultListener(permissionResult)
        refresh()
    }

    /** Re-checks Shizuku and, if usable, reads the current setting of every listed app. */
    fun refresh() {
        scope.launch {
            _status.value = currentStatus()
            if (_status.value == Status.READY) {
                ensureVolumeService()
                _apps.value.forEach { readMode(it.packageName) }
            }
        }
    }

    private fun currentStatus(): Status = try {
        when {
            !Shizuku.pingBinder() ->
                if (isInstalled(SHIZUKU_PACKAGE)) Status.NOT_RUNNING else Status.NOT_INSTALLED
            Shizuku.isPreV11() -> Status.UNSUPPORTED
            Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED -> Status.NO_PERMISSION
            else -> Status.READY
        }
    } catch (e: Exception) {
        Status.NOT_RUNNING
    }

    fun requestPermission() {
        try {
            Shizuku.requestPermission(PERMISSION_REQUEST_CODE)
        } catch (e: Exception) {
            _message.value = "Could not ask Shizuku for permission: ${e.message}"
        }
    }

    fun openShizuku(context: Context) {
        val intent = context.packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE)
        if (intent != null) context.startActivity(intent)
    }

    fun setBlocked(packageName: String, blocked: Boolean) {
        scope.launch {
            updateEntry(packageName) { it.copy(busy = true) }
            val result = exec("cmd", "appops", "set", packageName, OP, if (blocked) "ignore" else "default")
            if (result.first != 0) {
                _message.value = "Changing ${labelFor(packageName)} failed: ${result.second.trim()}"
            } else {
                _message.value = null
            }
            readMode(packageName)
        }
    }

    /** Puts every listed app back to normal: may pause others again, volume 100%. */
    fun resetAll() {
        _apps.value.filter { it.blocked == true }.forEach { setBlocked(it.packageName, false) }
        _apps.value.forEach { setVolume(it.packageName, 1f) }
    }

    fun setVolume(packageName: String, volume: Float) {
        val v = volume.coerceIn(0f, 1f)
        updateEntry(packageName) { it.copy(volume = v) }
        prefs.edit().putFloat("volume_$packageName", v).apply()
        _apps.value.firstOrNull { it.packageName == packageName }?.let { sendVolume(it) }
    }

    /** Diagnostic text from the volume helper, e.g. "controlling 2 audio streams". */
    suspend fun volumeStatus(): String? = withContext(volumeDispatcher) {
        try {
            volumeService?.status()
        } catch (e: Exception) {
            null
        }
    }

    private fun sendVolume(entry: AppEntry) {
        val service = volumeService ?: return
        if (entry.uid < 0) return
        scope.launch(volumeDispatcher) {
            try {
                service.setAppVolume(entry.uid, MixerService.faderToGain(entry.volume))
            } catch (e: Exception) {
                _message.value = "Setting the volume of ${entry.label} failed: ${e.message}"
            }
        }
    }

    private fun ensureVolumeService() {
        if (volumeBindRequested) return
        try {
            val version = PackageInfoCompat.getLongVersionCode(
                appContext.packageManager.getPackageInfo(appContext.packageName, 0),
            ).toInt()
            val args = Shizuku.UserServiceArgs(
                ComponentName(appContext.packageName, VolumeUserService::class.java.name),
            )
                // Keeps running when Audio Mixer is closed, so volumes stay applied
                // when YouTube or Spotify open a new audio stream.
                .daemon(true)
                .processNameSuffix("volume")
                .debuggable(false)
                .version(version)
            Shizuku.bindUserService(args, volumeConnection)
            volumeBindRequested = true
        } catch (e: Exception) {
            _message.value = "Could not start the volume helper: ${e.message}"
        }
    }

    fun addApp(packageName: String) {
        if (_apps.value.any { it.packageName == packageName }) return
        _apps.update { (it + newEntry(packageName)).sortedBy { e -> e.label.lowercase() } }
        savePackages()
        if (_status.value == Status.READY) scope.launch { readMode(packageName) }
    }

    /** Removes an app from the list, restoring its normal behaviour first. */
    fun removeApp(packageName: String) {
        scope.launch {
            val entry = _apps.value.firstOrNull { it.packageName == packageName } ?: return@launch
            if (entry.blocked == true && _status.value == Status.READY) {
                exec("cmd", "appops", "set", packageName, OP, "default")
            }
            if (entry.volume < 1f) setVolume(packageName, 1f)
            prefs.edit().remove("volume_$packageName").apply()
            _apps.update { list -> list.filterNot { it.packageName == packageName } }
            savePackages()
        }
    }

    /** Launcher apps that are not in the list yet, for the "Add app" picker. */
    suspend fun installedApps(): List<InstalledApp> = withContext(Dispatchers.IO) {
        val pm = appContext.packageManager
        val listed = _apps.value.map { it.packageName }.toSet()
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        @Suppress("DEPRECATION")
        pm.queryIntentActivities(launcher, 0)
            .map { it.activityInfo.packageName }
            .distinct()
            .filter { it != appContext.packageName && it !in listed }
            .map { InstalledApp(it, labelFor(it)) }
            .sortedBy { it.label.lowercase() }
    }

    // ------------------------------------------------------------------ internals

    private suspend fun readMode(packageName: String) {
        val (code, output) = exec("cmd", "appops", "get", packageName, OP)
        // Output looks like "TAKE_AUDIO_FOCUS: ignore; time=..." or "No operations."
        val blocked = if (code == 0) {
            Regex("$OP: (\\w+)").findAll(output)
                .any { it.groupValues[1] in setOf("ignore", "deny", "errored") }
        } else {
            null
        }
        updateEntry(packageName) { it.copy(blocked = blocked, busy = false) }
    }

    /** Runs a command as the shell user through Shizuku; returns exit code and combined output. */
    private suspend fun exec(vararg command: String): Pair<Int, String> = withContext(Dispatchers.IO) {
        try {
            val service = IShizukuService.Stub.asInterface(Shizuku.getBinder())
                ?: return@withContext -1 to "Shizuku is not running"
            val process = service.newProcess(arrayOf(*command), null, null)
            val out = ParcelFileDescriptor.AutoCloseInputStream(process.inputStream)
                .bufferedReader().use { it.readText() }
            val err = ParcelFileDescriptor.AutoCloseInputStream(process.errorStream)
                .bufferedReader().use { it.readText() }
            val code = process.waitFor()
            code to (out + err)
        } catch (e: Exception) {
            -1 to (e.message ?: e.toString())
        }
    }

    private fun updateEntry(packageName: String, change: (AppEntry) -> AppEntry) {
        _apps.update { list -> list.map { if (it.packageName == packageName) change(it) else it } }
    }

    private fun savePackages() {
        prefs.edit().putStringSet("packages", _apps.value.map { it.packageName }.toSet()).apply()
    }

    private fun newEntry(packageName: String) = AppEntry(
        packageName = packageName,
        label = labelFor(packageName),
        uid = uidFor(packageName),
        volume = prefs.getFloat("volume_$packageName", 1f),
    )

    private fun uidFor(packageName: String): Int = try {
        appContext.packageManager.getApplicationInfo(packageName, 0).uid
    } catch (e: PackageManager.NameNotFoundException) {
        -1
    }

    private fun isInstalled(packageName: String): Boolean = try {
        appContext.packageManager.getPackageInfo(packageName, 0)
        true
    } catch (e: PackageManager.NameNotFoundException) {
        false
    }

    private fun labelFor(packageName: String): String = try {
        val pm = appContext.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString()
    } catch (e: PackageManager.NameNotFoundException) {
        packageName
    }
}
