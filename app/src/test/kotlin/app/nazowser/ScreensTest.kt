package app.nazowser

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.graphics.Bitmap
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import app.nazowser.core.Db
import app.nazowser.core.Settings
import app.nazowser.core.TabStrip
import app.nazowser.core.Theme
import app.nazowser.web.Tabs
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import app.nazowser.download.Downloads
import app.nazowser.download.Offer
import app.nazowser.download.State
import com.sun.net.httpserver.HttpServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileDescriptor
import java.io.RandomAccessFile
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.concurrent.thread
import kotlin.random.Random

/** Walks through the app and leaves pictures of each screen in `build/shots`. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w400dp-h860dp-xhdpi")
class ScreensTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    private fun shot(name: String) {
        ui.waitForIdle()
        val file = File(System.getProperty("nazo.shots")!!, "$name.png").apply { parentFile!!.mkdirs() }
        file.outputStream().use { ui.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private fun menu(item: String) { ui.onNodeWithContentDescription("Menu").performClick(); ui.onNodeWithText(item).performClick() }

    /** A focused text field blinks for ever, so time must stand still around it. */
    private fun frozen(block: () -> Unit) {
        ui.mainClock.autoAdvance = false
        fun settle() = repeat(5) { ui.mainClock.advanceTimeBy(200) }
        settle(); block(); settle()
        ui.mainClock.autoAdvance = true
    }
    private fun step() = repeat(5) { ui.mainClock.advanceTimeBy(200) }

    @Test fun home() {
        ui.onNodeWithText("YouTube").assertExists()
        shot("home")
        val before = Db.dials.value.size
        ui.onNode(hasScrollToNodeAction() and hasAnyDescendant(hasText("Google"))).performScrollToNode(hasText("Tambah"))
        frozen {
            ui.onNodeWithText("Tambah").performClick(); step()
            shot("dial-dialog")
            ui.onNodeWithText("Alamat").performTextInput("lowyat.net"); step()
            ui.onNodeWithText("Simpan").performClick()
        }
        ui.waitUntil(5000) { Db.dials.value.size == before + 1 }
        assertEquals("https://lowyat.net", Db.dials.value.last().url)
    }

    @Test fun settings() {
        menu("Tetapan")
        shot("settings")
        ui.onNodeWithText("Gelap").performClick()
        assertEquals(Theme.DARK, Settings.now.theme)
        shot("settings-dark")
        val list = ui.onNode(hasScrollToNodeAction())
        list.performScrollToNode(hasText("Intro"))
        shot("settings-video")
        list.performScrollToNode(hasText("Padam data pelayaran"))
        shot("settings-end")
    }

    @Test fun barAndTabsBelow() {
        Settings.update { copy(barAtBottom = true, tabStrip = TabStrip.BOTTOM) }
        shot("bar-below")
        Settings.update { copy(barAtBottom = false, tabStrip = TabStrip.TOP) }
        shot("bar-above")
    }

    @Test fun dns() {
        fun own(name: String, wait: Long) = """{"id":"own:$name","name":"$name","kind":"udp","host":"127.0.0.1","ips":["127.0.0.1"],"port":${dnsServer(wait)}}"""
        Settings.update { copy(customDns = setOf(own("Perlahan", 120), own("Laju", 5), own("Sederhana", 50))) }
        menu("Tetapan")
        ui.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("DNS sistem"))
        ui.onNodeWithText("DNS sistem").performClick()
        ui.waitUntil(25_000) { ui.onAllNodesWithText("Disyorkan").fetchSemanticsNodes().isNotEmpty() }
        shot("dns")
        fun top(name: String) = ui.onNodeWithText(name).fetchSemanticsNode().positionInRoot.y
        assertTrue(top("Laju") < top("Sederhana") && top("Sederhana") < top("Perlahan"))
        ui.onNodeWithText("Guna yang paling laju: Laju").assertExists()
        frozen {
            ui.onNodeWithContentDescription("Tambah DNS sendiri").performClick(); step()
            ui.onNodeWithText("Alamat").performTextInput("https://dns.contoh.com/dns-query"); step()
            shot("dns-own")
            ui.onNodeWithText("Guna").performClick()
        }
        assertEquals("own:https://dns.contoh.com/dns-query", Settings.now.dns)
    }

    @Test fun menuAndTabs() {
        ui.onNodeWithContentDescription("Menu").performClick()
        shot("menu")
        ui.onNodeWithText("Tab baru").performClick()
        ui.onNode(hasContentDescription("${Tabs.list.size} tab")).performClick()
        shot("tabs")
        ui.onAllNodesWithText("Laman utama").onFirst().performClick()
        ui.onNodeWithText("YouTube").assertExists()
    }

    @Test fun downloads() {
        FakeMedia.install()
        val files = SlowServer(1_500_000)
        fun offer(name: String) = Downloads.start(Offer("http://127.0.0.1:${files.port}/$name", name, "application/zip", 0, emptyMap(), null), name, 8)
        offer("filem.zip")
        offer("lagu.zip")
        menu("Muat turun")
        runCatching { ui.waitUntil(20_000) { Downloads.list.value.any { it.active > 1 } } }.onFailure { throw AssertionError(Downloads.list.value.joinToString("\n"), it) }
        shot("downloads-running")
        ui.waitUntil(40_000) { Downloads.list.value.size == 2 && Downloads.list.value.all { it.state == State.DONE } }
        shot("downloads-done")
        assertTrue(FakeMedia.files.values.all { it.readBytes().contentEquals(files.body) })

        // Swipe right takes it off the list, "Batal" brings it back.
        ui.onNodeWithText("lagu.zip").performTouchInput { swipeRight() }
        ui.waitForIdle()
        ui.onNodeWithText("lagu.zip").assertDoesNotExist()
        shot("downloads-undo")
        ui.onNodeWithText("Batal").performClick()
        ui.onNodeWithText("lagu.zip").assertExists()
        ui.waitForIdle()
        ui.onNodeWithText("lagu.zip").assertExists()

        // Off the list for good; the file stays.
        ui.onNodeWithText("lagu.zip").performTouchInput { swipeRight() }
        ui.waitUntil(12_000) { Downloads.list.value.size == 1 }
        assertEquals(2, FakeMedia.files.size)

        // Select, then delete with the file.
        ui.onNodeWithText("filem.zip").performTouchInput { longClick() }
        ui.onNodeWithText("1 dipilih").assertExists()
        ui.onNodeWithContentDescription("Buang").performClick()
        ui.onNodeWithText("Padam sekali dengan fail").performClick()
        shot("downloads-delete")
        ui.onNodeWithText("Padam fail").performClick()
        ui.waitUntil(12_000) { Downloads.list.value.isEmpty() }
        assertEquals(1, FakeMedia.files.size)
    }
}

