package app.nazowser.media

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.Icon
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import app.nazowser.App
import app.nazowser.MainActivity
import app.nazowser.R
import app.nazowser.core.Native
import app.nazowser.core.Settings
import app.nazowser.core.tr
import app.nazowser.web.Media
import app.nazowser.web.Tab
import app.nazowser.web.Tabs
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Keeps the process alive while a page plays, and gives the system the media
 * controls for the notification, lock screen and headphones.
 */
class PlaybackService : Service() {
    private lateinit var session: MediaSession
    private lateinit var wake: PowerManager.WakeLock
    private lateinit var wifi: WifiManager.WifiLock
    private val main = Handler(Looper.getMainLooper())
    private var foreground = false
    private var artUrl = ""
    private var art: Bitmap? = null
    private val giveUp = Runnable { finish() }
    private val unplugged = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) { tab?.control("pause") }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        instance = this
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, tr("Background play", "Main di latar"), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) }
        )
        wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "nazowser:playback").apply { setReferenceCounted(false) }
        @Suppress("DEPRECATION")
        wifi = getSystemService(WifiManager::class.java).createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "nazowser:playback").apply { setReferenceCounted(false) }
        session = MediaSession(this, "Nazowser").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() { tab?.control("play") }
                override fun onPause() { tab?.control("pause") }
                override fun onStop() { tab?.control("pause"); finish() }
                override fun onSeekTo(pos: Long) { tab?.control("seek", ",\"to\":$pos") }
                override fun onFastForward() { tab?.control("skip", ",\"by\":10000") }
                override fun onRewind() { tab?.control("skip", ",\"by\":-10000") }
                override fun onSkipToNext() = onFastForward()
                override fun onSkipToPrevious() = onRewind()
            })
            isActive = true
        }
        ContextCompat.registerReceiver(this, unplugged, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            PLAY -> tab?.control("play")
            PAUSE -> tab?.control("pause")
            STOP -> { tab?.control("pause"); finish(); return START_NOT_STICKY }
        }
        val m = tab?.media
        // Started services must show their notification even if the page has
        // stopped in the meantime.
        show(m ?: Media(false, "Nazowser", "", "", 0, 0, 1f, false, 0))
        if (m == null) finish()
        return START_NOT_STICKY
    }

    private fun show(m: Media) {
        val position = if (m.duration > 0) m.position else PlaybackState.PLAYBACK_POSITION_UNKNOWN
        session.setPlaybackState(
            PlaybackState.Builder()
                .setState(if (m.playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, position, m.rate, m.at)
                .setActions(
                    PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_STOP or
                        PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS or
                        if (m.duration > 0) PlaybackState.ACTION_SEEK_TO else 0
                ).build()
        )
        loadArt(m.art)
        session.setMetadata(
            MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, m.title).putString(MediaMetadata.METADATA_KEY_ARTIST, m.artist)
                .putLong(MediaMetadata.METADATA_KEY_DURATION, m.duration.takeIf { it > 0 } ?: -1)
                .putBitmap(MediaMetadata.METADATA_KEY_ART, art).build()
        )
        val n = notification(m)
        try {
            ServiceCompat.startForeground(this, ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            foreground = true
        } catch (e: IllegalStateException) {
            // Resumed from the background without permission to do so.
            Log.w("Nazowser", "playback not allowed in the background", e)
        }
        main.removeCallbacks(giveUp)
        if (m.playing) {
            wake.acquire(6 * 3_600_000L)
            wifi.acquire()
        } else {
            release()
            main.postDelayed(giveUp, 5 * 60_000)
        }
    }

    private fun notification(m: Media): Notification {
        fun action(icon: Int, label: String, what: String) = Notification.Action.Builder(
            Icon.createWithResource(this, icon), label,
            PendingIntent.getService(this, what.hashCode(), Intent(this, PlaybackService::class.java).setAction(what), PendingIntent.FLAG_IMMUTABLE),
        ).build()
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat).setContentTitle(m.title).setContentText(m.artist).setLargeIcon(art)
            .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).setAction(MainActivity.SHOW_PLAYING), PendingIntent.FLAG_IMMUTABLE))
            .setVisibility(Notification.VISIBILITY_PUBLIC).setOnlyAlertOnce(true).setOngoing(m.playing)
            .addAction(if (m.playing) action(R.drawable.ic_pause, tr("Pause", "Jeda"), PAUSE) else action(R.drawable.ic_play, tr("Play", "Main"), PLAY))
            .addAction(action(R.drawable.ic_close, tr("Stop", "Henti"), STOP))
            .setStyle(Notification.MediaStyle().setMediaSession(session.sessionToken).setShowActionsInCompactView(0, 1))
            .build()
    }

    private fun loadArt(url: String) {
        if (url == artUrl) return
        artUrl = url
        art = null
        if (url.isEmpty()) return
        val cache = File(cacheDir, "images").path
        Tabs.work({
            Native.fetchImage(url, "", "[]", cache)?.let { b ->
                val head = 4 + ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).int
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(b, head, b.size - head, o)
                BitmapFactory.decodeByteArray(b, head, b.size - head, BitmapFactory.Options().apply { inSampleSize = (o.outWidth / 512).coerceAtLeast(1) })
            }
        }) { bitmap ->
            if (bitmap != null && url == artUrl && instance == this) { art = bitmap; tab?.media?.let(::show) }
        }
    }

    private fun release() { if (wake.isHeld) wake.release(); if (wifi.isHeld) wifi.release() }

    private fun finish() {
        release()
        main.removeCallbacks(giveUp)
        stopForeground(STOP_FOREGROUND_REMOVE)
        foreground = false
        stopSelf()
    }

    /** Swiped out of recents. Playing goes on; anything else ends here. */
    override fun onTaskRemoved(rootIntent: Intent?) { if (Tabs.playing == null || !Settings.now.background) finish() }

    override fun onDestroy() {
        instance = null
        release()
        main.removeCallbacksAndMessages(null)
        unregisterReceiver(unplugged)
        session.release()
    }

    companion object {
        private const val CHANNEL = "playback"
        private const val ID = 1
        private const val PLAY = "play"
        private const val PAUSE = "pause"
        private const val STOP = "stop"
        private var instance: PlaybackService? = null
        private var last: Tab? = null

        /** The tab the controls act on: the playing one, or the one that was. */
        val tab: Tab? get() {
            Tabs.playing?.let { last = it }
            return last?.takeIf { it.media != null && it in Tabs.list }
        }

        /** Brings the service in line with what the tabs are doing. */
        fun sync() {
            val t = tab
            val running = instance
            if (t == null || !Settings.now.background) { running?.finish(); return }
            val m = t.media ?: return
            if (running != null) running.show(m)
            // Must start while on screen: Android forbids it later.
            else if (m.playing && Tabs.visible) ContextCompat.startForegroundService(App.it, Intent(App.it, PlaybackService::class.java))
        }
    }
}
