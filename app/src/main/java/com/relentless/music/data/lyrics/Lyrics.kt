package com.relentless.music.data.lyrics

import com.relentless.music.data.model.Song
import com.relentless.music.data.yt.InnerTube
import com.relentless.music.data.yt.YouTubeMusic
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import kotlin.math.abs

data class LyricWord(val timeMs: Long, val text: String)

data class LyricLine(val timeMs: Long, val text: String, val words: List<LyricWord> = emptyList())

/** A song's lyrics: time-synced lines ([synced]), or plain lines all at time 0. */
data class Lyrics(val lines: List<LyricLine>, val synced: Boolean, val source: String) {
    /** The line being sung at [positionMs], or -1 before the first. */
    fun indexAt(positionMs: Long): Int {
        if (!synced) return -1
        var lo = 0
        var hi = lines.lastIndex
        var found = -1
        while (lo <= hi) {
            val mid = (lo + hi) / 2
            if (lines[mid].timeMs <= positionMs) { found = mid; lo = mid + 1 } else hi = mid - 1
        }
        return found
    }
}

/** LRC: "[mm:ss.xx]text" lines; a line may carry several times. */
object Lrc {
    private val tag = Regex("\\[(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?]")

    private val wordTag = Regex("<(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?>")

    private fun tagMs(m: MatchResult): Long {
        val frac = m.groupValues[3]
        val ms = when (frac.length) { 0 -> 0; 1 -> frac.toInt() * 100; 2 -> frac.toInt() * 10; else -> frac.take(3).toInt() }
        return m.groupValues[1].toLong() * 60_000 + m.groupValues[2].toLong() * 1000 + ms
    }

    fun parse(text: String): List<LyricLine> = text.lineSequence().flatMap { raw ->
        val times = tag.findAll(raw).toList()
        if (times.isEmpty()) return@flatMap emptySequence()
        val body = raw.substring(times.last().range.last + 1)
        val wordMatches = wordTag.findAll(body).toList()
        val words = wordMatches.mapIndexed { i, m ->
            val end = wordMatches.getOrNull(i + 1)?.range?.first ?: body.length
            LyricWord(tagMs(m), body.substring(m.range.last + 1, end))
        }.filter { it.text.isNotEmpty() }
        val plain = body.replace(wordTag, "").trim()
        times.asSequence().map { m -> LyricLine(tagMs(m), plain, words) }
    }.sortedBy { it.timeMs }.toList()

    fun write(lines: List<LyricLine>): String = lines.joinToString("\n") { l ->
        val head = "[%02d:%02d.%02d]".format(java.util.Locale.ROOT, l.timeMs / 60_000, l.timeMs / 1000 % 60, l.timeMs % 1000 / 10)
        if (l.words.isEmpty()) head + l.text
        else head + l.words.joinToString("") { w ->
            "<%02d:%02d.%02d>%s".format(java.util.Locale.ROOT, w.timeMs / 60_000, w.timeMs / 1000 % 60, w.timeMs % 1000 / 10, w.text)
        }
    }
}

/**
 * Lyrics from YouTube Music's own (LyricFind's, often synced) and LRCLIB's (community, synced), best first: synced
 * beats plain, and a synced answer whose length is far from the song's is refused (another song's lyrics). What's found
 * is kept on disk, so a downloaded song shows its lyrics offline too.
 */
class LyricsRepository(private val ytm: YouTubeMusic, private val http: OkHttpClient, private val dir: File) {
    private val memory = HashMap<String, Lyrics?>()

    suspend fun get(song: Song): Lyrics? {
        synchronized(memory) { if (song.id in memory) return memory[song.id] }
        val found = readSaved(song.id) ?: fetch(song)?.also { save(song.id, it) }
        synchronized(memory) { memory[song.id] = found }
        return found
    }

    private suspend fun fetch(song: Song): Lyrics? {
        // Word-synced community sources first (flattened to lines for now),
        // then YouTube Music, then LRCLIB.
        runCatching { lastwave(song) }.getOrNull()?.let { return it }
        runCatching { unison(song) }.getOrNull()?.let { return it }
        val browseId = runCatching { ytm.next(song.id).lyricsBrowseId }.getOrNull()
        val ytSynced = browseId?.let { id -> runCatching { ytm.syncedLyrics(id) }.getOrNull() }
            ?.let { Lrc.parse(it) }?.takeIf { it.isNotEmpty() }?.let { Lyrics(it, true, "YouTube Music") }
        if (ytSynced != null) return ytSynced
        val lrclib = runCatching { lrclib(song) }.getOrNull()
        if (lrclib?.synced == true) return lrclib
        val ytPlain = browseId?.let { id -> runCatching { ytm.lyrics(id) }.getOrNull() }?.let(::plain)?.let { Lyrics(it, false, "YouTube Music") }
        return ytPlain ?: lrclib
    }

