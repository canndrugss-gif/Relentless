package com.relentless.music.ui.screens

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.relentless.music.AppGraph
import com.relentless.music.data.model.Song
import com.relentless.music.data.modules.ModuleStore
import com.relentless.music.playback.PlayMode
import com.relentless.music.playback.hiRes
import com.relentless.music.playback.PlayerState
import com.relentless.music.ui.components.Artwork
import com.relentless.music.ui.components.Load
import com.relentless.music.ui.components.rememberLoad
import java.io.File
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Renders a Mochy skin module's now-playing page from its manifest blocks.
 * Only the player page is supported; bar/mini/look/sheets are ignored.
 * Unknown blocks and actions are skipped, never crash the player.
 */
@Composable
fun ModulePlayer(
    module: ModuleStore.Module,
    song: Song,
    state: PlayerState,
    onClose: () -> Unit,
    openLyrics: () -> Unit,
    openQueue: () -> Unit,
) {
    val player = module.manifest["player"]?.jsonObject ?: return
    val settings = remember(module.id) { moduleSettings(module) }
    val pos by produceState(AppGraph.player.positionMs) {
        while (isActive) { value = AppGraph.player.positionMs; delay(250) }
    }
    val queue by AppGraph.player.queue.collectAsState()
    val lyricsLoad = rememberLoad("lyrics:${song.id}") { AppGraph.lyrics.get(song) }
    val lyrics = (lyricsLoad.state as? Load.Ready)?.value
    val currentLine = lyrics?.let { it.lines.getOrNull(it.indexAt(pos + 300))?.text } ?: ""
    val artistId = song.artists.firstOrNull()?.id
    val artistLoad = rememberLoad("artist:$artistId") {
        if (artistId == null) null else runCatching { AppGraph.ytm.artist(artistId).thumbnail }.getOrNull()
    }
    val artistThumb = (artistLoad.state as? Load.Ready)?.value
    val landscape = LocalConfiguration.current.orientation ==
        android.content.res.Configuration.ORIENTATION_LANDSCAPE
    var showLyricsPage by remember { mutableStateOf(false) }
    val lyricsPage = player["lyricsPage"]?.jsonObject
    val ctx = Ctx(
        module, settings, song, state, pos, queue, lyrics, currentLine, artistThumb, landscape,
        onClose = { if (showLyricsPage) showLyricsPage = false else onClose() },
        openLyrics = { if (lyricsPage != null) showLyricsPage = true else openLyrics() },
        openQueue = openQueue,
    )

    BoxWithConstraints(Modifier.fillMaxSize().background(Color(0xFF121212))) {
        val designWidth = player.f("designWidth") ?: 390f
        ctx.scale = (maxWidth.value / designWidth).coerceIn(0.75f, 1.25f)
        // Background layers.
        (player["background"] as? JsonArray)?.forEach { layer ->
            val o = layer as? JsonObject ?: return@forEach
            when (o.s("type")) {
                "coverBlur" -> if (song.thumbnail != null) {
                    AsyncImage(
                        song.thumbnail, null,
                        Modifier.fillMaxSize().blur((o.f("blur") ?: 40f).dp).alpha(1f - (o.f("dim") ?: 0.4f)),
                        contentScale = ContentScale.Crop,
                    )
                }
                "gradient" -> Box(
                    Modifier.fillMaxSize().background(
                        Brush.verticalGradient((o["colors"] as? JsonArray)?.map { ctx.color(it.jsonPrimitive.contentOrNull) } ?: emptyList()),
                    ),
                )
                "color" -> Box(Modifier.fillMaxSize().background(ctx.color(o.s("color"))))
            }
        }
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = player.f("dim") ?: 0f)))
        Column(
            Modifier.fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding((player.f("padding") ?: 20f).dp),
        ) {
            (player["blocks"] as? JsonArray)?.forEach { block ->
                (block as? JsonObject)?.let { ctx.Block(it) }
            }
        }
        // App chrome the module expects around its header.
        Row(
            Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            androidx.compose.material3.Icon(
                androidx.compose.ui.res.painterResource(com.relentless.music.R.drawable.ic_collapse), null,
                tint = Color.White,
                modifier = Modifier.size(44.dp).clickable { onClose() }.padding(10.dp),
            )
            androidx.compose.material3.Icon(
                androidx.compose.ui.res.painterResource(com.relentless.music.R.drawable.ic_more), null,
                tint = Color.White,
                modifier = Modifier.size(44.dp)
                    .clickable { com.relentless.music.ui.components.SongMenu.open(song) }
                    .padding(10.dp),
            )
        }
        if (showLyricsPage && lyricsPage != null) {
            Box(Modifier.fillMaxSize().background(Color(0xFF121212))) {
                (lyricsPage["background"] as? JsonArray)?.forEach { layer ->
                    val o = layer as? JsonObject ?: return@forEach
                    when (o.s("type")) {
                        "coverBlur" -> if (song.thumbnail != null) {
                            AsyncImage(
                                song.thumbnail.let { hiRes(it, 720) }, null,
                                Modifier.fillMaxSize().blur((o.f("blur") ?: 60f).dp)
                                    .alpha(1f - (o.f("dim") ?: 0.45f)),
                                contentScale = ContentScale.Crop,
                            )
                        }
                        "gradient" -> Box(
                            Modifier.fillMaxSize().background(
                                Brush.verticalGradient((o["colors"] as? JsonArray)?.map { ctx.color(it.jsonPrimitive.contentOrNull) } ?: emptyList()),
                            ),
                        )
                        "color" -> Box(Modifier.fillMaxSize().background(ctx.color(o.s("color"))))
                    }
                }
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                        .padding((lyricsPage.f("padding") ?: 20f).dp),
                ) {
                    (lyricsPage["blocks"] as? JsonArray)?.forEach { block ->
                        (block as? JsonObject)?.let { ctx.Block(it) }
                    }
                }
            }
        }
    }
}

