package app.nazowser

import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.os.Build
import app.nazowser.core.Settings
import app.nazowser.core.Updates
import app.nazowser.core.Updates.State
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.security.MessageDigest
import java.util.Collections
import kotlin.random.Random

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UpdatesTest {
    private val apk = Random(1).nextBytes(900_000)
    private val ranges = Collections.synchronizedList(ArrayList<String?>())
    private var code = 200
    private var cut = false
    private var sum = MessageDigest.getInstance("SHA-256").digest(apk).joinToString("") { "%02x".format(it) }
    private val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
    private val site = "http://127.0.0.1:${server.address.port}"

    private fun release(tag: String, vararg names: String, draft: Boolean = false, pre: Boolean = false) = JSONObject()
        .put("tag_name", tag).put("draft", draft).put("prerelease", pre).put("published_at", "2026-12-24T01:02:03Z").put("body", "- New")
        .put("assets", JSONArray(names.map { JSONObject().put("name", it).put("state", "uploaded").put("size", apk.size).put("digest", "sha256:$sum").put("browser_download_url", "$site/go/$it") }))
    private var older = false
    private fun list() = if (older) JSONArray(listOf(release("v9.9.0", "nazowser-9.9.0-arm64-v8a.apk"))).toString() else JSONArray(listOf(
        release("v9.9.0", "nazowser-9.9.0-arm64-v8a.apk"), release("v9.10.0", "nazowser-9.10.0-armeabi-v7a.apk", "nazowser-9.10.0-arm64-v8a.apk"),
        release("v9.11.0", "nazowser-9.11.0-arm64-v8a.apk", draft = true), release("v9.12.0", "nazowser-9.12.0-arm64-v8a.apk", pre = true),
        // Being built: the notes are there and the files are not.
        release("v9.13.0"), release("nightly", "x-arm64-v8a.apk"),
    )).toString()

    init {
        server.createContext("/") { x ->
            when {
                x.requestURI.path == "/list" -> { val b = list().toByteArray(); x.sendResponseHeaders(code, b.size.toLong()); x.responseBody.use { it.write(b) } }
                x.requestURI.path.startsWith("/go/") -> { x.responseHeaders.set("Location", "/file"); x.sendResponseHeaders(302, -1); x.close() }
                else -> {
                    val range = x.requestHeaders.getFirst("Range")
                    ranges += range
                    val from = range?.removePrefix("bytes=")?.removeSuffix("-")?.toInt() ?: 0
                    x.sendResponseHeaders(if (range == null) 200 else 206, (apk.size - from).toLong())
                    if (cut) { cut = false; x.responseBody.write(apk, 0, 300_000); x.responseBody.flush(); Thread.sleep(300); x.close() }
                    else runCatching { x.responseBody.use { it.write(apk, from, apk.size - from) } }
                }
            }
        }
        server.start()
        Updates.source = "$site/list"
        Settings.update { copy(updates = false) }
        ReflectionHelpers.setStaticField(Build::class.java, "SUPPORTED_ABIS", arrayOf("arm64-v8a"))
    }
    @After fun stop() { server.stop(0); Updates.now.value = Updates.Now() }

    private val file get() = File(App.it.cacheDir, "update/nazowser-9.10.0.apk")
    private fun known(at: File = file, change: PackageInfo.() -> Unit = {}) = shadowOf(App.it.packageManager).setPackageArchiveInfo(at.path, PackageInfo().apply {
        packageName = App.it.packageName; applicationInfo = ApplicationInfo().also { it.packageName = packageName }; longVersionCode = 91_000; change()
    })
    private fun ended(): Updates.Now { repeat(400) { if (Updates.now.value.state !in setOf(State.LOADING, State.CHECKING)) return Updates.now.value; Thread.sleep(25) }; error("still ${Updates.now.value}") }

    @Test fun picksTheNewestForThisPhone() {
        val all = Updates.parse(list(), listOf("arm64-v8a", "armeabi-v7a"))
        assertEquals(listOf("9.10.0", "9.9.0"), all.map { it.version })
        assertEquals("$site/go/nazowser-9.10.0-arm64-v8a.apk", all[0].url)
        assertEquals("2026-12-24", all[0].date); assertEquals(sum, all[0].sha256)
        assertEquals("$site/go/nazowser-9.10.0-armeabi-v7a.apk", Updates.parse(list(), listOf("armeabi-v7a")).single().url)
        assertTrue(Updates.compare("0.10.0", "0.9.9") > 0); assertEquals(0, Updates.compare("1.0", "1.0.0"))
    }

    private fun find() = runBlocking { Updates.check() }

    @Test fun fetchesAndGoesOnAfterACut() {
        find(); known()
        assertEquals("9.10.0", Updates.now.value.newer!!.version)
        cut = true
        Updates.download()
        val end = ended()
        assertNull(end.error); assertEquals(State.READY, end.state)
        assertTrue(file.readBytes().contentEquals(apk))
        assertEquals(2, ranges.size); assertNull(ranges[0]); assertTrue(ranges[1]!!.startsWith("bytes="))
    }

    /** The app stays open for days, and more than one version may come out meanwhile. */
    @Test fun goesStraightToTheNewest() {
        older = true; find()
        assertEquals("9.9.0", Updates.now.value.newer!!.version)
        older = false; known()
        Updates.download()
        val end = ended()
        assertNull(end.error); assertEquals("9.10.0", end.newer!!.version); assertEquals(State.READY, end.state)
        assertTrue(file.exists())
    }

    @Test fun looksAgainWhenThePageIsOpened() {
        older = true; find(); known(File(file.parentFile, "nazowser-9.9.0.apk"))
        Updates.download(); assertEquals(State.READY, ended().state)
        older = false
        // Not at every glance: GitHub answers only so often.
        Updates.look(); assertEquals("9.9.0", ended().newer!!.version)
        Updates.now.value = Updates.now.value.copy(checked = System.currentTimeMillis() - 61_000)
        Updates.look()
        // What was fetched before is not the newest any more, and is not offered.
        ended().let { assertEquals("9.10.0", it.newer!!.version); assertEquals(State.IDLE, it.state) }
        // Without an answer, what is known stays.
        Updates.now.value = Updates.now.value.copy(checked = 1); code = 403
        Updates.look(); assertEquals("9.10.0", ended().newer!!.version)
        known(); Updates.download(); ended().let { assertNull(it.error); assertEquals(State.READY, it.state) }
    }

    @Test fun keepsNothingThatIsNotTheApp() {
        find(); known { packageName = "other.app" }
        Updates.download(); ended().let { assertNotNull(it.error); assertEquals(State.IDLE, it.state) }
        assertTrue(!file.exists())
        known { longVersionCode = 1 }
        Updates.download(); assertNotNull(ended().error); assertTrue(!file.exists())
        known(); sum = "00".repeat(32); find()
        Updates.download(); assertNotNull(ended().error); assertTrue(!file.exists())
    }

    @Test fun saysWhenGitHubDoesNotAnswer() {
        code = 403; runBlocking { Updates.check() }
        assertEquals("GitHub is busy. Try again in an hour.", Updates.now.value.error)
        assertEquals(State.IDLE, Updates.now.value.state)
    }
}
