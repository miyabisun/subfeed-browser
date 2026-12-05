package dev.miyabisun.subfeedbrowser

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.IBinder

/**
 * Foreground service that keeps audio playback alive while the screen is off or another app is
 * in front, and exposes standard Android media controls in the notification shade and lock screen.
 */
class MediaPlaybackService : Service() {
    private lateinit var mediaSession: MediaSession

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        ensureChannel()
        mediaSession =
            MediaSession(this, "subfeed-browser").apply {
                setCallback(
                    object : MediaSession.Callback() {
                        override fun onPlay() {
                            Browser.of(this@MediaPlaybackService).playMedia()
                        }

                        override fun onPause() {
                            Browser.of(this@MediaPlaybackService).pauseMedia()
                        }

                        override fun onStop() {
                            Browser.of(this@MediaPlaybackService).stopMedia()
                        }
                    },
                )
                isActive = true
            }
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        val browser = Browser.of(this)
        when (intent?.action) {
            ACTION_PLAY -> {
                browser.playMedia()
                return START_NOT_STICKY
            }

            ACTION_PAUSE -> {
                browser.pauseMedia()
                return START_NOT_STICKY
            }

            ACTION_TOGGLE -> {
                browser.toggleMedia()
                return START_NOT_STICKY
            }

            ACTION_STOP -> {
                browser.stopMedia()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
        }
        val title =
            playbackNotificationTitle(
                intent?.getStringExtra(EXTRA_TITLE) ?: browser.mediaTitle,
                getString(R.string.app_name),
            )
        val artist = intent?.getStringExtra(EXTRA_ARTIST) ?: browser.mediaArtist.orEmpty()
        val playing = intent?.getBooleanExtra(EXTRA_PLAYING, browser.mediaPlaying) ?: browser.mediaPlaying
        updateSession(title, artist, playing)
        startForeground(
            NOTIFICATION_ID,
            buildNotification(title, artist, playing),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
        )
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        isRunning = false
        mediaSession.isActive = false
        mediaSession.release()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun ensureChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel =
            NotificationChannel(
                CHANNEL_ID,
                getString(R.string.playback_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = getString(R.string.playback_channel_description)
                setShowBadge(false)
            }
        manager.createNotificationChannel(channel)
    }

    private fun updateSession(
        title: String,
        artist: String,
        playing: Boolean,
    ) {
        val actions =
            PlaybackState.ACTION_PLAY or
                PlaybackState.ACTION_PAUSE or
                PlaybackState.ACTION_PLAY_PAUSE or
                PlaybackState.ACTION_STOP
        val state = if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED
        mediaSession.setPlaybackState(
            PlaybackState
                .Builder()
                .setActions(actions)
                .setState(state, PlaybackState.PLAYBACK_POSITION_UNKNOWN, if (playing) 1f else 0f)
                .build(),
        )
        mediaSession.setMetadata(
            MediaMetadata
                .Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, artist)
                .build(),
        )
    }

    private fun buildNotification(
        title: String,
        artist: String,
        playing: Boolean,
    ): Notification {
        val openApp =
            PendingIntent.getActivity(
                this,
                0,
                Intent(this, MainActivity::class.java).addFlags(
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP,
                ),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        val toggleAction =
            if (playing) {
                Notification.Action
                    .Builder(
                        Icon.createWithResource(this, R.drawable.ic_media_pause),
                        getString(R.string.media_pause),
                        actionPendingIntent(ACTION_PAUSE, 1),
                    ).build()
            } else {
                Notification.Action
                    .Builder(
                        Icon.createWithResource(this, R.drawable.ic_media_play),
                        getString(R.string.media_play),
                        actionPendingIntent(ACTION_PLAY, 2),
                    ).build()
            }
        val stopAction =
            Notification.Action
                .Builder(
                    Icon.createWithResource(this, R.drawable.ic_media_stop),
                    getString(R.string.media_stop),
                    actionPendingIntent(ACTION_STOP, 3),
                ).build()
        return Notification
            .Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_media_play)
            .setContentTitle(title)
            .setContentText(artist.takeIf(String::isNotBlank))
            .setContentIntent(openApp)
            .setOngoing(playing)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .addAction(toggleAction)
            .addAction(stopAction)
            .setStyle(
                Notification
                    .MediaStyle()
                    .setMediaSession(mediaSession.sessionToken)
                    .setShowActionsInCompactView(0, 1),
            ).build()
    }

    private fun actionPendingIntent(
        action: String,
        requestCode: Int,
    ): PendingIntent =
        PendingIntent.getService(
            this,
            requestCode,
            Intent(this, MediaPlaybackService::class.java).setAction(action),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    companion object {
        const val CHANNEL_ID = "playback"
        const val NOTIFICATION_ID = 1001
        const val ACTION_SYNC = "dev.miyabisun.subfeedbrowser.action.SYNC"
        const val ACTION_PLAY = "dev.miyabisun.subfeedbrowser.action.PLAY"
        const val ACTION_PAUSE = "dev.miyabisun.subfeedbrowser.action.PAUSE"
        const val ACTION_TOGGLE = "dev.miyabisun.subfeedbrowser.action.TOGGLE"
        const val ACTION_STOP = "dev.miyabisun.subfeedbrowser.action.STOP"
        private const val EXTRA_TITLE = "title"
        private const val EXTRA_ARTIST = "artist"
        private const val EXTRA_PLAYING = "playing"

        @Volatile
        internal var isRunning = false
            private set

        fun sync(
            context: Context,
            title: String?,
            artist: String?,
            playing: Boolean,
        ) {
            if (!playing && !isRunning) return
            val intent =
                Intent(context, MediaPlaybackService::class.java).apply {
                    action = ACTION_SYNC
                    putExtra(EXTRA_TITLE, title)
                    putExtra(EXTRA_ARTIST, artist)
                    putExtra(EXTRA_PLAYING, playing)
                }
            runCatching {
                if (isRunning) {
                    context.startService(intent)
                } else {
                    context.startForegroundService(intent)
                }
            }
        }

        fun stop(context: Context) {
            if (!isRunning) return
            context.stopService(Intent(context, MediaPlaybackService::class.java))
        }
    }
}
