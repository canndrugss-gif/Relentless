package com.relentless.music.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.graphics.graphicsLayer
import kotlinx.coroutines.launch
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import com.relentless.music.ui.theme.Motion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.relentless.music.AppGraph
import com.relentless.music.R
import com.relentless.music.data.lyrics.Lyrics
import com.relentless.music.data.model.Song
import com.relentless.music.data.model.formatDuration
import com.relentless.music.ui.components.Artwork
import com.relentless.music.ui.components.Chip
import com.relentless.music.ui.components.DownloadMark
import com.relentless.music.ui.components.Load
import com.relentless.music.ui.components.SecondaryButton
import com.relentless.music.ui.components.rememberLoad
import com.relentless.music.ui.theme.Radius
import com.relentless.music.ui.theme.Rl
import com.relentless.music.ui.theme.Space
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/** The player's position, read a few times a second while shown. */
@Composable
private fun rememberPosition(): Long = produceState(AppGraph.player.positionMs) {
    while (isActive) { value = AppGraph.player.positionMs; delay(250) }
}.value

/** Redraws only [content] as the position moves. */
@Composable
private fun WithPosition(content: @Composable (Long) -> Unit) = content(rememberPosition())

/** The bar above the tabs while something plays: cover, title, a thin progress line, play/pause and next. */
@Composable
fun MiniPlayer(onOpen: () -> Unit) {
    val state by AppGraph.player.state.collectAsState()
    val song = state.song ?: return
    val c = Rl.colors
    val pos = rememberPosition()
    val frac = if (state.durationMs > 0) (pos.toFloat() / state.durationMs).coerceIn(0f, 1f) else 0f
    Row(
        Modifier
            .fillMaxWidth()
            .height(64.dp)
            .background(c.surface)
            .drawBehind {
                drawLine(c.borderSubtle, Offset(0f, 0f), Offset(size.width, 0f), 1.dp.toPx())
                drawLine(c.green, Offset(0f, 0f), Offset(size.width * frac, 0f), 2.dp.toPx())
            }
            .clickable(onClick = onOpen)
            .padding(start = Space.sm, end = Space.xxs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Artwork(song.thumbnail, 44.dp)
        Spacer(Modifier.width(Space.sm))
        Column(Modifier.weight(1f)) {
            Text(song.title, style = Rl.type.titleSm, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(state.error ?: song.artistText, style = Rl.type.caption, color = if (state.error != null) c.red else c.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        PlayPause(state.isPlaying, state.buffering, big = false)
        IconButton(onClick = AppGraph.player::next, enabled = state.hasNext) {
            Icon(painterResource(R.drawable.ic_next), stringResource(R.string.next), tint = if (state.hasNext) c.ink else c.borderStrong)
        }
    }
}

@Composable
private fun PlayPause(playing: Boolean, buffering: Boolean, big: Boolean) {
    val c = Rl.colors
    val size = if (big) 72.dp else 44.dp
    Box(
        Modifier.size(size).clip(CircleShape).background(if (big) c.green else c.bg.copy(alpha = 0f)).clickable(onClick = AppGraph.player::toggle),
        contentAlignment = Alignment.Center,
    ) {
        if (buffering && !playing) {
            CircularProgressIndicator(Modifier.size(if (big) 32.dp else 22.dp), color = if (big) c.onGreen else c.greenDeep, strokeWidth = 2.5.dp, trackColor = c.bg.copy(alpha = 0f))
        } else {
            Icon(
                painterResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play),
                stringResource(if (playing) R.string.pause else R.string.play),
                tint = if (big) c.onGreen else c.ink, modifier = Modifier.size(if (big) 36.dp else 26.dp),
            )
        }
    }
}

/**
 * Now playing, laid out like YouTube Music: a Song / Video switch on top, the cover or the video in one square
 * (swipe it sideways to change song), the song, the seek bar and the controls, and at the bottom Up next, Lyrics and
 * Related, which slide up over the player (drag the tabs up, or tap one).
 */
@Composable
fun PlayerScreen(onClose: () -> Unit, nav: com.relentless.music.ui.Nav) {
    val state by AppGraph.player.state.collectAsState()
    val song = state.song
    val c = Rl.colors
    var video by rememberSaveable { mutableStateOf(false) }
    var tab by rememberSaveable { mutableStateOf(0) }
    val downloads by AppGraph.downloads.all.collectAsState()
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    // How far the player has been pulled down to close it.
    val dismissY = remember { androidx.compose.animation.core.Animatable(0f) }
    BoxWithConstraints(Modifier.fillMaxSize().graphicsLayer { translationY = dismissY.value }.background(c.bg).clickable(enabled = false) {}) {
        val full = constraints.maxHeight.toFloat()
        // The Up next / Lyrics / Related sheet.
        val flick = with(androidx.compose.ui.platform.LocalDensity.current) { 300.dp.toPx() }
        val sheet = remember(full) { PullSheet(full, flick, scope) }
        val dragModifier = Modifier.draggable(
            rememberDraggableState { sheet.drag(it) }, Orientation.Vertical,
            startDragImmediately = sheet.moving,
            onDragStarted = { sheet.stop() },
            onDragStopped = { velocity -> sheet.release(velocity) },
        )
        // Changes only as it appears or goes, so dragging doesn't redo the whole page every frame.
        val sheetShown by remember(sheet) { derivedStateOf { sheet.y < full } }
        // Built once the player has slid in, so the first pull doesn't stutter.
        var sheetReady by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { delay(Motion.SLOW + 100L); sheetReady = true }
        androidx.activity.compose.BackHandler(enabled = sheet.open || sheetShown) { sheet.settle(false) }

        // Swiping down anywhere on the player pulls it down with the finger; let go past a quarter of the screen, or
        // flick down, and it closes; otherwise it springs back. Not while Up next / Lyrics / Related is open.
        val closeDrag = Modifier.pointerInput(full) {
            var lastDy = 0f
            detectVerticalDragGestures(
                onDragStart = { lastDy = 0f },
                onDragEnd = {
                    val close = dismissY.value > full / 4 || (lastDy > 4f && dismissY.value > 0f)
                    scope.launch {
                        if (close) { dismissY.animateTo(full, tween(Motion.BASE, easing = Motion.EaseOut)); onClose() }
                        else dismissY.animateTo(0f, androidx.compose.animation.core.spring())
                    }
                },
                onDragCancel = { scope.launch { dismissY.animateTo(0f) } },
            ) { change, dy ->
                if (sheet.y < full) return@detectVerticalDragGestures
                change.consume()
                lastDy = dy
                scope.launch { dismissY.snapTo((dismissY.value + dy).coerceIn(0f, full)) }
            }
        }

        val prefs by AppGraph.settings.state.collectAsState()
        val activeModule = remember(prefs.activeModule) {
            com.relentless.music.data.modules.ModuleStore.byId(AppGraph.app, prefs.activeModule)
        }
        if (song != null && activeModule != null) {
            Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                ModulePlayer(
                    activeModule, song, state, onClose,
                    openLyrics = { tab = 1; sheet.settle(true) },
                    openQueue = { tab = 0; sheet.settle(true) },
                )
            }
        } else Column(
            Modifier.fillMaxSize().then(closeDrag).windowInsetsPadding(WindowInsets.safeDrawing),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = Space.xs), contentAlignment = Alignment.Center) {
                IconButton(onClick = onClose, modifier = Modifier.align(Alignment.CenterStart)) {
                    Icon(painterResource(R.drawable.ic_collapse), stringResource(R.string.close), tint = c.ink)
                }
                SongVideoSwitch(video) { video = it }
                if (song != null) IconButton(onClick = { com.relentless.music.ui.components.SongMenu.open(song, AppGraph.player.removeFromSource?.invoke(song)) }, modifier = Modifier.align(Alignment.CenterEnd)) {
                    Icon(painterResource(R.drawable.ic_more), stringResource(R.string.more), tint = c.ink)
                }
            }
            if (song == null) return@Column
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(horizontal = Space.lg), contentAlignment = Alignment.Center) {
                // Cover and video share one square, as in YouTube Music.
                val side = minOf(maxWidth, maxHeight)
                SwipeSongs(side, state.hasNext) {
                    AnimatedContent(
                        targetState = song,
                        transitionSpec = {
                            (slideInHorizontally(tween(450)) { it / 3 } + fadeIn(tween(450))) togetherWith
                                (slideOutHorizontally(tween(450)) { -it / 3 } + fadeOut(tween(450)))
                        },
                        label = "cover",
                    ) { shown ->
                        if (video) VideoPane(shown, state.isPlaying, side)
                        else Artwork(shown.thumbnail, side, shape = RoundedCornerShape(Radius.sm), px = 720)
                    }
                }
            }
            Visualizer()
            Column(Modifier.fillMaxWidth().padding(horizontal = Space.lg)) {
                Spacer(Modifier.height(Space.md))
                AnimatedContent(
                    targetState = song,
                    transitionSpec = {
                        (slideInHorizontally(tween(450)) { it / 4 } + fadeIn(tween(450))) togetherWith
                            (slideOutHorizontally(tween(450)) { -it / 4 } + fadeOut(tween(450)))
                    },
                    label = "title",
                ) { shown ->
                    Text(
                        shown.title, style = Rl.type.headline, color = c.ink, maxLines = 1,
                        modifier = Modifier.fillMaxWidth().basicMarquee(),
                    )
                }
                val error = state.error
                if (error != null) Text(error, style = Rl.type.body, color = c.red, maxLines = 1, overflow = TextOverflow.Ellipsis)
                else ArtistLinks(song) { id -> nav.open(com.relentless.music.ui.Route.Artist(id)) }
                Spacer(Modifier.height(Space.sm))
                WithPosition { SeekBar(it, state.durationMs) }
                Row(Modifier.fillMaxWidth().padding(vertical = Space.sm), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    ModeButton(state.mode)
                    IconButton(onClick = AppGraph.player::previous, modifier = Modifier.size(56.dp)) {
                        Icon(painterResource(R.drawable.ic_previous), stringResource(R.string.previous), tint = c.ink, modifier = Modifier.size(32.dp))
                    }
                    PlayPause(state.isPlaying, state.buffering, big = true)
                    IconButton(onClick = AppGraph.player::next, enabled = state.hasNext, modifier = Modifier.size(56.dp)) {
                        Icon(painterResource(R.drawable.ic_next), stringResource(R.string.next), tint = if (state.hasNext) c.ink else c.borderStrong, modifier = Modifier.size(32.dp))
                    }
                    Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                        val d = downloads[song.id]
                        if (song.isLocal) Unit
                        else if (d == null || d.failed) IconButton(onClick = { AppGraph.downloads.download(song) }) {
                            Icon(painterResource(R.drawable.ic_download), stringResource(R.string.download), tint = c.ink)
                        } else DownloadMark(d)
                    }
                }
            }
            // The handle: drag it up, or tap a tab, for the sheet.
            SheetTabs(tab, dragModifier, marked = false) { tab = it; sheet.settle(true) }
        }

        if (song != null && (sheetReady || sheetShown)) {
            Column(
                Modifier.fillMaxSize().graphicsLayer { translationY = sheet.y; alpha = if (sheet.y < full) 1f else 0f }
                    // Closed, it waits below the screen: not there for screen readers.
                    .then(if (sheetShown) Modifier else Modifier.clearAndSetSemantics {})
                    .background(c.bg).clickable(enabled = false) {}.then(dragModifier).windowInsetsPadding(WindowInsets.safeDrawing),
            ) {
                Column {
                    Box(Modifier.fillMaxWidth().padding(top = Space.xs), contentAlignment = Alignment.Center) {
                        Box(Modifier.width(36.dp).height(4.dp).clip(CircleShape).background(c.borderStrong))
                    }
                    Row(Modifier.fillMaxWidth().padding(horizontal = Space.md, vertical = Space.sm), verticalAlignment = Alignment.CenterVertically) {
                        Artwork(song.thumbnail, 44.dp)
                        Spacer(Modifier.width(Space.sm))
                        Column(Modifier.weight(1f)) {
                            Text(song.title, style = Rl.type.titleSm, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(song.artistText, style = Rl.type.caption, color = c.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        PlayPause(state.isPlaying, state.buffering, big = false)
                    }
                    SheetTabs(tab, Modifier) { tab = it }
                }
                Box(Modifier.weight(1f).fillMaxWidth().nestedScroll(sheet.fromList)) {
                    when (tab) {
                        0 -> UpNext()
                        1 -> Box(Modifier.fillMaxSize().padding(horizontal = Space.lg), contentAlignment = Alignment.Center) { WithPosition { LyricsView(song, it) } }
                        else -> Related(song) { item -> sheet.settle(false); nav.item(item) }
                    }
                }
            }
        }
    }
}

/** The singers under the title; each one YouTube knows opens their page. */
@Composable
private fun ArtistLinks(song: Song, open: (String) -> Unit) {
    // In the text's own colour: Material's link green is too faint here.
    val plain = TextLinkStyles(SpanStyle(color = Rl.colors.inkMuted))
    val text = buildAnnotatedString {
        song.artists.forEachIndexed { i, a ->
            if (i > 0) append(", ")
            val id = a.id
            if (id == null) append(a.name)
            else withLink(LinkAnnotation.Clickable(id, plain) { open(id) }) { append(a.name) }
        }
    }
    Text(text, style = Rl.type.body, color = Rl.colors.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(vertical = Space.xxs))
}

/** Song / Video, a two-part pill in the middle of the top bar; the chosen half is filled. */
@Composable
private fun SongVideoSwitch(video: Boolean, onChange: (Boolean) -> Unit) {
    val c = Rl.colors
    Row(Modifier.clip(CircleShape).background(c.surfaceAlt).padding(3.dp)) {
        listOf(false to R.string.show_song, true to R.string.show_video).forEach { (isVideo, label) ->
            val on = isVideo == video
            val fill by androidx.compose.animation.animateColorAsState(if (on) c.bg else c.surfaceAlt, tween(Motion.BASE), label = "seg")
            Box(
                Modifier.clip(CircleShape).background(fill).clickable(role = androidx.compose.ui.semantics.Role.Tab) { onChange(isVideo) }
                    .padding(horizontal = 18.dp, vertical = 7.dp),
                contentAlignment = Alignment.Center,
            ) { Text(stringResource(label), style = Rl.type.label, color = if (on) c.ink else c.inkMuted) }
        }
    }
}

/**
 * The cover (or video) follows a sideways swipe: let go past a quarter of the way and the next or previous song
 * slides in from the other side; otherwise it springs back.
 */
@Composable
private fun SwipeSongs(side: androidx.compose.ui.unit.Dp, hasNext: Boolean, content: @Composable () -> Unit) {
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val dx = remember { androidx.compose.animation.core.Animatable(0f) }
    val widthPx = with(androidx.compose.ui.platform.LocalDensity.current) { side.toPx() }
    Box(
        Modifier.size(side)
            .graphicsLayer { translationX = dx.value; alpha = 1f - (kotlin.math.abs(dx.value) / widthPx) * 0.6f }
            .pointerInput(hasNext) {
                detectHorizontalDragGestures(
                    onDragEnd = {
                        scope.launch {
                            val goNext = dx.value < -widthPx / 4 && hasNext
                            val goPrev = dx.value > widthPx / 4
                            if (!goNext && !goPrev) { dx.animateTo(0f, androidx.compose.animation.core.spring()); return@launch }
                            dx.animateTo(if (goNext) -widthPx else widthPx, tween(Motion.FAST))
                            if (goNext) AppGraph.player.next() else AppGraph.player.previousSong()
                            dx.snapTo(if (goNext) widthPx else -widthPx)
                            dx.animateTo(0f, tween(Motion.SLOW, easing = Motion.EaseOut))
                        }
                    },
                    onDragCancel = { scope.launch { dx.animateTo(0f) } },
                ) { change, amount -> change.consume(); scope.launch { dx.snapTo(dx.value + amount) } }
            },
        contentAlignment = Alignment.Center,
    ) { content() }
}

/** UP NEXT · LYRICS · RELATED, evenly across; the open one in ink. */
@Composable
private fun SheetTabs(selected: Int, modifier: Modifier, marked: Boolean = true, onSelect: (Int) -> Unit) {
    val c = Rl.colors
    Row(modifier.fillMaxWidth().height(52.dp), verticalAlignment = Alignment.CenterVertically) {
        listOf(R.string.up_next, R.string.lyrics, R.string.related).forEachIndexed { i, label ->
            Box(Modifier.weight(1f).fillMaxSize().clickable { onSelect(i) }, contentAlignment = Alignment.Center) {
                Text(stringResource(label).uppercase(), style = Rl.type.label, color = if (i == selected && marked) c.ink else c.inkMuted)
                if (i == selected && marked) Box(Modifier.align(Alignment.BottomCenter).width(32.dp).height(3.dp).clip(CircleShape).background(if (c.isDark) c.green else c.greenDeep))
            }
        }
    }
}

/** The queue in play order: tap to jump, drag the handle to reorder (rows animate out of the way). */
@Composable
private fun UpNext() {
    val q by AppGraph.player.queue.collectAsState()
    val downloads by AppGraph.downloads.all.collectAsState()
    val list = rememberLazyListState()
    LaunchedEffect(q.current) { if (q.current > 0) list.scrollToItem((q.current - 1).coerceAtLeast(0)) }
    // Local order while dragging; keys are timeline indexes so rows keep
    // their identity (and placement animation) as they move.
    var local by remember(q.songs, q.indexes) {
        mutableStateOf(q.songs.mapIndexed { i, s -> (q.indexes.getOrElse(i) { i }) to s })
    }
    var dragging by remember { mutableStateOf<Int?>(null) }
    var dragStart by remember { mutableStateOf(0) }
    var dragOffset by remember { mutableStateOf(0f) }
    val rowPx = with(androidx.compose.ui.platform.LocalDensity.current) { 64.dp.toPx() }
    val canDrag = q.indexes == q.indexes.sorted()
    LazyColumn(Modifier.fillMaxSize(), state = list) {
        itemsIndexed(local, key = { _, item -> item.first }) { i, item ->
            val s = item.second
            val isDragging = dragging == i
            Box(
                Modifier
                    .animateItem()
                    .graphicsLayer {
                        if (isDragging) {
                            translationY = dragOffset
                            scaleX = 1.02f; scaleY = 1.02f
                            shadowElevation = 12f
                        }
                    }
                    .background(if (isDragging) Rl.colors.surfaceAlt else Color.Transparent),
            ) {
                com.relentless.music.ui.components.SongRow(
                    s, { AppGraph.player.skipTo(i) },
                    download = downloads[s.id], playing = i == q.current,
                    trailing = if (!canDrag) null else {
                        {
                            Icon(
                                painterResource(R.drawable.ic_drag_handle), null,
                                tint = Rl.colors.inkMuted,
                                modifier = Modifier.size(44.dp).padding(10.dp)
                                    .pointerInput(item.first) {
                                        detectDragGestures(
                                            onDragStart = {
                                                dragging = local.indexOfFirst { it.first == item.first }
                                                dragStart = dragging ?: 0
                                                dragOffset = 0f
                                            },
                                            onDragEnd = {
                                                val from = dragStart
                                                val to = dragging ?: from
                                                dragging = null; dragOffset = 0f
                                                if (from != to) AppGraph.player.move(from, to)
                                            },
                                            onDragCancel = { dragging = null; dragOffset = 0f },
                                        ) { change, amount ->
                                            change.consume()
                                            val current = dragging ?: return@detectDragGestures
                                            dragOffset += amount.y
                                            val target = (current + kotlin.math.round(dragOffset / rowPx).toInt())
                                                .coerceIn(0, local.lastIndex)
                                            if (target != current) {
                                                local = local.toMutableList().apply {
                                                    add(target, removeAt(current))
                                                }
                                                dragOffset -= (target - current) * rowPx
                                                dragging = target
                                            }
                                        }
                                    },
                            )
                        }
                    },
                )
            }
        }
        item { Spacer(Modifier.height(Space.lg)) }
    }
}

/** YouTube Music's Related page for the song: more songs, mixes, albums and artists like it. */
@Composable
private fun Related(song: Song, onItem: (com.relentless.music.data.model.BrowseItem) -> Unit) {
    val load = rememberLoad("related:${song.id}") { if (song.isLocal) emptyList() else AppGraph.ytm.related(song.id) }
    val downloads by AppGraph.downloads.all.collectAsState()
    when (val s = load.state) {
        Load.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Rl.colors.greenDeep) }
        is Load.Failed -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { SecondaryButton(stringResource(R.string.retry), load::reload, icon = R.drawable.ic_retry) }
        is Load.Ready<List<com.relentless.music.data.model.Shelf>> -> if (s.value.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(stringResource(R.string.related_none), style = Rl.type.body, color = Rl.colors.inkMuted) }
        } else LazyColumn(Modifier.fillMaxSize()) {
            items(s.value.size) { i -> com.relentless.music.ui.components.ShelfView(s.value[i], onItem, downloads) }
            item { Spacer(Modifier.height(Space.lg)) }
        }
    }
}

