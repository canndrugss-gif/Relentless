package com.relentless.music.rust

import android.content.Context
import android.widget.Toast
import androidx.media3.common.C
import androidx.media3.exoplayer.ExoPlayer
import com.mochyy.mochymusic.rust.AudioSource
import com.mochyy.mochymusic.rust.Deck
import com.mochyy.mochymusic.rust.HttpHeader
import com.mochyy.mochymusic.rust.MochyEngine
import com.mochyy.mochymusic.rust.PlayState
import com.mochyy.mochymusic.rust.TrackInfo
import com.mochyy.mochymusic.rust.BeatAnalysis
import com.mochyy.mochymusic.rust.AudioFxParams
import com.mochyy.mochymusic.rust.EqBand
import com.mochyy.mochymusic.rust.FilterKind
import com.relentless.music.AppGraph
import com.relentless.music.playback.songOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File

/**
 * Rust takeover + crossmix bridge.
 *
 * ExoPlayer plays a silence source (queue, session, UI stay native); the
 * Rust engine decodes and outputs the real audio. Near the end of a track
 * the next song is opened on the idle deck and the engine blends the two
 * decks with an equal-power ramp, so the transition the queue makes a few
 * seconds later is already sounding.
 */
object RustShadow {
    private var engine: MochyEngine? = null
    private var currentId: String? = null
    private var preparedId: String? = null
    private var preparingId: String? = null
    private var crossmixForId: String? = null
    private var activeDeck: Deck = Deck.A
    private var playerRef: ExoPlayer? = null
    private var contextRef: Context? = null
    private var monitorStarted = false
    private var lastPositionMs = -1L
    private var stallTicks = 0
    private var recovering = false
    private var blendMs = 0L
    private val beatCache = mutableMapOf<String, BeatAnalysis>()

    private fun beatGridOf(mediaId: String): BeatAnalysis? =
        synchronized(beatCache) { beatCache[mediaId] }?.takeIf { it.confidence > 0.08f }

    /** Analyze a cached song's beat grid in the background, like Mochy. */
    private fun analyzeBeatsAsync(context: Context, e: MochyEngine, mediaId: String) {
        if (synchronized(beatCache) { beatCache.containsKey(mediaId) }) return
        val file = File(context.cacheDir, "rust-audio/" + mediaId.replace(Regex("[^A-Za-z0-9_-]"), "_") + ".bin")
        if (!file.exists()) return
        Thread {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
            runCatching { e.analyzeBeats(AudioSource.File(file.absolutePath)) }
                .getOrNull()
                ?.let { analysis ->
                    synchronized(beatCache) { beatCache[mediaId] = analysis }
                }
        }.start()
    }
    @Volatile private var outputActive = false
    private val mutex = Mutex()
    // Same user agent Relentless' own stream fetch uses (InnerTube.USER_AGENT)
    private val headers = listOf(HttpHeader("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Safari/537.36"))

    private fun other(deck: Deck): Deck = if (deck == Deck.A) Deck.B else Deck.A

    /** Visualizer bands (40, 0..1) from the engine mixer; empty when idle. */
    fun spectrum(): List<Float> =
        if (!outputActive) emptyList()
        else runCatching { engine?.spectrumBands() ?: emptyList() }.getOrDefault(emptyList())

