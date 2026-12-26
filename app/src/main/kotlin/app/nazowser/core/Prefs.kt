package app.nazowser.core

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

enum class Saver(val imageWidth: Int, val videoHeight: Int) { OFF(0, 0), BALANCED(1080, 720), MAX(480, 480) }
enum class Theme { SYSTEM, LIGHT, DARK, BLACK }
/** What the bars are painted with: the theme colour softened, the theme colour itself, or the page's own. */
enum class Bars { SOFT, FULL, PAGE }
enum class TabStrip { TOP, BOTTOM, HIDDEN }
/** How a loading page shows in its address. */
enum class Loading { FADE, SHINE, FRAME, AURORA, LINE }
/** What shows when the app is started again. */
enum class Start { CONTINUE, PAGE, HOME }
enum class DialSize(val dp: Int) { MEDIUM(64), LARGE(80), HUGE(104) }
enum class Search(val label: String, val url: String) {
    GOOGLE("Google", "https://www.google.com/search?q="),
    DUCKDUCKGO("DuckDuckGo", "https://duckduckgo.com/?q="),
    BING("Bing", "https://www.bing.com/search?q="),
    BRAVE("Brave", "https://search.brave.com/search?q="),
    STARTPAGE("Startpage", "https://www.startpage.com/sp/search?query="),
}

data class Prefs(
    val blocking: Boolean = true,
    /** Hosts where blocking is off. */
    val allowed: Set<String> = emptySet(),
    val disabledLists: Set<String> = emptySet(),
    val blockedTotal: Long = 0,
    val skipCategories: Set<String> = setOf("sponsor", "selfpromo", "intro", "interaction"),
    val background: Boolean = true,
    val hardwareVideo: Boolean = true,
    val saver: Saver = Saver.BALANCED,
    /** The user agreed that addresses of pictures go to the compression service. */
    val compress: Boolean = false,
    /** Hosts whose pictures are left as they are. */
    val heavy: Set<String> = emptySet(),
    /** Sites where a password was typed: their pictures may be private, so the service never hears of them. */
    val signedIn: Set<String> = emptySet(),
    /** Those of them the user wants compressed all the same. */
    val trusted: Set<String> = emptySet(),
    /** Sites that answer an app differently from a browser: origin, space, the words they gave the app. */
    val unnamed: Set<String> = emptySet(),
    val dns: String = "",
    /** User-defined servers, as JSON in the format of `assets/dns.json`. */
    val customDns: Set<String> = emptySet(),
    val connections: Int = 16,
    val askDownload: Boolean = true,
    val wifiOnly: Boolean = false,
    val search: Search = Search.GOOGLE,
    val theme: Theme = Theme.SYSTEM,
    val bars: Bars = Bars.SOFT,
    val dynamicColor: Boolean = true,
    val accent: Int = 0,
    val darkPages: Boolean = false,
    val barAtBottom: Boolean = false,
    val tabStrip: TabStrip = TabStrip.HIDDEN,
    val dialSize: DialSize = DialSize.LARGE,
    val loading: Loading = Loading.FADE,
    val start: Start = Start.CONTINUE,
    val startPage: String = "",
    /** Number pad for number fields that do not say they are. */
    val smartKeyboard: Boolean = true,
    /** Learn what is typed again and again in a field, and offer it there. */
    val usual: Boolean = true,
    /** Keep passwords in this app, and the phone's autofill out of it. */
    val logins: Boolean = true,
    /** A tap on a saved password signs in, not only fills in. */
    val enterLogins: Boolean = true,
    /** Pull a page down to load it again. */
    val pull: Boolean = true,
    /** Look for a new version once a day. */
    val updates: Boolean = true,
    /** Hosts that may open windows by themselves. */
    val popups: Set<String> = emptySet(),
    val language: Language = Language.ENGLISH,
    /** The calculator's handle at the edge. */
    val calculator: Boolean = true,
)

/** Observable settings. Each field is stored under its own key. */
object Settings {
    private lateinit var store: SharedPreferences
    private val state = MutableStateFlow(Prefs())
    val flow: StateFlow<Prefs> get() = state
    val now: Prefs get() = state.value