/**
 * One button for the play order, tapped through: in order, shuffle, repeat the queue, repeat this song. Off shows
 * the shuffle sign greyed; on shows its sign in green with a dot under it.
 */
@Composable
private fun ModeButton(mode: com.relentless.music.playback.PlayMode) {
    val c = Rl.colors
    val on = mode != com.relentless.music.playback.PlayMode.IN_ORDER
    val icon = when (mode) {
        com.relentless.music.playback.PlayMode.REPEAT_ALL -> R.drawable.ic_repeat
        com.relentless.music.playback.PlayMode.REPEAT_ONE -> R.drawable.ic_repeat_one
        else -> R.drawable.ic_shuffle
    }
    val label = stringResource(when (mode) {
        com.relentless.music.playback.PlayMode.IN_ORDER -> R.string.mode_in_order
        com.relentless.music.playback.PlayMode.SHUFFLE -> R.string.mode_shuffle
        com.relentless.music.playback.PlayMode.REPEAT_ALL -> R.string.mode_repeat_all
        com.relentless.music.playback.PlayMode.REPEAT_ONE -> R.string.mode_repeat_one
    })
    Box(Modifier.size(48.dp).clip(CircleShape).clickable(onClickLabel = label, onClick = AppGraph.player::cycleMode), contentAlignment = Alignment.Center) {
        Icon(painterResource(icon), label, tint = if (on) (if (c.isDark) c.green else c.greenDeep) else c.inkMuted, modifier = Modifier.size(26.dp))
        if (on) Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 4.dp).size(4.dp).clip(CircleShape).background(if (c.isDark) c.green else c.greenDeep))
    }
}

