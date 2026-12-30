package app.nazowser.web

import kotlin.math.pow
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.MutableContextWrapper
import android.graphics.Color
import android.media.MediaCodecList
import android.net.Uri
import android.net.http.SslError
import android.os.Message
import android.os.Build
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewStructure
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.HttpAuthHandler
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.ServiceWorkerClient
import android.webkit.ServiceWorkerController
import android.webkit.SslErrorHandler
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.webkit.CustomHeader
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.Profile
import androidx.webkit.ProfileStore
import androidx.webkit.ScriptHandler
import androidx.webkit.UserAgentMetadata
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import androidx.webkit.WebViewOutcomeReceiver
import androidx.webkit.WebViewStartUpConfig
import androidx.webkit.WebViewStartUpResult
import androidx.webkit.WebViewStartupException
import androidx.compose.ui.graphics.toArgb
import app.nazowser.App
import app.nazowser.BuildConfig
import app.nazowser.core.Db
import app.nazowser.core.Native
import app.nazowser.core.Saver
import app.nazowser.core.Settings
import app.nazowser.core.Stats
import app.nazowser.core.tr
import app.nazowser.download.Downloads
import app.nazowser.media.PlaybackService
import org.json.JSONObject

private fun has(feature: String) = !bare && WebViewFeature.isFeatureSupported(feature)
/** For tests, where there is no engine behind the view though it says there is. */
internal var bare = false

/** False on WebViews too old for our page scripts: requests are still blocked, the rest is not there. */
val scriptsSupported by lazy { has(WebViewFeature.DOCUMENT_START_SCRIPT) && has(WebViewFeature.WEB_MESSAGE_LISTENER) }

/**
 * Starts the engine while the app is still being drawn, for the most part off
 * the main thread. Otherwise the first page would wait for all of it.
 */
object Engine {
    /** Room for what pages may keep, so that they need not be fetched again. */
    private const val CACHE = 256L shl 20

    fun start(context: Context) {
        // Without a working engine the app still opens, as it did before.
        val pool = java.util.concurrent.Executors.newSingleThreadExecutor()
        val config = WebViewStartUpConfig.Builder { work -> pool.execute { runCatching { work.run() } } }.build()
        runCatching { WebViewCompat.startUpWebView(context, config, object : WebViewOutcomeReceiver<WebViewStartUpResult, WebViewStartupException> {
            override fun onResult(result: WebViewStartUpResult?) { pool.shutdown(); runCatching { ready(context) } }
            override fun onError(error: WebViewStartupException) { pool.shutdown() }
        }) }
    }

    /** On the main thread, once the engine runs. */
    private fun ready(context: Context) {
        if (!has(WebViewFeature.MULTI_PROFILE)) return
        val profile = ProfileStore.getInstance().getProfile(Profile.DEFAULT_PROFILE_NAME) ?: return
        if (has(WebViewFeature.HTTP_CACHE_MANAGER)) runCatching {
            // Not on a phone that is nearly full.
            val room = CACHE.coerceAtMost(context.cacheDir.usableSpace / 20)
            if (BuildConfig.DEBUG) android.util.Log.i("Nazowser", "cache ${profile.httpCache.quotaBytes} of its own accord ${profile.httpCache.defaultQuotaBytes}, room $room")
            if (room > profile.httpCache.defaultQuotaBytes) profile.httpCache.quotaBytes = room else profile.httpCache.useDefaultQuota()
        }
        // The process the first page will run in.
        if (Tabs.list.none { it.view != null } && has(WebViewFeature.WARM_UP_RENDERER_PROCESS)) runCatching { profile.warmUpRendererProcess() }
    }
}

/** The page view. All dependence on Android's WebView engine is in this file. */
@SuppressLint("ViewConstructor", "SetJavaScriptEnabled")
class NazoWebView(private val wrapper: MutableContextWrapper, private val tab: Tab) : WebView(wrapper) {
    val bridge = Bridge(this, tab)
    val pull = resources.displayMetrics.density.let { dp -> Pull(48 * dp, 130 * dp, ::pullable, tab::reload) }
    private val fixed = ArrayList<ScriptHandler>()
    /** Scriptlets by origin, oldest first. */
    private val scriptlets = LinkedHashMap<String, ScriptHandler?>(16, 0.75f, true)

