package com.dialplayer.app.playback

import android.app.*
import android.content.*
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.audiofx.Equalizer
import android.os.*
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.media.session.MediaButtonReceiver
import com.dialplayer.app.MainActivity
import com.dialplayer.app.library.Song
import androidx.media.app.NotificationCompat as MediaNotification

class MusicService : Service() {
    inner class LocalBinder : Binder() { val service get() = this@MusicService }

    private val player = MediaPlayer()
    private lateinit var session: MediaSessionCompat
    private lateinit var audio: AudioManager
    var queue: List<Song> = emptyList()
        private set
    var index = 0
        private set
    var playing = false // intención de reproducir
        private set
    val current get() = queue.getOrNull(index)
    val position get() = if (prepared) player.currentPosition else 0
    val duration get() = if (prepared) player.duration else 0
    var onChange: (() -> Unit)? = null
    private var prepared = false
    private var resumeOnFocus = false
    private var art: Bitmap? = null
    private var original: List<Song> = emptyList()
    private val handler = Handler(Looper.getMainLooper())
    private var equalizer: Equalizer? = null
    private var preset = -1
    val presetName get() = equalizer?.takeIf { preset >= 0 }?.getPresetName(preset.toShort()) ?: "No"
    var repeatMode = 0 // 0 no, 1 una, 2 todas
    var shuffle = false
        set(value) {
            field = value
            val song = current ?: return
            queue = if (value) listOf(song) + original.minusElement(song).shuffled() else original
            index = queue.indexOf(song)
        }
    private val sleepTask = Runnable { sleepMinutes = 0; pause() }
    var sleepMinutes = 0
        set(value) {
            field = value
            handler.removeCallbacks(sleepTask)
            if (value > 0) handler.postDelayed(sleepTask, value * 60_000L)
        }

    private val focus = AudioManager.OnAudioFocusChangeListener {
        when (it) {
            AudioManager.AUDIOFOCUS_LOSS -> pause()
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK ->
                if (playing) { pause(); resumeOnFocus = true }
            AudioManager.AUDIOFOCUS_GAIN -> if (resumeOnFocus) resume()
        }
    }