private fun moduleSettings(module: ModuleStore.Module): Map<String, String> {
    val out = mutableMapOf<String, String>()
    (module.manifest["settings"] as? JsonArray)?.forEach { el ->
        val o = el as? JsonObject ?: return@forEach
        val key = o.s("key") ?: return@forEach
        val def = o["default"]?.jsonPrimitive?.contentOrNull ?: return@forEach
        out[key] = def
    }
    return out
}

private class Ctx(
    val module: ModuleStore.Module,
    val settings: Map<String, String>,
    val song: Song,
    val state: PlayerState,
    val pos: Long,
    val queue: com.relentless.music.playback.PlayerConnection.Queue,
    val lyrics: com.relentless.music.data.lyrics.Lyrics?,
    val currentLine: String,
    val artistThumb: String?,
    val landscape: Boolean,
    val onClose: () -> Unit,
    val openLyrics: () -> Unit,
    val openQueue: () -> Unit,
) {
    var scale: Float = 1f
    fun dp(v: Float?) = ((v ?: 0f) * scale).dp

    fun whenOk(expr: String?): Boolean {
        if (expr.isNullOrBlank()) return true
        val e = expr.trim()
        if (e.startsWith("!")) return !whenOk(e.drop(1))
        if ("=" in e) {
            val (k, v) = e.split("=", limit = 2)
            return settings[k.trim()] == v.trim()
        }
        return when (e) {
            "@playing" -> state.isPlaying
            "@paused" -> !state.isPlaying
            "@landscape" -> landscape
            "@repeatOne" -> state.mode == PlayMode.REPEAT_ONE
            "@repeat" -> state.mode == PlayMode.REPEAT_ALL || state.mode == PlayMode.REPEAT_ONE
            "@shuffle" -> state.mode == PlayMode.SHUFFLE
            else -> settings[e]?.let { it == "true" || it == "1" } ?: false
        }
    }

    fun color(raw: String?): Color {
        if (raw.isNullOrBlank()) return Color.Transparent
        var s = raw.trim()
        if (s.startsWith("$")) {
            val parts = s.drop(1).split("|", limit = 2)
            s = settings[parts[0]]?.takeIf { it.startsWith("#") } ?: parts.getOrElse(1) { "#00000000" }
        }
        return when (s) {
            "ink" -> Color.White
            "inkSoft" -> Color.White.copy(alpha = 0.75f)
            "inkMuted" -> Color.White.copy(alpha = 0.55f)
            "accent", "green" -> Color(0xFF1DB954)
            "cover" -> Color(0xFF1DB954)
            else -> parseHex(s)
        }
    }

    fun parseHex(s: String): Color = runCatching {
        val hex = s.removePrefix("#")
        when (hex.length) {
            6 -> Color(0xFF000000 or hex.toLong(16))
            8 -> Color(hex.toLong(16))
            else -> Color.Transparent
        }
    }.getOrDefault(Color.Transparent)

    fun tokens(text: String): String = text
        .replace("{title}", song.title)
        .replace("{artist}", song.artistText)
        .replace("{album}", song.album?.title ?: song.title)
        .replace("{line}", currentLine)
        .replace("{device}", "This phone")
        .replace("{quality}", "")
        .replace("{genres}", "")
        .replace("{about}", "")
        .replace(Regex("\\{\\w+\\}"), "")

    fun action(name: String?) {
        when (name) {
            "playPause", "play", "pause" -> AppGraph.player.toggle()
            "next" -> AppGraph.player.next()
            "previous" -> AppGraph.player.previous()
            "shuffle", "repeat" -> AppGraph.player.cycleMode()
            "lyrics" -> openLyrics()
            "queue" -> openQueue()
            "otherMenu", "output" -> com.relentless.music.ui.components.SongMenu.open(song)
            "close" -> onClose()
            // like/share/artist/otherMenu have no Relentless equivalent yet: no-op.
        }
    }

    @Composable
    fun Blocks(blocks: JsonArray?, gap: Float) {
        blocks?.forEachIndexed { i, el ->
            if (i > 0 && gap > 0) Spacer(Modifier.height(dp(gap)))
            (el as? JsonObject)?.let { Block(it) }
        }
    }

    @Composable
    fun Block(o: JsonObject) {
        if (!whenOk(o.s("when"))) return
        when (o.s("type")) {
            "space" -> if (o["grow"]?.jsonPrimitive?.booleanOrNull == true) {
                Spacer(Modifier.height(dp(12f)))
            } else {
                Spacer(Modifier.height(dp(o.f("size"))))
            }
            "column" -> Column(Modifier.fillMaxWidth()) { Blocks(o["blocks"] as? JsonArray, o.f("gap") ?: 0f) }
            "row" -> Row(
                Modifier.fillMaxWidth().then(
                    if ((o["blocks"] as? JsonArray)?.any {
                            ((it as? JsonObject)?.get("blocks") as? JsonArray)?.any { b ->
                                (b as? JsonObject)?.s("image")?.startsWith("{") == true
                            } == true
                        } == true
                    ) Modifier.horizontalScroll(rememberScrollState()) else Modifier,
                ),
                horizontalArrangement = Arrangement.spacedBy(dp(o.f("gap"))),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                (o["blocks"] as? JsonArray)?.forEach { el ->
                    val b = el as? JsonObject ?: return@forEach
                    when {
                        b.s("type") == "space" && b["grow"]?.jsonPrimitive?.booleanOrNull == true ->
                            Spacer(Modifier.weight(1f))
                        b.s("type") == "space" -> Spacer(Modifier.width(dp(b.f("size"))))
                        b.s("type") == "column" -> Box(Modifier.weight(1f)) { Block(b) }
                        else -> Block(b)
                    }
                }
            }
            "box", "stack" -> {
                val w = o.f("width"); val h = o.f("height")
                var mod: Modifier = Modifier
                if (w != null) mod = mod.width(dp(w)) else mod = mod.fillMaxWidth()
                if (h != null) mod = mod.height(dp(h))
                val corner = o.f("corner") ?: 0f
                if (corner > 0) mod = mod.clip(RoundedCornerShape(dp(corner)))
                val colors = (o["colors"] as? JsonArray)?.map { color(it.jsonPrimitive.contentOrNull) }
                mod = when {
                    colors != null && colors.size > 1 -> mod.background(Brush.verticalGradient(colors))
                    o.s("fill") != null -> mod.background(color(o.s("fill")))
                    else -> mod
                }
                if (o.s("action") != null || o.s("sheet") != null || o.s("openSheet") != null) {
                    mod = mod.clickable { action(o.s("action") ?: o.s("openSheet") ?: o.s("sheet")) }
                }
                if (o.s("type") == "stack") {
                    Box(mod) {
                        (o["blocks"] as? JsonArray)?.forEach { el ->
                            val b = el as? JsonObject ?: return@forEach
                            val x = b.f("x"); val y = b.f("y")
                            if (x != null || y != null) {
                                Box(Modifier.padding(start = dp(x), top = dp(y))) { Block(b) }
                            } else {
                                Block(b)
                            }
                        }
                    }
                } else {
                    Column(mod.padding(dp(o.f("padding")))) { Blocks(o["blocks"] as? JsonArray, o.f("gap") ?: 0f) }
                }
            }
            "text" -> Text(
                tokens(o.s("text") ?: ""),
                fontSize = ((o.f("size") ?: 14f) * scale).sp,
                fontWeight = when (o.s("weight")) {
                    "bold" -> FontWeight.Bold
                    "medium" -> FontWeight.Medium
                    "semibold" -> FontWeight.SemiBold
                    else -> FontWeight.Normal
                },
                color = color(o.s("color")).takeIf { it != Color.Transparent } ?: Color.White,
                textAlign = when (o.s("align")) {
                    "center" -> TextAlign.Center
                    "end", "right" -> TextAlign.End
                    else -> TextAlign.Start
                },
                maxLines = o["lines"]?.jsonPrimitive?.intOrNull ?: Int.MAX_VALUE,
                overflow = TextOverflow.Ellipsis,
                modifier = if (o.s("align") == "center") Modifier.fillMaxWidth() else Modifier,
            )
            "cover" -> {
                val w = o.f("width"); val h = o.f("height"); val size = o.f("size")
                val corner = RoundedCornerShape(dp(o.f("corner") ?: 8f))
                when {
                    w != null && h != null -> Box(Modifier.size(dp(w), dp(h)).clip(corner)) {
                        AsyncImage(song.thumbnail?.let { hiRes(it, 720) }, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    }
                    size != null && size <= 1f -> Box(Modifier.fillMaxWidth().clip(corner)) {
                        AsyncImage(song.thumbnail?.let { hiRes(it, 720) }, null, Modifier.fillMaxWidth().height(dp(330f)), contentScale = ContentScale.Crop)
                    }
                    else -> Artwork(song.thumbnail, dp(size ?: 48f), shape = corner)
                }
            }
            "image" -> ModuleImage(o.s("image"), dp(o.f("width") ?: o.f("height") ?: 24f), dp(o.f("height") ?: 24f), o.f("opacity"))
            "button" -> {
                val size = dp(o.f("size") ?: 40f)
                val img = if (isOn(o.s("action"))) o.s("imageOn") ?: o.s("image") else o.s("image")
                Box(
                    Modifier.size(size).clip(CircleShape)
                        .background(color(o.s("fill")))
                        .clickable { action(o.s("action") ?: o.s("openSheet") ?: o.s("sheet")) },
                    contentAlignment = Alignment.Center,
                ) {
                    if (img != null) ModuleImage(img, size * 0.62f, size * 0.62f, null)
                    else Text(actionGlyph(o.s("action")), color = color(o.s("color")).takeIf { it != Color.Transparent } ?: Color.White, fontSize = 18.sp)
                }
            }
            "progress" -> ProgressBlock(o)
            "lyrics" -> LyricsBlock(o)
            "queue" -> QueueBlock(o)
            "shape" -> {
                val colors = (o["colors"] as? JsonArray)?.map { color(it.jsonPrimitive.contentOrNull) } ?: emptyList()
                Box(
                    Modifier.width(dp(o.f("width") ?: 0f)).height(dp(o.f("height")))
                        .clip(RoundedCornerShape(dp(o.f("corner"))))
                        .background(if (colors.size > 1) Brush.verticalGradient(colors) else Brush.verticalGradient(listOf(color(o.s("fill")), color(o.s("fill"))))),
                )
            }
            // path/rise/fade/beat and anything unknown: decorative, skipped.
        }
    }

    fun isOn(actionName: String?): Boolean = when (actionName) {
        "shuffle" -> state.mode == PlayMode.SHUFFLE
        "repeat" -> state.mode == PlayMode.REPEAT_ALL || state.mode == PlayMode.REPEAT_ONE
        "playPause", "play" -> state.isPlaying
        else -> false
    }

    fun actionGlyph(actionName: String?): String = when (actionName) {
        "playPause", "play" -> if (state.isPlaying) "❚❚" else "▶"
        "next" -> "⏭"
        "previous" -> "⏮"
        "shuffle" -> "⇄"
        "repeat" -> "↻"
        "like" -> "+"
        "share" -> "↗"
        "close" -> "⌄"
        else -> "•"
    }

    @Composable
    fun ModuleImage(path: String?, w: androidx.compose.ui.unit.Dp, h: androidx.compose.ui.unit.Dp, opacity: Float?) {
        if (path.isNullOrBlank()) return
        if (path.startsWith("{")) {
            val url = when (path) {
                "{cover}" -> if (h > 140.dp) artistThumb ?: song.thumbnail else song.thumbnail
                "{nextCover}" -> queue.songs.getOrNull(queue.current + 1)?.thumbnail
                "{next2Cover}" -> queue.songs.getOrNull(queue.current + 2)?.thumbnail
                else -> null
            }
            if (url != null) {
                AsyncImage(
                    hiRes(url, 720), null,
                    (if (h > 140.dp) Modifier.fillMaxWidth().height(h) else Modifier.size(w, h))
                        .clip(RoundedCornerShape(12.dp)).alpha(opacity ?: 1f),
                    contentScale = ContentScale.Crop,
                )
            }
            return
        }
        val bitmap = remember(module.id, path) {
            runCatching {
                val f = File(module.dir, path)
                if (f.canonicalPath.startsWith(module.dir.canonicalPath) && f.exists()) {
                    BitmapFactory.decodeFile(f.absolutePath)?.asImageBitmap()
                } else null
            }.getOrNull()
        } ?: return
        Image(bitmap, null, Modifier.size(w, h).alpha(opacity ?: 1f), contentScale = ContentScale.Fit)
    }

    @Composable
    fun ProgressBlock(o: JsonObject) {
        val duration = state.durationMs.coerceAtLeast(1)
        val frac = (pos.toFloat() / duration).coerceIn(0f, 1f)
        val active = color(o.s("color")).takeIf { it != Color.Transparent } ?: Color.White
        val track = color(o.s("track")).takeIf { it != Color.Transparent } ?: Color.White.copy(alpha = 0.3f)
        Column(Modifier.fillMaxWidth()) {
            BoxWithConstraints(
                Modifier.fillMaxWidth().height(24.dp)
                    .clickable { }
                    .pointerInputSeek(duration),
                contentAlignment = Alignment.CenterStart,
            ) {
                Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(track))
                Box(Modifier.fillMaxWidth(frac).height(4.dp).clip(CircleShape).background(active))
                Box(
                    Modifier.padding(start = (maxWidth * frac - 6.dp).coerceAtLeast(0.dp))
                        .size(12.dp).clip(CircleShape).background(active),
                )
            }
            if (o["times"]?.jsonPrimitive?.booleanOrNull == true) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(fmtTime(pos), color = Color.White.copy(alpha = 0.6f), fontSize = 11.sp)
                    Text("-" + fmtTime((duration - pos).coerceAtLeast(0)), color = Color.White.copy(alpha = 0.6f), fontSize = 11.sp)
                }
            }
        }
    }

    private fun Modifier.pointerInputSeek(duration: Long): Modifier =
        this.then(
            Modifier.pointerInput(duration) {
                detectTapGestures { offset ->
                    AppGraph.player.seekTo((offset.x / size.width * duration).toLong().coerceIn(0, duration))
                }
            },
        )

    @Composable
    fun LyricsBlock(o: JsonObject) {
        val lines = lyrics?.lines ?: emptyList()
        if (lines.isEmpty()) return
        val current = lyrics?.indexAt(pos + 300) ?: -1
        val baseSize = (o.f("size") ?: 18f) * scale
        Column(
            Modifier.fillMaxWidth().height(dp(o.f("height") ?: 150f)).clickable { openLyrics() },
            verticalArrangement = Arrangement.Center,
        ) {
            for (i in (current - 1)..(current + 2)) {
                val line = lines.getOrNull(i) ?: continue
                val isCurrent = i == current
                val alpha by androidx.compose.animation.core.animateFloatAsState(
                    if (isCurrent) 1f else 0.55f,
                    androidx.compose.animation.core.tween(450), label = "lyricAlpha",
                )
                val size by androidx.compose.animation.core.animateFloatAsState(
                    if (isCurrent) baseSize * 1.06f else baseSize,
                    androidx.compose.animation.core.tween(450), label = "lyricSize",
                )
                if (isCurrent && line.words.isNotEmpty()) {
                    val annotated = androidx.compose.ui.text.buildAnnotatedString {
                        line.words.forEach { w ->
                            val sung = w.timeMs <= pos + 300
                            pushStyle(
                                androidx.compose.ui.text.SpanStyle(
                                    color = if (sung) Color.White else Color.White.copy(alpha = 0.45f),
                                ),
                            )
                            append(w.text)
                            pop()
                        }
                    }
                    Text(
                        annotated, fontSize = size.sp, fontWeight = FontWeight.Bold,
                        maxLines = 3, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.alpha(alpha).padding(vertical = 6.dp),
                    )
                } else {
                    Text(
                        line.text.ifBlank { "♪" },
                        fontSize = size.sp,
                        fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                        color = if (isCurrent) {
                            color(o.s("active")).takeIf { it != Color.Transparent } ?: Color.White
                        } else {
                            color(o.s("color")).takeIf { it != Color.Transparent } ?: Color.White.copy(alpha = 0.55f)
                        },
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.alpha(alpha).padding(vertical = 6.dp),
                    )
                }
            }
        }
    }

    @Composable
    fun QueueBlock(o: JsonObject) {
        val limit = o["limit"]?.jsonPrimitive?.intOrNull ?: 10
        val upcoming = queue.songs.drop(queue.current + 1).take(limit)
        Column(Modifier.fillMaxWidth()) {
            if (upcoming.isEmpty()) {
                Text(o.s("empty") ?: "", color = Color.White.copy(alpha = 0.6f), fontSize = 14.sp)
            }
            upcoming.forEachIndexed { i, s ->
                Row(
                    Modifier.fillMaxWidth().clickable { AppGraph.player.skipTo(queue.current + 1 + i) }
                        .padding(vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (o["covers"]?.jsonPrimitive?.booleanOrNull == true) {
                        Artwork(s.thumbnail, dp(o.f("coverSize") ?: 38f), shape = RoundedCornerShape(dp(o.f("corner") ?: 8f)))
                        Spacer(Modifier.width(dp(o.f("gap") ?: 10f)))
                    }
                    Column(Modifier.weight(1f)) {
                        Text(s.title, color = Color.White, fontSize = ((o.f("size") ?: 14f) * scale).sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(s.artistText, color = Color.White.copy(alpha = 0.6f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }

    fun fmtTime(ms: Long): String {
        val sec = ms / 1000
        return "%d:%02d".format(sec / 60, sec % 60)
    }
}

private fun JsonObject.s(key: String): String? = this[key]?.jsonPrimitive?.contentOrNull
private fun JsonObject.f(key: String): Float? = this[key]?.jsonPrimitive?.floatOrNull
