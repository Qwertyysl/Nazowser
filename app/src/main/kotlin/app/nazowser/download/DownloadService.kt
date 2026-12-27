package app.nazowser.download

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager
import android.text.format.Formatter
import android.util.Log
import androidx.core.app.ServiceCompat
import app.nazowser.App
import app.nazowser.MainActivity
import app.nazowser.R
import app.nazowser.core.tr
import app.nazowser.ui.finishedIn
import app.nazowser.ui.speed
import app.nazowser.web.Tabs

/** Keeps downloads going while the browser is off screen. */
class DownloadService : Service() {
    private lateinit var wake: PowerManager.WakeLock

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        instance = this
        wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "nazowser:download").apply { setReferenceCounted(false) }
        channels()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == PAUSE) Downloads.pause(Downloads.list.value.map { it.id })
        try {
            ServiceCompat.startForeground(this, ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } catch (e: IllegalStateException) {
            // Daily allowance used up: downloads go on while the app is open.
            Log.w("Nazowser", "download service refused", e)
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun update() {
        val l = Downloads.list.value
        if (l.none { it.busy }) {
            if (wake.isHeld) wake.release()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }
        if (l.any { it.state == State.RUNNING }) wake.acquire(10 * 60_000L) else if (wake.isHeld) wake.release()
        getSystemService(NotificationManager::class.java).notify(ID, notification())
    }

    private fun notification(): Notification {
        val busy = Downloads.list.value.filter { it.busy }
        val running = busy.filter { it.state == State.RUNNING }
        val more = running.sumOf { it.extra }
        val base = running.sumOf { it.speed } - more
        val speed = speed(base) + if (more > 0) " + ⚡ ${speed(more)}" else ""
        val b = Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_stat).setOnlyAlertOnce(true).setOngoing(true)
            .setContentIntent(open())
            .setContentTitle(if (busy.size == 1) busy[0].name else tr("${busy.size} downloads", "${busy.size} muat turun"))
            .setContentText(if (running.isEmpty() && busy.isNotEmpty()) tr("Waiting for the internet", "Menunggu sambungan internet") else speed)
        val total = running.sumOf { it.total }
        b.setProgress(1000, if (total > 0) (running.sumOf { it.done } * 1000 / total).toInt() else 0, total <= 0)
        b.addAction(
            Notification.Action.Builder(
                null, tr("Pause all", "Jeda semua"), PendingIntent.getService(this, 1, Intent(this, DownloadService::class.java).setAction(PAUSE), PendingIntent.FLAG_IMMUTABLE),
            ).build()
        )
        return b.build()
    }

    /** Android 15+ allows six hours a day in the background. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        Downloads.pause(Downloads.list.value.map { it.id })
        stopSelf()
    }

    override fun onDestroy() { instance = null; if (wake.isHeld) wake.release() }

    companion object {
        private const val CHANNEL = "downloads"
        private const val CHANNEL_DONE = "finished"
        private const val ID = 2
        private const val PAUSE = "pause"
        private var instance: DownloadService? = null

        private fun open() = PendingIntent.getActivity(
            App.it, 2, Intent(App.it, MainActivity::class.java).setAction(MainActivity.SHOW_DOWNLOADS), PendingIntent.FLAG_IMMUTABLE,
        )
        private fun channels() = App.it.getSystemService(NotificationManager::class.java).createNotificationChannels(listOf(
            NotificationChannel(CHANNEL, tr("Downloads", "Muat turun"), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) },
            NotificationChannel(CHANNEL_DONE, tr("Finished downloads", "Muat turun siap"), NotificationManager.IMPORTANCE_DEFAULT),
        ))

        fun start() {
            if (Tabs.visible) runCatching { App.it.startForegroundService(Intent(App.it, DownloadService::class.java)) }
        }
        fun refresh() { Tabs.main.post { instance?.update() } }

        fun finished(d: Download) {
            channels()
            App.it.getSystemService(NotificationManager::class.java).notify(
                1000 + d.id.toInt(),
                Notification.Builder(App.it, CHANNEL_DONE).setSmallIcon(R.drawable.ic_stat).setContentTitle(d.name)
                    .setContentText(listOfNotNull(finishedIn(d), Formatter.formatFileSize(App.it, d.total)).joinToString(" · ")).setAutoCancel(true).setContentIntent(open())
                    .apply { if (Downloads.canOpen(d)) addAction(Notification.Action.Builder(null, tr("Open", "Buka"), Downloads.openLater(d)).build()) }.build(),
            )
        }
    }
}
