package app.nazowser

import android.Manifest
import android.app.SearchManager
import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Build
import android.os.Bundle
import android.util.Patterns
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.webkit.WebChromeClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import app.nazowser.core.Settings
import app.nazowser.core.Updates
import app.nazowser.download.Downloads
import app.nazowser.media.PlaybackService
import app.nazowser.ui.AskDialog
import app.nazowser.ui.Browser
import app.nazowser.ui.CalcState
import app.nazowser.ui.NazoTheme
import app.nazowser.ui.Screen
import app.nazowser.ui.toUrl
import app.nazowser.ui.typing
import app.nazowser.web.Backstage
import app.nazowser.web.Prompts
import app.nazowser.web.Tabs

class MainActivity : ComponentActivity() {
    private var screen by mutableStateOf(Screen.PAGE)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        // The bars go on behind the phone's buttons, in a colour these can be seen on.
        if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        super.onCreate(savedInstanceState)
        Tabs.attach(this)
        val fresh = Tabs.fresh
        Tabs.fresh = false
        if (savedInstanceState == null) handle(intent)
        // A link or a notification says itself what to show.
        if (if (savedInstanceState == null) intent.action == Intent.ACTION_MAIN else fresh) Tabs.start()
        setContent {
            val p by Settings.flow.collectAsState()
            // Neither for our own fields, as those where a password is changed.
            LaunchedEffect(p.logins) { window.decorView.importantForAutofill = if (p.logins) View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS else View.IMPORTANT_FOR_AUTOFILL_AUTO }
            NazoTheme(p) {
                Browser(p, screen) { screen = it }
                Requests()
                Fullscreen(Tabs.current.fullscreen != null)
            }
        }
        Backstage.open(this)
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); handle(intent) }

    private fun handle(i: Intent) {
        when (i.action) {
            Intent.ACTION_VIEW -> i.dataString?.takeIf { it.startsWith("http://") || it.startsWith("https://") }?.let { show(it) }
            Intent.ACTION_WEB_SEARCH -> i.getStringExtra(SearchManager.QUERY)?.let { show(toUrl(it)) }
            Intent.ACTION_SEND -> i.getStringExtra(Intent.EXTRA_TEXT)?.let { t ->
                val m = Patterns.WEB_URL.matcher(t)
                show(if (m.find()) toUrl(m.group()) else toUrl(t))
            }
            SHOW_DOWNLOADS -> screen = Screen.DOWNLOADS
            SHOW_PLAYING -> { PlaybackService.tab?.let(Tabs::select); screen = Screen.PAGE }
        }
    }
    private fun show(url: String) { Tabs.open(url); screen = Screen.PAGE }

    /**
     * Scanners type like a keyboard. After a tap on our own buttons the page may
     * not have the focus, and the start of a code would be lost.
     */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val tab = Tabs.current
        if (event.action == KeyEvent.ACTION_DOWN && (event.isPrintingKey || event.keyCode == KeyEvent.KEYCODE_ENTER) && screen == Screen.PAGE && !tab.home && !typing)
            tab.view?.run { if (!hasFocus()) requestFocus() }
        return super.dispatchKeyEvent(event)
    }

    /** Seen here, the touch still goes on to the page: a field takes the focus at the first tap. */
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) CalcState.touched(event.x, event.y)
        return super.dispatchTouchEvent(event)
    }

    override fun onStart() { super.onStart(); Tabs.shown(); Updates.daily() }
    override fun onStop() { super.onStop(); if (!isChangingConfigurations) Tabs.hidden() }
    override fun onDestroy() { super.onDestroy(); Tabs.detach(this); Backstage.close(this) }

    /** Things only an activity can ask the system for. */
    @Composable
    private fun Requests() {
        val files by Prompts.files.collectAsState()
        val pick = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
            Prompts.files.value?.done?.invoke(WebChromeClient.FileChooserParams.parseResult(r.resultCode, r.data) ?: r.data?.clipData?.let { c -> Array(c.itemCount) { c.getItemAt(it).uri } })
        }
        LaunchedEffect(files) { files?.let { f -> runCatching { pick.launch(f.intent) }.onFailure { f.done(null) } } }

        val ask by Prompts.ask.collectAsState()
        val permit = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
            val a = Prompts.ask.value
            Prompts.ask.value = null
            a?.answer?.invoke(r.values.any { it })
        }
        ask?.let { a ->
            AskDialog(a.text, a.title, a.yes, a.no) { yes ->
                if (yes && a.android.any { !Prompts.granted(it) }) permit.launch(a.android.toTypedArray())
                else { Prompts.ask.value = null; a.answer(yes) }
            }
        }

        // Ask about notifications when there is first something to show.
        val downloads by Downloads.list.collectAsState()
        val update by Updates.now.collectAsState()
        val needed = Tabs.playing != null || downloads.any { it.busy } || update.state == Updates.State.LOADING
        val notify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
        LaunchedEffect(needed) {
            if (needed && Build.VERSION.SDK_INT >= 33 && !Prompts.granted(Manifest.permission.POST_NOTIFICATIONS) && Settings.mark("askedNotify") == 0L) {
                Settings.mark("askedNotify", 1)
                notify.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    @Composable
    private fun Fullscreen(on: Boolean) = LaunchedEffect(on) {
        val bars = WindowCompat.getInsetsController(window, window.decorView)
        bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (on) bars.hide(WindowInsetsCompat.Type.systemBars()) else bars.show(WindowInsetsCompat.Type.systemBars())
        val wide = (Tabs.current.media)?.video == true
        requestedOrientation = if (on && wide) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    }

    companion object {
        const val SHOW_PLAYING = "app.nazowser.PLAYING"
        const val SHOW_DOWNLOADS = "app.nazowser.DOWNLOADS"
    }
}