/**
 * The progress bar: a slim rounded track, green up to the playhead, with a round handle. Tap or drag anywhere; while
 * dragging the track thickens, the handle grows and the time follows the finger.
 */
@Composable
private fun SeekBar(pos: Long, duration: Long) {
    val c = Rl.colors
    var drag by remember { mutableStateOf<Float?>(null) }
    val frac = drag ?: if (duration > 0) (pos.toFloat() / duration).coerceIn(0f, 1f) else 0f
    val lift by animateFloatAsState(if (drag != null) 1f else 0f, tween(Motion.BASE, easing = Motion.EaseOut), label = "lift")
    val played = if (c.isDark) c.green else c.greenDeep
    fun seek(f: Float) { if (duration > 0) AppGraph.player.seekTo((f.coerceIn(0f, 1f) * duration).toLong()) }
    Canvas(
        Modifier.fillMaxWidth().height(32.dp)
            .pointerInput(duration) { detectTapGestures { o -> seek(o.x / size.width) } }
            .pointerInput(duration) {
                detectHorizontalDragGestures(
                    onDragStart = { o -> drag = (o.x / size.width).coerceIn(0f, 1f) },
                    onDragEnd = { drag?.let(::seek); drag = null },
                    onDragCancel = { drag = null },
                ) { change, _ -> change.consume(); drag = (change.position.x / size.width).coerceIn(0f, 1f) }
            },
    ) {
        val mid = size.height / 2
        val r = 6.dp.toPx() + 3.dp.toPx() * lift
        val track = 4.dp.toPx() + 2.dp.toPx() * lift
        val x = r + frac * (size.width - 2 * r)
        drawLine(c.borderStrong.copy(alpha = 0.5f), Offset(r, mid), Offset(size.width - r, mid), track, StrokeCap.Round)
        drawLine(played, Offset(r, mid), Offset(x, mid), track, StrokeCap.Round)
        drawCircle(c.ink, r, Offset(x, mid))
    }
    Row(Modifier.fillMaxWidth()) {
        Text(
            formatDuration((frac * duration).toLong() / 1000), style = Rl.type.caption,
            color = if (drag != null) c.greenText else c.inkMuted,
        )
        Spacer(Modifier.weight(1f))
        Text(formatDuration(duration / 1000), style = Rl.type.caption, color = c.inkMuted)
    }
}

