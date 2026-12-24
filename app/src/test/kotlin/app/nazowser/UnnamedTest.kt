package app.nazowser

import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import app.nazowser.core.Settings
import app.nazowser.web.Tab
import app.nazowser.web.Unnamed
import com.sun.net.httpserver.HttpServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.Collections

/** A server that takes `X-Requested-With`, whatever it says, for a script asking. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UnnamedTest {
    private val asked = Collections.synchronizedList(ArrayList<String>())
    private val out = "Signed out."
    private val page = "<script>alert('Signed out.'); parent.window.location = '/in';</script>"
    private val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
        createContext("/") { x ->
            val named = x.requestHeaders.containsKey("X-Requested-With")
            asked += "${x.requestURI} $named ${x.requestHeaders.getFirst("Cookie")}"
            x.responseHeaders.set("Content-Type", "text/html; charset=utf-8")
            var code = 200
            val body = when (x.requestURI.path) {
                "/home" -> if (named) out else page
                "/short" -> "ok"
                "/clock" -> System.nanoTime().toString()
                "/old" -> { code = 302; x.responseHeaders.set("Location", "in?a=1&b=\"</script>"); x.responseHeaders.add("Set-Cookie", "a=1"); x.responseHeaders.add("Set-Cookie", "b=2; HttpOnly"); "" }
                "/round" -> { code = 302; x.responseHeaders.set("Location", "/round"); "" }
                "/bad" -> { code = 302; x.responseHeaders.set("Location", "javascript:alert(1)"); "" }
                "/odd" -> { code = 999; "?" }
                "/lock" -> { code = 401; "no" }
                "/broken" -> { code = 500; "<p>broken" }
                "/file" -> { x.responseHeaders.set("Content-Type", "text/csv"); x.responseHeaders.set("Content-Disposition", "attachment; filename=a.csv"); "1,2" }
                else -> "<p>in"
            }.toByteArray()
            x.sendResponseHeaders(code, if (body.isEmpty()) -1 else body.size.toLong())
            x.responseBody.use { it.write(body) }
        }
        start()
    }
    private val site = "http://127.0.0.1:${server.address.port}"
    private val tab = Tab(1)

    private fun ask(path: String, main: Boolean = true, how: String = "GET", headers: Map<String, String> = emptyMap()) = Unnamed.fetch(tab, object : WebResourceRequest {
        override fun getUrl() = Uri.parse(site + path)
        override fun isForMainFrame() = main
        override fun isRedirect() = false
        override fun hasGesture() = false
        override fun getMethod() = how
        override fun getRequestHeaders() = headers
    })
    private fun text(path: String) = ask(path)!!.data.readBytes().decodeToString()

    @Before fun start() { Settings.update { copy(unnamed = emptySet()) }; CookieManager.getInstance().removeAllCookies(null) }
    @After fun stop() = server.stop(0)

    @Test fun `only a site that answers apps differently is learnt`() {
        assertNull(ask("/home"))
        assertFalse(Unnamed.learn("$site/short", "ok", "Test"))
        assertFalse(Unnamed.learn("$site/clock", "123", "Test"))
        assertEquals(emptySet<String>(), Settings.now.unnamed)
        assertNull(ask("/home"))
        // What follows the `?` might do something, so it is not repeated.
        assertTrue(Unnamed.learn("$site/home?delete=5", out, "Test"))
        assertEquals(setOf("$site $out"), Settings.now.unnamed)
        assertTrue(asked.none { "delete" in it })
        // Nor is the same page asked about twice.
        val before = asked.size
        assertFalse(Unnamed.learn("$site/short", "ok", "Test"))
        assertEquals(before, asked.size)
    }

    @Test fun `its pages come as they do to a browser`() {
        Settings.update { copy(unnamed = setOf("$site $out")) }
        CookieManager.getInstance().setCookie(site, "s=9")
        assertEquals(page, text("/home?x=1"))
        assertEquals("/home?x=1 false s=9", asked.last())
        assertTrue("$site/home?x=1" in tab.unnamed)

        val file = ask("/file")!!
        assertEquals("text/csv", file.mimeType)
        assertEquals("attachment; filename=a.csv", file.responseHeaders.entries.first { it.key.equals("Content-Disposition", true) }.value)
        assertEquals(500, ask("/broken")!!.statusCode)

        // An answer that makes no sense must not take the app down.
        assertEquals(504, ask("/odd")!!.statusCode)

        // Left to the engine: forms, passwords, and visits from other sites.
        assertNull(ask("/home", how = "POST"))
        assertNull(ask("/lock"))
        val before = asked.size
        assertNull(ask("/home", headers = mapOf("Referer" to "https://example.com/")))
        assertNull(ask("/home", headers = mapOf("Sec-Fetch-Site" to "cross-site")))
        // And what the page's own scripts ask for.
        assertNull(ask("/old", main = false, headers = mapOf("Accept" to "text/html, */*; q=0.01", "X-Requested-With" to "XMLHttpRequest")))
        assertNull(ask("/old", main = false, headers = mapOf("Accept" to "text/html", "Sec-Fetch-Dest" to "empty")))
        tab.page = "https://example.com/"
        assertNull(ask("/home", main = false))
        assertEquals(before, asked.size)
    }

    @Test fun `a redirect leads on with its cookies and does not go round for ever`() {
        Settings.update { copy(unnamed = setOf("$site $out")) }
        val lead = text("/old")
        assertTrue(lead, lead.startsWith("<!doctype html><script>location.replace(\"") && "in?a=1&b=" in lead)
        assertEquals(1, Regex("</script>").findAll(lead).count())
        assertEquals("$site/old", tab.passing)
        val cookies = CookieManager.getInstance().getCookie(site)
        assertTrue(cookies, "a=1" in cookies && "b=2" in cookies)
        assertNull(ask("/bad"))
        assertTrue((1..30).any { ask("/round") == null })
    }
}
