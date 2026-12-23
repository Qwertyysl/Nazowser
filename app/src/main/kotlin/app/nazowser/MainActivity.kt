package app.nazowser

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import app.nazowser.web.Tabs

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Tabs.attach(this)
        intent.dataString?.let { Tabs.open(it) }
        setContent { val v = Tabs.current.view; if (v != null) key(v) { AndroidView({ (v.parent as? android.view.ViewGroup)?.removeView(v); v }, Modifier.fillMaxSize()) } }
    }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); intent.dataString?.let { Tabs.open(it) } }
    override fun onStart() { super.onStart(); Tabs.shown() }
    override fun onStop() { super.onStop(); Tabs.hidden() }
    override fun onDestroy() { super.onDestroy(); Tabs.detach(this) }
    companion object { const val SHOW_PLAYING = "playing"; const val SHOW_DOWNLOADS = "downloads" }
}
