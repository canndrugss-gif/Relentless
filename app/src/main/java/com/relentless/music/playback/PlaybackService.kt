package com.relentless.music.playback

import android.app.PendingIntent
import android.content.Intent
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.relentless.music.AppGraph
import com.relentless.music.MainActivity

/**
 * Plays in the background with the system's media notification and lock-screen controls. When a stream link is
 * refused (links expire after a few hours), it's dropped and the song picks up where it stopped, once.
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null
    private var tracker: PlayTracker? = null
    private var boost: Boost.Effect? = null

    override fun onCreate() {
        super.onCreate()
        val player = ExoPlayer.Builder(this)
            // content:// files from the phone are read directly; everything else goes to YouTube's streams.
            .setMediaSourceFactory(object : androidx.media3.exoplayer.source.MediaSource.Factory {
                private val delegate = DefaultMediaSourceFactory(androidx.media3.datasource.DefaultDataSource.Factory(this@PlaybackService, AppGraph.playerSource()))
                override fun createMediaSource(mediaItem: androidx.media3.common.MediaItem): androidx.media3.exoplayer.source.MediaSource {
                    val song = songOf(mediaItem)
                    return if (song.durationSec > 0 && !mediaItem.mediaId.startsWith("content:")) {
                        androidx.media3.exoplayer.source.SilenceMediaSource(song.durationSec * 1_000_000L)
                    } else {
                        delegate.createMediaSource(mediaItem)
                    }
                }
                override fun getSupportedTypes(): IntArray = delegate.supportedTypes
                override fun setDrmSessionManagerProvider(provider: androidx.media3.exoplayer.drm.DrmSessionManagerProvider): androidx.media3.exoplayer.source.MediaSource.Factory { delegate.setDrmSessionManagerProvider(provider); return this }
                override fun setLoadErrorHandlingPolicy(policy: androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy): androidx.media3.exoplayer.source.MediaSource.Factory { delegate.setLoadErrorHandlingPolicy(policy); return this }
            })
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
        // A session id of our own, known before the first sound, for the volume booster to hold on to.
        val audioSession = Util.generateAudioSessionIdV21(this)
        player.audioSessionId = audioSession
        boost = Boost.Effect(this, audioSession)
        player.addListener(RetryOnRefusal(player))
        tracker = PlayTracker(player, this).also(player::addListener)
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        session = MediaSession.Builder(this, player).setSessionActivity(open).build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    /** Swiped away from recents while paused: nothing left to do. While playing, music keeps going. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        val p = session?.player ?: return stopSelf()
        if (!p.playWhenReady || p.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        tracker?.flush()
        boost?.release()
        boost = null
        session?.run { player.release(); release() }
        session = null
        super.onDestroy()
    }

    /**
     * Writes each listen to [AppGraph.history]: time is added up only while sound plays, and the play is saved when the
     * song changes or playback stops (History decides whether it was long enough to count).
     */
    private class PlayTracker(private val player: ExoPlayer, private val context: android.content.Context) : Player.Listener {
        private var song: com.relentless.music.data.model.Song? = null
        private var startedAt = 0L
        private var heardMs = 0L
        private var since = 0L

        private fun pause() { if (since != 0L) { heardMs += android.os.SystemClock.elapsedRealtime() - since; since = 0L } }

        fun flush() {
            pause()
            val s = song
            if (s != null && heardMs > 0 && AppGraph.settings.current.keepHistory) {
                AppGraph.history.record(com.relentless.music.data.history.Play(s, startedAt, heardMs))
            }
            song = null; heardMs = 0
        }

        override fun onMediaItemTransition(mediaItem: androidx.media3.common.MediaItem?, reason: Int) {
            mediaItem?.mediaId?.let { com.relentless.music.rust.RustShadow.onTransition(context, it, player) }
            flush()
            song = mediaItem?.let(::songOf)
            startedAt = System.currentTimeMillis()
            if (player.isPlaying) since = android.os.SystemClock.elapsedRealtime()
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            com.relentless.music.rust.RustShadow.onPlayPause(isPlaying)
            if (song == null) { song = player.currentMediaItem?.let(::songOf); startedAt = System.currentTimeMillis() }
            if (isPlaying) { if (since == 0L) since = android.os.SystemClock.elapsedRealtime() } else pause()
        }

        override fun onPlaybackStateChanged(state: Int) {
            // A repeat of the same song, or the queue's end: the listen is over.
            if (state == Player.STATE_ENDED) flush()
        }
    }

    private class RetryOnRefusal(private val player: ExoPlayer) : Player.Listener {
        private var retriedId: String? = null
        private var tries = 0

        override fun onPlayerError(error: PlaybackException) {
            val id = player.currentMediaItem?.mediaId ?: return
            val chain = generateSequence(error as Throwable) { it.cause }
            // Refused at the start (403/410) or partway through a stitched read: the link is dead, try another way.
            val refused = chain.any { (it is HttpDataSource.InvalidResponseCodeException && it.responseCode in setOf(403, 410)) || (it is com.relentless.music.data.stream.PieceRefused) }
            if (!refused && error.errorCode != PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED) return
            // Offline, trying again can't work.
            if (!AppGraph.network.online.value) return
            if (retriedId != id) { retriedId = id; tries = 0 }
            // Twice: a refused quick link, then NewPipe's (which can expire too on a long pause).
            if (++tries > 2) return
            AppGraph.streams.invalidate(id, refused)
            // The new link is fetched before playing on: if it's another format, the old bytes are dropped now, while
            // nothing is reading them, and the song starts over from its header at the same position.
            Thread {
                runCatching { AppGraph.streams.resolve(id) }
                android.os.Handler(player.applicationLooper).post {
                    if (player.currentMediaItem?.mediaId == id) { player.prepare(); player.play() }
                }
            }.start()
        }

        override fun onMediaItemTransition(mediaItem: androidx.media3.common.MediaItem?, reason: Int) {
            if (mediaItem?.mediaId != retriedId) retriedId = null
        }
    }
}

/** The full song a queue item was made from (it carries its JSON), or what the item itself says. */
fun songOf(item: androidx.media3.common.MediaItem): com.relentless.music.data.model.Song =
    item.mediaMetadata.extras?.getString("song")?.let { runCatching { kotlinx.serialization.json.Json.decodeFromString<com.relentless.music.data.model.Song>(it) }.getOrNull() }
        ?: com.relentless.music.data.model.Song(
            id = item.mediaId, title = item.mediaMetadata.title?.toString().orEmpty(),
            artists = listOfNotNull(item.mediaMetadata.artist?.toString()?.let { com.relentless.music.data.model.ArtistRef(it) }),
            thumbnail = item.mediaMetadata.artworkUri?.toString(),
        )
