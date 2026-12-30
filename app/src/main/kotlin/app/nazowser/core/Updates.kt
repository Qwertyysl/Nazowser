package app.nazowser.core

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import app.nazowser.App
import app.nazowser.BuildConfig
import app.nazowser.MainActivity
import app.nazowser.R
import app.nazowser.web.Tabs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONArray
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext

/** Finds, fetches and installs new versions of the app, from its releases on GitHub. */
object Updates {
    /** One release, with the APK that fits this phone. */
    data class Release(val version: String, val notes: String, val date: String, val url: String, val size: Long, val sha256: String)
    enum class State { IDLE, CHECKING, LOADING, READY, INSTALLING }
    data class Now(
        val state: State = State.IDLE, val releases: List<Release> = emptyList(), val checked: Long = 0,
        val done: Long = 0, val speed: Long = 0, val error: String? = null,
    ) {
        /** The newest there is, when that is newer than this app. */
        val newer get() = releases.firstOrNull()?.takeIf { compare(it.version, BuildConfig.VERSION_NAME) > 0 }
    }

    val now = MutableStateFlow(Now())
    var source = "https://api.github.com/repos/Qwertyysl/Nazowser/releases?per_page=15"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private val dir get() = File(App.it.cacheDir, "update")
    private fun file(r: Release) = File(dir, "nazowser-${r.version}.apk")