    private fun httpJson(url: okhttp3.HttpUrl): JsonObject? = runCatching {
        http.newCall(Request.Builder().url(url).header("User-Agent", "Relentless (Android music player)").build()).execute().use { r ->
            if (r.isSuccessful) InnerTube.json.parseToJsonElement(r.body.string()) as? JsonObject else null
        }
    }.getOrNull()

    /** Lastwave (clashgram.org): word-synced when available, no key needed. */
    private suspend fun lastwave(song: Song): Lyrics? = withContext(Dispatchers.IO) {
        val artist = song.artists.firstOrNull()?.name ?: return@withContext null
        val url = "https://clashgram.org/v1/lyrics".toHttpUrl().newBuilder()
            .addQueryParameter("title", cleanTitle(song.title))
            .addQueryParameter("artist", artist)
            .apply { if (song.durationSec > 0) addQueryParameter("duration", song.durationSec.toString()) }
            .build()
        val root = httpJson(url) ?: return@withContext null
        val durationMs = root["durationMs"]?.jsonPrimitive?.longOrNull
        if (song.durationSec > 0 && durationMs != null && abs(durationMs / 1000 - song.durationSec) > 4) return@withContext null
        val lines = root["lines"]?.jsonArray?.mapNotNull { el ->
            val o = el.jsonObject
            val text = o["text"]?.jsonPrimitive?.contentOrNullSafe() ?: return@mapNotNull null
            val words = o["words"]?.jsonArray?.mapNotNull { w ->
                val wo = w.jsonObject
                val wt = wo["text"]?.jsonPrimitive?.contentOrNullSafe() ?: return@mapNotNull null
                LyricWord(wo["start"]?.jsonPrimitive?.longOrNull ?: 0L, wt)
            }.orEmpty()
            LyricLine(o["start"]?.jsonPrimitive?.longOrNull ?: 0L, text, words)
        }?.filter { it.text.isNotBlank() }?.sortedBy { it.timeMs }.orEmpty()
        if (lines.isEmpty()) null else Lyrics(lines, true, "Lastwave")
    }

    /** Unison (betterlyrics.org): community word-synced TTML, no key needed. */
    private suspend fun unison(song: Song): Lyrics? = withContext(Dispatchers.IO) {
        val artist = song.artists.firstOrNull()?.name ?: return@withContext null
        val url = "https://unison.betterlyrics.org/lyrics".toHttpUrl().newBuilder()
            .addQueryParameter("song", cleanTitle(song.title))
            .addQueryParameter("artist", artist)
            .apply { if (song.durationSec > 0) addQueryParameter("duration", song.durationSec.toString()) }
            .build()
        val data = httpJson(url)?.get("data")?.jsonObject ?: return@withContext null
        val body = data["lyrics"]?.jsonPrimitive?.contentOrNullSafe() ?: return@withContext null
        when (data["format"]?.jsonPrimitive?.contentOrNullSafe()?.lowercase()) {
            "ttml" -> parseTtml(body)?.let { Lyrics(it, true, "Unison") }
            "lrc" -> Lrc.parse(body).takeIf { it.isNotEmpty() }?.let { Lyrics(it, true, "Unison") }
            else -> null
        }
    }

    /** TTML paragraphs: begin time plus text with span tags stripped. */
    private fun parseTtml(body: String): List<LyricLine>? {
        val p = Regex("<p[^>]*begin=\"([^\"]+)\"[^>]*>(.*?)</p>", RegexOption.DOT_MATCHES_ALL)
        fun unescape(t: String) = t.replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
            .replace("&quot;", "\"").replace("&#39;", "'")
        val span = Regex("<span[^>]*begin=\"([^\"]+)\"[^>]*>(.*?)</span>", RegexOption.DOT_MATCHES_ALL)
        val lines = p.findAll(body).mapNotNull { m ->
            val inner = m.groupValues[2]
            val text = unescape(inner.replace(Regex("<[^>]+>"), "")).trim()
            val words = span.findAll(inner).mapNotNull { sp ->
                val wt = unescape(sp.groupValues[2].replace(Regex("<[^>]+>"), ""))
                if (wt.isEmpty()) null else LyricWord(ttmlTime(sp.groupValues[1]), wt)
            }.toList()
            if (text.isEmpty()) null else LyricLine(ttmlTime(m.groupValues[1]), text, words)
        }.sortedBy { it.timeMs }.toList()
        return lines.takeIf { it.isNotEmpty() }
    }