/** Robolectric's descriptors have no number to hand to native code; this one does. */
class RealFd(file: File) : ParcelFileDescriptor(open(file, MODE_READ_WRITE)) {
    private val real = RandomAccessFile(file, "rw").also { held += it }
    override fun detachFd(): Int = FileDescriptor::class.java.getDeclaredField("fd").apply { isAccessible = true }.getInt(real.fd)
    private companion object { val held = ArrayList<RandomAccessFile>() }
}

/** Answers every DNS question with 192.0.2.1, after `wait` ms. */
private fun dnsServer(wait: Long): Int {
    val socket = DatagramSocket(0, InetAddress.getByName("127.0.0.1"))
    thread(isDaemon = true) {
        while (true) {
            val q = DatagramPacket(ByteArray(1500), 1500).also(socket::receive)
            var end = 12
            while (q.data[end].toInt() != 0) end += q.data[end] + 1
            end += 5
            val a = q.data.copyOf(end) + byteArrayOf(0xC0.toByte(), 12, 0, 1, 0, 1, 0, 0, 0, 60, 0, 4, 192.toByte(), 0, 2, 1)
            a[2] = 0x81.toByte(); a[3] = 0x80.toByte(); a[7] = 1
            for (i in 8..11) a[i] = 0
            Thread.sleep(wait)
            socket.send(DatagramPacket(a, a.size, q.socketAddress))
        }
    }
    return socket.localPort
}

/** The system's file store, with files in a temporary folder. */
class FakeMedia : ContentProvider() {
    override fun onCreate() = true
    override fun insert(uri: Uri, values: ContentValues?): Uri = Uri.withAppendedPath(uri, "${files.size + 1}").also { files[it.path!!] = File.createTempFile("nazo", null) }
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor = RealFd(files.getValue(uri.path!!))
    override fun delete(uri: Uri, s: String?, a: Array<String>?) = if (files.remove(uri.path!!)?.delete() == true) 1 else 0
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<String>?) = 1
    override fun getType(uri: Uri) = "application/zip"
    override fun query(uri: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?): Cursor? = null

    companion object {
        val files = ConcurrentHashMap<String, File>()
        fun install() { files.clear(); Robolectric.setupContentProvider(FakeMedia::class.java, "media") }
    }
}

/** Serves one file with ranges, each connection held to about 300 KB/s. */
class SlowServer(size: Int) {
    val body = Random(1).nextBytes(size)
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        executor = Executors.newCachedThreadPool()
        createContext("/") { x ->
            val range = x.requestHeaders.getFirst("Range")?.let { Regex("bytes=(\\d+)-(\\d*)").find(it) }
            val from = range?.groupValues?.get(1)?.toInt() ?: 0
            val to = range?.groupValues?.get(2)?.toIntOrNull() ?: (size - 1)
            x.responseHeaders.set("Accept-Ranges", "bytes")
            x.responseHeaders.set("ETag", "\"1\"")
            if (range != null) x.responseHeaders.set("Content-Range", "bytes $from-$to/$size")
            x.sendResponseHeaders(if (range != null) 206 else 200, (to - from + 1).toLong())
            runCatching { x.responseBody.use { o -> for (at in from..to step 15_000) { o.write(body, at, minOf(15_000, to + 1 - at)); o.flush(); Thread.sleep(50) } } }
        }
        start()
    }
    val port get() = server.address.port
}
