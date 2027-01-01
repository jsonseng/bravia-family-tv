@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.braviafamily.tv.ui

import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.focus.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.input.key.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.braviafamily.tv.BraviaFamilyApp
import com.braviafamily.tv.data.db.*
import com.braviafamily.tv.data.repository.*
import com.braviafamily.tv.ui.theme.*
import kotlinx.coroutines.delay
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

private enum class Entrance(val route: String, val nameText: String, val title: String, val art: Art) {
    Live("tv", "看电视", "客厅电视直播", Art.Live),
    Opera(OPERA, "看潮剧", "潮剧专场", Art.Opera),
    Cinema(CINEMA, "夸克追剧", "夸克影院", Art.Cinema)
}

private val whisperShadow = Shadow(Color.Black.copy(.55f), Offset(0f, 2f), 10f)

@Composable private fun SettingsButton(modifier: Modifier, open: () -> Unit) {
    var holding by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    var hint by remember { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { holding = false; hint = false }
    LaunchedEffect(holding) {
        progress = 0f
        if (holding) {
            val start = withFrameMillis { it }
            while (progress < 1f) progress = withFrameMillis { (it - start) / 3000f }.coerceAtMost(1f)
            if (holding) { holding = false; open() }
        }
    }
    LaunchedEffect(hint) { if (hint) { delay(2600); hint = false } }
    Box(Modifier.size(34.dp), contentAlignment = Alignment.CenterEnd) {
        Control({ hint = true }, modifier.size(34.dp).onPreviewKeyEvent {
            val key = it.nativeKeyEvent
            if (key.keyCode !in listOf(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
                    KeyEvent.KEYCODE_NUMPAD_ENTER)) return@onPreviewKeyEvent false
            if (key.action == KeyEvent.ACTION_DOWN && key.repeatCount == 0) {
                holding = true
                hint = false
            }
            if (key.action == KeyEvent.ACTION_UP) {
                if (holding && !key.isCanceled) hint = true
                holding = false
            }
            true
        }, lift = Lift.Gear, rest = Color.White.copy(.13f), focus = { if (!it) { holding = false; hint = false } }) { ink, focused ->
            Box(Modifier.fillMaxSize().then(if (focused) Modifier else Modifier.topLight(17.dp, .5.dp, .22f)),
                contentAlignment = Alignment.Center) { Glyph(Symbol.Gear, 19.dp, tint = if (focused) ink else TextPrimary.copy(.86f), description = "设置") }
        }
        if (holding) Canvas(Modifier.size(34.dp)) {
            val gap = 4.dp.toPx()
            drawArc(TextPrimary, -90f, progress * 360, false, Offset(-gap, -gap),
                Size(size.width + gap * 2, size.height + gap * 2),
                style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
        }
        androidx.compose.animation.AnimatedVisibility(hint, Modifier.wrapContentSize(Alignment.CenterEnd, unbounded = true).offset(y = 47.dp), enter = fadeIn(), exit = fadeOut()) {
            Label("长按确认键 3 秒进入设置", Modifier.glass().padding(horizontal = 13.dp, vertical = 7.dp),
                type = Type.Meta, color = TextPrimary)
        }
    }
}

@Composable private fun TopBar(app: BraviaFamilyApp, modifier: Modifier, settings: () -> Unit) {
    var now by remember { mutableStateOf(LocalDateTime.now()) }
    LaunchedEffect(Unit) { while (true) { now = LocalDateTime.now(); delay(5000) } }
    val network = remember(now) { app.networkLabel() }
    Row(Modifier.fillMaxWidth().padding(top = 22.dp, end = 52.dp).zIndex(12f),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(11.dp, Alignment.End)) {
        Label(now.format(DateTimeFormatter.ofPattern("HH:mm")), size = 21, color = Color.White.copy(.92f), shadow = whisperShadow)
        Label(now.format(DateTimeFormatter.ofPattern("M月d日 E", Locale.CHINA)), type = Type.Meta, size = 13,
            color = Color.White.copy(.62f))
        if (network == "离线") Label(network, type = Type.Meta)
        Dot(if (network == "离线") Television else OperaGreen.copy(.82f), 5.dp)
        SettingsButton(modifier, settings)
    }
}

@Composable private fun DockLabel(entry: Entrance, count: Int, port: Int, key: Int, active: Boolean) {
    Row(Modifier.width(214.dp).height(21.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)) {
        KeyColors.getOrNull(key)?.let { Dot(it, 6.dp) }
        Label(entry.nameText, fontSp = if (active) 15.5f else 14.5f,
            weight = if (active) FontWeight.SemiBold else FontWeight.Medium,
            color = Color.White.copy(if (active) 1f else .52f), shadow = if (active) whisperShadow else null)
        if (active && (entry == Entrance.Live || count > 0)) {
            Label(if (entry == Entrance.Live) "HDMI $port" else "$count 部",
                type = Type.Meta, size = 12, color = Color.White.copy(.62f))
        }
    }
}

@Composable private fun Hero(entry: Entrance, item: Spotlight?, port: Int, key: Int, count: Int) {
    val show = item?.show
    val episode = show?.takeIf { it.episodes.size > 1 }?.let { episodeLabel(it.resume) }
    val eyebrow = when {
        show != null -> listOfNotNull(if (show.resumeWatch?.ended == false) "继续观看" else "我的片库", episode).joinToString("  ·  ")
        entry == Entrance.Live -> "HDMI $port  ·  实时电视直播"
        entry == Entrance.Opera -> "潮剧专场  ·  夸克直连"
        else -> "4K 私人影院  ·  夸克直连"
    }
    val caption = when {
        show != null -> show.subtitle().ifBlank { "按确认键观看" }
        entry == Entrance.Live -> "按确认键直达高清电视信号源，即刻收看实时频道"
        count > 0 -> "向上选择最近剧目直接续播，或按确认键进入片库"
        entry == Entrance.Opera -> "在家听好戏，重温经典唱段"
        else -> "从夸克网盘，直达你的私人片库"
    }
    Column(Modifier.padding(start = 52.dp).width(when (count) {
        3 -> 348.dp
        2 -> 510.dp
        else -> 640.dp
    })) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            KeyColors.getOrNull(key)?.let { Dot(it, 6.dp) }
            Label(eyebrow, fontSp = 12.5f, color = Color.White.copy(.78f), weight = FontWeight.SemiBold, spacing = .6f)
        }
        Label(show?.title ?: entry.title, Modifier.padding(top = 6.dp), type = Type.Hero,
            color = Color.White, lines = 2)
        Label(caption, Modifier.padding(top = 8.dp), type = Type.Body, fontSp = 14.5f,
            color = Color.White.copy(.76f), shadow = whisperShadow)
    }
}

