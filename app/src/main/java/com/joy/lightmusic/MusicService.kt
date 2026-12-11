package com.joy.lightmusic

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.os.Binder
import android.os.Build
import android.os.IBinder

class MusicService : Service() {

    companion object {
        const val ACTION_PLAY_PAUSE = "com.joy.lightmusic.PLAY_PAUSE"
        const val ACTION_NEXT = "com.joy.lightmusic.NEXT"
        const val ACTION_PREV = "com.joy.lightmusic.PREV"
        const val ACTION_STOP = "com.joy.lightmusic.STOP"
        private const val CHANNEL_ID = "light_music_channel"
        private const val NOTIF_ID = 2026
    }

    inner class LocalBinder : Binder() {
        fun getService(): MusicService = this@MusicService
    }

    private val binder = LocalBinder()
    private var player: MediaPlayer? = null

    var playlist: List<Song> = emptyList()
    var currentIndex: Int = -1
    var isShuffle: Boolean = false
    var repeatMode: Int = 0 // 0 = off, 1 = all, 2 = one
    var playbackSpeed: Float = 1.0f

    var onStateChanged: (() -> Unit)? = null

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PLAY_PAUSE -> togglePlayPause()
            ACTION_NEXT -> playNext(fromUser = true)
            ACTION_PREV -> playPrevious()
            ACTION_STOP -> {
                stopPlayback()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    fun currentSong(): Song? =
        if (currentIndex in playlist.indices) playlist[currentIndex] else null

    fun isPlaying(): Boolean = try {
        player?.isPlaying == true
    } catch (_: Exception) {
        false
    }

    fun currentPositionMs(): Int = try {
        player?.currentPosition ?: 0
    } catch (_: Exception) {
        0
    }

    fun durationMs(): Int = try {
        player?.duration ?: 0
    } catch (_: Exception) {
        0
    }

    fun seekTo(ms: Int) {
        try {
            player?.seekTo(ms)
        } catch (_: Exception) {
        }
    }

    fun setSpeed(speed: Float) {
        playbackSpeed = speed
        try {
            player?.let {
                if (it.isPlaying) {
                    it.playbackParams = PlaybackParams().setSpeed(speed)
                }
            }
        } catch (_: Exception) {
        }
    }

    fun playSong(index: Int) {
        if (index !in playlist.indices) return
        currentIndex = index
        val song = playlist[index]

        try {
            player?.release()
            player = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .build()
                )
                setDataSource(applicationContext, song.uri)
                prepare()
                if (playbackSpeed != 1.0f) {
                    try {
                        playbackParams = PlaybackParams().setSpeed(playbackSpeed)
                    } catch (_: Exception) {
                    }
                }
                setOnCompletionListener {
                    playNext(fromUser = false)
                }
                start()
            }
            showNotification(song)
            onStateChanged?.invoke()
        } catch (_: Exception) {
        }
    }

    fun togglePlayPause() {
        val p = player ?: return
        try {
            if (p.isPlaying) {
                p.pause()
            } else {
                p.start()
                if (playbackSpeed != 1.0f) {
                    try {
                        p.playbackParams = PlaybackParams().setSpeed(playbackSpeed)
                    } catch (_: Exception) {
                    }
                }
            }
            currentSong()?.let { showNotification(it) }
            onStateChanged?.invoke()
        } catch (_: Exception) {
        }
    }

    fun playNext(fromUser: Boolean) {
        if (playlist.isEmpty()) return
        if (!fromUser && repeatMode == 2 && currentIndex in playlist.indices) {
            playSong(currentIndex)
            return
        }
        val nextIdx = if (isShuffle && playlist.size > 1) {
            var r = (playlist.indices).random()
            while (r == currentIndex) r = (playlist.indices).random()
            r
        } else {
            val candidate = currentIndex + 1
            if (candidate < playlist.size) candidate
            else if (repeatMode == 1 || fromUser) 0
            else {
                onStateChanged?.invoke()
                return
            }
        }
        playSong(nextIdx)
    }

    fun playPrevious() {
        if (playlist.isEmpty()) return
        if (currentPositionMs() > 3000) {
            seekTo(0)
            return
        }
        val prevIdx = if (currentIndex - 1 >= 0) currentIndex - 1 else playlist.lastIndex
        playSong(prevIdx)
    }

    private fun stopPlayback() {
        try {
            player?.stop()
            player?.release()
        } catch (_: Exception) {
        }
        player = null
        onStateChanged?.invoke()
    }

    private fun showNotification(song: Song) {
        val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val ch = NotificationChannel(
            CHANNEL_ID,
            "Light Music Player",
            NotificationManager.IMPORTANCE_LOW
        )
        mgr.createNotificationChannel(ch)

        val openIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val prevIntent = PendingIntent.getService(
            this, 1,
            Intent(this, MusicService::class.java).setAction(ACTION_PREV),
            PendingIntent.FLAG_IMMUTABLE
        )
        val playIntent = PendingIntent.getService(
            this, 2,
            Intent(this, MusicService::class.java).setAction(ACTION_PLAY_PAUSE),
            PendingIntent.FLAG_IMMUTABLE
        )
        val nextIntent = PendingIntent.getService(
            this, 3,
            Intent(this, MusicService::class.java).setAction(ACTION_NEXT),
            PendingIntent.FLAG_IMMUTABLE
        )

        val playLabel = if (isPlaying()) "Pause" else "Play"
        val notif = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle(song.title)
            .setContentText(song.artist)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentIntent(openIntent)
            .addAction(Notification.Action.Builder(null, "Prev", prevIntent).build())
            .addAction(Notification.Action.Builder(null, playLabel, playIntent).build())
            .addAction(Notification.Action.Builder(null, "Next", nextIntent).build())
            .setOngoing(isPlaying())
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }

    override fun onDestroy() {
        stopPlayback()
        super.onDestroy()
    }
}
