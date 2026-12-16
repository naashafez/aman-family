package com.amanfamily.app.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import com.amanfamily.app.AmanApp
import com.amanfamily.app.BuildConfig
import com.amanfamily.app.R
import com.amanfamily.app.data.AmanJson
import com.amanfamily.app.data.Role
import com.amanfamily.app.guard.Notifier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

@Serializable
data class Release(
    val available: Boolean = false,
    @SerialName("version_code") val versionCode: Int = 0,
    @SerialName("version_name") val versionName: String = "",
    val sha256: String = "",
    val size: Long = 0,
    val url: String = "",
)

enum class UpdatePhase { IDLE, DOWNLOADING, READY, INSTALLING, FAILED }

data class UpdateState(val release: Release? = null, val phase: UpdatePhase = UpdatePhase.IDLE, val progress: Float = 0f) {
    val newer: Boolean get() = release != null && Updater.isNewer(release)
}

/**
 * Keeps the app up to date without the Play Store: the server says which version is newest,
 * the phone downloads it, checks its fingerprint (SHA-256) and hands it to Android's installer.
 * Android only accepts it when it is signed with the same key as the installed app.
 */
object Updater {
    private const val TAG = "AmanUpdate"
    private val _state = MutableStateFlow(UpdateState())
    val state: StateFlow<UpdateState> = _state
    private val lock = Mutex()
    private val http by lazy {
        OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS)
            .followRedirects(true).followSslRedirects(true).build()
    }

    fun isNewer(r: Release) = r.available && r.versionCode > BuildConfig.VERSION_CODE

    /** Version code a phone reports as text ("2.1.71-dev" → 2071); 0 when unknown. */
    fun codeOf(versionName: String): Int =
        Regex("""^2\.1\.(\d+)""").find(versionName)?.groupValues?.get(1)?.toIntOrNull()?.let { 2000 + it } ?: 0

    private fun sp(c: Context) = c.getSharedPreferences("aman_update", Context.MODE_PRIVATE)

    /** While our own update is being installed, the guard lets the installer screens through. */
    /** True while Android's installer is updating this app; ends as soon as the new version runs. */
    fun installing(c: Context) = sp(c).getLong("installing_until", 0) > System.currentTimeMillis() &&
        sp(c).getLong("installing_from", BuildConfig.VERSION_CODE.toLong()) == BuildConfig.VERSION_CODE.toLong()

    /** Android finished installing us: the installer is no longer allowed past the guard. */
    fun installDone(c: Context) = sp(c).edit().remove("installing_until").remove("installing_from").apply()

    private fun allowInstallerFor(c: Context, minutes: Int) = sp(c).edit()
        .putLong("installing_until", System.currentTimeMillis() + minutes * 60_000L)
        .putLong("installing_from", BuildConfig.VERSION_CODE.toLong()).apply()

    private fun base() = BuildConfig.API_URL.trimEnd('/')

    /** Asks the server for the newest version (at most every [minAgeMs]). */
    suspend fun check(c: Context, minAgeMs: Long = 30 * 60_000L): Release? = withContext(Dispatchers.IO) {
        val last = sp(c).getLong("checked_at", 0)
        val cached = _state.value.release
        if (cached != null && System.currentTimeMillis() - last < minAgeMs) return@withContext cached
        try {
            http.newCall(Request.Builder().url(base() + "/v1/app/latest").build()).execute().use { r ->
                if (!r.isSuccessful) return@withContext cached
                val rel = AmanJson.decodeFromString(Release.serializer(), r.body?.string().orEmpty())
                sp(c).edit().putLong("checked_at", System.currentTimeMillis()).apply()
                _state.update { s -> if (s.phase == UpdatePhase.IDLE || s.release?.versionCode != rel.versionCode) UpdateState(rel) else s.copy(release = rel) }
                if (isNewer(rel) && apkFile(c, rel).exists() && _state.value.phase == UpdatePhase.IDLE)
                    _state.update { it.copy(phase = UpdatePhase.READY, progress = 1f) }
                rel
            }
        } catch (e: Exception) {
            Log.w(TAG, "check failed: $e"); cached
        }
    }

    private fun apkFile(c: Context, r: Release) = File(File(c.filesDir, "update"), "aman-${r.versionCode}.apk")

    /** Downloads the newest app and checks its fingerprint. Returns the file, or null. */
    suspend fun download(c: Context): File? = lock.withLock {
        val r = _state.value.release?.takeIf { isNewer(it) } ?: check(c, 0)?.takeIf { isNewer(it) } ?: return null
        withContext(Dispatchers.IO) {
            val dir = File(c.filesDir, "update").apply { mkdirs() }
            val out = apkFile(c, r)
            if (out.exists() && sha256(out) == r.sha256) {
                _state.update { it.copy(phase = UpdatePhase.READY, progress = 1f) }
                return@withContext out
            }
            dir.listFiles()?.forEach { it.delete() } // older downloads
            _state.update { it.copy(phase = UpdatePhase.DOWNLOADING, progress = 0f) }
            val part = File(dir, "download.part")
            try {
                http.newCall(Request.Builder().url(base() + r.url).build()).execute().use { resp ->
                    if (!resp.isSuccessful) error("http ${resp.code}")
                    val body = resp.body ?: error("empty")
                    val total = body.contentLength().takeIf { it > 0 } ?: r.size
                    val md = MessageDigest.getInstance("SHA-256")
                    var done = 0L
                    body.byteStream().use { input ->
                        part.outputStream().use { o ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                o.write(buf, 0, n); md.update(buf, 0, n); done += n
                                if (total > 0) _state.update { it.copy(progress = (done.toFloat() / total).coerceIn(0f, 1f)) }
                            }
                        }
                    }
                    val sum = md.digest().joinToString("") { "%02x".format(it) }
                    if (sum != r.sha256) error("fingerprint mismatch")
                }
                part.renameTo(out)
                _state.update { it.copy(phase = UpdatePhase.READY, progress = 1f) }
                out
            } catch (e: Exception) {
                Log.w(TAG, "download failed: $e")
                part.delete()
                _state.update { it.copy(phase = UpdatePhase.FAILED) }
                null
            }
        }
    }

    private fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { i -> val b = ByteArray(64 * 1024); while (true) { val n = i.read(b); if (n < 0) break; md.update(b, 0, n) } }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    fun canInstall(c: Context) = Build.VERSION.SDK_INT < 26 || c.packageManager.canRequestPackageInstalls()

    /** The one-time "allow installing updates" screen in Settings. */
    fun permissionIntent(c: Context): Intent {
        allowInstallerFor(c, 3)
        return Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + c.packageName))
    }

    /** Hands the downloaded file to Android's installer, which asks for one tap to confirm. */
    suspend fun install(c: Context): Boolean {
        val file = download(c) ?: return false
        return withContext(Dispatchers.IO) {
            try {
                allowInstallerFor(c, 5)
                val pi = c.packageManager.packageInstaller
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
                params.setAppPackageName(c.packageName)
                params.setSize(file.length())
                if (Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
                val id = pi.createSession(params)
                pi.openSession(id).use { s ->
                    s.openWrite("aman.apk", 0, file.length()).use { o -> file.inputStream().use { it.copyTo(o) }; s.fsync(o) }
                    val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                    val cb = PendingIntent.getBroadcast(c, 7, Intent(c, UpdateReceiver::class.java).setPackage(c.packageName), flags)
                    s.commit(cb.intentSender)
                }
                _state.update { it.copy(phase = UpdatePhase.INSTALLING) }
                true
            } catch (e: Exception) {
                Log.w(TAG, "install failed: $e")
                _state.update { it.copy(phase = UpdatePhase.FAILED) }
                false
            }
        }
    }

    internal fun installFinished(ok: Boolean) {
        _state.update { it.copy(phase = if (ok) UpdatePhase.IDLE else UpdatePhase.READY) }
    }

    private fun unmetered(c: Context): Boolean {
        val cm = c.getSystemService(ConnectivityManager::class.java) ?: return false
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    /**
     * Background step on the child's phone: download a newer version on Wi-Fi (or on any network
     * when a parent asked), then tell the child it is ready to install.
     */
    suspend fun auto(app: AmanApp, askedByParent: Boolean = false) {
        val r = check(app, if (askedByParent) 0 else 6 * 3600_000L) ?: return
        if (!isNewer(r)) return
        if (app.prefs.role != Role.CHILD && !askedByParent) return
        if (!askedByParent && !unmetered(app)) return
        download(app) ?: return
        val notified = sp(app).getInt("notified", 0)
        if (notified != r.versionCode || askedByParent) {
            sp(app).edit().putInt("notified", r.versionCode).apply()
            Notifier.show(app, 4100, app.getString(R.string.update_ready_title), app.getString(R.string.update_ready_text))
        }
    }
}

/** Android tells us how the install went; when it needs the user's tap, we show its screen. */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -999)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                else intent.getParcelableExtra(Intent.EXTRA_INTENT)
                confirm?.let { c.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }
            PackageInstaller.STATUS_SUCCESS -> Updater.installFinished(true)
            else -> {
                Log.w("AmanUpdate", "install status ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
                Updater.installFinished(false)
            }
        }
    }
}