@Composable private fun PreviewRow(
    items: List<Spotlight>, top: List<FocusRequester>, dock: FocusRequester, admin: FocusRequester,
    focus: (Int) -> Unit, choose: (Show) -> Unit
) {
    Row(Modifier.padding(end = 52.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        items.forEachIndexed { i, item ->
            val show = item.show
            TvOsCard({ choose(show) }, Modifier.size(152.dp, 86.dp).focusRequester(top[i]).focusProperties {
                up = admin
                down = dock
                left = top.getOrNull(i - 1) ?: FocusRequester.Cancel
                right = if (i < items.lastIndex) top[i + 1] else FocusRequester.Cancel
            }, radius = 12.dp, focus = { if (it) focus(i) }) {
                Box(Modifier.matchParentSize().artworkFill(show.title))
                RemotePhoto(item.scene)
                Box(Modifier.matchParentSize().background(bottomScrim))
                Column(Modifier.align(Alignment.BottomStart).padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val suffix = if (show.episodes.size > 1) " · " + episodeLabel(show.resume) else ""
                    Label(show.title + suffix, size = 12, weight = FontWeight.SemiBold,
                        color = Color.White.copy(.92f), shadow = whisperShadow)
                    Progress((show.resumeWatch?.percent() ?: 0) / 100f, height = 3.dp)
                }
            }
        }
    }
}

@Composable fun HomeScreen(
    app: BraviaFamilyApp, data: Catalog, opera: List<Show>, cinema: List<Show>, start: Int,
    open: (Show) -> Unit, play: (Show, Entry) -> Unit, navigate: (Int) -> Unit, settings: () -> Unit
) {
    val config by app.settings.current.collectAsState()
    val lists = remember(opera, cinema, data.movies) {
        listOf(emptyList(), showcase(opera, data), showcase(cinema, data))
    }
    var index by remember { mutableIntStateOf(start) }
    var preview by remember { mutableIntStateOf(-1) }
    val dock = remember { List(3) { FocusRequester() } }
    var activeDock by remember { mutableIntStateOf(start) }
    val top = remember { List(PREVIEW_LIMIT) { FocusRequester() } }
    val admin = remember { FocusRequester() }
    val shelf = remember { FocusRequester() }
    var below by remember { mutableStateOf(false) }
    var rowsMounted by remember { mutableStateOf(false) }
    val slide by animateFloatAsState(if (below) 1f else 0f, tween(340), label = "shelves",
        finishedListener = { if (it == 0f) rowsMounted = false })
    val entry = Entrance.entries[index]
    val items = lists[index]
    val item = items.getOrNull(preview)
    val hasLibrary = opera.isNotEmpty() || cinema.isNotEmpty()
    fun choose(show: Show) {
        if (show.resumeWatch?.ended == false || show.episodes.size == 1 && show.resume.kind == OPERA) play(show, show.resume)
        else open(show)
    }
    BackHandler(below || preview >= 0) { dock[index].requestFocus() }
    Box(Modifier.fillMaxSize().background(CanvasBlack)) {
        Scene(entry.art, item?.scene ?: items.firstOrNull()?.movie?.backdrop.orEmpty())
        Box(Modifier.fillMaxSize().graphicsLayer { translationY = -size.height * slide }) {
            TopBar(app, Modifier.focusRequester(admin).focusProperties {
                down = if (items.isEmpty()) dock[index] else top[preview.coerceIn(0, items.lastIndex)]
            }, settings)
            Box(Modifier.fillMaxSize().padding(bottom = 222.dp), contentAlignment = Alignment.BottomStart) {
                Crossfade(entry to item, animationSpec = tween(170), label = "spotlight") { (source, selected) ->
                    Hero(source, selected, config.port, config.keys.indexOf(source.route), lists[source.ordinal].size)
                }
                Box(Modifier.align(Alignment.BottomEnd)) {
                    PreviewRow(items, top, dock[index], admin, { preview = it }, ::choose)
                }
            }
            Row(Modifier.align(Alignment.BottomCenter).padding(start = 52.dp, end = 52.dp, bottom = 46.dp)
                .fillMaxWidth().height(148.dp).tray(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(36.dp, Alignment.CenterHorizontally)) {
                Entrance.entries.forEachIndexed { n, tile ->
                    val bitmap = LocalTiles.current.getValue(tile.art)
                    TvOsCard({ navigate(n) }, Modifier.size(214.dp, 120.dp).focusRequester(dock[n]).onPreviewKeyEvent { e ->
                            if (hasLibrary && e.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_DPAD_DOWN &&
                                e.nativeKeyEvent.action == KeyEvent.ACTION_DOWN) {
                                if (rowsMounted) shelf.requestFocus() else rowsMounted = true
                                true
                            } else false
                        }.focusProperties {
                            up = if (lists[n].isEmpty()) admin else top[0]
                            down = FocusRequester.Cancel
                            left = dock.getOrNull(n - 1) ?: FocusRequester.Cancel
                            right = dock.getOrNull(n + 1) ?: FocusRequester.Cancel
                        }, n == start, Lift.Dock, 16.dp, { focused ->
                            if (focused) {
                                activeDock = n
                                index = n
                                preview = -1
                                below = false
                            } else if (activeDock == n) activeDock = -1
                        }) {
                        Image(bitmap, tile.nameText, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    }
                }
            }
            Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(36.dp),
                horizontalArrangement = Arrangement.spacedBy(36.dp, Alignment.CenterHorizontally)) {
                Entrance.entries.forEachIndexed { n, tile ->
                    DockLabel(tile, if (n == 1) opera.size else cinema.size, config.port,
                        config.keys.indexOf(tile.route), activeDock == n)
                }
            }
        }
        if (hasLibrary && rowsMounted) {
            LaunchedEffect(Unit) { withFrameNanos { }; shelf.requestFocus() }
            val next = remember(opera, cinema) { (opera + cinema).upNext() }
            val useOpera = opera.isNotEmpty() && (index != 2 || cinema.isEmpty())
            Column(Modifier.fillMaxSize().graphicsLayer { translationY = size.height * (1 - slide) }
                .background(CanvasDeep.copy(.89f)).padding(top = 26.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (next.isNotEmpty()) {
                    HomeRow("继续观看", next, data, Modifier.focusRequester(shelf).focusProperties { up = dock[index] },
                        resume = true, focus = { below = true }) { play(it, it.resume) }
                }
                HomeRow(if (useOpera) "潮剧精选" else "影院片库", if (useOpera) opera else cinema, data,
                    if (next.isEmpty()) Modifier.focusRequester(shelf).focusProperties { up = dock[index] } else Modifier,
                    portrait = !useOpera, focus = { below = true }, choose = ::choose)
            }
        }
    }
}

@Composable private fun HomeRow(
    title: String, shows: List<Show>, data: Catalog, modifier: Modifier, portrait: Boolean = false,
    resume: Boolean = false, focus: () -> Unit, choose: (Show) -> Unit
) {
    Label(title, Modifier.padding(start = 56.dp), Type.Section)
    LazyRow(modifier, contentPadding = PaddingValues(horizontal = 56.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(22.dp)) {
        itemsIndexed(shows, key = { _, entry -> entry.resume.kind + ":" + entry.id }) { i, show ->
            LibraryPoster(show.spotlight(data), Modifier.width(if (portrait) 122.dp else 238.dp).rowEdges(i, shows.size),
                portrait = portrait, compact = portrait, resume = resume, focus = focus) { choose(show) }
        }
    }
}
