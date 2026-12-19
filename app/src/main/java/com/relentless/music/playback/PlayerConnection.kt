package com.relentless.music.playback

import android.content.ComponentName
import android.content.Context
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.relentless.music.AppGraph
import com.relentless.music.data.history.Radio
import com.relentless.music.data.model.PlaylistItem
import com.relentless.music.data.model.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.launch

data class PlayerState(
    val song: Song? = null,
    val isPlaying: Boolean = false,
    val buffering: Boolean = false,
    val durationMs: Long = 0,
    val hasNext: Boolean = false,
    val error: String? = null,
    val mode: PlayMode = PlayMode.IN_ORDER,
)

/** The play order, one button cycles through these in this order. */
enum class PlayMode { IN_ORDER, SHUFFLE, REPEAT_ALL, REPEAT_ONE }

/** YouTube's thumbnail links name their size; ask for a sharp one. */
fun hiRes(url: String?, size: Int = 544): String? = url
    ?.replace(SIZE_WH, "=w$size-h$size")
    ?.replace(SIZE_S, "=s$size")

// Built once: every cover drawn goes through [hiRes].
private val SIZE_WH = Regex("=w\\d+-h\\d+")
private val SIZE_S = Regex("=s\\d+")

/**
 * The app's handle on [PlaybackService]: what's playing, and the ways to start music. A radio keeps going: when a
 * radio or mix is near its end, YouTube's next page of it is added.
 */
