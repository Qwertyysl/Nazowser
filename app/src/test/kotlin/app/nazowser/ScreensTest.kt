package app.nazowser

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.graphics.Bitmap
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.onParent
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import app.nazowser.ui.eco
import app.nazowser.core.Prefs
import app.nazowser.core.Bars
import app.nazowser.core.Loading
import app.nazowser.ui.LoadingChoices
import app.nazowser.ui.NazoTheme
import app.nazowser.ui.PREVIEW
import app.nazowser.ui.Lock
import app.nazowser.ui.SettingsPart
import app.nazowser.ui.siteOf
import app.nazowser.core.Login
import app.nazowser.core.Logins
import app.nazowser.web.SignIn
import app.nazowser.web.Prompts
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import app.nazowser.core.Db
import app.nazowser.core.Formula
import app.nazowser.ui.CalcState
import app.nazowser.core.Settings
import app.nazowser.core.Start
import app.nazowser.core.Stats
import app.nazowser.core.TabStrip
import app.nazowser.core.Theme
import app.nazowser.web.Tab
import app.nazowser.web.Tabs
import app.nazowser.web.Usual
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeRight
import app.nazowser.download.Downloads
import app.nazowser.download.Offer
import app.nazowser.download.State
import app.nazowser.core.Updates
import com.sun.net.httpserver.HttpServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    // No test asks the real one.
    // Nor does the daily look, eight seconds after the start, come in between.
    init { Updates.source = "http://127.0.0.1:9/"; app.nazowser.core.Settings.mark("updateChecked", System.currentTimeMillis()) }
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    private fun shot(name: String) {
        ui.waitForIdle()
        val file = File(System.getProperty("nazo.shots")!!, "$name.png").apply { parentFile!!.mkdirs() }
        file.outputStream().use { ui.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private fun menu(item: String) { ui.onNodeWithContentDescription("Menu").performClick(); ui.onNodeWithText(item).performClick() }

    // Dialogs with a text field never settle under Robolectric (a bare Material
    // one does not either), so those are checked on an emulator.

    @Test fun home() {
        ui.onNodeWithText("YouTube").assertExists()
        shot("home")
    }

    /** The address opens in the middle of the screen: any part of a long one can be tapped at once. */
    @Test fun longAddress() {
        app.nazowser.web.bare = true
        val field = ui.onNode(androidx.compose.ui.test.hasSetTextAction())
        fun <T> on(key: androidx.compose.ui.semantics.SemanticsPropertyKey<T>) = field.fetchSemanticsNode().config[key]
        fun text() = on(SemanticsProperties.EditableText).text
        fun chosen() = on(SemanticsProperties.TextSelectionRange)
        fun layout() = ArrayList<androidx.compose.ui.text.TextLayoutResult>().also { l -> ui.runOnUiThread { on(androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult).action!!(l) } }.single()
        fun open(shown: String) { ui.onNodeWithText(shown, substring = true).performClick(); ui.waitUntil(5000) { ui.onAllNodes(androidx.compose.ui.test.hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }; Thread.sleep(300); ui.waitForIdle() }

        // From the home page: words are searched for, and a touch beside the window closes it.
        open("Search or enter address")
        shot("address-home")
        ui.onNodeWithText("Go").assertIsNotEnabled()
        field.performTextInput("beras\nwangi")
        assertEquals("beras wangi", text())
        ui.onNodeWithText("Search").assertExists()
        shot("address-words")
        // What was open before is offered below.
        repeat(8) { app.nazowser.core.Db.visit("https://beras$it.example/", "Beras nombor $it") }
        field.performTextReplacement("beras")
        ui.waitUntil(5000) { ui.onAllNodesWithText("Beras nombor", substring = true).fetchSemanticsNodes().isNotEmpty() }
        shot("address-offers")
        ui.onRoot().performTouchInput { click(androidx.compose.ui.geometry.Offset(centerX, top + 200)) }
        ui.waitForIdle()
        field.assertDoesNotExist()

        val long = "https://gudang.example/stok/laporan.html?cawangan=kuala-lumpur&dari=2026-12-01&hingga=2026-12-28&jenis=penerimaan-barang&susun=tarikh&muka=17"
        val tab = Tabs.current
        ui.runOnUiThread { tab.home = false; tab.url = long; tab.painted = true; tab.view = app.nazowser.web.NazoWebView(android.content.MutableContextWrapper(ui.activity), tab) }
        open("gudang.example")
        shot("address-long")
        assertEquals(androidx.compose.ui.text.TextRange(0, long.length), chosen())
        // The last digit of what is at the very end.
        val at = layout().let { l -> val last = l.getBoundingBox(long.length - 1); androidx.compose.ui.geometry.Offset(16 * ui.density.density + last.right - 1, (field.fetchSemanticsNode().size.height - l.size.height) / 2f + last.center.y) }
        field.performTouchInput { click(at) }
        ui.waitForIdle()
        assertEquals(androidx.compose.ui.text.TextRange(long.length), chosen())
        field.performTextInput("8")
        assertEquals(long + "8", text())
        ui.onNodeWithText("Go").performClick()
        ui.waitForIdle()
        field.assertDoesNotExist()
        assertEquals(long + "8", tab.url)

        // Line ends in what is pasted go; the one that is typed means "go there".
        ui.runOnUiThread { tab.url = long; tab.painted = true }
        open("gudang.example")
        field.performTouchInput { click(at) }
        field.performTextInput("\nx=1\r\ny")
        assertEquals(long + "x=1y", text())
        field.performTextInput("\n")
        ui.waitForIdle()
        field.assertDoesNotExist()
        assertEquals(long + "x=1y", tab.url)

        // Longer than fits: one slide up inside the field shows the end.
        ui.runOnUiThread { tab.url = long + "&nota=" + "abc-123-".repeat(30) + "hujung"; tab.painted = true }
        open("gudang.example")
        field.performTouchInput { swipe(androidx.compose.ui.geometry.Offset(centerX, bottom - 40), androidx.compose.ui.geometry.Offset(centerX, top - 300), 300) }
        ui.waitForIdle()
        shot("address-very-long-end")
        field.performTouchInput { click(androidx.compose.ui.geometry.Offset(right - 130, bottom - 40)) }
        ui.waitForIdle()
        assertEquals(text().length, chosen().end)
        ui.onNodeWithText("Cancel").performClick()
        ui.waitForIdle()
        field.assertDoesNotExist()
        ui.runOnUiThread { Tabs.closeAll() }
    }

    /** A phone on its side with the keyboard up leaves little: the button must still be there. */
    @Config(qualifiers = "w740dp-h200dp-land-xhdpi")
    @Test fun addressLow() {
        ui.onNodeWithText("Search or enter address").performClick()
        val field = ui.onNode(androidx.compose.ui.test.hasSetTextAction())
        ui.waitUntil(5000) { ui.onAllNodes(androidx.compose.ui.test.hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        field.performTextInput("https://gudang.example/" + "stok-".repeat(120))
        shot("address-low")
        ui.onNodeWithText("Go").assertIsDisplayed()
    }

    @Test fun updates() {
        val notes = "## What is new\n- **Pull** a page down to load it again\n- A field you tap moves to the middle of the screen"
        val next = Updates.Release("9.0.0", notes, "2026-12-24", "", 13_000_000, "")
        val own = Updates.Release(BuildConfig.VERSION_NAME, "- First", "2026-12-20", "", 13_000_000, "")
        val old = Updates.Release("0.0.9", "- Long ago", "2026-01-01", "", 13_000_000, "")
        val between = Updates.Release("8.0.0", "- Passed over", "2026-12-22", "", 13_000_000, "")
        Updates.now.value = Updates.Now(releases = listOf(own, old), checked = System.currentTimeMillis())
        menu("Settings")
        ui.onNodeWithText("Updates").performScrollTo().performClick()
        ui.onNodeWithText("This is the newest version").assertExists()
        ui.onNodeWithText("First").assertExists()
        ui.onNodeWithText("0.0.9").assertDoesNotExist()
        ui.onNodeWithText("Refresh").assertExists()
        shot("updates-none")
        Updates.now.value = Updates.Now(releases = listOf(next, between, own, old), checked = 1)
        ui.onNodeWithText("9.0.0").assertExists(); ui.onNodeWithText("First").assertExists()
        for (gone in listOf("8.0.0", "Passed over", "0.0.9", "Long ago")) ui.onNodeWithText(gone).assertDoesNotExist()
        ui.onNodeWithText("Nazowser 9.0.0 is out").assertExists()
        ui.onNodeWithText("Download").assertExists()
        ui.onNodeWithText("Refresh").assertExists()
        shot("updates-newer")
        Updates.now.value = Updates.now.value.copy(state = Updates.State.LOADING, done = 5_200_000, speed = 2_400_000)
        ui.onNodeWithText("40%").assertExists()
        shot("updates-loading")
        Updates.now.value = Updates.now.value.copy(state = Updates.State.READY)
        ui.onNodeWithText("Install").assertExists()
        ui.onNodeWithText("Refresh").assertExists()
        shot("updates-ready")
        Updates.now.value = Updates.Now()
    }

    @Test fun pulledDown() {
        app.nazowser.web.bare = true
        val tab = Tabs.current
        ui.runOnUiThread { tab.home = false; tab.url = "https://example.com/"; tab.painted = true; tab.view = app.nazowser.web.NazoWebView(android.content.MutableContextWrapper(ui.activity), tab) }
        ui.waitForIdle()
        val pull = tab.view!!.pull
        ui.runOnUiThread { pull.down(300f, 100f); pull.move(300f, 130f); pull.past(20f); pull.move(300f, 330f) }
        shot("pull-1")
        ui.runOnUiThread { pull.move(300f, 460f) }
        shot("pull-2")
        ui.runOnUiThread { assertTrue(pull.up()) }
        assertTrue(tab.loading && pull.busy)
        ui.mainClock.autoAdvance = false
        ui.mainClock.advanceTimeBy(600)
        shot("pull-3")
        ui.runOnUiThread { tab.loading = false }
        ui.mainClock.autoAdvance = true
        ui.waitUntil(5000) { !pull.busy }
    }

    @Test fun twice() {
        for (u in listOf("s.php?a=view_item&id=3", "s.php?a=View%20Items", "stock/viewItem.php", "view-all-items", "x/item_view")) assertTrue(u, app.nazowser.web.Twice.likely("https://x.example/$u"))
        for (u in listOf("review", "s.php?a=open", "view?q=1", "items", "preview_itemised")) assertTrue(u, !app.nazowser.web.Twice.likely("https://viewitem.example/$u"))
        fun offered(url: String, title: String = "", vararg headings: String, start: String = "", from: String = "") =
            app.nazowser.web.Twice.offered("https://x.example/$url", title, app.nazowser.web.Twice.Companion.Said(headings.toList(), start, from))
        val v = "s.php?a=view_items"
        for (u in listOf("goods_receiving_note.php?a=view_items&grr_id=4", "pda/GoodReceivingNote?a=viewItem", "grn/view_item", "s.php?p=Goods%20Receiving%20Note&a=view_item", "$v&grn_id=3", "stock_take.php?a=view_items", "pda/StockTake?a=viewItem&grr_id=2", "$v&p=Stock%20Count")) assertTrue(u, offered(u))
        for (u in listOf("goods_receiving_record.php?a=view_items&grn_id=4", "grr.php?a=view_item", "$v&grr_id=3", "pda/good%20receiving%20record/view%20item")) assertTrue(u, !offered(u))
        assertTrue(offered(v, "Goods Receiving Note") && !offered(v, "Goods Receiving Record"))
        assertTrue(!offered(v, "ERP", "Items", "GRR00012") && offered(v, "ERP", "GRN00012 (GRR00003)", "Good Receiving Note", from = "https://x.example/grr.php"))
        assertTrue(!offered(v, start = "Home > Goods Receiving Record > View Items") && offered(v, start = "Home > Goods Receiving Note\nGRR No: 12"))
        assertTrue(!offered(v, start = "Goods Receiving Note | Goods Receiving Record", from = "https://x.example/goods_receiving_record.php?a=open"))
        assertTrue(offered(v, "Stock Take", from = "https://x.example/grr.php") && offered(v, start = "Home > Stock Take > View Items", from = "https://x.example/grr.php"))
        assertTrue(!offered(v, "Stock Taken Goods Receiving Record"))
        // Nothing tells, or only words that look alike.
        assertTrue(offered(v) && offered("program_agree.php?a=view_item", "grrr"))
        assertTrue(!app.nazowser.web.Twice.offered("https://x.example/$v", "", null) && !offered("goods_receiving_note.php?a=open"))
        app.nazowser.web.bare = true
        val tab = Tabs.current
        ui.runOnUiThread { tab.home = false; tab.url = "https://example.com/goods_receiving_record.php?a=view_item"; tab.painted = true }
        ui.waitForIdle()
        ui.onNodeWithText("Find duplicates").assertDoesNotExist()
        ui.runOnUiThread { tab.home = false; tab.url = "https://example.com/goods_receiving_note.php?a=view_item"; tab.painted = true; tab.view = app.nazowser.web.NazoWebView(android.content.MutableContextWrapper(ui.activity), tab) }
        ui.waitForIdle()
        shot("twice-1")
        ui.onNodeWithText("Find duplicates").performClick()
        ui.waitForIdle()
        ui.runOnUiThread { tab.twice!!.show(app.nazowser.web.Twice.parse("""{"rows":48,"by":"Description","columns":["Description","Item Code"],"groups":[{"name":"KOPI O 20S","at":[1,4],"color":"#ffe08a"},{"name":"BISKUT LEMAK 250G","at":[3,6,48],"color":"#a8e6b0"}]}""")) }
        ui.onNodeWithText("2 items are here more than once").assertExists()
        ui.onNodeWithText("Rows 3, 6, 48").assertExists()
        // The page ends where the list begins.
        ui.waitForIdle()
        val at = IntArray(2).also { tab.view!!.getLocationInWindow(it) }
        assertTrue(at[1] + tab.view!!.height <= ui.onNodeWithText("2 items are here more than once").fetchSemanticsNode().boundsInRoot.top)
        shot("twice-2")
        ui.runOnUiThread { tab.twice!!.show(app.nazowser.web.Twice.parse("null")) }
        ui.onNodeWithText("No list found on this page").assertExists()
        ui.onNodeWithContentDescription("Close").performClick()
        ui.waitForIdle()
        assertTrue(tab.twice == null)
        ui.onNodeWithContentDescription("Hide").performClick()
        ui.onNodeWithText("Find duplicates").assertDoesNotExist()
    }

    /** Whatever the colour, all that stands on a bar or a card can be seen. */
    @Test fun colours() {
        val pages = listOf(0xFFFFFFFF, 0xFF000000, 0xFFFFEB3B, 0xFFFF5722, 0xFF757575, 0xFF00BCD4, 0xFFCC0000, 0xFF24292F).map { Color(it) }
        val seeds = app.nazowser.ui.accents.map { it.second } + Color(0xFF000000) + Color(0xFF5D5D66)
        val bad = ArrayList<String>()
        for (seed in seeds) for (dark in listOf(false, true)) for (black in setOf(false, dark)) for (bars in Bars.entries) {
            val paint = app.nazowser.ui.paint(seed, dark, black, bars)
            fun see(what: String, a: Color, b: Color, least: Float) { val c = app.nazowser.ui.contrast(a, b); if (c < least) bad += "$what ${"%.2f".format(c)} seed=${Integer.toHexString(seed.toArgb())} dark=$dark $bars" }
            for (page in listOf(null) + pages) with(paint.bar(page)) {
                see("bar", onSurface, surface, 4.5f); see("field", onSurface, surfaceContainerHigh, 4.5f); see("faded", onSurfaceVariant, surfaceContainerHigh, 4.4f)
                for (c in listOf(primary, error, outline, eco)) see("sign", c, surfaceContainerHigh, 2.9f)
            }
            with(paint.plain) {
                see("button", onPrimary, primary, 4.5f); see("undo", inversePrimary, inverseSurface, 4.5f); see("snack", inverseOnSurface, inverseSurface, 7f)
                see("chosen", onSecondaryContainer, secondaryContainer, 4.5f); see("card", onSurfaceVariant, surfaceContainerHighest, 4.5f); see("link", primary, surfaceContainerHigh, 3.9f)
            }
        }
        assertTrue("${bad.size}: " + bad.take(25).joinToString("\n"), bad.isEmpty())
        assertTrue(app.nazowser.web.Tint.parse("\"#0a1b2c\"") == Color(0xFF0A1B2C) && listOf("\"\"", "null", null, "\"rgba(0, 0, 0, 0.5)\"").all { app.nazowser.web.Tint.parse(it) == null })
        val t = app.nazowser.web.Tint("shop.example", Color.Red)
        assertTrue(t.of("https://shop.example/b") == Color.Red && t.of("https://other.example/") == null)
    }

    @Test fun theme() {
        app.nazowser.web.bare = true
        val tab = Tabs.current
        val page = "https://example.com/goods_receiving_note.php?a=view_item"
        ui.runOnUiThread {
            tab.home = false; tab.url = page; tab.painted = true; tab.view = app.nazowser.web.NazoWebView(android.content.MutableContextWrapper(ui.activity), tab)
            repeat(12) { tab.count("doubleclick.net") }; repeat(8) { tab.lighten(9_000) }; tab.tint = app.nazowser.web.Tint("example.com", Color(0xFFCC0000))
        }
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(300))
        for ((name, look) in listOf<Pair<String, Prefs.() -> Prefs>>(
            "soft" to { copy(bars = Bars.SOFT) }, "full" to { copy(bars = Bars.FULL) }, "page" to { copy(bars = Bars.PAGE) },
            "full-orange" to { copy(bars = Bars.FULL, accent = 1, barAtBottom = true) }, "soft-dark" to { copy(theme = Theme.DARK, accent = 4) }, "full-dark" to { copy(bars = Bars.FULL, theme = Theme.DARK) }, "soft-black" to { copy(theme = Theme.BLACK, accent = 6) },
        )) {
            Settings.update { Prefs(dynamicColor = false).look() }
            shot("theme-$name")
        }
        // Loading, on a strong colour.
        ui.runOnUiThread { tab.url = "http://example.com/a"; tab.loading = true; tab.progress = .6f }
        for (accent in listOf(0, 1)) for (l in Loading.entries) { Settings.update { Prefs(dynamicColor = false, bars = Bars.FULL, accent = accent, loading = l) }; shot("theme-load-$accent-$l") }
        ui.runOnUiThread { tab.loading = false; tab.url = page }

        // A sign-in is only asked about on its own site.
        fun asked(at: String): Boolean {
            tab.keep = null
            tab.typed = app.nazowser.web.SignIn.Companion.let { app.nazowser.web.SignIn.Typed(Login("https://masuk.kedai.example", "siti", "x1")) }
            tab.url = at
            app.nazowser.web.SignIn.heard(tab, tab.view!!, org.json.JSONObject().put("t", "login-in"), android.net.Uri.parse(at), null)
            return runCatching { ui.waitUntil(1_000) { ui.waitForIdle(); tab.keep != null } }.isSuccess
        }
        Logins.seal = TestSeal()
        assertTrue(asked("https://www.kedai.example/a") && !asked("https://lain.example/"))
        tab.keep = null; tab.url = page
        // Back in the app's own colours, whatever the bar has.
        Settings.update { Prefs(dynamicColor = false, bars = Bars.FULL) }
        Settings.update { copy(tabStrip = TabStrip.TOP) }
        ui.onNodeWithContentDescription("12 blocked on this page").performClick()
        ui.waitForIdle()
        popup("theme-shield")
        ui.runOnUiThread { tab.home = true; tab.view = null }
        shot("theme-home")
        for (s in listOf("Settings", "Downloads")) { menu(s); shot("theme-$s"); if (s == "Settings") { ui.onNodeWithText("Look").performClick(); shot("theme-look"); ui.onNodeWithContentDescription("Back").performClick(); ui.waitForIdle() }; ui.onNodeWithContentDescription("Back").performClick(); ui.waitForIdle() }
        Settings.update { Prefs() }
    }

    @Test fun settings() {
        menu("Settings")
        shot("settings")
        ui.onNodeWithText("Look").performClick()
        ui.onNodeWithText("Dark").performClick()
        assertEquals(Theme.DARK, Settings.now.theme)
        shot("settings-1")
        // Every part opens, and "back" leads to the list and only then out.
        SettingsPart.entries.drop(1).forEachIndexed { i, part ->
            ui.onNodeWithContentDescription("Back").performClick()
            ui.onNodeWithText(part.title).performScrollTo().performClick()
            shot("settings-${i + 2}")
        }
        ui.onNodeWithContentDescription("Back").performClick()
        ui.onNodeWithText(SettingsPart.GENERAL.title).performScrollTo().performClick()
        ui.onNodeWithText("Clear browsing data").assertExists()
        assertEquals(Start.CONTINUE, Settings.now.start)
        ui.onNodeWithText("Home").performClick()
        assertEquals(Start.HOME, Settings.now.start)
        shot("settings-start")
        Settings.update { copy(start = Start.CONTINUE) }
        ui.onNodeWithContentDescription("Back").performClick()
        ui.onNodeWithText("Bar and tabs").performClick()
        ui.onNodeWithText("Aurora").performClick()
        assertEquals(Loading.AURORA, Settings.now.loading)
        Settings.update { copy(theme = Theme.SYSTEM, loading = Loading.FADE) }
        ui.onNodeWithContentDescription("Back").performClick()
        ui.onNodeWithContentDescription("Back").performClick()
        ui.onNodeWithText("YouTube").assertExists()
    }

    @Test fun startAgain() {
        val page = Tab(910, "https://kedai.example/", "Kedai").apply { error = "ujian" }
        ui.runOnIdle {
            Tabs.list += page
            Tabs.select(page)
            Tabs.start()
            assertEquals(page, Tabs.current)
            Settings.update { copy(start = Start.HOME) }
            Tabs.start()
            assertTrue(Tabs.current.home && page in Tabs.list)
            Settings.update { copy(start = Start.CONTINUE) }
            Tabs.closeAll()
        }
    }

    /** Frames of the loading styles, one second being 20 of them. */
    @Test fun loading() {
        var time by mutableFloatStateOf(0f)
        for (theme in listOf(Theme.LIGHT, Theme.DARK)) {
            ui.runOnUiThread {
                ui.activity.setContent { NazoTheme(Settings.now.copy(theme = theme)) { Surface(Modifier.width(400.dp)) { LoadingChoices(Loading.FADE, time) {} } } }
            }
            val dir = File(System.getProperty("nazo.shots")!!, if (theme == Theme.DARK) "loading-dark" else "loading").apply { deleteRecursively(); mkdirs() }
            for (i in 0 until (PREVIEW * 20).toInt()) {
                ui.runOnIdle { time = i / 20f }
                File(dir, "%03d.png".format(i)).outputStream().use { ui.onNodeWithText("Fade").onParent().onParent().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
        }
    }

    @Test fun windowOverPage() {
        // With an error, as a page in sight is otherwise given a view, which Robolectric cannot make.
        val page = Tab(900, "https://kedai.example/pesanan", "Pesanan").apply { home = false; painted = true; loading = true; progress = .6f; error = "ujian" }
        val window = Tab(901, "", "Cari Kod Barang").apply { home = false; painted = true; opener = page; floating = true }
        ui.runOnIdle { Tabs.list += listOf(page, window); Tabs.select(window) }
        ui.onNodeWithText("Cari Kod Barang").assertExists()
        assertEquals(2, ui.onAllNodesWithText("kedai.example").fetchSemanticsNodes().size)
        shot("window")
        var answer: String? = "?"
        ui.runOnIdle { Prompts.dialog(Prompts.Dialog(window, "kedai.example", Prompts.Kind.CONFIRM, "Simpan pesanan ini?", "") { answer = it }) }
        shot("window-confirm")
        ui.onNodeWithText("Cancel").performClick()
        ui.runOnIdle { assertEquals(null, answer) }
        ui.runOnIdle { answer = null; Prompts.dialog(Prompts.Dialog(window, "kedai.example", Prompts.Kind.ALERT, "You have been signed out.", "") { answer = it }) }
        ui.onNodeWithText("You have been signed out.").assertExists()
        shot("window-alert")
        ui.onNodeWithText("OK").performClick()
        ui.runOnIdle { assertEquals("", answer) }
        ui.onNodeWithText("You have been signed out.").assertDoesNotExist()
        // Left open when its window goes: the page must not hang on it.
        ui.runOnIdle { answer = "?"; Prompts.dialog(Prompts.Dialog(window, "kedai.example", Prompts.Kind.ALERT, "Siap", "") { answer = it }) }
        ui.waitForIdle()
        ui.runOnIdle { Tabs.close(window, undo = false); assertEquals(null, answer); assertEquals(page, Tabs.current) }
        ui.onNodeWithText("Cari Kod Barang").assertDoesNotExist()
        ui.runOnIdle { Tabs.closeAll() }
    }

    @Test fun usualWords() {
        val site = "https://kerja.example"
        val day = 86_400_000L
        val now = 1_000 * day
        fun learn(value: String, times: Int, ago: Int) = repeat(times) { Db.learnInput(site, "catatan", value, now - ago * day) }
        learn("lama dulu", 6, 200)
        learn("-", 5, 1)
        learn("tiada stok", 3, 0)
        learn("sekali", 1, 0)
        assertEquals(listOf("-", "tiada stok", "lama dulu"), Db.inputs(site, "catatan", now))
        assertEquals(emptyList<String>(), Db.inputs("https://lain.example", "catatan", now))
        assertEquals(emptyList<String>(), Db.inputs(site, "sebab", now))
        // Many that differ do not push out the usual ones, nor pile up.
        for (i in 1..100) Db.learnInput(site, "catatan", "nama $i", now + i)
        assertEquals(3, Db.inputs(site, "catatan", now).size)
        assertTrue(Db.query("SELECT count(*) FROM inputs") { it.getInt(0) }.single() < 50)

        val all = Db.inputs(site, "catatan", now)
        assertEquals(all, Usual.matching(all, "", false))
        assertEquals("what the page had put there", all, Usual.matching(all, "0", false))
        assertEquals(listOf("tiada stok"), Usual.matching(all, "Ti", true))
        assertEquals("already in", emptyList<String>(), Usual.matching(all, "-", true))

        val usual = Usual(site, "catatan", "1", null, all + "Dihantar balik kepada pembekal kerana rosak dalam perjalanan")
        val page = Tab(910, "https://kerja.example/terima", "Terima barang").apply { home = false; painted = true; error = "ujian"; this.usual = usual }
        ui.runOnIdle { Tabs.list += page; Tabs.select(page) }
        ui.onNodeWithText("tiada stok").assertDoesNotExist()
        ui.runOnIdle { usual.typed("", false) }
        ui.onNodeWithText("-").assertExists()
        shot("usual")
        ui.onNodeWithText("tiada stok").performTouchInput { longClick() }
        ui.waitForIdle()
        ui.onNodeWithText("tiada stok").assertDoesNotExist()
        Db.io.submit {}.get()
        assertEquals(listOf("-", "lama dulu"), Db.inputs(site, "catatan", now))
        ui.runOnIdle { Prompts.message.value = null; Tabs.closeAll() }
        Db.clearInputs()
    }

    /** A key like the phone's, that can also be lost. */
    private class TestSeal : app.nazowser.core.Logins.Seal {
        var key: javax.crypto.SecretKey? = new()
        fun new(): javax.crypto.SecretKey = javax.crypto.KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        private fun cipher() = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
        override fun close(plain: ByteArray): ByteArray { val c = cipher(); c.init(1, key ?: new().also { key = it }); return c.iv + c.doFinal(plain) }
        override fun open(sealed: ByteArray): ByteArray { val c = cipher(); c.init(2, key!!, javax.crypto.spec.GCMParameterSpec(128, sealed, 0, 12)); return c.doFinal(sealed, 12, sealed.size - 12) }
        override fun forget() { key = null }
    }

    @Test fun passwords() {
        fun until(done: () -> Boolean) = ui.waitUntil(5_000) { ui.waitForIdle(); done() }
        val seal = TestSeal()
        Logins.seal = seal
        val site = "https://kerja.example:8443"
        fun kept(): Logins.Kept { var k: Logins.Kept? = null; Logins.load { k = it }; until { k != null }; return k!! }
        fun save(l: Login, old: Login? = null): Boolean { var ok: Boolean? = null; Logins.save(l, old) { ok = it }; until { ok != null }; return ok!! }

        assertTrue(save(Login(site, "ali", "rahsia-1")) && save(Login(site, "abu", "rahsia-2")) && save(Login("http://10.0.0.5", "ali", "rahsia-3")))
        assertTrue(save(Login(site, "ali", "rahsia-4")))
        Logins.restart()
        assertEquals(mapOf("abu" to "rahsia-2", "ali" to "rahsia-4"), kept().all.filter { it.site == site }.associate { it.user to it.word })
        // Where no backup looks, and not to be read there.
        assertEquals(ui.activity.noBackupFilesDir, Logins.file.parentFile)
        val sealed = Logins.file.readBytes()
        assertTrue(sealed.decodeToString().let { "rahsia" !in it && "kerja" !in it && "ali" !in it })
        assertTrue("rahsia" !in Login(site, "ali", "rahsia").toString())

        // A key that is away for a while costs nothing.
        val key = seal.key
        seal.key = seal.new()
        Logins.restart()
        assertTrue(kept().broken && !save(Login(site, "baru", "x")))
        assertTrue(sealed.contentEquals(Logins.file.readBytes()))
        seal.key = key
        assertEquals(3, kept().all.size)

        // What is asked after a sign-in.
        fun question(user: String, word: String, at: String = site) = SignIn.question(kept(), Login(at, user, word))
        assertTrue(question("ali", "rahsia-4") == null && question("", "rahsia-2") == null)
        assertEquals("rahsia-4", question("ali", "lain")!!.old!!.word)
        assertTrue(question("siti", "x")!!.old == null && question("ali", "rahsia-4", "https://kerja.example")!!.old == null)
        assertEquals("ali", question("", "x", "http://10.0.0.5")!!.login.user)
        assertEquals(listOf("https://a.example", "http://10.0.0.5:8080", "https://a.example", null, null), listOf("A.example/x?y", "10.0.0.5:8080/pda", "https://a.example:443", "file:///x", "dua kata").map(::siteOf))

        // The phone's own autofill is out of the page's reach, unless this is off.
        fun autofill() = app.nazowser.web.Around(ui.activity).getSystemService(android.view.autofill.AutofillManager::class.java)
        assertTrue(autofill() == null && app.nazowser.web.Around(ui.activity).getSystemService(android.app.KeyguardManager::class.java) != null)
        Settings.update { copy(logins = false) }
        assertTrue(autofill() != null)
        Settings.update { copy(logins = true) }

        // What the page is told, and that pictures of the site are private from then on.
        fun told() = org.json.JSONObject(SignIn("7", emptyList(), null).message(Login(site, "ali", "rahsia-4")))
        assertTrue(told().run { getString("user") == "ali" && getString("word") == "rahsia-4" && getString("id") == "7" && getBoolean("enter") })
        Settings.update { copy(enterLogins = false) }
        assertTrue(!told().getBoolean("enter"))
        Settings.update { copy(enterLogins = true) }
        assertTrue(!app.nazowser.web.Blocker.privatePage("kerja.example"))
        SignIn("7", emptyList(), null).pick(Login(site, "ali", "rahsia-4"))
        assertTrue(app.nazowser.web.Blocker.privatePage("kerja.example"))

        // The offer to fill in, and the question.
        val page = Tab(911, "$site/masuk", "Masuk").apply { home = false; painted = true; error = "ujian"; signIn = SignIn("1", kept().all.filter { it.site == site }, null) }
        ui.runOnIdle { Tabs.list += page; Tabs.select(page) }
        ui.onNodeWithText("abu").assertExists()
        shot("passwords-fill")
        Db.learnInput(site, "u", "siti", 1); Db.learnInput(site, "u", "siti", 2)
        ui.runOnIdle { page.keep = question("siti", "rahsia-5") }
        ui.onNodeWithText("abu").assertDoesNotExist()
        shot("passwords-ask")
        ui.onNodeWithText("Save").performClick()
        until { kept().all.any { it.user == "siti" && it.word == "rahsia-5" } }
        Db.io.submit {}.get()
        assertEquals(emptyList<String>(), Db.inputs(site, "u", 3))
        ui.runOnIdle { page.keep = question("siti", "rahsia-6") }
        ui.onNodeWithText("Update").assertExists()
        ui.onNodeWithText("Not now").performClick()
        ui.runOnIdle { page.keep = SignIn.question(Logins.Kept(), Login("https://jangan.example", "a", "b")) }
        ui.onNodeWithText("Never here").performClick()
        until { "https://jangan.example" in kept().never }
        assertTrue(question("a", "b", "https://jangan.example") == null && kept().all.size == 4)

        // Settings: nothing is seen before the screen lock.
        val lock = Lock.ask
        var allow = false
        Lock.ask = { _, done -> done(allow) }
        menu("Settings")
        ui.onNodeWithText("Passwords").performScrollTo().performClick()
        ui.waitForIdle()
        fun secure() = ui.activity.window.attributes.flags and android.view.WindowManager.LayoutParams.FLAG_SECURE != 0
        assertTrue(secure())
        ui.onNodeWithText("Saved passwords").performClick()
        ui.onNodeWithText("abu").assertDoesNotExist()
        allow = true
        shot("passwords-1")
        ui.onNodeWithText("Saved passwords").performClick()
        ui.onNodeWithText("rahsia-2").assertDoesNotExist()
        ui.onNodeWithText("abu").performClick()
        ui.onNodeWithText("rahsia-2").assertExists()
        shot("passwords-2")
        ui.onNodeWithText("Change").performClick()
        ui.onNodeWithText("abu").performTextReplacement("abu bakar")
        shot("passwords-3")
        ui.onNodeWithText("Save").performClick()
        until { kept().all.any { it.user == "abu bakar" && it.word == "rahsia-2" } }
        assertEquals(4, kept().all.size)
        ui.onNodeWithText("abu bakar").performClick()
        ui.onNodeWithText("Delete").performScrollTo().performClick()
        ui.onNodeWithText("Delete password?").assertExists()
        ui.onAllNodesWithText("Delete").onLast().performClick()
        until { kept().all.size == 3 }
        ui.onNodeWithContentDescription("Back").performClick()
        ui.waitForIdle()
        assertTrue(!secure())
        Lock.ask = lock
        ui.runOnIdle { Prompts.message.value = null; Tabs.close(page, undo = false) }

        Logins.clear()
        assertTrue(kept().all.isEmpty() && kept().never.isEmpty() && !Logins.file.exists() && seal.key == null)
    }

    /** The card before a download: its switch, its pencil, and the ways out of it. */
    @Test fun downloadOffer() {
        FakeMedia.install()
        val files = SlowServer(1_500_000)
        val offer = Offer("http://127.0.0.1:${files.port}/katalog.zip", "Katalog Disember.zip", "application/zip", 24_600_000, emptyMap(), null)
        fun ask(o: Offer = offer) { ui.runOnUiThread { Prompts.download.value = o.copy() }; ui.onNodeWithText("Booster").assertExists() }
        fun gone() { ui.onNodeWithText("Booster").assertDoesNotExist(); assertEquals(null, Prompts.download.value) }
        fun started(name: String): Int { ui.waitUntil(5_000) { Downloads.list.value.any { it.name == name } }; return Downloads.list.value.first { it.name == name }.connections }
        val before = Downloads.list.value.size
        ask()
        shot("offer")
        ui.onNodeWithText("Cancel").performClick(); gone()
        ask(); ui.runOnUiThread { ui.activity.onBackPressedDispatcher.onBackPressed() }; gone()
        // On the card itself is not beside it.
        ask(); ui.onNodeWithText("24.6", substring = true).performClick(); ui.onNodeWithText("Booster").assertExists()
        ui.onRoot().performTouchInput { click(Offset(width / 2f, 30f)) }; gone()
        assertEquals(before, Downloads.list.value.size)

        ask()
        fun frame(name: String, after: Long) { ui.mainClock.advanceTimeBy(after); File(System.getProperty("nazo.shots")!!, "$name.png").outputStream().use { ui.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) } }
        ui.mainClock.autoAdvance = false
        ui.onNodeWithText("Download").performClick()
        frame("offer-folds", 150)
        ui.mainClock.autoAdvance = true
        gone()
        assertEquals(16, started("Katalog Disember.zip"))
        ask()
        ui.onNodeWithText("Booster").performClick()
        ui.onNodeWithContentDescription("Rename").performClick()
        ui.onNode(androidx.compose.ui.test.hasSetTextAction()).performTextReplacement("Katalog baru.zip")
        shot("offer-rename")
        ui.onNodeWithText("Download").performClick(); gone()
        assertEquals(1, started("Katalog baru.zip"))
        ask(offer.copy(name = "Senarai harga runcit dan borong seluruh cawangan bagi bulan Disember 2026 (dikemas kini).xlsx", size = 0))
        shot("offer-long")
        ui.onNodeWithContentDescription("Rename").performClick()
        shot("offer-long-rename")
        ui.onNode(androidx.compose.ui.test.hasSetTextAction()).performTextInput("harga")
        ui.onNode(androidx.compose.ui.test.hasSetTextAction()).performTextInput("\n")
        ui.onNodeWithText("harga.xlsx").assertExists(); ui.onNodeWithContentDescription("Rename").assertExists()
        ui.onNodeWithText("Cancel").performClick()

        // Nothing to switch with one connection.
        app.nazowser.core.Settings.update { copy(connections = 1) }
        ui.runOnUiThread { Prompts.download.value = offer.copy(name = "satu.zip") }
        ui.onNodeWithText("satu.zip").assertExists(); ui.onNodeWithText("Booster").assertDoesNotExist()
        ui.onNodeWithText("Download").performClick()
        assertEquals(1, started("satu.zip"))
        app.nazowser.core.Settings.update { copy(connections = 16) }
        // Nothing is left for the next test, which counts from one again: the second call does the first at once.
        Downloads.removeLater(Downloads.list.value.map { it.id }.toSet(), files = true)
        Downloads.removeLater(emptySet(), files = false)
        Downloads.undoRemove()
        ui.waitUntil(10_000) { Downloads.list.value.isEmpty() }
        ui.runOnUiThread { Prompts.notice.value = null }
    }

    @Test fun downloadNotice() {
        ui.runOnUiThread { Prompts.download.value = Offer("https://a.example/x", "Laporan stok Disember.pdf", "application/pdf", 24_600_000, emptyMap(), null) }
        ui.onNodeWithText("Booster").assertExists()
        ui.mainClock.autoAdvance = false
        // As if it had been started, without the download itself.
        ui.runOnUiThread { app.nazowser.ui.thrown = androidx.compose.ui.geometry.Rect(40f, 600f, 760f, 1080f); Prompts.download.value = null; Prompts.notice.value = Prompts.Notice("Laporan stok Disember.pdf") }
        for (i in 1..12) { ui.mainClock.advanceTimeBy(100); File(System.getProperty("nazo.shots")!!, "fly-$i.png").outputStream().use { ui.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) } }
        ui.mainClock.autoAdvance = true
        ui.onNodeWithText("View").performClick()
        ui.onNodeWithText("Downloads").assertExists()
        ui.onNodeWithContentDescription("Back").performClick()
        ui.waitForIdle()

        // Done: stays, says how long it took, and offers to open what an app can open.
        val apps = org.robolectric.Shadows.shadowOf(App.it.packageManager)
        val viewer = android.content.ComponentName("app.viewer", "app.viewer.View")
        apps.addActivityIfNotPresent(viewer)
        apps.addIntentFilterForActivity(viewer, android.content.IntentFilter(android.content.Intent.ACTION_VIEW).apply { addCategory("android.intent.category.DEFAULT"); addDataScheme("content"); addDataType("application/vnd.android.package-archive") })
        fun done(name: String, took: Long) = Prompts.Notice(name, app.nazowser.download.Download(900, "https://a.example/$name", name, "application/octet-stream", "content://media/external/downloads/900", "{}", 16, 6_657_852, 6_657_852, 0, 0, State.DONE, null, 0, took))
        ui.mainClock.autoAdvance = false
        ui.runOnUiThread { Prompts.notice.value = done("nazowser-arm64.apk", 23_200) }
        ui.mainClock.advanceTimeBy(400)
        File(System.getProperty("nazo.shots")!!, "tick.png").outputStream().use { ui.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
        ui.mainClock.autoAdvance = true
        ui.onNodeWithText("Finished in 23 seconds", substring = true).assertExists()
        shot("download-finished")
        ui.onNodeWithText("Open").performClick()
        val sent = org.robolectric.Shadows.shadowOf(App.it).nextStartedActivity
        assertEquals("application/vnd.android.package-archive", sent.type)
        assertTrue(sent.flags and android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        ui.onNodeWithText("Finished in", substring = true).assertDoesNotExist()
        ui.runOnUiThread { Prompts.notice.value = done("data.xyz", 600) }
        ui.onNodeWithText("Finished in 1 second ", substring = true).assertExists()
        ui.onNodeWithText("Open").assertDoesNotExist()
        ui.onNodeWithContentDescription("Close").performClick()
    }

    @Test fun downloadNames() {
        val apk = "application/vnd.android.package-archive"
        fun name(path: String, type: String, disposition: String? = null) = Downloads.fileName("https://a.example/$path", disposition, type)
        org.robolectric.Shadows.shadowOf(android.webkit.MimeTypeMap.getSingleton()).addExtensionMimeTypeMapping("pdf", "application/pdf")
        assertEquals("app-v2.apk", name("app-v2.apk", apk))
        assertEquals("app-v2.apk", name("app-v2.apk", "application/octet-stream"))
        assertEquals("app-v2.apk", name("app-v2.apk?x=1", ""))
        assertEquals("app-v2.apk", name("app-v2.apk", "application/zip"))
        assertEquals("app.apk", name("get?id=7", "application/octet-stream", "attachment; filename=\"app.apk\""))
        assertEquals("report.pdf", name("report.php", "application/pdf"))
        assertEquals("invois.pdf", name("print.do", "application/pdf", "attachment; filename=invois.pdf"))
    }

    /** The page of a tab that never loads, and its two icons. */
    @Test fun shieldAndLeaf() {
        fun page(url: String) = Tab(4_000L + Tabs.list.size, url, "Berita").also { it.error = "ujian"; it.painted = true }
        val tab = page("https://sukan.berita.example/a")
        ui.runOnUiThread { Tabs.list += tab; Tabs.select(tab); repeat(12) { tab.count("doubleclick.net") }; repeat(3) { tab.count("criteo.com") }; repeat(8) { tab.lighten(154_321) } }
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(300))
        ui.waitUntil(5000) { tab.blocked == 15 && tab.light == 8 }
        assertEquals(8 * 154_321L, tab.spared)
        shot("bar-page")
        ui.onNodeWithContentDescription("15 blocked on this page").performClick()
        ui.onNodeWithText("doubleclick.net").assertExists()
        popup("shield")
        ui.onNodeWithText("Block on this site").performClick()
        assertTrue("sukan.berita.example" in Settings.now.allowed)
        assertTrue("saving is apart from blocking", Settings.now.heavy.isEmpty())
        ui.onNodeWithText("Block on this site").performClick()
        ui.onNodeWithText("Blocking statistics").performClick()
        ui.onNodeWithText("saved on pictures", substring = true).assertDoesNotExist()
        ui.onNodeWithContentDescription("Back").performClick()
        ui.onNodeWithText("doubleclick.net").assertDoesNotExist()

        // Little is saved without compression: asked where it would have helped, but not where the user signs in.
        fun full(n: Int) {
            ui.runOnUiThread { repeat(n) { tab.leave(1) } }
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(300))
            ui.waitForIdle()
        }
        full(9)
        ui.onNodeWithText("Compress every picture?").assertDoesNotExist()
        Settings.update { copy(signedIn = setOf("berita.example")) }
        full(1)
        ui.onNodeWithText("Compress every picture?").assertDoesNotExist()
        Settings.update { copy(signedIn = emptySet()) }
        ui.onNodeWithText("Not now").performClick()
        ui.onNodeWithText("Compress every picture?").assertDoesNotExist()
        assertTrue(!Settings.now.compress && Settings.mark("askedCompress") != 0L)

        ui.onNodeWithContentDescription("8 pictures made lighter").performClick()
        ui.onNodeWithText("saved on this page, 8 pictures made lighter").assertExists()
        ui.onNodeWithText("Compress every picture").performClick()
        assertTrue(Settings.now.compress)
        popup("leaf")
        // Why others came in full; most of them count.
        ui.runOnUiThread { repeat(11) { tab.leave(3) }; tab.leave(0); tab.leave(9) }
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(300))
        ui.waitUntil(5000) { tab.full == 21 }
        ui.onNodeWithText("21 pictures came in full: the site knows you by a cookie", substring = true).assertExists()
        ui.onNodeWithText("Save data on this site").performClick()
        assertEquals(app.nazowser.core.Saver.OFF, app.nazowser.web.Blocker.saverFor("https://sukan.berita.example/a"))
        assertEquals(app.nazowser.core.Saver.BALANCED, app.nazowser.web.Blocker.saverFor("https://lain.example/"))
        ui.onNodeWithText("Data saving statistics").performClick()
        ui.onNodeWithText("pictures made lighter").assertExists()
        ui.onNodeWithContentDescription("Back").performClick()

        // Where a password was typed, and on well-known private sites, the service hears nothing.
        val blocker = app.nazowser.web.Blocker
        assertTrue(!blocker.privatePage("www.berita.example"))
        // The core understands what it is asked, and answers why a picture stays as it is.
        fun why(url: String) = app.nazowser.core.Native.picture(blocker.ask(url, mapOf("Accept" to "image/*"), "https://www.berita.example/", app.nazowser.core.Saver.MAX), ui.activity.cacheDir.path)?.toList()
        Settings.update { copy(compress = false) }
        assertEquals(listOf<Byte>(1), why("https://gambar.berita.com/a.jpg"))
        assertEquals(listOf<Byte>(0), why("https://10.0.0.5/a.jpg"))
        // One on its way is waited for when it is read, not before.
        var told: Pair<Int, Long>? = null
        var waited = 0
        val head = """{"mime":"image/webp","headers":[],"was":103}""".toByteArray()
        val coming = app.nazowser.web.Blocker.Coming({ waited++; byteArrayOf(0, head.size.toByte(), 0, 0, 0) + head + byteArrayOf(7, 8, 9) }) { why, saved -> told = why to saved }
        assertEquals(0 to 0, coming.available() to waited)
        assertEquals(listOf<Byte>(7, 8, 9), coming.readBytes().toList())
        assertEquals((0 to 100L) to 1, told to waited)
        assertTrue(runCatching { app.nazowser.web.Blocker.Coming({ null }) { _, _ -> }.read() }.exceptionOrNull() is java.io.IOException)
        assertEquals(null to false, app.nazowser.core.Native.awaitPicture(12345) to app.nazowser.core.Native.lostPicture("https://gambar.berita.com/a.jpg"))
        Settings.update { copy(compress = true, signedIn = setOf("berita.example")) }
        assertEquals(listOf<Byte>(2), why("https://gambar.berita.com/a.jpg"))
        Settings.update { copy(signedIn = emptySet()) }
        assertEquals("""[["sid",true],["g_state",false]]""", blocker.cookies(listOf("sid=1; path=/; secure; HttpOnly", " g_state=a=b; path=/"), true).toString())
        assertEquals("""[["sid",null]]""", blocker.cookies(listOf("sid=1", " "), false).toString())
        blocker.signedIn("masuk.berita.example")
        assertTrue(blocker.privatePage("www.berita.example"))
        for (h in listOf("mail.google.com", "photos.google.com", "m.facebook.com", "web.whatsapp.com", "outlook.live.com", "webmail.kedai.example")) assertTrue(h, blocker.privatePage(h))
        for (h in listOf("www.google.com", "news.google.com", "www.youtube.com", "www.livescore.com")) assertTrue(h, !blocker.privatePage(h))

        Settings.update { copy(language = app.nazowser.core.Language.MALAY) }
        ui.runOnUiThread { Tabs.select(page("http://nama-laman-yang-panjang-betul.syarikat-besar.example/x").also { Tabs.list += it }) }
        ui.onNodeWithContentDescription("Muat semula").assertExists()
        shot("bar-long")
        Settings.update { copy(language = app.nazowser.core.Language.ENGLISH, compress = false, heavy = emptySet(), signedIn = emptySet()) }
        ui.runOnIdle { Prompts.message.value = null; Tabs.closeAll() }
    }

    private fun popup(name: String) {
        ui.waitForIdle()
        ui.mainClock.advanceTimeBy(1500)
        ui.runOnIdle {
            val view = (ui.onAllNodes(androidx.compose.ui.test.isRoot()).onLast().fetchSemanticsNode().root as androidx.compose.ui.platform.ViewRootForTest).view
            val picture = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(android.graphics.Canvas(picture))
            File(System.getProperty("nazo.shots")!!, "$name.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    /** Chromium pauses the video of a page that is in no window. */
    @Test fun playingPageStaysInWindow() {
        fun page(id: Long) = Tab(id, "https://video.example/$id", "Video").also { it.painted = true }
        val plays = page(9_100); val rests = page(9_101); val other = page(9_102)
        app.nazowser.web.bare = true
        ui.runOnUiThread {
            for (t in listOf(plays, rests)) t.view = app.nazowser.web.NazoWebView(android.content.MutableContextWrapper(ui.activity), t)
            other.error = "ujian"
            Tabs.list += listOf(plays, rests, other)
            Tabs.select(rests)
        }
        ui.waitForIdle()
        assertTrue(rests.view!!.isAttachedToWindow)
        ui.runOnUiThread { Tabs.select(plays) }
        ui.waitForIdle()
        assertTrue("nothing plays there: no need to stay", !rests.view!!.isAttachedToWindow)
        val view = plays.view!!
        val size = view.width to view.height
        var left = 0
        view.addOnAttachStateChangeListener(object : android.view.View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: android.view.View) {}
            override fun onViewDetachedFromWindow(v: android.view.View) { left++ }
        })
        ui.runOnUiThread { Tabs.onMedia(plays, app.nazowser.web.Media(true, "Lagu", "Seniman", "", 0, 60_000, 1f, true, 0)) }

        ui.runOnUiThread { Tabs.select(other) }
        ui.waitForIdle()
        assertTrue("another tab", view.isAttachedToWindow && view.isAttachedToWindow)
        assertEquals("not laid out anew", size, view.width to view.height)
        ui.runOnUiThread { Tabs.select(plays) }
        ui.waitForIdle()
        assertTrue("back on screen", view.isAttachedToWindow && view.isShown)
        menu("Settings")
        ui.waitForIdle()
        ui.onNodeWithText("Look").assertExists()
        assertTrue("settings", view.isAttachedToWindow && !view.isShown)
        ui.onNodeWithContentDescription("Back").performClick()
        ui.waitForIdle()
        assertTrue("back from settings", view.isAttachedToWindow && view.isShown)

        // Swiped out of the list of apps: the activity goes, the page plays on.
        val activity = ui.activity
        ui.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.DESTROYED)
        assertTrue(activity.isDestroyed)
        assertTrue("without the activity", view.isAttachedToWindow)
        Tabs.closeAll()
        assertTrue("closed", !view.isAttachedToWindow)
    }

    /** Laying out a heavy page anew for each step of the keyboard is what makes it stutter. */
    @Test fun keyboardMovesPageOnce() {
        val tab = Tab(9_000, "https://berita.example/", "Berita").also { it.error = "ujian"; it.painted = true }
        for (below in listOf(false, true)) {
            Settings.update { copy(barAtBottom = below) }
            ui.runOnUiThread { if (tab !in Tabs.list) Tabs.list += tab; Tabs.select(tab) }
            ui.waitForIdle()
            val root = ui.activity.window.decorView
            fun all(v: android.view.View): List<android.view.View> = listOf(v) + if (v is android.view.ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()
            val page = all(root).single { it.javaClass == android.widget.FrameLayout::class.java && it.parent.javaClass.name.contains("ViewFactoryHolder") }
            val heights = ArrayList<Int>()
            page.addOnLayoutChangeListener { _, _, t, _, b, _, _, _, _ -> if (heights.lastOrNull() != b - t) heights += b - t }
            val whole = page.height
            fun insets(keyboard: Int) = android.view.WindowInsets.Builder()
                .setInsets(android.view.WindowInsets.Type.statusBars(), android.graphics.Insets.of(0, 48, 0, 0))
                .setInsets(android.view.WindowInsets.Type.navigationBars(), android.graphics.Insets.of(0, 0, 0, 40))
                .setInsets(android.view.WindowInsets.Type.ime(), android.graphics.Insets.of(0, 0, 0, keyboard))
                .setVisible(android.view.WindowInsets.Type.ime(), keyboard > 0).build()
            fun bar() = ui.onNodeWithContentDescription("Menu").fetchSemanticsNode().boundsInRoot.bottom
            ui.runOnUiThread { root.dispatchApplyWindowInsets(insets(0)) }
            ui.waitForIdle()
            val low = bar()
            for ((from, to) in listOf(0 to 700, 700 to 0)) {
                heights.clear()
                val move = android.view.WindowInsetsAnimation(android.view.WindowInsets.Type.ime(), null, 285)
                val bounds = android.view.WindowInsetsAnimation.Bounds(android.graphics.Insets.NONE, android.graphics.Insets.of(0, 0, 0, 700))
                ui.runOnUiThread { root.dispatchWindowInsetsAnimationPrepare(move); root.dispatchApplyWindowInsets(insets(to)); root.dispatchWindowInsetsAnimationStart(move, bounds) }
                val bars = ArrayList<Float>()
                for (i in 0..10) {
                    ui.runOnUiThread { move.fraction = i / 10f; root.dispatchWindowInsetsAnimationProgress(insets(from + (to - from) * i / 10), listOf(move)) }
                    ui.waitForIdle()
                    bars += bar()
                }
                ui.runOnUiThread { root.dispatchWindowInsetsAnimationEnd(move) }
                ui.waitForIdle()
                assertEquals("heights of the page, bar below $below, $from to $to: $heights (whole $whole)", 1, heights.size)
                // A bar at the foot still rides on the keyboard.
                if (below) for (i in 0..10) assertEquals("bar at step $i of $bars", low - (maxOf(40, from + (to - from) * i / 10) - 40), bars[i], 1f)
            }
        }
        Settings.update { copy(barAtBottom = false) }
        ui.runOnIdle { Tabs.closeAll() }
    }

    @Test fun barAndTabsBelow() {
        Settings.update { copy(barAtBottom = true, tabStrip = TabStrip.BOTTOM) }
        shot("bar-below")
        Settings.update { copy(barAtBottom = false, tabStrip = TabStrip.TOP) }
        shot("bar-above")
    }

    @Test fun stats() {
        val today = java.time.LocalDate.now().toEpochDay()
        val noise = Random(7)
        Db.io.submit {
            Db.db.delete("stats", null, null)
            for (ago in 1L..80L) {
                fun put(kind: String, name: String, n: Int) = Db.db.execSQL("INSERT INTO stats VALUES(?,?,?,?)", arrayOf<Any>(today - ago, kind, name, n))
                put("type", "script", noise.nextInt(60, 240)); put("type", "image", noise.nextInt(20, 90)); put("type", "sub_frame", noise.nextInt(5, 40)); put("type", "xhr", noise.nextInt(10, 70))
                listOf("doubleclick.net", "google-analytics.com", "facebook.net", "criteo.com", "taboola.com", "adnxs.com", "hotjar.com").forEachIndexed { i, h -> put("host", h, noise.nextInt(10, 100) / (i + 1)) }
                put("saved", "", noise.nextInt(2_000_000, 24_000_000)); put("skip", "sponsor", noise.nextInt(0, 90)); put("skip", "intro", noise.nextInt(0, 20))
            }
        }.get()
        Stats.blocked("script", "securepubads.g.doubleclick.net")
        Stats.lightened("www.berita.example", 3_400_000)
        Stats.lightened("www.kedai.example", 900_000)
        Stats.countSaved()
        ui.waitUntil(5000) { Stats.savedTotal.value > 4_300_000 }
        shot("home-counts")
        ui.onNodeWithText("ads blocked").performClick()
        ui.waitUntil(5000) { ui.onAllNodesWithText("doubleclick.net").fetchSemanticsNodes().isNotEmpty() }
        shot("stats")
        ui.onNodeWithText("30 days").performClick()
        ui.waitUntil(5000) { ui.onAllNodesWithText("blocked · last 30 days").fetchSemanticsNodes().isNotEmpty() }
        ui.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Skipped in videos", substring = true))
        ui.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Data saving"))
        // The two halves have nothing of each other.
        ui.onNodeWithText("Data saving").performClick()
        ui.onNodeWithText("doubleclick.net").assertDoesNotExist()
        ui.onNodeWithText("berita.example").assertExists()
        shot("stats-data")
        assertEquals("ads.com.my", Stats.site("x.y.ads.com.my"))
        assertEquals("doubleclick.net", Stats.site("a.b.doubleclick.net"))
    }

    @Test fun dns() {
        fun own(name: String, wait: Long) = """{"id":"own:$name","name":"$name","kind":"udp","host":"127.0.0.1","ips":["127.0.0.1"],"port":${dnsServer(wait)}}"""
        Settings.update { copy(customDns = setOf(own("Perlahan", 120), own("Laju", 5), own("Medium", 50))) }
        menu("Settings")
        ui.onNodeWithText("DNS").performClick()
        ui.waitUntil(25_000) { ui.onAllNodesWithText("Recommended").fetchSemanticsNodes().isNotEmpty() }
        shot("dns")
        fun top(name: String) = ui.onNodeWithText(name).fetchSemanticsNode().positionInRoot.y
        assertTrue(top("Laju") < top("Medium") && top("Medium") < top("Perlahan"))
        ui.onNodeWithText("Use the fastest: Laju").assertExists()
    }

    @Test fun calculator() {
        ui.runOnIdle { CalcState.sum = "" }
        // A drag only moves the handle, to whichever side is nearer; a tap opens.
        fun grip() = ui.onNodeWithContentDescription("Calculator").fetchSemanticsNode().boundsInRoot
        val width = ui.onRoot().fetchSemanticsNode().size.width
        fun move(x: Float, y: Float) { ui.onNodeWithContentDescription("Calculator").performTouchInput { swipe(center, center + Offset(x, y), 300) }; ui.waitForIdle() }
        val first = grip()
        assertEquals(width.toFloat(), first.right, 1f)
        move(-200f, 0f); assertTrue(!CalcState.open); assertEquals(width.toFloat(), grip().right, 1f)
        move(-600f, 200f); assertTrue(!CalcState.open); assertEquals(0f, grip().left, 1f); assertTrue(grip().top > first.top + 100)
        shot("grip-left")
        ui.onNodeWithContentDescription("Calculator").performClick()
        ui.waitForIdle()
        assertTrue(CalcState.open && ui.onNodeWithContentDescription("7").fetchSemanticsNode().positionInRoot.x < width / 3)
        shot("calc-from-left")
        ui.onNodeWithContentDescription("Close calculator").performClick()
        ui.waitForIdle()
        move(600f, -200f); assertEquals(width.toFloat(), grip().right, 1f)
        shot("grip-right")
        ui.onNodeWithContentDescription("Calculator").performClick()
        ui.waitForIdle()
        assertTrue(CalcState.open)
        for (k in listOf("1", "2", "0", "+", "6", "%")) ui.onNodeWithContentDescription(k).performClick()
        ui.onNodeWithText("127.2").assertExists()
        shot("calc")
        // A long sum keeps its newest number in sight, also after a look back at its start.
        fun newest(text: String): Boolean {
            val r = ui.onNodeWithText(text).fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.HorizontalScrollAxisRange]
            return r.maxValue() > 0 && r.value() == if (r.reverseScrolling) 0f else r.maxValue()
        }
        fun press(keys: String) { for (k in keys) ui.onNodeWithContentDescription("$k").performClick(); ui.waitForIdle() }
        press("+125+260+375+480+590+615+720+835")
        assertTrue(newest(CalcState.sum))
        shot("calc-long")
        ui.onNodeWithText(CalcState.sum).performTouchInput { swipe(center, center + Offset(150f, 0f), 200) }
        ui.waitForIdle()
        assertTrue(!newest(CalcState.sum))
        press("9")
        assertTrue(newest(CalcState.sum))
        Db.saveFormula(Formula(0, "Harga jual", "harga jual = sen5(kos / (1 - margin%))\nuntung = harga jual - kos"))
        ui.waitUntil(5000) { Db.formulas.value.size == 2 }
        ui.onNodeWithText("Harga jual").performClick()
        ui.onNodeWithContentDescription("8").performClick()
        ui.onNodeWithContentDescription("Next field").performClick()
        for (k in listOf("1", "7")) ui.onNodeWithContentDescription(k).performClick()
        // 8 / 0.83 = 9.6386, to the nearest five sen.
        ui.onNodeWithText("9.65").assertExists()
        ui.onNodeWithText("1.65").assertExists()
        shot("calc-formula")
        // Comes with the app: 5 pieces on the bill are one single pack, 10 one twinpack.
        fun type(n: String) = n.forEach { ui.onNodeWithContentDescription("$it").performClick() }
        ui.onNodeWithText("Cotra Wet").performClick()
        type("500")
        assertEquals(0, CalcState.result)
        // To key in, and packs to count: only those of the field being filled.
        ui.onNodeWithText("100").assertExists()
        ui.onNodeWithText("10").assertExists()
        ui.onNodeWithText("fizikal twinpack").assertDoesNotExist()
        shot("calc-single")
        ui.onNodeWithContentDescription("Next field").performClick()
        type("1000")
        assertEquals(2, CalcState.result)
        ui.onNodeWithText("100").assertExists()
        ui.onNodeWithText("20").assertExists()
        ui.onNodeWithText("baki", substring = true).assertDoesNotExist()
        shot("calc-cotra")
        val key = ui.onNodeWithContentDescription("5").fetchSemanticsNode().positionInRoot
        ui.onNodeWithText("bil twinpack").performClick()
        type("1003")
        ui.onNodeWithText("100.3").assertExists()
        ui.onNodeWithText("3 left over · twinpack").assertExists()
        // The keys must not move while typing.
        assertEquals(key, ui.onNodeWithContentDescription("5").fetchSemanticsNode().positionInRoot)
        shot("calc-baki")
        ui.onNodeWithContentDescription("Close calculator").performClick()
        ui.waitForIdle()
        ui.onNodeWithContentDescription("Calculator").performClick()
        ui.waitForIdle()
        // By its top row to the left, and back to the right: neither puts it away.
        fun left() = ui.onNodeWithContentDescription("5").fetchSemanticsNode().positionInRoot.x
        fun drag(by: Float) { ui.onNodeWithContentDescription("Close calculator").performTouchInput { swipe(center, center + Offset(by, 0f), 200) }; ui.waitForIdle() }
        val right = left()
        drag(-90f)
        assertTrue(CalcState.open && left() < right - 30)
        val moved = left()
        drag(60f)
        assertTrue(CalcState.open && left() > moved + 20)
        drag(600f)
        assertEquals(right, left(), 1f)
        assertTrue(CalcState.open)
        drag(-600f)
        assertTrue(ui.onNodeWithContentDescription("7").fetchSemanticsNode().positionInRoot.x >= 0)
        shot("calc-left")
        // The strip above the formulas is there for the finger; far down, the last keys stay on the screen.
        fun strip(x: Float, y: Float) { ui.onNodeWithContentDescription("Move calculator").performTouchInput { swipe(center, center + Offset(x, y), 200) }; ui.waitForIdle() }
        val before = ui.onNodeWithContentDescription("5").fetchSemanticsNode().positionInRoot
        strip(120f, 3000f)
        val after = ui.onNodeWithContentDescription("5").fetchSemanticsNode().positionInRoot
        assertTrue(after.x > before.x + 60 && after.y > before.y + 60)
        assertTrue(ui.onNodeWithText("Copy").fetchSemanticsNode().let { it.positionInRoot.y + it.size.height } <= ui.onRoot().fetchSemanticsNode().size.height)
        shot("calc-low")
        strip(-600f, -3000f)
        // Where it was left is where it comes back.
        val there = left()
        ui.onNodeWithContentDescription("Close calculator").performClick()
        ui.waitForIdle()
        ui.onNodeWithContentDescription("Calculator").performClick()
        ui.waitForIdle()
        assertEquals(there, left(), 1f)
        drag(600f)
        // On it: stays. Beside it: goes away, and keeps what was typed.
        fun tap(x: Float, y: Float) = ui.runOnUiThread {
            val t = android.os.SystemClock.uptimeMillis()
            for (a in listOf(android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_UP))
                android.view.MotionEvent.obtain(t, t + 20, a, x, y, 0).let { ui.activity.dispatchTouchEvent(it); it.recycle() }
        }
        val on = ui.onNodeWithContentDescription("5").fetchSemanticsNode().boundsInWindow
        tap(on.left - 2, on.center.y)
        ui.waitForIdle()
        assertTrue(CalcState.open)
        tap(20f, on.center.y)
        ui.waitForIdle()
        assertTrue(!CalcState.open)
        ui.onNodeWithContentDescription("Calculator").assertExists()
        assertTrue(CalcState.fields.values.any { it.isNotEmpty() })
    }

    @Test fun menuAndTabs() {
        ui.onNodeWithContentDescription("Menu").performClick()
        shot("menu")
        ui.onNodeWithText("New tab").performClick()
        listOf("https://www.youtube.com/" to "Lagu Raya terbaik 2026 - YouTube", "https://ms.wikipedia.org/" to "Wikipedia Bahasa Melayu", "https://www.lowyat.net/" to "Lowyat.NET")
            .forEach { (url, title) -> Tabs.list += Tab(1000L + Tabs.list.size, url, title) }
        ui.onNodeWithContentDescription("Sound from another tab").assertDoesNotExist()
        Settings.update { copy(tabStrip = app.nazowser.core.TabStrip.TOP) }
        ui.runOnUiThread { Tabs.list.first { it.url.contains("youtube") }.media = app.nazowser.web.Media(true, "Lagu Raya", "", "", 0, 60_000, 1f, true, 0) }
        ui.onNodeWithContentDescription("Playing").assertExists()
        ui.onNodeWithContentDescription("Sound from another tab").assertExists()
        shot("strip-sound")
        Settings.update { copy(tabStrip = app.nazowser.core.TabStrip.HIDDEN) }
        ui.onNode(hasContentDescription("${Tabs.list.size} tabs")).performClick()
        ui.onNodeWithContentDescription("Playing").assertExists()
        shot("tabs")
        // Muted, then paused: nothing to be heard from it.
        ui.runOnUiThread { Tabs.list.first { it.media != null }.run { media = media!!.copy(loud = false) } }
        ui.onNodeWithContentDescription("Playing").assertDoesNotExist()
        ui.runOnUiThread { Tabs.list.first { it.media != null }.run { media = media!!.copy(loud = true) } }
        ui.onNodeWithContentDescription("Playing").assertExists()
        ui.runOnUiThread { Tabs.list.first { it.media != null }.run { media = media!!.copy(playing = false) } }
        ui.onNodeWithContentDescription("Playing").assertDoesNotExist()
        ui.onAllNodesWithText("Home").onFirst().performClick()
        ui.onNodeWithText("YouTube").assertExists()
        ui.runOnIdle { Tabs.closeAll() }
    }

    /** On a narrow phone, with letters as they come and at their largest. */
    @Test fun speeds() {
        for ((i, letters) in listOf(1f, 1.3f, 2f).withIndex()) {
            ui.runOnUiThread {
                ui.activity.setContent {
                    val d = androidx.compose.ui.platform.LocalDensity.current
                    androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(d.density, letters)) {
                        NazoTheme(Settings.now) { Surface(Modifier.width(288.dp)) { app.nazowser.ui.Speeds(88_800_000, 99_800_000, androidx.compose.material3.MaterialTheme.typography.headlineMedium, 26.dp) } }
                    }
                }
            }
            shot("speeds-$i")
            for (text in listOf("88.8\u00a0MB/s", "99.8\u00a0MB/s")) {
                val box = ui.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode()
                assertTrue("$text at $letters", box.boundsInRoot.width >= box.size.width && box.boundsInRoot.right <= 288 * 2)
            }
        }
    }

    /** Taking a download off the list stops it at once, not when "Undo" goes away. */
    @Test fun cancelledDownload() {
        FakeMedia.install()
        val files = SlowServer(12_000_000)
        fun turning() = ui.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)).fetchSemanticsNodes().isNotEmpty()
        fun saved() = FakeMedia.files.values.single()
        Downloads.start(Offer("http://127.0.0.1:${files.port}/besar.zip", "besar.zip", "application/zip", 0, emptyMap(), null), "besar.zip", 8)
        ui.waitUntil(20_000) { Downloads.list.value.any { it.done > 0 } && turning() }
        val id = Downloads.list.value.single().id

        Downloads.removeLater(setOf(id), files = false)
        ui.waitUntil(2_500) { Downloads.list.value.none { it.busy } && !turning() }
        shot("download-cancelled")

        // Even when "Undo" is quicker than the stop.
        Downloads.undoRemove()
        ui.waitUntil(5_000) { turning() }
        Downloads.removeLater(setOf(id), files = false)
        Downloads.undoRemove()
        ui.waitUntil(60_000) { Downloads.list.value.single().state == State.DONE }
        assertTrue(saved().readBytes().contentEquals(files.body))
        assertFalse(turning())

        // What was paused before stays so.
        Downloads.again(Downloads.list.value.single())
        ui.waitUntil(20_000) { Downloads.list.value.size == 2 && Downloads.list.value.first().done > 0 }
        val next = Downloads.list.value.first().id
        Downloads.pause(listOf(next))
        ui.waitUntil(5_000) { Downloads.list.value.none { it.busy } }
        Downloads.removeLater(setOf(next), files = false)
        Downloads.undoRemove()
        Thread.sleep(700)
        assertEquals(State.PAUSED, Downloads.list.value.first().state)

        // Gone for good, with what it had loaded.
        Downloads.removeLater(setOf(next), files = false)
        ui.waitUntil(12_000) { Downloads.list.value.size == 1 }
        assertEquals(1, FakeMedia.files.size)
    }

    @Test fun downloads() {
        FakeMedia.install()
        val files = SlowServer(1_500_000)
        fun offer(name: String) = Downloads.start(Offer("http://127.0.0.1:${files.port}/$name", name, "application/zip", 0, emptyMap(), null), name, 8)
        offer("filem.zip")
        offer("lagu.zip")
        menu("Downloads")
        runCatching { ui.waitUntil(20_000) { Downloads.list.value.any { it.active > 1 } } }.onFailure { throw AssertionError(Downloads.list.value.joinToString("\n"), it) }
        shot("downloads-running")
        ui.waitUntil(20_000) { ui.onAllNodesWithText(" + ").fetchSemanticsNodes().isNotEmpty() || Downloads.list.value.any { it.extra > 0 } }
        shot("downloads-boost")
        ui.waitUntil(40_000) { Downloads.list.value.size == 2 && Downloads.list.value.all { it.state == State.DONE } }
        shot("downloads-done")
        assertTrue(FakeMedia.files.values.all { it.readBytes().contentEquals(files.body) })
        assertTrue(Downloads.list.value.joinToString { "${it.took}" }, Downloads.list.value.all { it.took > 0 })

        // Swipe right takes it off the list, "Cancel" brings it back.
        ui.onNodeWithText("lagu.zip").performTouchInput { swipeRight() }
        ui.waitForIdle()
        ui.onNodeWithText("lagu.zip").assertDoesNotExist()
        shot("downloads-undo")
        ui.onNodeWithText("Undo").performClick()
        ui.onNodeWithText("lagu.zip").assertExists()
        ui.waitForIdle()
        ui.onNodeWithText("lagu.zip").assertExists()

        // Off the list for good; the file stays.
        ui.onNodeWithText("lagu.zip").performTouchInput { swipeRight() }
        ui.waitUntil(12_000) { Downloads.list.value.size == 1 }
        assertEquals(2, FakeMedia.files.size)

        // Select, then delete with the file.
        ui.onNodeWithText("filem.zip").performTouchInput { longClick() }
        ui.onNodeWithText("1 selected").assertExists()
        ui.onNodeWithContentDescription("Remove").performClick()
        ui.onNodeWithText("Delete the files too").performClick()
        shot("downloads-delete")
        ui.onNodeWithText("Delete file").performClick()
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