    init {
        if (BuildConfig.DEBUG) android.util.Log.i("Nazowser", "WebView ${WebViewCompat.getCurrentWebViewPackage(App.it)?.versionName}: " + listOf(
            WebViewFeature.DOCUMENT_START_SCRIPT, WebViewFeature.WEB_MESSAGE_LISTENER, WebViewFeature.PROXY_OVERRIDE, WebViewFeature.JS_INJECTION_IN_FRAME_AND_WORLD, WebViewFeature.MULTI_PROFILE,
        ).joinToString { "$it=${has(it)}" })
        isNestedScrollingEnabled = true
        overScrollMode = View.OVER_SCROLL_NEVER
        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            setSupportMultipleWindows(true)
            // Decided in onCreateWindow, where the user can be told.
            javaScriptCanOpenWindowsAutomatically = true
            useWideViewPort = true
            loadWithOverviewMode = true
            builtInZoomControls = true
            displayZoomControls = false
            mediaPlaybackRequiresUserGesture = true
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            allowFileAccess = false
            allowContentAccess = false
        }
        if (has(WebViewFeature.DOWNLOAD_FAVICONS_ENABLED)) WebSettingsCompat.setDownloadFaviconsEnabled(settings, false)
        if (has(WebViewFeature.PAYMENT_REQUEST)) WebSettingsCompat.setPaymentRequestEnabled(settings, true)
        if (has(WebViewFeature.WEB_AUTHENTICATION)) WebSettingsCompat.setWebAuthenticationSupport(settings, WebSettingsCompat.WEB_AUTHENTICATION_SUPPORT_FOR_BROWSER)
        CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
        applyIdentity()
        applySettings()
        webViewClient = Client(tab)
        webChromeClient = Chrome(tab)
        setDownloadListener(::download)
        setOnLongClickListener { longPress() }
        bridge.install()
    }

    private fun download(url: String, agent: String?, disposition: String?, mime: String?, length: Long) {
        tab.loading = false
        // A window opened just for the file has nothing to show.
        val opener = tab.opener?.takeIf { tab.url.isEmpty() && it in Tabs.list }
        // What a posted form answers cannot be asked for by its address alone.
        val sender = listOfNotNull(this, opener?.view).find { it.bridge.posted(url) }
        if (sender != null) Downloads.fromForm(sender.bridge, url, disposition, mime)
        // Asking without the form could bring another file under the right name.
        else if (tab.sent == url) Prompts.message.value =
            if (scriptsSupported) tr("The file from this form could not be fetched. Open the page again and retry.", "Fail daripada borang ini tak dapat diambil. Buka semula laman itu dan cuba lagi.")
            else tr("This file needs a newer Android System WebView. Update it in the Play Store.", "Fail ini perlukan Android System WebView yang baru. Kemas kini di Play Store.")
        else Downloads.request(url, agent, disposition, mime, length, opener ?: tab)
        if (opener != null && !url.startsWith("blob:")) Tabs.close(tab, undo = false)
        // The address was the file itself: there is no page to go back to.
        else if (tab.opener == null && copyBackForwardList().size == 0) { tab.url = ""; tab.title = ""; tab.home = true }
    }

    private fun longPress(): Boolean {
        val hit = hitTestResult
        val type = hit.type
        if (type !in setOf(HitTestResult.SRC_ANCHOR_TYPE, HitTestResult.IMAGE_TYPE, HitTestResult.SRC_IMAGE_ANCHOR_TYPE)) return false
        val reply = object : android.os.Handler(Tabs.main.looper) {
            override fun handleMessage(m: Message) {
                val link = m.data.getString("url") ?: hit.extra.takeIf { type == HitTestResult.SRC_ANCHOR_TYPE }
                val image = m.data.getString("src") ?: hit.extra.takeIf { type != HitTestResult.SRC_ANCHOR_TYPE }
                Prompts.link.value = Prompts.Link(link, image, m.data.getString("title").orEmpty(), tab)
            }
        }
        requestFocusNodeHref(reply.obtainMessage())
        return true
    }

    /** What the phone's autofill gets to see of a page, on engines that must have one: see `Around`. */
    override fun onProvideAutofillVirtualStructure(structure: ViewStructure, flags: Int) { if (!Settings.now.logins) super.onProvideAutofillVirtualStructure(structure, flags) }

    /** Not over a half-typed form, nor in a window or a full screen, where a page is easily lost. */
    private fun pullable() = Settings.now.pull && scrollY <= 0 && tab.fullscreen == null && Tabs.front.last() == tab && Tabs.current == tab &&
        ViewCompat.getRootWindowInsets(this)?.isVisible(WindowInsetsCompat.Type.ime()) != true

    /** Where the engine reports what neither the page nor a box in it could scroll. */
    override fun overScrollBy(dx: Int, dy: Int, x: Int, y: Int, rangeX: Int, rangeY: Int, maxX: Int, maxY: Int, touch: Boolean): Boolean {
        // Some versions count these in larger steps than the finger's.
        if (dy < 0 && y <= 0) pull.past(-dy / resources.displayMetrics.density)
        return super.overScrollBy(dx, dy, x, y, rangeX, rangeY, maxX, maxY, touch)
    }

    private var growth: ValueAnimator? = null
    private var touched = 0L
    /** Brings a small page to the size [to], 1 being that of a page made for a phone, for the field that was tapped. `keyboard.js` keeps it in view meanwhile. */
    @Suppress("DEPRECATION")
    fun grow(to: Double) {
        // For a finger only: a page may not play with it.
        if (gone || to.isNaN() || SystemClock.uptimeMillis() - touched > 5000) return
        val by = (to.coerceIn(.2, 5.0) * resources.displayMetrics.density / scale).coerceIn(.2, 6.0)
        var last = 1.0
        growth?.cancel()
        growth = ValueAnimator.ofFloat(0f, 1f).setDuration(220).apply {
            addUpdateListener {
                val now = by.pow(it.animatedFraction.toDouble())
                if (!gone && now != last) zoomBy((now / last).toFloat())
                last = now
            }
            start()
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { growth?.cancel(); touched = e.eventTime; pull.down(e.x, e.y) }
            MotionEvent.ACTION_POINTER_DOWN -> pull.no()
            MotionEvent.ACTION_MOVE -> {
                val whose = pull.move(e.x, e.y)
                if (pull.crossed) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                if (whose == Pull.Touch.TAKEN) MotionEvent.obtain(e).run { action = MotionEvent.ACTION_CANCEL; super.onTouchEvent(this); recycle() }
                if (whose != Pull.Touch.PAGE) return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (pull.up(e.actionMasked == MotionEvent.ACTION_CANCEL)) return true
        }
        return super.onTouchEvent(e)
    }

    fun base(context: Context) { wrapper.baseContext = context }

    /** Chromium pauses pages whose window is hidden; let the playing one go on. */
    override fun onWindowVisibilityChanged(visibility: Int) {
        val keep = Settings.now.background && tab.media?.playing == true
        super.onWindowVisibilityChanged(if (keep) VISIBLE else visibility)
    }
    val playing get() = !gone && tab.media?.playing == true
    /** Asked to play from the notification while it rests out of sight. */
    fun rouse() {
        if (!isAttachedToWindow) Backstage.keep(this)
        onResume()
        super.onWindowVisibilityChanged(VISIBLE)
    }

    fun go(url: String) {
        prepare(url)
        loadUrl(url)
    }

    // ---- Identity -------------------------------------------------------

    fun applyIdentity() {
        val chrome = Regex("Chrome/(\\d+)").find(WebSettings.getDefaultUserAgent(App.it))?.groupValues?.get(1) ?: "145"
        val system = if (tab.desktop) "X11; Linux x86_64" else "Linux; Android 10; K"
        val mobile = if (tab.desktop) "" else " Mobile"
        settings.userAgentString = "Mozilla/5.0 ($system) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$chrome.0.0.0$mobile Safari/537.36"
        if (has(WebViewFeature.USER_AGENT_METADATA)) {
            fun brand(name: String, version: String) = UserAgentMetadata.BrandVersion.Builder().setBrand(name).setMajorVersion(version).setFullVersion("$version.0.0.0").build()
            val m = UserAgentMetadata.Builder(WebSettingsCompat.getUserAgentMetadata(settings))
                .setBrandVersionList(listOf(brand("Chromium", chrome), brand("Nazowser", BuildConfig.VERSION_NAME.substringBefore('.')), brand("Not_A Brand", "99")))
                .setMobile(!tab.desktop)
            if (tab.desktop) m.setPlatform("Linux")
            WebSettingsCompat.setUserAgentMetadata(settings, m.build())
        }
    }

    private fun applySettings() {
        val p = Settings.now
        importantForAutofill = if (p.logins) IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS else IMPORTANT_FOR_AUTOFILL_AUTO
        // Pages that name no colour expect white; on a dark theme their black
        // text would vanish. Darkened pages bring light text instead.
        setBackgroundColor(if (p.darkPages && has(WebViewFeature.ALGORITHMIC_DARKENING)) Color.TRANSPARENT else Color.WHITE)
        if (has(WebViewFeature.ALGORITHMIC_DARKENING)) WebSettingsCompat.setAlgorithmicDarkeningAllowed(settings, p.darkPages)
        // Going back is instant when the page is still there. Costs memory,
        // so only one page and not for long.
        if (has(WebViewFeature.BACK_FORWARD_CACHE)) {
            WebSettingsCompat.setBackForwardCacheEnabled(settings, true)
            if (has(WebViewFeature.BACK_FORWARD_CACHE_SETTINGS)) WebSettingsCompat.getBackForwardCacheSettings(settings).run {
                maxPagesInCache = 1
                timeoutSeconds = 120
            }
        }
        // Do not preload pages nobody has opened while saving data.
        if (has(WebViewFeature.SPECULATIVE_LOADING)) WebSettingsCompat.setSpeculativeLoadingStatus(
            settings, if (p.saver == Saver.OFF) WebSettingsCompat.SPECULATIVE_LOADING_PRERENDER_ENABLED else WebSettingsCompat.SPECULATIVE_LOADING_DISABLED,
        )
        if (has(WebViewFeature.CUSTOM_REQUEST_HEADERS) && has(WebViewFeature.MULTI_PROFILE)) WebViewCompat.getProfile(this).run {
            clearCustomHeader("Save-Data")
            if (p.saver != Saver.OFF) addCustomHeader(CustomHeader("Save-Data", "on", setOf("*")))
        }
    }

    // ---- Scripts --------------------------------------------------------

    fun installScripts(url: String) {
        if (!scriptsSupported) return
        fixed += WebViewCompat.addDocumentStartJavaScript(this, script("page"), setOf("*"))
        fixed += bridge.addScript(script("content"))
        fixed += bridge.addScript(script("keyboard"))
        // Players embedded in other sites.
        for (origin in listOf("https://www.youtube.com", "https://www.youtube-nocookie.com")) register(origin)
        if (url.isNotEmpty()) prepare(url)
    }

    private fun script(name: String): String {
        val p = Settings.now
        val config = JSONObject()
            .put("blocking", p.blocking).put("background", p.background).put("saver", p.saver != Saver.OFF).put("ahead", p.saver != Saver.OFF && p.compress).put("maxHeight", p.saver.videoHeight)
            .put("noAv1", p.hardwareVideo && !Codecs.av1).put("noVp9", p.hardwareVideo && !Codecs.vp9)
            .put("sponsor", p.skipCategories.isNotEmpty()).put("cosmetics", p.blocking).put("keyboard", p.smartKeyboard).put("usual", p.usual).put("logins", p.logins).put("accent", "#%06x".format(app.nazowser.ui.seed(p, App.it).toArgb() and 0xffffff)).put("malay", p.language == app.nazowser.core.Language.MALAY).put("late", !scriptsSupported)
        return App.it.assets.open("js/$name.js").use { it.readBytes().decodeToString() }.replace("/*CONFIG*/{}", config.toString())
    }

    /** Old WebViews cannot add scripts beforehand, but the number pad can wait. */
    fun lateScripts() { if (!scriptsSupported) evaluateJavascript(script("keyboard"), null) }

    /** Puts `text` into the field the page has selected. */
    fun insert(text: String, done: (Boolean) -> Unit) = evaluateJavascript(
        """(() => { let d = document, e = d.activeElement;
            try { while (e?.contentDocument) { d = e.contentDocument; e = d.activeElement; } } catch {}
            if (!e || !/^(INPUT|TEXTAREA)$/.test(e.tagName) || e.readOnly || e.disabled) return false;
            e.select(); return d.execCommand('insertText', false, ${JSONObject.quote(text)}); })()""",
    ) { done(it == "true") }

    /** Another theme: the next page gets its colour. This one stays, there may be a form in it. */
    fun recolour() {
        fixed.forEach { it.remove() }
        fixed.clear()
        installScripts(tab.url)
    }

    /** Settings changed: replace the scripts and load the page again. */
    fun refresh() {
        applySettings()
        fixed.forEach { it.remove() }
        fixed.clear()
        scriptlets.values.forEach { it?.remove() }
        scriptlets.clear()
        installScripts(tab.url)
        if (!tab.home) reload()
    }

    /** Registers the scriptlets for the site `url` is on, before it loads. */
    fun prepare(url: String) {
        if (!url.startsWith("http")) return
        val u = Uri.parse(url)
        val host = u.host ?: return
        register("${u.scheme}://$host" + if (u.port > 0) ":${u.port}" else "")
        // The way to the other sites it takes its pictures and scripts from is
        // made while the page itself is still on its way.
        Tabs.work({ Native.expect(url)?.takeIf { it.length > 2 }?.also { if (!connects) Native.warm(it) } }) { if (it != null) connect(it) }
    }

    /** Can the engine be told to connect? Otherwise the Rust core does what it can. */
    val connects get() = !gone && has(WebViewFeature.PRECONNECT) && has(WebViewFeature.MULTI_PROFILE)

    /** To these sites, a JSON list, before they are asked for anything. */
    fun connect(sites: String) {
        if (connects) runCatching {
            val profile = WebViewCompat.getProfile(this)
            org.json.JSONArray(sites).let { a -> for (i in 0 until a.length()) profile.preconnect(a.getString(i)) }
        }
    }

    private fun register(origin: String) {
        if (!scriptsSupported || scriptlets.containsKey(origin)) return
        val code = Blocker.scriptlets("$origin/")
        scriptlets[origin] = if (code.isEmpty()) null else runCatching { WebViewCompat.addDocumentStartJavaScript(this, code, setOf(origin)) }.getOrNull()
        while (scriptlets.size > 24) scriptlets.entries.first().let { it.value?.remove(); scriptlets.remove(it.key) }
    }

    /** Being printed: the system still reads the page after its tab closes. */
    var printing = false
        set(on) { field = on; if (!on && gone) dispose() }
    var gone = false; private set
    /** The page has put up dialogs. */
    var asked = false
    private var ended = false

    fun dispose() {
        (parent as? ViewGroup)?.removeView(this)
        gone = true
        tab.usual = null
        tab.signIn = null
        if (printing) return
        stopLoading()
        // Chromium holds back taps in every tab until a dialog is answered, and
        // one whose page is destroyed never would be. A page often has another
        // ready; it answers us only once its script has come to an end.
        if (asked) {
            asked = false
            val finish = Runnable { if (!ended) dispose() }
            evaluateJavascript("0") { finish.run() }
            Tabs.main.postDelayed(finish, 15_000)
            return
        }
        if (ended) return
        ended = true
        webChromeClient = null
        base(App.it)
        destroy()
    }
}