    fun init(context: Context) {
        store = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
        val d = Prefs()
        state.value = Prefs(
            blocking = store.getBoolean("blocking", d.blocking),
            allowed = strings("allowed", d.allowed),
            disabledLists = strings("disabledLists", d.disabledLists),
            blockedTotal = store.getLong("blockedTotal", 0),
            skipCategories = strings("skipCategories", d.skipCategories),
            background = store.getBoolean("background", d.background),
            hardwareVideo = store.getBoolean("hardwareVideo", d.hardwareVideo),
            saver = enum("saver", d.saver),
            dns = store.getString("dns", d.dns)!!,
            customDns = strings("customDns", d.customDns),
            connections = store.getInt("connections", d.connections),
            askDownload = store.getBoolean("askDownload", d.askDownload),
            wifiOnly = store.getBoolean("wifiOnly", d.wifiOnly),
            search = enum("search", d.search),
            theme = enum("theme", d.theme),
            bars = enum("bars", d.bars),
            dynamicColor = store.getBoolean("dynamicColor", d.dynamicColor),
            accent = store.getInt("accent", d.accent),
            darkPages = store.getBoolean("darkPages", d.darkPages),
            barAtBottom = store.getBoolean("barAtBottom", d.barAtBottom),
            tabStrip = enum("tabStrip", d.tabStrip),
            dialSize = enum("dialSize", d.dialSize),
            loading = enum("loading", d.loading),
            // Before there was a choice, this could only be turned off.
            start = enum("start", if (store.getBoolean("restoreTabs", true)) d.start else Start.HOME),
            startPage = store.getString("startPage", null).orEmpty(),
            smartKeyboard = store.getBoolean("smartKeyboard", d.smartKeyboard),
            usual = store.getBoolean("usual", d.usual),
            logins = store.getBoolean("logins", d.logins),
            enterLogins = store.getBoolean("enterLogins", d.enterLogins),
            pull = store.getBoolean("pull", d.pull),
            updates = store.getBoolean("updates", d.updates),
            popups = strings("popups", d.popups),
            compress = store.getBoolean("compress", d.compress),
            heavy = strings("heavy", d.heavy),
            signedIn = strings("signedIn", d.signedIn),
            trusted = strings("trusted", d.trusted),
            unnamed = strings("unnamed", d.unnamed),
            language = enum("language", d.language),
            calculator = store.getBoolean("calculator", d.calculator),
        )
        app.nazowser.core.language = now.language
    }

    @Synchronized
    fun update(change: Prefs.() -> Prefs) {
        val p = state.value.change()
        state.value = p
        app.nazowser.core.language = p.language
        store.edit {
            putBoolean("blocking", p.blocking)
            putStringSet("allowed", p.allowed)
            putStringSet("disabledLists", p.disabledLists)
            putLong("blockedTotal", p.blockedTotal)
            putStringSet("skipCategories", p.skipCategories)
            putBoolean("background", p.background)
            putBoolean("hardwareVideo", p.hardwareVideo)
            putString("saver", p.saver.name)
            putString("dns", p.dns)
            putStringSet("customDns", p.customDns)
            putInt("connections", p.connections)
            putBoolean("askDownload", p.askDownload)
            putBoolean("wifiOnly", p.wifiOnly)
            putString("search", p.search.name)
            putString("theme", p.theme.name)
            putString("bars", p.bars.name)
            putBoolean("dynamicColor", p.dynamicColor)
            putInt("accent", p.accent)
            putBoolean("darkPages", p.darkPages)
            putBoolean("barAtBottom", p.barAtBottom)
            putString("tabStrip", p.tabStrip.name)
            putString("dialSize", p.dialSize.name)
            putString("loading", p.loading.name)
            putString("start", p.start.name)
            putString("startPage", p.startPage)
            putBoolean("smartKeyboard", p.smartKeyboard)
            putBoolean("usual", p.usual)
            putBoolean("logins", p.logins)
            putBoolean("enterLogins", p.enterLogins)
            putBoolean("pull", p.pull)
            putBoolean("updates", p.updates)
            putStringSet("popups", p.popups)
            putBoolean("compress", p.compress)
            putStringSet("heavy", p.heavy)
            putStringSet("signedIn", p.signedIn)
            putStringSet("trusted", p.trusted)
            putStringSet("unnamed", p.unnamed)
            putString("language", p.language.name)
            putBoolean("calculator", p.calculator)
        }
    }

    /** Bookkeeping that no screen shows. */
    fun mark(key: String) = store.getLong("mark.$key", 0)
    fun mark(key: String, value: Long) = store.edit { putLong("mark.$key", value) }

    private fun strings(key: String, default: Set<String>) = store.getStringSet(key, null)?.toSet() ?: default
    private inline fun <reified T : Enum<T>> enum(key: String, default: T) =
        store.getString(key, null)?.let { n -> enumValues<T>().find { it.name == n } } ?: default
}