/**
 * The song's music video, picture only: the sound still comes from the song, and the video is kept within a few
 * tenths of a second of it. Songs with only a still cover say so and keep the cover.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
private fun VideoPane(song: Song, playing: Boolean, size: androidx.compose.ui.unit.Dp) {
    val c = Rl.colors
    val url by produceState<Result<String?>?>(null, song.id) {
        value = null // a new song: not the last one's video while this one's is found
        value = runCatching {
            withContext(Dispatchers.IO) {
                val id = if (song.isLocal) null else AppGraph.ytm.musicVideo(song.id)
                id?.let(AppGraph.streams::videoUrl)
            }
        }.onFailure { android.util.Log.w("RelVideo", "${song.id}: no video", it) }
    }
    val u = url
    if (u == null || u.getOrNull() == null) {
        Box(Modifier.size(size), contentAlignment = Alignment.BottomCenter) {
            Artwork(song.thumbnail, size, shape = RoundedCornerShape(Radius.sm), px = 720)
            Text(
                stringResource(if (u == null) R.string.video_loading else R.string.no_video),
                style = Rl.type.bodySm, color = Color.White,
                modifier = Modifier.padding(Space.sm).clip(CircleShape).background(Color.Black.copy(alpha = 0.6f)).padding(horizontal = Space.sm, vertical = Space.xxs),
            )
        }
        return
    }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val player = remember(u) {
        androidx.media3.exoplayer.ExoPlayer.Builder(ctx)
            .setMediaSourceFactory(androidx.media3.exoplayer.source.DefaultMediaSourceFactory(androidx.media3.datasource.okhttp.OkHttpDataSource.Factory(AppGraph.http)))
            .build().apply {
                volume = 0f
                setMediaItem(androidx.media3.common.MediaItem.fromUri(u.getOrThrow()!!))
                prepare()
                seekTo(AppGraph.player.positionMs)
            }
    }
    androidx.compose.runtime.DisposableEffect(player) { onDispose { player.release() } }
    LaunchedEffect(player, playing) { player.playWhenReady = playing }
    LaunchedEffect(player) {
        player.addListener(object : androidx.media3.common.Player.Listener {
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) { android.util.Log.w("RelVideo", "video failed", error) }
        })
        while (true) {
            kotlinx.coroutines.delay(1_000)
            // Only a playing video is put back in step: one still loading would be sent back to loading again.
            if (player.playbackState != androidx.media3.common.Player.STATE_READY || !player.isPlaying) continue
            val audio = AppGraph.player.positionMs
            if (kotlin.math.abs(player.currentPosition - audio) > 500) player.seekTo(audio + 250)
        }
    }
    // The picture fills the square and is cropped at the sides (a 16:9 video loses its edges), like the cover.
    var aspect by remember(player) { mutableStateOf(16f / 9f) }
    LaunchedEffect(player) {
        player.addListener(object : androidx.media3.common.Player.Listener {
            override fun onVideoSizeChanged(v: androidx.media3.common.VideoSize) {
                if (v.width > 0 && v.height > 0) aspect = v.width * v.pixelWidthHeightRatio / v.height
            }
        })
    }
    Box(Modifier.size(size).clip(RoundedCornerShape(Radius.sm)).background(Color.Black), contentAlignment = Alignment.Center) {
        androidx.compose.ui.viewinterop.AndroidView(
            factory = { android.view.TextureView(it).also(player::setVideoTextureView) },
            modifier = if (aspect >= 1f) Modifier.requiredSize(size * aspect, size) else Modifier.requiredSize(size, size / aspect),
        )
    }
}

/** Synced lyrics follow the song (the line being sung in ink, the rest muted; tap a line to go there); plain ones scroll. */
@Composable
private fun LyricsView(song: Song, pos: Long) {
    val c = Rl.colors
    val load = rememberLoad("lyrics:${song.id}") { AppGraph.lyrics.get(song) }
    when (val s = load.state) {
        Load.Loading -> Text(stringResource(R.string.lyrics_loading), style = Rl.type.body, color = c.inkMuted)
        is Load.Failed -> SecondaryButton(stringResource(R.string.retry), load::reload, icon = R.drawable.ic_retry)
        is Load.Ready<Lyrics?> -> {
            val lyrics = s.value
            if (lyrics == null || lyrics.lines.isEmpty()) {
                Text(stringResource(R.string.lyrics_none), style = Rl.type.body, color = c.inkMuted)
                return
            }
            val current = lyrics.indexAt(pos + 300)
            val list = rememberLazyListState()
            LaunchedEffect(current) { if (current >= 0) list.animateScrollToItem(current, -300) }
            LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(vertical = Space.xxl)) {
                itemsIndexed(lyrics.lines) { i, line ->
                    val now = lyrics.synced && i == current
                    if (now && line.words.isNotEmpty()) {
                        // Karaoke: words already sung light up, the rest wait muted.
                        val annotated = androidx.compose.ui.text.buildAnnotatedString {
                            line.words.forEach { w ->
                                val sung = w.timeMs <= pos + 300
                                pushStyle(androidx.compose.ui.text.SpanStyle(color = if (sung) c.green else c.inkMuted))
                                append(w.text)
                                pop()
                            }
                        }
                        Text(
                            annotated,
                            style = Rl.type.title.copy(textDirection = TextDirection.Content),
                            modifier = Modifier.fillMaxWidth()
                                .clickable { AppGraph.player.seekTo(line.timeMs) }
                                .padding(vertical = Space.xs),
                        )
                        return@itemsIndexed
                    }
                    Text(
                        line.text.ifBlank { "♪" },
                        // Each line reads in its own direction (Arabic lines start on the right).
                        style = (if (lyrics.synced) Rl.type.title else Rl.type.body).copy(textDirection = TextDirection.Content),
                        color = if (!lyrics.synced || now) c.ink else c.inkMuted.copy(alpha = if (i < current) 0.55f else 0.8f),
                        modifier = Modifier.fillMaxWidth()
                            .clickable(enabled = lyrics.synced) { AppGraph.player.seekTo(line.timeMs) }
                            .padding(vertical = if (lyrics.synced) Space.xs else 2.dp),
                    )
                }
                item {
                    Text(stringResource(R.string.lyrics_source, lyrics.source), style = Rl.type.caption, color = c.inkMuted,
                        modifier = Modifier.fillMaxWidth().padding(top = Space.lg), textAlign = TextAlign.Start)
                }
            }
        }
    }
}

/** Spectrum bars from the Rust mixer, polled only while on screen. */
@Composable
private fun Visualizer() {
    val c = Rl.colors
    val bands by produceState(emptyList<Float>()) {
        while (isActive) {
            value = com.relentless.music.rust.RustShadow.spectrum()
            delay(50)
        }
    }
    Canvas(Modifier.fillMaxWidth().height(48.dp).padding(horizontal = Space.lg)) {
        if (bands.isEmpty()) return@Canvas
        val barW = size.width / bands.size
        bands.forEachIndexed { i, v ->
            val h = (v.coerceIn(0f, 1f) * size.height).coerceAtLeast(2f)
            drawRoundRect(
                color = c.green,
                topLeft = androidx.compose.ui.geometry.Offset(i * barW + barW * 0.2f, size.height - h),
                size = androidx.compose.ui.geometry.Size(barW * 0.6f, h),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(barW * 0.3f, barW * 0.3f),
            )
        }
    }
}