/** Which formats this phone decodes without using the CPU. */
private object Codecs {
    private fun hardware(mime: String) = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any {
        !it.isEncoder && (if (Build.VERSION.SDK_INT >= 29) it.isHardwareAccelerated else !it.name.startsWith("OMX.google.")) && it.supportedTypes.any { t -> t.equals(mime, true) }
    }
    val av1 by lazy { hardware("video/av01") }
    val vp9 by lazy { hardware("video/x-vnd.on2.vp9") }
}

/** Messages to and from `assets/js/content.js`. Nothing in them is trusted. */
class Bridge(private val view: NazoWebView, private val tab: Tab) : WebViewCompat.WebMessageListener {
    /** The frame that plays, or else the top one. */
    private var media: JavaScriptReplyProxy? = null
    private var top: JavaScriptReplyProxy? = null
    /** Where the form sent last went, and the frame that still has it. */
    private var form: Pair<String, JavaScriptReplyProxy>? = null
    private val isolated = has(WebViewFeature.JS_INJECTION_IN_FRAME_AND_WORLD)
    private val world by lazy { WebViewCompat.getExecutionWorld(view, "nazowser") }

    fun install() {
        // The scripts take the ports away from the page. On old WebViews the
        // one for fields stays until the page is there; all a page can do with
        // it is teach us words for itself.
        val fields = Usual.Listener(view, tab)
        if (has(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            if (isolated) WebViewCompat.addWebMessageListener(view, "nazoKeys", setOf("*"), world, fields)
            else WebViewCompat.addWebMessageListener(view, "nazoKeys", setOf("*"), fields)
        }
        if (!scriptsSupported) return
        if (isolated) WebViewCompat.addWebMessageListener(view, "nazo", setOf("*"), world, this)
        else WebViewCompat.addWebMessageListener(view, "nazo", setOf("*"), this)
    }
    fun addScript(code: String): ScriptHandler =
        if (isolated) WebViewCompat.addJavaScriptOnEvent(view, code, WebViewCompat.INJECTION_EVENT_DOCUMENT_START, setOf("*"), world)
        else WebViewCompat.addDocumentStartJavaScript(view, code, setOf("*"))

    fun send(message: String) { (media ?: top)?.let { runCatching { it.postMessage(message) } } }
    fun posted(url: String) = form?.first == url
    fun resend(message: String) { form?.let { runCatching { it.second.postMessage(message) } }; form = null }
    fun forget() { form = null }
    fun sendTop(message: String) { top?.let { runCatching { it.postMessage(message) } } }

    override fun onPostMessage(web: WebView, message: androidx.webkit.WebMessageCompat, origin: Uri, isMainFrame: Boolean, reply: JavaScriptReplyProxy) {
        val text = message.data ?: return
        if (text.length > 1_500_000) return
        val m = runCatching { JSONObject(text) }.getOrNull() ?: return
        if (isMainFrame) top = reply
        fun answer(o: JSONObject?) { if (o != null && tab.view == view) runCatching { reply.postMessage(o.toString()) } }
        when (m.optString("t")) {
            "page" -> {
                // The frame's own origin decides the rules, not what it claims.
                val path = m.optString("url").take(2048).takeIf { hostOf(it) == origin.host } ?: "$origin/"
                val page = tab.page
                Tabs.work({ if (Blocker.active(page)) Blocker.cosmetics(path) else null }) { c ->
                    c?.remove("script")
                    answer(c?.put("t", "cosmetics"))
                }
            }
            "generic" -> Tabs.work({ Native.genericCss(text) }) { css ->
                if (!css.isNullOrEmpty()) answer(JSONObject().put("t", "css").put("css", css))
            }
            "ahead" -> m.optJSONArray("urls")?.let { a -> Blocker.ahead(tab, List(a.length().coerceAtMost(100)) { a.optString(it).take(2048) }) }
            "picture" -> m.optJSONArray("urls")?.let { a -> if ((0 until a.length().coerceAtMost(30)).any { Native.lostPicture(a.optString(it).take(8192)) }) answer(JSONObject().put("t", "picture").put("id", m.optInt("id"))) }
            "near" -> Near.to(m.optString("url").take(300), tab.page)
            "segments" -> {
                val id = m.optString("id")
                if (id.length == 11) Tabs.work({ Blocker.segments(id) }) { list ->
                    if (list != null) answer(JSONObject().put("t", "segments").put("id", id).put("list", org.json.JSONArray(list)))
                }
            }
            "skipped" -> { Stats.add(Stats.SKIP, m.optString("category").take(20), m.optLong("seconds").coerceIn(0, 7200)); Prompts.skipped.value = Prompts.Skipped(m.optString("category").take(20), m.optInt("seconds"), SystemClock.elapsedRealtime()) }
            "media" -> {
                media = reply
                Tabs.onMedia(tab, Media(
                    m.optBoolean("playing"), m.optString("title").take(200), m.optString("artist").take(200), m.optString("art").take(2000),
                    m.optLong("position"), m.optLong("duration"), m.optDouble("rate", 1.0).toFloat(), m.optInt("width") > 0, SystemClock.elapsedRealtime(), m.optBoolean("loud", true),
                ))
            }
            "media-gone" -> if (media != null) { media = null; Tabs.onMedia(tab, null) }
            "blob" -> Downloads.blobPart(m)
            "form" -> form = m.optString("action").take(8192) to reply
            "print" -> {
                val html = m.optString("html")
                if (html.isEmpty()) Printer.print(view, tab.title.ifBlank { hostOf(tab.url) })
                else Printer.print(html, m.optString("url").take(2048), tab.title.ifBlank { hostOf(tab.url) })
            }
        }
    }
}

private class Client(private val tab: Tab) : WebViewClient() {
    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
        Blocker.intercept(tab, request)?.let { return it }
        // Redirects and scripts can reach a site without asking us first.
        if (!request.isForMainFrame && request.requestHeaders["Accept"]?.startsWith("text/html") != true) return null
        val url = request.url.toString()
        if (request.isForMainFrame) { tab.page = url; tab.sent = url.takeIf { request.method == "POST" }; tab.unnamed.clear() }
        Tabs.main.post {
            tab.view?.prepare(url)
            // Nothing else says that a page is on its way before it answers.
            if (request.isForMainFrame && tab.view == view) { tab.loading = true; tab.status = 0 }
        }
        return Unnamed.fetch(tab, request)
    }

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        val url = request.url.toString()
        return when (request.url.scheme) {
            "http", "https" -> { if (request.isForMainFrame) tab.view?.prepare(url); false }
            "about", "data", "blob" -> false
            else -> { if (request.hasGesture() || request.isForMainFrame) Prompts.external(url, tab); true }
        }
    }

    /** The engine's own error page took the place of the site's. Keep the address and say what is wrong. */
    private fun failed(view: WebView, url: String): Boolean {
        if (!url.startsWith("chrome-error:")) return false
        tab.url = tab.page ?: tab.url
        tab.loading = false
        tab.canBack = view.canGoBack()
        tab.canForward = view.canGoForward()
        if (tab.error == null) {
            if (tab.status >= 400) tab.error = serverError()
            else if (tab.retried != tab.page) tab.error = tr("This page could not be loaded.", "Laman ini tak dapat dimuat.")
        }
        return true
    }
    private fun serverError() = tr("This site's server has a problem (error ${tab.status}) and sent nothing.", "Pelayan laman ini ada masalah (ralat ${tab.status}) dan tak hantar apa-apa.")

    override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
        if (failed(view, url)) return
        tab.url = url
        tab.page = url
        tab.twice = null
        tab.said = null
        tab.loading = true
        tab.error = null
        tab.offline = false
        tab.media = null
        tab.usual = null
        tab.signIn = null
        tab.signingIn = ""
        tab.view?.bridge?.forget()
        tab.resetCount()
    }

    override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
        if (failed(view, url)) return
        val other = url.substringBefore('#') != tab.url.substringBefore('#')
        if (other) tab.twice?.close()
        // The page put another in its own place, without loading it. What that is about shows a moment later.
        if (url != tab.url && !tab.loading) { if (other) tab.said = null; view.postDelayed({ if (tab.url == url && !tab.loading) Twice.ask(tab, url) }, 700) }
        tab.url = url
        tab.page = url
        tab.canBack = view.canGoBack()
        tab.canForward = view.canGoForward()
        if (!isReload && url.startsWith("http") && url != tab.passing) Db.visit(url, view.title.orEmpty().ifBlank { url })
    }

    override fun onPageCommitVisible(view: WebView, url: String) {
        tab.popupOf = null
        tab.painted = true
        if (tab.error == null) tab.retried = null
    }

    override fun onPageFinished(view: WebView, url: String) {
        if (failed(view, url)) return
        tab.loading = false
        tab.canBack = view.canGoBack()
        tab.canForward = view.canGoForward()
        if (view.copyBackForwardList().size > 0) tab.painted = true
        Tabs.save()
        tab.view?.lateScripts()
        Unnamed.look(tab, view)
        Twice.ask(tab, tab.url)
        SignIn.settle(tab)
        // Servers that fail often answer with nothing at all. Say so.
        if (url.startsWith("http")) view.evaluateJavascript("(() => { const b = document.body; return !document.scripts.length && (!b || !b.childElementCount && !b.textContent.trim()); })()") {
            if (it == "true" && tab.error == null && !tab.loading && tab.url == url) {
                tab.error = if (tab.status >= 400) serverError() else tr("The server sent an empty page.", "Pelayan hantar halaman kosong.")
            }
        }
    }

    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
        if (!request.isForMainFrame) return
        val url = request.url.toString()
        val text = error.description.toString()
        tab.offline = Regex("TUNNEL|PROXY|CONNECTION|TIMED_OUT|NETWORK|DISCONNECTED|NAME_NOT|EMPTY_RESPONSE").containsMatchIn(text)
        // Weak signal drops connections; once more usually does it.
        if (tab.offline && request.method == "GET" && tab.retried != url && "DISCONNECTED" !in text) {
            tab.retried = url
            tab.painted = false
            Tabs.main.postDelayed({ if (tab.view == view && tab.page == url) view.loadUrl(url) }, 700)
            return
        }
        tab.error = text
        tab.loading = false
    }

    override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
        if (request.isForMainFrame) tab.status = response.statusCode
    }

    override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
        handler.cancel()
        if (hostOf(error.url) != hostOf(tab.page)) return
        tab.error = when (error.primaryError) {
            SslError.SSL_EXPIRED -> tr("This site's security certificate has expired.", "Sijil keselamatan laman ini dah tamat tempoh.")
            SslError.SSL_NOTYETVALID, SslError.SSL_DATE_INVALID -> tr("This site's security certificate is not valid on this date. Check the phone's clock.", "Sijil keselamatan laman ini tak sah pada tarikh ini. Semak jam telefon.")
            SslError.SSL_IDMISMATCH -> tr("This security certificate belongs to another site.", "Sijil keselamatan ini milik laman lain.")
            else -> tr("This site's security certificate is not trusted.", "Sijil keselamatan laman ini tak dipercayai.")
        }
        tab.loading = false
    }

    override fun onFormResubmission(view: WebView, dontResend: Message, resend: Message) = Prompts.resubmit { yes ->
        (if (yes) resend else dontResend).sendToTarget()
        if (!yes) tab.loading = false
    }

    override fun onReceivedHttpAuthRequest(view: WebView, handler: HttpAuthHandler, host: String, realm: String) =
        Prompts.login(host) { if (it != null) handler.proceed(it.first, it.second) else handler.cancel() }

    /**
     * The page's process crashed or was killed for memory; keep the browser.
     * A page that takes it down again soon after waits for the user, or it
     * would go round for ever on the battery.
     */
    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
        Tabs.list.filter { it.view != null }.forEach { t ->
            t.leaveFullscreen()
            t.view?.dispose()
            t.view = null; t.media = null; t.loading = false; t.canBack = false; t.canForward = false
        }
        // A window cannot come back: what its page wrote into it is gone, and so
        // is their link.
        val windows = Tabs.list.filter { it.floating }
        if (windows.isNotEmpty()) {
            if (Tabs.current in windows) Prompts.message.value = tr("The window was closed because the phone is out of memory", "Tetingkap ditutup kerana memori telefon penuh")
            windows.forEach { Tabs.close(it, undo = false) }
        }
        PlaybackService.sync()
        val t = Tabs.current
        if (t.url.isEmpty()) t.home = true
        // Out of sight it is just Android making room; it loads on return.
        if (t.home || !Tabs.visible) return true
        val now = SystemClock.elapsedRealtime()
        if (now - lastCrash < 120_000) t.error = tr("This page stopped several times.", "Laman ini terhenti beberapa kali.")
        lastCrash = now
        Tabs.sync()
        return true
    }
}

