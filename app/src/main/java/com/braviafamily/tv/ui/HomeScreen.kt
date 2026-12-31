package com.braviafamily.tv.ui

import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.key.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.braviafamily.tv.BraviaFamilyApp
import com.braviafamily.tv.data.db.*
import com.braviafamily.tv.data.repository.*
import kotlinx.coroutines.delay
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

private val routes = listOf("tv", OPERA, CINEMA)
private val names = listOf("看电视", "看潮剧", "夸克追剧")
private val buttons = listOf("红键", "绿键", "黄键", "蓝键")
private val accents = listOf(Red, Jade, Gold, Sky)

@Composable private fun SettingsPill(modifier: Modifier, open: () -> Unit) {
    var holding by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    var hint by remember { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { holding = false }
    LaunchedEffect(holding) {
        progress = 0f
        if (holding) {
            val start = withFrameMillis { it }
            while (progress < 1f) {
                progress = withFrameMillis { (it - start) / 3000f }.coerceAtMost(1f)
            }
            if (holding) { holding = false; open() }
        }
    }
    LaunchedEffect(hint) { if (hint) { delay(2600); hint = false } }
    GlassControl({ hint = true }, modifier.onPreviewKeyEvent {
        val key = it.nativeKeyEvent
        if (key.keyCode !in listOf(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
                KeyEvent.KEYCODE_NUMPAD_ENTER)) return@onPreviewKeyEvent false
        if (key.action == KeyEvent.ACTION_DOWN && key.repeatCount == 0) holding = true
        if (key.action == KeyEvent.ACTION_UP) {
            if (holding && !key.isCanceled) hint = true
            holding = false
        }
        true
    }, onFocus = { if (!it) { holding = false; hint = false } }) { ink ->
        Row(Modifier.height(38.dp).padding(horizontal = 15.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            CircularProgressIndicator(progress = { progress }, modifier = Modifier.size(17.dp),
                color = ink, trackColor = ink.copy(.36f), strokeWidth = 2.dp)
            Label(if (hint || holding) "长按确认键 3 秒" else "设置", size = 16, color = ink)
        }
    }
}

@Composable private fun TopBar(app: BraviaFamilyApp, modifier: Modifier, settings: () -> Unit) {
    val account by app.api.account.collectAsState()
    var now by remember { mutableStateOf(LocalDateTime.now()) }
    LaunchedEffect(Unit) { while (true) { now = LocalDateTime.now(); delay(5000) } }
    Row(Modifier.fillMaxWidth().padding(top = 24.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Label(now.format(DateTimeFormatter.ofPattern("HH:mm")), size = 28, weight = FontWeight.SemiBold, shadow = true)
        Label(now.format(DateTimeFormatter.ofPattern("M月d日 E", Locale.CHINA)), size = 18, color = White.copy(.78f), shadow = true)
        Spacer(Modifier.weight(1f))
        val network = remember(now) { app.networkLabel() }
        Badge(network, dot = if (network == "离线") Soft else if (account == null) Color(0xffe8c99a) else Jade,
            size = 14, background = White.copy(.10f))
        SettingsPill(modifier, settings)
    }
}

@Composable private fun Editorial(art: Art, item: Spotlight, port: Int, button: Int, operaBound: Boolean, modifier: Modifier) {
    val watch = item.show?.recent
    val section = when (art) {
        Art.Live -> "客厅直播"
        Art.Opera -> "潮剧专场"
        Art.Cinema -> "4K 个人影院"
    }
    val note = when {
        art == Art.Live -> "电视信号源 · HDMI " + port
        item.show != null -> if (watch == null) "我的片单" else "接着上次看"
        art == Art.Opera -> if (operaBound) "已绑定目录 · 经典戏单" else "绑定夸克后展示你的片单"
        item.cover.isEmpty() -> "夸克网盘 · 原画直连"
        else -> "热门电影与剧集"
    }
    val info = when {
        item.show != null -> listOfNotNull(
            if (item.show.episodes.size > 1) episodeLabel(item.show.resume) else null,
            item.badge.takeIf { it.isNotBlank() }).joinToString(" · ")
        item.cover.isEmpty() -> if (art == Art.Opera) "经典潮剧选粹" else "按确认键进入"
        else -> listOfNotNull(if (art == Art.Live) "近期热播国产剧" else "豆瓣热门",
            if (item.rating.isBlank()) null else "★ " + item.rating, item.badge.ifBlank { null }).joinToString(" · ")
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(9.dp, Alignment.CenterVertically)) {
        Badge(if (button < 0) section else buttons[button] + " · " + section, dot = accents.getOrNull(button),
            background = White.copy(.12f), size = 15)
        val size = when (item.title.length) { in 1..5 -> 44; 6 -> 37; else -> 29 }
        Label(item.title, size = size, lines = 2, bold = true, shadow = true)
        Label(note, size = 18, color = White.copy(.92f), shadow = true)
        if (watch != null && watch.duration > 0) {
            Progress(watch.percent() / 100f, White, 4.dp)
            Label("剩余 " + clock(watch.duration - watch.position), size = 15, color = Soft)
        } else if (info.isNotBlank()) Label(info, color = White.copy(.78f), size = 15, shadow = true)
    }
}

@Composable private fun DockCard(
    index: Int, button: Int, item: Spotlight?, port: Int, modifier: Modifier,
    initial: Boolean, focus: () -> Unit, click: () -> Unit
) {
    PosterFrame(click, modifier.aspectRatio(16f / 9.5f), initial, onFocus = { if (it) focus() }) {
        Photo(Art.entries[index])
        RemotePhoto(item?.scene.orEmpty(), landscape = true)
        Box(Modifier.matchParentSize().background(bottomScrim))
        if (button >= 0) Badge(buttons[button], Modifier.padding(14.dp), accents[button], background = Ink.copy(.56f))
        Column(Modifier.align(Alignment.BottomStart).padding(horizontal = 18.dp, vertical = 14.dp)) {
            Label(names[index], size = 26, bold = true, shadow = true)
            Label(when (index) {
                0 -> "电视信号源 · HDMI " + port
                1 -> item?.title ?: "经典潮剧 · 大字续播"
                else -> item?.title ?: "4K HDR · 个人影院"
            }, size = 15, color = Color(0xffe2e8f0), shadow = true)
        }
        item?.show?.recent?.let {
            Box(Modifier.align(Alignment.BottomCenter).padding(horizontal = 18.dp, vertical = 6.dp)) {
                Progress(it.percent() / 100f, White, 3.dp)
            }
        }
    }
}

@Composable private fun Guide(keys: List<String>, synced: Boolean) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(19.dp),
        verticalAlignment = Alignment.CenterVertically) {
        keys.forEachIndexed { i, route ->
            if (route in routes) Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(7.dp).background(accents[i], CircleShape))
                Label("  " + buttons[i] + names[routes.indexOf(route)], size = 14, color = White.copy(.68f))
            }
        }
        Spacer(Modifier.weight(1f))
        Label(if (synced) "向上浏览海报，向下继续观看" else "方向键选择，确认键进入", size = 14, color = White.copy(.68f))
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable fun HomeScreen(
    app: BraviaFamilyApp, data: Catalog, opera: List<Show>, cinema: List<Show>, start: Int,
    open: (Show) -> Unit, play: (Show, Entry) -> Unit, navigate: (Int) -> Unit, settings: () -> Unit
) {
    val config by app.settings.current.collectAsState()
    val domestic by app.trending.domestic.collectAsState()
    val trending by app.trending.cinema.collectAsState()
    val featured = remember(opera, cinema) { (opera + cinema).featured().take(24) }
    val lists = remember(opera, cinema, data.movies, domestic, trending) {
        listOf(showcase("tv", emptyList(), data, domestic), showcase(OPERA, opera, data, emptyList()),
            showcase(CINEMA, cinema, data, trending))
    }
    var index by remember { mutableIntStateOf(start) }
    var poster by remember { mutableIntStateOf(0) }
    val dock = remember { List(3) { FocusRequester() } }
    val top = remember { List(5) { FocusRequester() } }
    val admin = remember { FocusRequester() }
    val shelf = remember { FocusRequester() }
    var below by remember { mutableStateOf(false) }
    val slide by animateFloatAsState(if (below) 1f else 0f, tween(360), label = "shelf")
    val selected = lists[index][poster]
    val art = Art.entries[index]
    fun choose(show: Show) {
        if (show.recent != null || show.episodes.size == 1 && show.resume.kind == OPERA) play(show, show.resume)
        else open(show)
    }
    BackHandler(below) { dock[index].requestFocus() }
    Box(Modifier.fillMaxSize()) {
        Scene(art, selected.scene, ambient = true)
        Column(Modifier.fillMaxSize().graphicsLayer { translationY = -242.dp.toPx() * slide }
            .padding(horizontal = 56.dp)) {
            TopBar(app, Modifier.focusRequester(admin).focusProperties { down = top[poster] }, settings)
            Row(Modifier.weight(1f).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Crossfade(Triple(art, selected, config.keys.indexOf(routes[index])), Modifier.width(230.dp),
                    tween(420), label = "editorial") { (source, item, button) ->
                    Editorial(source, item, config.port, button, config.opera.isNotEmpty(), Modifier.fillMaxSize())
                }
                lists[index].forEachIndexed { n, item ->
                    TopPoster(item, art, n, Modifier.weight(1f).focusRequester(top[n]).focusProperties {
                        up = admin
                        down = dock[index]
                        left = top.getOrNull(n - 1) ?: FocusRequester.Cancel
                        right = top.getOrNull(n + 1) ?: FocusRequester.Cancel
                    }, { poster = n }) {
                        if (item.show != null) choose(item.show) else navigate(index)
                    }
                }
            }
            Box {
                Box(Modifier.matchParentSize().graphicsLayer { scaleX = 1.05f; scaleY = 1.20f }
                    .glass(RoundedCornerShape(25.dp), White.copy(.055f)))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                    names.indices.forEach { i ->
                        DockCard(i, config.keys.indexOf(routes[i]), lists[i].firstOrNull { it.show != null }, config.port,
                            Modifier.weight(1f).focusRequester(dock[i]).focusProperties {
                                up = top[if (index == i) poster else 0]
                                down = if (featured.isEmpty()) FocusRequester.Cancel else shelf
                                left = dock.getOrNull(i - 1) ?: FocusRequester.Cancel
                                right = dock.getOrNull(i + 1) ?: FocusRequester.Cancel
                            }, i == start, {
                                below = false
                                if (index != i) poster = 0
                                index = i
                            }) { navigate(i) }
                    }
                }
            }
            Box(Modifier.fillMaxWidth().height(68.dp), contentAlignment = Alignment.Center) {
                Guide(config.keys, featured.isNotEmpty())
            }
        }
        if (featured.isNotEmpty()) {
            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(242.dp)
                .graphicsLayer { translationY = size.height * (1 - slide) }) {
                Label("继续观看与精选海报", Modifier.padding(start = 56.dp), size = 22, bold = true)
                LazyRow(Modifier.focusRequester(shelf).focusProperties { up = dock[index] },
                    horizontalArrangement = Arrangement.spacedBy(24.dp),
                    contentPadding = PaddingValues(horizontal = 56.dp, vertical = 18.dp)) {
                    items(featured, key = { it.resume.kind + ":" + it.id }) { show ->
                        LibraryPoster(show.spotlight(data), Modifier.width(252.dp).focusProperties { up = dock[index] },
                            focus = { below = true }) { choose(show) }
                    }
                }
            }
        }
    }
}