class PlayerConnection(context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var controller: MediaController? = null
    private val pending = mutableListOf<(MediaController) -> Unit>()
    /** Every song put in the queue, by id: the queue itself only carries ids and display text. */
    private val songs = HashMap<String, Song>()
    /** YouTube's token for more of the radio or mix playing, if one is. */
    private var radioContinuation: String? = null
    private var extending = false
    /** The song the radio playing started from. */
    private var radioSeed: Song? = null

    private val _state = MutableStateFlow(PlayerState())
    val state: StateFlow<PlayerState> = _state

    /** The queue as it plays (shuffle order when shuffling), and where in it the current song is. */
    data class Queue(val songs: List<Song> = emptyList(), val current: Int = -1, val indexes: List<Int> = emptyList())
    private val _queue = MutableStateFlow(Queue())
    val queue: StateFlow<Queue> = _queue

    init {
        scope.launch {
            val c = MediaController.Builder(context, SessionToken(context, ComponentName(context, PlaybackService::class.java))).buildAsync().await()
            controller = c
            c.addListener(object : Player.Listener {
                override fun onEvents(player: Player, events: Player.Events) = publish()
                override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) = extendRadioIfNeeded()
                override fun onPlayerError(error: PlaybackException) {
                    val offline = failedForNoConnection(c, error)
                    if (offline) tellOffline()
                    _state.value = _state.value.copy(error = if (offline) AppGraph.app.getString(com.relentless.music.R.string.offline_not_downloaded) else error.cause?.message ?: error.message)
                }
            })
            pending.forEach { it(c) }
            pending.clear()
            publish()
        }
    }

    /** A song not on the phone that failed because there's no internet, even if the phone still claims there is. */
    private fun failedForNoConnection(c: MediaController, error: PlaybackException): Boolean {
        val id = c.currentMediaItem?.mediaId ?: return false
        if (id.startsWith(Song.LOCAL) || AppGraph.downloads.all.value[id]?.done == true) return false
        return !AppGraph.network.online.value ||
            error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
            error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ||
            generateSequence(error as Throwable) { it.cause }.any { e -> listOf("resolve host", "failed to connect", "timeout", "timed out").any { e.message?.contains(it, ignoreCase = true) == true } }
    }

    private fun withController(block: (MediaController) -> Unit) {
        controller?.let(block) ?: pending.add(block)
    }

    private fun publish() {
        val c = controller ?: return
        publishQueue(c)
        val id = c.currentMediaItem?.mediaId
        _state.value = PlayerState(
            song = id?.let { songs[it] },
            isPlaying = c.isPlaying,
            buffering = c.playbackState == Player.STATE_BUFFERING,
            durationMs = c.duration.takeIf { it > 0 } ?: ((songs[id]?.durationSec ?: 0) * 1000L),
            hasNext = c.hasNextMediaItem(),
            error = if (c.playerError != null) _state.value.error else null,
            mode = when {
                c.repeatMode == Player.REPEAT_MODE_ONE -> PlayMode.REPEAT_ONE
                c.repeatMode == Player.REPEAT_MODE_ALL -> PlayMode.REPEAT_ALL
                c.shuffleModeEnabled -> PlayMode.SHUFFLE
                else -> PlayMode.IN_ORDER
            },
        )
    }

    private fun publishQueue(c: MediaController) {
        val t = c.currentTimeline
        val order = mutableListOf<Int>()
        if (!t.isEmpty) {
            var i = t.getFirstWindowIndex(c.shuffleModeEnabled)
            while (i != androidx.media3.common.C.INDEX_UNSET && order.size < t.windowCount) {
                order += i; i = t.getNextWindowIndex(i, Player.REPEAT_MODE_OFF, c.shuffleModeEnabled)
            }
        }
        val songsNow = order.map { i -> c.getMediaItemAt(i).let { songs[it.mediaId] ?: songOf(it) } }
        val q = Queue(songsNow, order.indexOf(c.currentMediaItemIndex), order)
        if (q != _queue.value) _queue.value = q
    }

    /** Jumps to the song at [position] in [queue]'s order. */
    fun skipTo(position: Int) = withController { c ->
        if (_queue.value.songs.getOrNull(position)?.let(::canPlay) == false) tellOffline()
        else _queue.value.indexes.getOrNull(position)?.let { c.seekTo(it, 0); c.play() }
    }

    /** Moves the queue item at [from] to [to] (positions in [queue]'s order). */
    fun move(from: Int, to: Int) = withController { c ->
        val indexes = _queue.value.indexes
        val fromIndex = indexes.getOrNull(from) ?: return@withController
        val toIndex = indexes.getOrNull(to) ?: return@withController
        if (fromIndex != toIndex) c.moveMediaItem(fromIndex, toIndex)
    }

    val positionMs: Long get() = controller?.currentPosition ?: 0

    private fun item(song: Song): MediaItem {
        songs[song.id] = song
        return MediaItem.Builder()
            .setMediaId(song.id)
            .apply {
                // Phone files play straight from the file; YouTube songs through the resolver and the caches.
                if (song.isLocal) setUri(AppGraph.local.uriOf(song))
                else setUri(AppGraph.songUri(song.id)).setCustomCacheKey(song.id)
            }
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(song.title)
                    .setArtist(song.artistText)
                    .setAlbumTitle(song.album?.title)
                    .setArtworkUri(song.thumbnail?.let { com.relentless.music.download.Covers.saved(it) }?.let(android.net.Uri::fromFile) ?: hiRes(song.thumbnail)?.toUri())
                    // The whole song, so the service can remember it in history even with the app closed.
                    .setExtras(android.os.Bundle().apply { putString("song", kotlinx.serialization.json.Json.encodeToString(Song.serializer(), song)) })
                    .build(),
            )
            .build()
    }

    /**
     * Set by the channel's own playlist when it starts playing: for a song of it, how to take that song out (the
     * player's menu offers it). Any other music played clears it.
     */
    var removeFromSource: ((Song) -> (() -> Unit)?)? = null

    /** Whether [song] can play now: always online; offline only if it's downloaded or a file on the phone. */
    fun canPlay(song: Song): Boolean =
        AppGraph.network.online.value || song.isLocal || AppGraph.downloads.all.value[song.id]?.done == true

    /** Said when a song can't play for want of a connection. */
    fun tellOffline() = com.relentless.music.ui.components.SongMenu.notice(AppGraph.app.getString(com.relentless.music.R.string.offline_not_downloaded))

    /**
     * Plays [list] from [index], nothing after it. Offline, only the songs saved on the phone are queued, and a tap
     * on one that isn't says so instead of trying.
     */
    fun play(list: List<Song>, index: Int = 0) {
        if (list.isEmpty()) return
        val target = list[index.coerceIn(0, list.lastIndex)]
        if (!canPlay(target)) { tellOffline(); return }
        if (!AppGraph.network.online.value) {
            val saved = list.filter(::canPlay)
            if (saved.size != list.size) return play(saved, saved.indexOf(target).coerceAtLeast(0))
        }
        removeFromSource = null
        radioContinuation = null
        radioSeed = null
        withController { c ->
            c.setMediaItems(list.map(::item), index.coerceIn(0, list.lastIndex), 0)
            c.prepare()
            c.play()
        }
    }

    /** Plays [song] at once, then fills the queue with its radio (songs like it). */
    fun playRadio(song: Song) {
        play(listOf(song))
        // A radio needs YouTube: offline, the song plays on its own (if it's saved).
        if (!AppGraph.network.online.value) return
        scope.launch {
            val next = // The song's radio is its "RDAMVM" playlist; asked alone, YouTube answers with just the song.
            runCatching { AppGraph.ytm.next(song.id, playlistId = "RDAMVM${song.id}") }
                .onFailure { android.util.Log.w("RelPlayer", "radio for ${song.id} failed", it) }.getOrNull() ?: return@launch
            android.util.Log.i("RelPlayer", "radio for ${song.id}: ${next.songs.size} songs")
            radioContinuation = next.continuation
            radioSeed = song
            withController { c ->
                if (c.currentMediaItem?.mediaId == song.id) c.addMediaItems(arrange(next.songs, c, withOwn = true).map(::item))
            }
        }
    }

    /** A mix or station card: its own queue from YouTube. */
    fun playMix(mix: PlaylistItem) {
        if (!AppGraph.network.online.value) { tellOffline(); return }
        scope.launch {
            val next = runCatching { AppGraph.ytm.next(mix.seedVideoId, mix.id, mix.params) }.getOrNull() ?: return@launch
            play(next.songs)
            radioContinuation = next.continuation
        }
    }

    /**
     * YouTube's radio songs, made fresher with the settings on: nothing heard in the last hours, artists spread out, and
     * (first batch only) the listener's own songs that go with the seed mixed in. See [com.relentless.music.data.history.Radio].
     */
    private fun arrange(youtube: List<Song>, c: MediaController, withOwn: Boolean): List<Song> {
        val prefs = AppGraph.settings.current
        val inQueue = (0 until c.mediaItemCount).map { c.getMediaItemAt(it).mediaId }.toSet()
        val plays = AppGraph.history.plays.value
        val own = if (withOwn && prefs.ownInRadio) radioSeed?.let { Radio.ownPicks(it, plays) }.orEmpty() else emptyList()
        val heard = if (prefs.freshRadio) AppGraph.history.heardWithin(Radio.HEARD_HOURS) else emptySet()
        return if (!prefs.freshRadio && own.isEmpty()) youtube.filter { it.id !in inQueue }
        else Radio.arrange(youtube, own, heard, inQueue, fresh = prefs.freshRadio)
    }

    /** Adds [song] at the end of the queue. */
    fun addToQueue(song: Song) = if (!canPlay(song)) Unit else withController { c ->
        if (c.mediaItemCount == 0) play(listOf(song)) else c.addMediaItem(item(song))
    }

    fun playNext(song: Song) = if (!canPlay(song)) Unit else withController { c ->
        if (c.mediaItemCount == 0) play(listOf(song)) else c.addMediaItem(c.currentMediaItemIndex + 1, item(song))
    }

    private fun extendRadioIfNeeded() {
        val c = controller ?: return
        val token = radioContinuation ?: return
        if (!AppGraph.network.online.value) return
        if (extending || c.mediaItemCount - c.currentMediaItemIndex > 3) return
        extending = true
        scope.launch {
            val more = runCatching { AppGraph.ytm.next(null, continuation = token) }.getOrNull()
            radioContinuation = more?.continuation
            more?.songs?.let { list -> c.addMediaItems(arrange(list, c, withOwn = false).map(::item)) }
            extending = false
        }
    }

    /** In order, shuffle, repeat all, repeat one, and round again. */
    fun cycleMode() = withController { c ->
        when (_state.value.mode) {
            PlayMode.IN_ORDER -> { c.shuffleModeEnabled = true; c.repeatMode = Player.REPEAT_MODE_OFF }
            PlayMode.SHUFFLE -> { c.shuffleModeEnabled = false; c.repeatMode = Player.REPEAT_MODE_ALL }
            PlayMode.REPEAT_ALL -> { c.shuffleModeEnabled = false; c.repeatMode = Player.REPEAT_MODE_ONE }
            PlayMode.REPEAT_ONE -> { c.shuffleModeEnabled = false; c.repeatMode = Player.REPEAT_MODE_OFF }
        }
    }

    fun toggle() = withController { if (it.isPlaying) it.pause() else { if (it.playbackState == Player.STATE_IDLE) it.prepare(); it.play() } }
    fun next() = withController { it.seekToNextMediaItem() }
    fun previous() = withController { it.seekToPrevious() }
    /** The song before this one (a swipe), never just back to this song's start. */
    fun previousSong() = withController { if (it.hasPreviousMediaItem()) it.seekToPreviousMediaItem() else it.seekTo(0) }
    fun seekTo(ms: Long) = withController { it.seekTo(ms) }
}