    // Auriculares desconectados: pausa
    private val noisy = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = pause()
    }

    override fun onCreate() {
        super.onCreate()
        audio = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        player.setWakeMode(applicationContext, PowerManager.PARTIAL_WAKE_LOCK)
        player.setOnPreparedListener { prepared = true; if (playing) resume() else publish() }
        player.setOnCompletionListener {
            if (repeatMode == 1 && prepared) { player.seekTo(0); player.start() } else next()
        }
        // false hace que se llame a onCompletion y salte a la siguiente
        player.setOnErrorListener { _, _, _ -> prepared = false; false }
        session = MediaSessionCompat(this, "Dial")
        session.setFlags(MediaSessionCompat.FLAG_HANDLES_MEDIA_BUTTONS or
            MediaSessionCompat.FLAG_HANDLES_TRANSPORT_CONTROLS)
        session.setCallback(object : MediaSessionCompat.Callback() {
            override fun onPlay() = resume()
            override fun onPause() = pause()
            override fun onStop() = pause()
            override fun onSkipToNext() = next()
            override fun onSkipToPrevious() = previous()
            override fun onSeekTo(pos: Long) = seek(pos.toInt())
        })
        session.isActive = true
        if (Build.VERSION.SDK_INT >= 26) getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, "Reproducción",
                NotificationManager.IMPORTANCE_LOW))
        registerReceiver(noisy, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == Intent.ACTION_MEDIA_BUTTON) {
            startForeground(ID, notification())
            MediaButtonReceiver.handleIntent(session, intent)
            if (!playing) stopForeground(current == null)
        }
        return START_NOT_STICKY
    }

    fun play(songs: List<Song>, start: Int) {
        original = songs
        queue = if (!shuffle) songs
            else listOf(songs[start]) + songs.filterIndexed { i, _ -> i != start }.shuffled()
        index = if (shuffle) 0 else start
        playing = true
        load()
    }

    private fun load() {
        val song = current ?: return
        prepared = false
        art = song.art?.let { BitmapFactory.decodeFile(it) }
        player.reset()
        try {
            player.setDataSource(song.path)
            player.prepareAsync()
        } catch (e: Exception) {
            playing = false
        }
        publish()
    }

    fun resume() {
        if (current == null) return
        playing = true
        if (prepared) {
            @Suppress("DEPRECATION")
            val result = audio.requestAudioFocus(focus, AudioManager.STREAM_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN)
            if (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) player.start()
            else playing = false
        }
        publish()
    }

    fun pause() {
        playing = false
        resumeOnFocus = false
        if (prepared && player.isPlaying) player.pause()
        publish()
    }

    fun toggle() { if (playing) pause() else resume() }

    fun nextPreset() {
        try {
            val eq = equalizer ?: Equalizer(0, player.audioSessionId).also { equalizer = it }
            preset = if (preset + 1 < eq.numberOfPresets) preset + 1 else -1
            if (preset >= 0) eq.usePreset(preset.toShort())
            eq.setEnabled(preset >= 0)
        } catch (e: Exception) {
            preset = -1
        }
    }

    fun next() {
        if (index + 1 < queue.size) { index++; load() }
        else if (repeatMode == 2 && queue.isNotEmpty()) { index = 0; load() }
        else { pause(); seek(0) }
    }

    fun previous() {
        if (position > 3000 || index == 0) seek(0) else { index--; load() }
    }

    fun seek(ms: Int) {
        if (!prepared) return
        player.seekTo(ms.coerceIn(0, maxOf(0, duration)))
        publish()
    }

    private fun publish() {
        val song = current ?: return
        val meta = MediaMetadataCompat.Builder()
            .putString(MediaMetadataCompat.METADATA_KEY_TITLE, song.title)
            .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, song.artist)
            .putString(MediaMetadataCompat.METADATA_KEY_ALBUM, song.album)
            .putLong(MediaMetadataCompat.METADATA_KEY_DURATION, song.duration)
        art?.let { meta.putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, it) }
        session.setMetadata(meta.build())
        session.setPlaybackState(PlaybackStateCompat.Builder()
            .setActions(PlaybackStateCompat.ACTION_PLAY or PlaybackStateCompat.ACTION_PAUSE or
                PlaybackStateCompat.ACTION_PLAY_PAUSE or PlaybackStateCompat.ACTION_STOP or
                PlaybackStateCompat.ACTION_SKIP_TO_NEXT or PlaybackStateCompat.ACTION_SEEK_TO or
                PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS)
            .setState(if (playing) PlaybackStateCompat.STATE_PLAYING
                else PlaybackStateCompat.STATE_PAUSED, position.toLong(), 1f)
            .build())
        if (playing) {
            ContextCompat.startForegroundService(this, Intent(this, MusicService::class.java))
            startForeground(ID, notification())
        } else {
            stopForeground(false)
            getSystemService(NotificationManager::class.java).notify(ID, notification())
        }
        onChange?.invoke()
    }

    private fun notification(): Notification {
        fun button(action: Long) = MediaButtonReceiver.buildMediaButtonPendingIntent(this, action)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(current?.title ?: "Dial")
            .setContentText(current?.artist)
            .setLargeIcon(art)
            .setContentIntent(PendingIntent.getActivity(this, 0,
                Intent(this, MainActivity::class.java), 0))
            .setOnlyAlertOnce(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .addAction(android.R.drawable.ic_media_previous, "Anterior",
                button(PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS))
            .addAction(if (playing) android.R.drawable.ic_media_pause
                else android.R.drawable.ic_media_play, "Play/Pausa",
                button(PlaybackStateCompat.ACTION_PLAY_PAUSE))
            .addAction(android.R.drawable.ic_media_next, "Siguiente",
                button(PlaybackStateCompat.ACTION_SKIP_TO_NEXT))
            .setStyle(MediaNotification.MediaStyle().setMediaSession(session.sessionToken)
                .setShowActionsInCompactView(0, 1, 2))
            .build()
    }

    override fun onBind(intent: Intent?): IBinder = LocalBinder()

    override fun onTaskRemoved(rootIntent: Intent?) { if (!playing) stopSelf() }

    @Suppress("DEPRECATION")
    override fun onDestroy() {
        onChange = null
        unregisterReceiver(noisy)
        audio.abandonAudioFocus(focus)
        handler.removeCallbacks(sleepTask)
        equalizer?.release()
        session.release()
        player.release()
        super.onDestroy()
    }

    private companion object {
        const val ID = 1
        const val CHANNEL = "playback"
    }
}
