package app.nazowser

import android.app.Application
import android.content.ComponentCallbacks2
import android.content.res.Configuration
import app.nazowser.core.Db
import app.nazowser.core.Net
import app.nazowser.core.Settings
import app.nazowser.download.Downloads
import app.nazowser.web.Blocker
import app.nazowser.web.Engine
import app.nazowser.web.Tabs

class App : Application(), ComponentCallbacks2 {
    override fun onCreate() {
        super.onCreate()
        it = this
        Settings.init(this)
        Engine.start(this)
        Db.init(this)
        Blocker.init(this)
        Downloads.init(this)
        Net.init(this) { Downloads.onNetwork(); Tabs.main.post { Tabs.reconnected() } }
        Tabs.init(this)
    }

    override fun onTrimMemory(level: Int) = Tabs.trim(level)
    @Deprecated("Deprecated in Java")
    override fun onLowMemory() = Tabs.trim(ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
    override fun onConfigurationChanged(newConfig: Configuration) = super.onConfigurationChanged(newConfig)

    companion object { lateinit var it: App private set }
}