    /** 0.10.0 comes after 0.9.2. */
    fun compare(a: String, b: String): Int {
        val x = a.split('.').map { it.toIntOrNull() ?: 0 }
        val y = b.split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) (x.getOrElse(i) { 0 } compareTo y.getOrElse(i) { 0 }).let { if (it != 0) return it }
        return 0
    }

    /** Newest first. One whose APK is not there yet does not count. */
    fun parse(json: String, abis: List<String> = Build.SUPPORTED_ABIS.toList()): List<Release> {
        val all = JSONArray(json)
        return List(all.length()) { all.getJSONObject(it) }.filter { !it.optBoolean("draft") && !it.optBoolean("prerelease") }.mapNotNull { r ->
            val version = Regex("^v?(\\d+(\\.\\d+)+)$").find(r.getString("tag_name"))?.groupValues?.get(1) ?: return@mapNotNull null
            val files = r.getJSONArray("assets").let { a -> List(a.length()) { a.getJSONObject(it) } }.filter { it.optString("state", "uploaded") == "uploaded" }
            val apk = abis.firstNotNullOfOrNull { abi -> files.find { it.getString("name").endsWith("$abi.apk") } } ?: return@mapNotNull null
            Release(
                version, r.optString("body").takeIf { it != "null" }.orEmpty().trim(), r.optString("published_at").take(10),
                apk.getString("browser_download_url"), apk.getLong("size"), apk.optString("digest").substringAfter("sha256:", ""),
            )
        }.sortedWith { a, b -> compare(b.version, a.version) }
    }

    private fun open(url: String): HttpURLConnection = ((Net.proxy?.let { URL(url).openConnection(it) } ?: URL(url).openConnection()) as HttpURLConnection).apply {
        connectTimeout = 15_000
        readTimeout = 30_000
        setRequestProperty("User-Agent", "Nazowser")
    }

    /** For the screen: the app stays open for days, and what it saw then may not be the newest any more. */
    fun look() { if (System.currentTimeMillis() - now.value.checked !in 0..60_000) checkNow() }
    fun checkNow() {
        if (now.value.state != State.IDLE && now.value.state != State.READY) return
        now.update { it.copy(state = State.CHECKING, error = null) }
        job = scope.launch { check() }
    }

    /** Looks once a day, and says so once for each version. */
    fun daily() {
        if (!Settings.now.updates || System.currentTimeMillis() - Settings.mark("updateChecked") < 86_400_000L || now.value.state != State.IDLE) return
        job = scope.launch {
            delay(8000)
            check()
            now.update { it.copy(error = null) }
            val r = now.value.newer ?: return@launch
            val code = code(r.version)
            if (Settings.mark("updateTold") == code) return@launch
            Settings.mark("updateTold", code)
            app.nazowser.web.Prompts.message.value = tr("Nazowser ${r.version} is out: Settings, Updates", "Nazowser ${r.version} dah keluar: Tetapan, Kemas kini")
        }
    }
    private fun code(version: String) = version.split('.').fold(0L) { n, part -> n * 100 + (part.toLongOrNull() ?: 0) }

    suspend fun check() {
        now.update { it.copy(state = State.CHECKING, error = null) }
        val error = ask()
        now.update { it.copy(state = if (it.newer?.let(::fetched) == true) State.READY else State.IDLE, error = error) }
    }

    /** Brings the list up to date, or says why not and leaves it as it was. */
    private suspend fun ask(): String? {
        Net.ready.await()
        return try {
            val c = open(source)
            c.setRequestProperty("Accept", "application/vnd.github+json")
            when (c.responseCode) {
                200 -> {
                    val list = parse(c.inputStream.use { it.readBytes().decodeToString() })
                    val time = System.currentTimeMillis()
                    Settings.mark("updateChecked", time)
                    now.update { it.copy(releases = list, checked = time) }
                    null
                }
                // GitHub answers so many times an hour to one address.
                403, 429 -> tr("GitHub is busy. Try again in an hour.", "GitHub sibuk. Cuba lagi sejam nanti.")
                else -> tr("GitHub answered with error ${c.responseCode}.", "GitHub balas dengan ralat ${c.responseCode}.")
            }
        } catch (_: Exception) { tr("GitHub could not be reached. Check the connection.", "GitHub tak dapat dihubungi. Semak sambungan.") }
    }
    private fun fetched(r: Release) = file(r).let { it.length() == r.size && refusal(it, r) == null }

    // ---- Fetching --------------------------------------------------------

    fun download() {
        if (now.value.newer == null) return
        if (now.value.state != State.IDLE) return
        now.update { it.copy(state = State.LOADING) }
        val last = job
        job = scope.launch {
            // Two must not write the same file.
            last?.cancelAndJoin()
            now.update { it.copy(state = State.LOADING, done = 0, speed = 0, error = null) }
            // Straight to the newest, whatever was the newest when the button was drawn. Without an answer, that one will do.
            ask()
            ensureActive()
            val r = now.value.newer ?: return@launch now.update { it.copy(state = State.IDLE) }
            val error = try { fetch(r); refusal(file(r), r)?.also { file(r).delete() } } catch (_: IOException) { tr("The download was cut off. Try again; it goes on where it stopped.", "Muat turun terputus. Cuba lagi; ia sambung dari tempat ia berhenti.") }
            ensureActive()
            now.update { it.copy(state = if (error == null) State.READY else State.IDLE, error = error, speed = 0) }
        }
    }
    fun cancel() {
        if (now.value.state != State.LOADING) return
        job?.cancel()
        now.update { it.copy(state = State.IDLE, done = 0, speed = 0) }
    }

    private suspend fun fetch(r: Release) {
        dir.mkdirs()
        dir.listFiles()?.forEach { if (it != file(r)) it.delete() }
        val to = file(r)
        if (to.length() > r.size) to.delete()
        var tries = 0
        while (to.length() < r.size) try {
            val start = to.length()
            val c = open(r.url)
            if (start > 0) c.setRequestProperty("Range", "bytes=$start-")
            val code = c.responseCode
            if (code != 200 && code != 206) throw IOException("$code")
            FileOutputStream(to, code == 206).use { out ->
                c.inputStream.use { from ->
                    val part = ByteArray(64 * 1024)
                    var done = if (code == 206) start else 0L
                    var then = SystemClock.elapsedRealtime()
                    var seen = done
                    while (true) {
                        coroutineContext.ensureActive()
                        val n = from.read(part)
                        if (n < 0) break
                        out.write(part, 0, n)
                        done += n
                        if (done > r.size) throw IOException("longer than it should be")
                        val time = SystemClock.elapsedRealtime()
                        if (time - then >= 300) {
                            val speed = (done - seen) * 1000 / (time - then)
                            now.update { if (it.state == State.LOADING) it.copy(done = done, speed = if (it.speed == 0L) speed else (it.speed + speed) / 2) else it }
                            then = time; seen = done
                        }
                    }
                }
            }
            if (to.length() < r.size) throw IOException("cut off")
        } catch (e: IOException) {
            if (++tries == 4) throw e
            delay(1000L * tries)
        }
        now.update { it.copy(done = r.size) }
    }

    /** Why this file must not be installed; `null` when it is what it should be. */
    fun refusal(f: File, r: Release): String? {
        val broken = tr("The file did not arrive as it was published, so it was deleted. Try again.", "Fail tak sampai seperti yang diterbitkan, jadi ia dipadam. Cuba lagi.")
        if (f.length() != r.size) return broken
        val sum = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { s -> val part = ByteArray(64 * 1024); while (true) { val n = s.read(part); if (n < 0) break; sum.update(part, 0, n) } }
        if (r.sha256.isNotEmpty() && !sum.digest().joinToString("") { "%02x".format(it) }.equals(r.sha256, true)) return broken
        val pm = App.it.packageManager
        val foreign = tr("This file is not from the maker of this app, so it was deleted.", "Fail ini bukan daripada pembuat app ini, jadi ia dipadam.")
        val new = pm.getPackageArchiveInfo(f.path, PackageManager.GET_SIGNING_CERTIFICATES) ?: return broken
        val own = pm.getPackageInfo(App.it.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        if (new.packageName != own.packageName || new.longVersionCode <= own.longVersionCode) return foreign
        // Where Android does not say here, it still refuses another key itself.
        val signed = new.signingInfo?.apkContentsSigners?.toSet() ?: return null
        return if (signed == own.signingInfo?.apkContentsSigners?.toSet()) null else foreign
    }

    // ---- Installing ------------------------------------------------------

    fun install() {
        val r = now.value.newer ?: return
        if (now.value.state != State.READY) return
        now.update { it.copy(state = State.INSTALLING, error = null) }
        // Android ends the app to put the new one in its place.
        Tabs.save()
        scope.launch {
            try {
                val f = file(r)
                val installer = App.it.packageManager.packageInstaller
                installer.mySessions.forEach { runCatching { installer.abandonSession(it.sessionId) } }
                val id = installer.createSession(PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                    setAppPackageName(App.it.packageName)
                    setSize(f.length())
                    // Android decides; the first time it asks in any case.
                    if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
                })
                installer.openSession(id).use { s ->
                    s.openWrite("app", 0, f.length()).use { out -> f.inputStream().use { it.copyTo(out) }; s.fsync(out) }
                    // Android writes the outcome into it.
                    val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
                    s.commit(PendingIntent.getBroadcast(App.it, id, Intent(App.it, Receiver::class.java).setAction(RESULT), flags).intentSender)
                }
            } catch (_: Exception) { ended(tr("Android could not start the installation.", "Android tak dapat mulakan pemasangan.")) }
        }
    }
    private fun ended(error: String?) = now.update { it.copy(state = if (it.newer?.let(::file)?.exists() == true) State.READY else State.IDLE, error = error) }

    private const val RESULT = "app.nazowser.INSTALLED"
    private const val CHANNEL = "updates"

    class Receiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                RESULT -> result(context, intent)
                Intent.ACTION_MY_PACKAGE_REPLACED -> { dir.deleteRecursively(); told(context) }
            }
        }

        private fun result(context: Context, intent: Intent) {
            when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
                PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                    val ask = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java) else @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_INTENT)
                    if (ask == null || !Tabs.visible) return ended(tr("Android wants to ask you first. Tap Install again.", "Android nak tanya kau dulu. Tekan Pasang sekali lagi."))
                    runCatching { context.startActivity(ask.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.onSuccess { ended(null) }.onFailure { ended(tr("Android could not ask for your approval.", "Android tak dapat minta kebenaran kau.")) }
                }
                PackageInstaller.STATUS_SUCCESS -> Unit
                PackageInstaller.STATUS_FAILURE_ABORTED -> ended(null)
                PackageInstaller.STATUS_FAILURE_STORAGE -> ended(tr("The phone has too little space.", "Ruang telefon tak cukup."))
                PackageInstaller.STATUS_FAILURE_CONFLICT -> ended(tr("Android refused it: it was signed with another key.", "Android tolak: ia ditandatangani dengan kunci lain."))
                else -> ended(tr("Android refused it (error $status).", "Android tolak (ralat $status)."))
            }
        }

        /** Android does not let an app open itself after this, so a tap must. */
        private fun told(context: Context) {
            val m = context.getSystemService(NotificationManager::class.java)
            m.createNotificationChannel(NotificationChannel(CHANNEL, tr("Updates", "Kemas kini"), NotificationManager.IMPORTANCE_DEFAULT))
            m.notify(
                3, Notification.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_stat).setAutoCancel(true)
                    .setContentTitle(tr("Updated to Nazowser ${BuildConfig.VERSION_NAME}", "Dikemas kini ke Nazowser ${BuildConfig.VERSION_NAME}"))
                    .setContentText(tr("Tap to go on where you were", "Tekan untuk sambung semula"))
                    .setContentIntent(PendingIntent.getActivity(context, 3, Intent(context, MainActivity::class.java).setAction(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), PendingIntent.FLAG_IMMUTABLE)).build(),
            )
        }
    }
}