/** When pages last lost their process. */
private var lastCrash = Long.MIN_VALUE / 2

private class Chrome(private val tab: Tab) : WebChromeClient() {
    override fun onProgressChanged(view: WebView, p: Int) { tab.progress = p / 100f; if (p >= 100) tab.loading = false }
    override fun onReceivedTitle(view: WebView, title: String?) {
        if (title == "chromewebdata") return
        tab.title = title.orEmpty()
        if (tab.url.startsWith("http") && tab.title.isNotBlank()) Db.retitle(tab.url, tab.title)
    }

    override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, result: Message): Boolean {
        val host = hostOf(tab.url)
        if (!isUserGesture && host !in Settings.now.popups) {
            Blocker.count(tab, "popup", "")
            if (tab == Tabs.current) Prompts.popup.value = host
            return false
        }
        // A plain link that asks for a new window is a tab; anything a script
        // or a form opens is a window over its page.
        val hit = view.hitTestResult
        val link = hit.extra?.takeIf { hit.type == WebView.HitTestResult.SRC_ANCHOR_TYPE || hit.type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE }
        val plain = !isDialog && link != null && link.startsWith("http") && link.substringBefore('#') != tab.url.substringBefore('#')
        val child = Tabs.popup(tab, floating = !plain)
        (result.obj as WebView.WebViewTransport).webView = child.view
        result.sendToTarget()
        return true
    }
    override fun onJsAlert(view: WebView, url: String, message: String, result: JsResult) = dialog(view, url, Prompts.Kind.ALERT, message, result)
    override fun onJsConfirm(view: WebView, url: String, message: String, result: JsResult) = dialog(view, url, Prompts.Kind.CONFIRM, message, result)
    override fun onJsPrompt(view: WebView, url: String, message: String, start: String?, result: JsPromptResult) = dialog(view, url, Prompts.Kind.PROMPT, message, result, start.orEmpty())
    override fun onJsBeforeUnload(view: WebView, url: String, message: String, result: JsResult) = dialog(view, url, Prompts.Kind.LEAVE, message, result)
    private fun dialog(view: WebView, url: String, kind: Prompts.Kind, text: String, result: JsResult, start: String = ""): Boolean {
        view as NazoWebView
        view.asked = !view.gone
        // All pages stand still meanwhile, so it must be one that can be seen.
        if (view.gone || tab !in Tabs.front) { result.cancel(); return true }
        Prompts.dialog(Prompts.Dialog(tab, hostOf(url).ifEmpty { hostOf(tab.url) }, kind, text, start) { answer ->
            if (answer == null) result.cancel() else if (result is JsPromptResult) result.confirm(answer) else result.confirm()
        })
        return true
    }

    // Pages print and close in one go; the wish to print must get here first.
    override fun onCloseWindow(window: WebView) { Tabs.main.postDelayed({ Tabs.close(tab, undo = false) }, 300) }

    override fun onShowCustomView(view: View, callback: CustomViewCallback) {
        if (tab.fullscreen != null) return callback.onCustomViewHidden()
        tab.fullscreenDone = callback
        tab.fullscreen = view
    }
    override fun onHideCustomView() { tab.fullscreen = null; tab.fullscreenDone = null }

    override fun onShowFileChooser(view: WebView, done: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean = Prompts.files(done, params)
    override fun onPermissionRequest(request: PermissionRequest) = Prompts.permission(request)
    override fun onGeolocationPermissionsShowPrompt(origin: String, callback: GeolocationPermissions.Callback) = Prompts.location(origin, callback)
    override fun getDefaultVideoPoster(): android.graphics.Bitmap = android.graphics.Bitmap.createBitmap(1, 1, android.graphics.Bitmap.Config.ALPHA_8)
}

/** Requests made by service workers belong to no tab we could name. */
fun watchServiceWorkers() = ServiceWorkerController.getInstance().setServiceWorkerClient(object : ServiceWorkerClient() {
    override fun shouldInterceptRequest(request: WebResourceRequest) = Blocker.intercept(null, request)
})