    private fun ttmlTime(t: String): Long {
        val parts = t.trim().split(":")
        return try {
            when (parts.size) {
                3 -> parts[0].toLong() * 3_600_000 + parts[1].toLong() * 60_000 + (parts[2].toDouble() * 1000).toLong()
                2 -> parts[0].toLong() * 60_000 + (parts[1].toDouble() * 1000).toLong()
                else -> (t.removeSuffix("s").toDouble() * 1000).toLong()
            }
        } catch (e: NumberFormatException) { 0L }
    }

    private fun plain(text: String) = text.lines().map { LyricLine(0, it.trim()) }.takeIf { lines -> lines.any { it.text.isNotEmpty() } }

    private suspend fun lrclib(song: Song): Lyrics? = withContext(Dispatchers.IO) {
        val artist = song.artists.firstOrNull()?.name ?: return@withContext null
        val title = cleanTitle(song.title)
        fun call(url: okhttp3.HttpUrl): kotlinx.serialization.json.JsonElement? = runCatching {
            http.newCall(Request.Builder().url(url).header("User-Agent", "Relentless (Android music player)").build()).execute().use { r ->
                if (r.isSuccessful) InnerTube.json.parseToJsonElement(r.body.string()) else null
            }
        }.getOrNull()
        val exact = "https://lrclib.net/api/get".toHttpUrl().newBuilder()
            .addQueryParameter("track_name", title).addQueryParameter("artist_name", artist)
            .apply { if (song.durationSec > 0) addQueryParameter("duration", song.durationSec.toString()) }
            .build()
        val hit = (call(exact) as? JsonObject)?.takeIf { fits(it, song) }
            ?: (call("https://lrclib.net/api/search".toHttpUrl().newBuilder().addQueryParameter("track_name", title).addQueryParameter("artist_name", artist).build()) as? JsonArray)
                ?.mapNotNull { it as? JsonObject }?.filter { fits(it, song) }
                ?.sortedByDescending { it["syncedLyrics"]?.jsonPrimitive?.contentOrNullSafe() != null }?.firstOrNull()
            ?: return@withContext null
        hit["syncedLyrics"]?.jsonPrimitive?.contentOrNullSafe()?.let { Lrc.parse(it) }?.takeIf { it.isNotEmpty() }
            ?.let { return@withContext Lyrics(it, true, "LRCLIB") }
        hit["plainLyrics"]?.jsonPrimitive?.contentOrNullSafe()?.let(::plain)?.let { Lyrics(it, false, "LRCLIB") }
    }

    /** Within 4 seconds of the song's length (when both are known): otherwise it's likely another version's. */
    private fun fits(o: JsonObject, song: Song): Boolean {
        val d = o["duration"]?.jsonPrimitive?.let { it.longOrNull ?: it.content.toDoubleOrNull()?.toLong() } ?: return true
        return song.durationSec <= 0 || abs(d - song.durationSec) <= 4
    }

    private fun kotlinx.serialization.json.JsonPrimitive.contentOrNullSafe(): String? = if (isString) content.takeIf { it.isNotBlank() } else null

    /** "Song (Official Video) [Remastered]" → "Song": LRCLIB lists the plain title. */
    private fun cleanTitle(t: String) = t.replace(Regex("\\s*[(\\[][^)\\]]*(official|video|audio|lyric|visualizer|remaster)[^)\\]]*[)\\]]", RegexOption.IGNORE_CASE), "").trim()

    private fun file(id: String) = File(dir, "$id.v3.lrc")

    private fun readSaved(id: String): Lyrics? = runCatching {
        val f = file(id)
        if (!f.exists()) return null
        val text = f.readText()
        val source = text.lineSequence().firstOrNull()?.removePrefix("#source:")?.trim() ?: "saved"
        if (text.contains("#plain")) {
            Lyrics(text.lines().drop(2).map { LyricLine(0, it) }, false, source)
        } else Lyrics(Lrc.parse(text), true, source)
    }.getOrNull()

    private fun save(id: String, l: Lyrics) {
        runCatching {
            dir.mkdirs()
            file(id).writeText(
                if (l.synced) "#source:${l.source}\n" + Lrc.write(l.lines)
                else "#source:${l.source}\n#plain\n" + l.lines.joinToString("\n") { it.text },
            )
        }
    }
}