    /** Push the EQ/FX settings into the engine; safe before it exists. */
    fun applyFx() {
        val e = engine ?: return
        val p = AppGraph.settings.current
        CoroutineScope(Dispatchers.IO).launch {
            runCatching {
                val freqs = listOf(60.0, 230.0, 910.0, 3600.0, 14000.0)
                val gains = p.eqGains.split(",").map { it.toDoubleOrNull() ?: 0.0 }
                e.setEq(freqs.mapIndexed { i, f ->
                    EqBand(
                        kind = when (i) { 0 -> FilterKind.LOW_SHELF; freqs.lastIndex -> FilterKind.HIGH_SHELF; else -> FilterKind.PEAK },
                        freqHz = f, gainDb = gains.getOrElse(i) { 0.0 }, q = 1.0,
                    )
                })
                e.setBassBoost(p.bassBoostDb, 100f)
                e.setAudioFx(
                    AudioFxParams(
                        eightDEnabled = p.fx8d, eightDSpeedHz = 0.125f, eightDDepth = 0.8f,
                        loudnessEnabled = p.fxLoudness, loudnessBoostDb = 6f, loudnessCompression = 0.5f,
                        normalizeBoostDb = 0f,
                        reverbEnabled = p.fxReverb, reverbMix = 0.3f, reverbRoomSize = 0.7f,
                        reverbDamping = 0.5f, reverbWet = 0.3f, reverbDry = 0.7f, reverbWidth = 1f,
                        spatialEnabled = false, spatialSpeakers = false, spatialCutoffHz = 700f,
                        spatialFeedDb = -6f, spatialAmount = 0f, spatialMono = false,
                    ),
                )
            }
        }
    }

    fun onTransition(context: Context, mediaId: String, player: ExoPlayer) {
        if (mediaId == currentId) return
        playerRef = player
        contextRef = context

        // The queue caught up with a crossmix that is already sounding:
        // the incoming deck simply becomes the active one.
        if (mediaId == preparedId) {
            val old = activeDeck
            val blending = mediaId == crossmixForId
            activeDeck = other(activeDeck)
            currentId = mediaId
            preparedId = null
            if (!blending) crossmixForId = null
            engine?.let { e ->
                CoroutineScope(Dispatchers.IO).launch {
                    runCatching {
                        if (blending) {
                            // The UI advanced at blend start while the ramp
                            // is still running: do not touch the gains, just
                            // retire the outgoing deck when the ramp ends.
                            delay(blendMs.coerceAtLeast(0))
                            e.stop(old)
                            if (crossmixForId == mediaId) crossmixForId = null
                        } else {
                            // Blend window was missed: start the prepared
                            // deck now instead of reopening it.
                            e.play(activeDeck)
                            e.setDeckGain(activeDeck, 1f)
                            e.stop(old)
                        }
                    }
                }
            }
            startMonitor()
            return
        }

        currentId = mediaId
        preparedId = null
        crossmixForId = null
        lastPositionMs = -1L
        stallTicks = 0
        recovering = false
        val deck = activeDeck
        engine?.let { e ->
            CoroutineScope(Dispatchers.IO).launch {
                runCatching { e.pause(deck); e.stop(other(deck)) }
            }
        }
        CoroutineScope(Dispatchers.IO).launch {
            mutex.withLock {
                runCatching {
                    val e = engine ?: MochyEngine(context.cacheDir.absolutePath, 48000u, 2u).also { engine = it; applyFx() }
                    openDeckWithRetry(context, e, deck, mediaId)
                    if (!outputActive) {
                        e.startOutput()
                        outputActive = true
                    }
                    e.setDeckGain(other(deck), 0f)
                    e.play(deck)
                    e.setDeckGain(deck, 1f)
                    withContext(Dispatchers.Main) {
                        player.volume = 0f
                        Toast.makeText(context, "Rust ambil alih suara", Toast.LENGTH_SHORT).show()
                    }
                    analyzeBeatsAsync(context, e, mediaId)
                    startMonitor()
                }.onFailure {
                    outputActive = false
                    withContext(Dispatchers.Main) {
                        player.volume = 1f
                        Toast.makeText(context, "Rust gagal, balik bawaan: ${it.message}", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    fun onPlayPause(play: Boolean) {
        val e = engine ?: return
        if (!outputActive) return
        CoroutineScope(Dispatchers.IO).launch {
            runCatching {
                if (play) {
                    e.play(activeDeck)
                    if (crossmixForId != null) e.play(other(activeDeck))
                } else {
                    e.pause(activeDeck)
                    e.pause(other(activeDeck))
                }
            }
        }
    }

    private fun startMonitor() {
        if (monitorStarted) return
        monitorStarted = true
        CoroutineScope(Dispatchers.Main).launch {
            while (true) {
                delay(500)
                runCatching { monitorTick() }
            }
        }
    }

    /** Runs on the main thread: ExoPlayer queue reads belong there. */
    private fun monitorTick() {
        val e = engine ?: return
        val player = playerRef ?: return
        val context = contextRef ?: return
        val current = player.currentMediaItem
        // Queue metadata often carries no duration (durationSec = 0 for
        // songs played from home/recently played), which silently closed
        // every crossmix gate. The player's own duration is authoritative.
        val durationMs = player.duration.takeIf { it > 0 }
            ?: (current?.let { songOf(it).durationSec * 1000L } ?: 0L)
        val nextIndex = player.nextMediaItemIndex
        val nextId = if (nextIndex == C.INDEX_UNSET) null else player.getMediaItemAt(nextIndex).mediaId
        val remainingMs = durationMs - player.currentPosition
        if (!outputActive || !player.isPlaying) return
        if (current == null || current.mediaId != currentId) return
        if (durationMs <= 0) return
        if (nextId == null || nextId == currentId || nextId == crossmixForId) return

        val positionMs = e.positionMs(activeDeck).toLong()
        // The queue advances on the silence-source clock, which starts
        // immediately, while the deck starts after resolve+download.
        // Timing the blend from the deck clock made the queue transition
        // arrive before the blend window. Prepare/blend use player time;
        // the watchdog below still watches the deck itself.
        // Watchdog: the deck died or stalled mid-song (a refused fetch
        // reads as end-of-stream to the engine). Re-resolve a fresh link
        // and resume where it stopped instead of going silent.
        if (!recovering && crossmixForId == null && durationMs - positionMs > 12_000) {
            val stalled = positionMs == lastPositionMs && positionMs > 0
            stallTicks = if (stalled) stallTicks + 1 else 0
            if (e.state(activeDeck) == PlayState.ENDED || stallTicks >= 6) {
                recover(context, current.mediaId, positionMs)
                return
            }
        }
        lastPositionMs = positionMs
        if (!AppGraph.settings.current.rustCrossmix) return
        if (remainingMs in 9_000..60_000 && preparedId != nextId && preparingId != nextId) {
            prepareNext(context, nextId)
        } else if (remainingMs in 1..8_000 && preparedId == nextId) {
            // Start the blend on an outgoing beat when a grid is known,
            // like Mochy; fall back to the timed window near the end.
            val outgoing = beatGridOf(current.mediaId)
            val startAtMs = outgoing?.beatsMs?.map { it.toLong() }
                ?.firstOrNull { it >= durationMs - 8_000 }
            if (startAtMs != null && player.currentPosition < startAtMs && remainingMs > 1_500) return
            crossmixForId = nextId
            blendMs = remainingMs.coerceAtLeast(1_000)
            val from = activeDeck
            val to = other(activeDeck)
            val incoming = beatGridOf(nextId)
            CoroutineScope(Dispatchers.IO).launch {
                // Cue the incoming deck at its first strong beat. The seek
                // gets its own runCatching: a failed seek must never stop
                // play/ramp, or the incoming song is silent with the UI
                // already advanced to it.
                val cueMs = incoming?.cueMs?.toLong() ?: 0L
                if (cueMs > 0L) {
                    runCatching { e.seek(to, cueMs.toULong()) }
                        .onFailure { }
                }
                runCatching {
                    e.play(to)
                    e.crossmixTo(from, to, blendMs.toULong())
                }.onFailure { }
            }
            // Like Mochy: the UI moves to the incoming song as the blend
            // starts, not when the outgoing silence clock runs out.
            player.seekToNextMediaItem()
            Toast.makeText(
                context,
                if (outgoing != null && incoming != null)
                    "Rust crossmix ${outgoing.bpm.toInt()}→${incoming.bpm.toInt()} BPM cue ${incoming.cueMs.toLong() / 1000}s"
                else "Rust crossmix",
                Toast.LENGTH_SHORT,
            ).show()
        }
    }

    private fun recover(context: Context, mediaId: String, atMs: Long) {
        val e = engine ?: return
        val deck = activeDeck
        recovering = true
        stallTicks = 0
        Toast.makeText(context, "Rust deck mati, nyambung lagi", Toast.LENGTH_SHORT).show()
        CoroutineScope(Dispatchers.IO).launch {
            runCatching {
                AppGraph.streams.invalidate(mediaId)
                openDeckWithRetry(context, e, deck, mediaId)
                if (atMs > 0) runCatching { e.seek(deck, atMs.toULong()) }
                e.play(deck)
                e.setDeckGain(deck, 1f)
            }.onFailure {
                withContext(Dispatchers.Main) {
                    Toast.makeText(context, "Rust nyambung gagal: ${it.message}", Toast.LENGTH_SHORT).show()
                }
            }
            lastPositionMs = -1L
            recovering = false
        }
    }

    /**
     * Resolve, download and open, retrying with a fresh link when the
     * server refuses one. This mirrors PlaybackService.RetryOnRefusal:
     * a direct visionOS link can be refused partway (HTTP 403 on a later
     * piece), which marks the direct path off in the resolver, so the
     * retry resolves through NewPipe instead. Without this the bridge
     * gave up on the first refusal while stock playback recovered.
     */
    private fun openDeckWithRetry(context: Context, e: MochyEngine, deck: Deck, mediaId: String): Pair<TrackInfo, String> {
        var last: Throwable? = null
        repeat(3) {
            try {
                val stream = AppGraph.streams.resolve(mediaId)
                val q = stream.url.substringAfter('?', "")
                val range = q.split('&').firstOrNull { it.startsWith("range=") }?.substringAfter('=')
                val diag = "via=${stream.via} ${stream.kbps}kbps len=${stream.contentLength} range=$range"
                val file = downloadToCache(context, mediaId, stream.url)
                return e.open(deck, AudioSource.File(file.absolutePath)) to diag
            } catch (t: Throwable) {
                last = t
                AppGraph.streams.invalidate(mediaId)
                File(context.cacheDir, "rust-audio").listFiles()
                    ?.filter { it.name.startsWith(mediaId.replace(Regex("[^A-Za-z0-9_-]"), "_")) }
                    ?.forEach { it.delete() }
            }
        }
        throw last ?: IllegalStateException("open gagal")
    }

    /**
     * Download the whole song through Relentless' own OkHttp client (its
     * ChunkedStreams interceptor stitches the 1 MB pieces googlevideo
     * wants) and hand the engine a local file. Fetching pieces from the
     * engine's ureq client got empty bodies and instant EOF, and plain
     * Range-header windows were refused about a minute in.
     */
    private fun downloadToCache(context: Context, mediaId: String, url: String): File {
        val dir = File(context.cacheDir, "rust-audio").apply { mkdirs() }
        val file = File(dir, mediaId.replace(Regex("[^A-Za-z0-9_-]"), "_") + ".bin")
        if (file.exists() && file.length() > 0) return file
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Safari/537.36")
            .build()
        AppGraph.http.newCall(request).execute().use { response ->
            check(response.isSuccessful) { "download status ${response.code}" }
            val part = File(dir, file.name + ".part")
            response.body.byteStream().use { input ->
                part.outputStream().use { output -> input.copyTo(output) }
            }
            check(part.length() > 0) { "download kosong" }
            if (!part.renameTo(file)) {
                part.copyTo(file, overwrite = true)
                part.delete()
            }
        }
        // Keep the cache small: newest few songs only.
        dir.listFiles()?.filter { it.extension == "bin" }
            ?.sortedByDescending { it.lastModified() }
            ?.drop(8)
            ?.forEach { it.delete() }
        return file
    }

    private fun prepareNext(context: Context, nextId: String) {
        val e = engine ?: return
        val forCurrent = currentId
        val deck = other(activeDeck)
        preparingId = nextId
        CoroutineScope(Dispatchers.IO).launch {
            runCatching {
                openDeckWithRetry(context, e, deck, nextId)
                // open() zeroes the deck gain; it stays silent until the blend
                if (currentId == forCurrent) preparedId = nextId
                analyzeBeatsAsync(context, e, nextId)
            }
            if (preparingId == nextId) preparingId = null
        }
    }
}
