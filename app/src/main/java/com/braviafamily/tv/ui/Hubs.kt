package com.braviafamily.tv.ui

import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.braviafamily.tv.data.prefs.OperaSort
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import com.braviafamily.tv.player.QueueSource
import kotlinx.coroutines.launch
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.focus.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import com.braviafamily.tv.R
import androidx.compose.ui.unit.*
import com.braviafamily.tv.BraviaFamilyApp
import com.braviafamily.tv.data.db.*
import com.braviafamily.tv.data.prefs.Root
import com.braviafamily.tv.data.repository.*
import com.braviafamily.tv.ui.theme.*

// A focus request is consumed once. A rebind of the same card must not pull focus off the toolbar.
private class CardFocus(initial: String, request: Boolean) {
    var id by mutableStateOf(initial)
    var pending by mutableStateOf(request)
    var index = 0

    fun claim(key: String, position: Int) {
        id = key
        index = position
        pending = false
    }
}

@Composable private fun rememberCardFocus(
    ids: List<String>, returnId: String, grid: LazyGridState, header: Boolean,
    focusFirst: Boolean = true
): CardFocus {
    val focus = remember {
        val initial = returnId.ifEmpty { if (focusFirst) ids.firstOrNull().orEmpty() else "" }
        CardFocus(initial, !header)
    }
    val onToolbar by rememberUpdatedState(header)
    LaunchedEffect(ids) {
        if (header || ids.isEmpty()) return@LaunchedEffect
        val target = ids.indexOf(focus.id)
        if (target < 0 && !focusFirst && focus.id.isEmpty()) return@LaunchedEffect
        val next = if (target < 0) focus.index.coerceIn(ids.indices) else target
        val changed = focus.id != ids[next]
        focus.id = ids[next]
        focus.index = next
        // LazyGrid holds the first visible stable key and pixel offset. Only intervene for a
        // deleted item or a move outside the viewport (e.g. a newly watched title moved up).
        withFrameNanos { }
        if (focus.id != ids[next] || onToolbar) return@LaunchedEffect
        val offscreen = grid.layoutInfo.visibleItemsInfo.none { it.index == next }
        if (offscreen) grid.scrollToItem(next)
        if (offscreen || changed) focus.pending = true
    }
    return focus
}

@Composable fun OperaHubScreen(app: BraviaFamilyApp, snapshot: LibrarySnapshot,
                               open: (Show, QueueSource) -> Unit, play: (Entry, Boolean, QueueSource) -> Unit, home: () -> Unit) =
    Hub(app, snapshot, OPERA, snapshot.opera, open, play, home)

@Composable fun CinemaHubScreen(app: BraviaFamilyApp, snapshot: LibrarySnapshot,
                                open: (Show, QueueSource) -> Unit, play: (Entry, Boolean, QueueSource) -> Unit, home: () -> Unit) =
    Hub(app, snapshot, CINEMA, snapshot.cinema, open, play, home)

@Composable internal fun WarmFocus(app: BraviaFamilyApp, entry: Entry?) {
    if (entry == null) return
    androidx.lifecycle.compose.LifecycleResumeEffect(entry.fid, entry.updatedAt) {
        app.fast.focus(entry)
        onPauseOrDispose { app.fast.blur(entry) }
    }
}

private val operaTabs = listOf("精选", "新入未看", "常看热门", "最近看过", "目录", "搜索")
private val cinemaTabs = listOf("推荐", "新入未看", "常看热门", "继续观看", "目录", "搜索")
private const val SHELF_LIMIT = 12

private data class Shelf(val tab: Int, val title: String, val shows: List<Show>, val color: Color, val hint: String) {
    val resume get() = tab == 3
    val seeAll get() = !resume && shows.size > SHELF_LIMIT
    val cards = if (resume) shows else shows.take(SHELF_LIMIT)
}

private typealias Choose = (Show, List<Show>, String, Boolean, Boolean) -> Unit

@Composable private fun Hub(app: BraviaFamilyApp, snapshot: LibrarySnapshot, kind: String, shows: List<Show>,
                            open: (Show, QueueSource) -> Unit, play: (Entry, Boolean, QueueSource) -> Unit, home: () -> Unit) {
    var target by remember { mutableStateOf<Entry?>(null) }
    WarmFocus(app, target)
    val data = snapshot.catalog
    val opera = kind == OPERA
    val tabs = if (opera) operaTabs else cinemaTabs
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var folder by rememberSaveable { mutableStateOf("") }
    var ancestry by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    var search by rememberSaveable { mutableStateOf("") }
    var returnId by rememberSaveable { mutableStateOf("") }
    var header by remember { mutableStateOf(false) }
    val raw = tab == 4
    val searching = tab == 5
    val sync by app.repo.channel(kind).collectAsState()
    val config = snapshot.settings
    val roots = config.roots(kind)
    val activeTab = remember { FocusRequester() }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(kind) {
        app.repo.syncChannel(kind)
        while (true) { kotlinx.coroutines.delay(60_000); now = System.currentTimeMillis() }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        now = System.currentTimeMillis()
        app.repo.syncChannel(kind, cooldownMs = 60_000)
    }
    val unseen = remember(shows) { shows.filter { it.isUnwatched }.sortedWith(showOrder(OperaSort.RECENT_ADDED)) }
    val fresh = remember(unseen, now) { unseen.count { it.isNewUnwatched(now) } }
    val frequent = remember(shows) { shows.filter { it.isFrequent }.sortedWith(hotComparator()) }
    val unfinished = remember(shows) { shows.upNext() }
    val wall = remember(shows, tab, search) {
        when (tab) {
            1 -> unseen
            2 -> frequent
            3 -> if (opera) shows.filterNot { it.isUnwatched }.sortedByDescending { it.lastWatchedAt } else unfinished
            5 -> shows.filter { it.matches(search) }
            else -> shows
        }
    }
    fun browse() { app.repo.syncChannel(kind, cooldownMs = 20_000) }
    fun refresh() { app.repo.syncChannel(kind, force = true) }
    fun toolbar() { header = true; target = null }
    fun select(n: Int) {
        if (n == 4) browse()
        if (n != tab || folder.isNotEmpty()) {
            target = null
            header = false
            returnId = ""
            tab = n
            folder = ""
            ancestry = emptyList()
        }
    }
    fun focused(file: Entry?) { target = file; header = false }
    fun choose(show: Show, row: List<Show>, label: String, resume: Boolean, details: Boolean) {
        returnId = "$label:${show.id}"
        val source = QueueSource.row(label, row)
        val match = if (opera && searching) show.matchedEpisode(search) else null
        when {
            details -> open(show, source)
            match != null -> play(match, !match.isInProgress(show.watch(match)), source)
            resume || opera && show.episodes.size == 1 -> play(show.resume, show.smartResume.fromStart, source)
            else -> open(show, source)
        }
    }
    Box(Modifier.fillMaxSize()) {
        Atmosphere(opera && !raw)
        Column(Modifier.fillMaxSize()) {
            HubBar(opera, shows.size, tab, activeTab, sync, fresh > 0, frequent.isNotEmpty(), ::refresh, ::toolbar, ::select)
            if (raw) {
                val index = remember(kind, data.items, shows, roots) { FolderIndex(kind, data.items, shows, roots) }
                LaunchedEffect(index, folder) {
                    val path = index.lineage(folder)
                    if (folder.isNotEmpty() && path.isEmpty()) {
                        folder = ancestry.firstOrNull { index.lineage(it).isNotEmpty() }.orEmpty()
                        returnId = ""
                    } else ancestry = ArrayList(path)
                }
                fun up() {
                    returnId = folder
                    folder = index.parent(folder)
                    header = false
                    browse()
                }
                BackHandler(folder.isNotEmpty()) { up() }
                key(folder) {
                    Folders(index, folder, returnId, activeTab, header, { header = false },
                        { if (folder.isBlank()) activeTab.requestFocus() else up() }) { file ->
                        if (file.folder) {
                            returnId = ""
                            folder = file.fid
                        } else {
                            returnId = file.fid
                            play(file, false, QueueSource("目录浏览", directory = folder))
                        }
                    }
                }
            } else key(tab) {
                when {
                    shows.isEmpty() ->
                        EmptyLibrary(opera, roots, sync.description(), sync.busy, activeTab, ::refresh, !header,
                            if (tab == 0) "返回主页" else "返回${tabs.first()}") {
                            if (tab == 0) home() else select(0)
                        }
                    tab == 0 -> {
                        val shelves = remember(unseen, frequent, unfinished) {
                            listOf(Shelf(1, "新入未看", unseen, OperaGreen, "最新加入，优先看没看过的"),
                                Shelf(2, "常看热门", frequent, CinemaGold, "重复播放 2 次以上与置顶精选"),
                                Shelf(3, "继续观看", unfinished, TextSecondary, "接着上次进度看")).filter { it.shows.isNotEmpty() }
                        }
                        Discovery(app, data, opera, shelves, shows, if (opera) config.operaSort else config.cinemaSort,
                            now, activeTab, header, returnId, ::focused, ::toolbar, ::select, ::choose)
                    }
                    tab in 1..2 && wall.isEmpty() -> EmptyShelf(tab, tabs.first(), activeTab, !header, ::select)
                    else -> {
                        val firstResult = remember { FocusRequester() }
                        if (searching) SearchBar(search, activeTab, opera, returnId.isEmpty(),
                            firstResult.takeIf { wall.isNotEmpty() }, ::toolbar) { search = it; returnId = "" }
                        if (tab in 1..2) {
                            val summary = if (tab == 1) "共 ${unseen.size} 部尚未观看 · 按加入时间从新到旧排列" +
                                if (fresh > 0) " · 其中 $fresh 部为近两周新加入" else ""
                            else "共 ${frequent.size} 部常看热门 · 按置顶与重播次数排序"
                            Label(summary, Modifier.padding(start = 48.dp, bottom = 10.dp), Type.Meta)
                        }
                        val grid = rememberLazyGridState()
                        val ids = remember(wall) { wall.map { it.id } }
                        val focus = rememberCardFocus(ids, returnId.removePrefix(tabs[tab] + ":"), grid, header, !searching)
                        val query = if (searching) search else ""
                        LaunchedEffect(query) { if (searching && returnId.isEmpty()) grid.scrollToItem(0) }
                        if (wall.isEmpty()) {
                            if (!searching && !header) LaunchedEffect(Unit) { activeTab.requestFocus() }
                            Box(Modifier.fillMaxSize().padding(bottom = 90.dp), contentAlignment = Alignment.Center) {
                                Label(if (!searching) "还没有观看记录" else if (query.isBlank()) "片库暂无影片" else "没有找到匹配的影片",
                                    type = Type.Section, color = TextSecondary)
                            }
                        } else {
                            val columns = if (opera) 3 else 4
                            LazyVerticalGrid(GridCells.Fixed(columns), state = grid,
                                contentPadding = PaddingValues(start = 48.dp, end = 48.dp, top = 10.dp, bottom = 20.dp),
                                horizontalArrangement = Arrangement.spacedBy(if (opera) 24.dp else 22.dp),
                                verticalArrangement = Arrangement.spacedBy(22.dp)) {
                                itemsIndexed(wall, key = { _, show -> show.id }) { i, show ->
                                    val card = Modifier.fillMaxWidth().rowEdges(i, wall.size, columns)
                                        .then(if (searching && i == 0) Modifier.focusRequester(firstResult) else Modifier)
                                        .focusProperties { if (!searching && i < columns) up = activeTab }
                                    HubPoster(app, show, data, card, focus.pending && focus.id == show.id,
                                        now, query, false, { focus.claim(show.id, i); focused(it) }) { details ->
                                        choose(show, wall, tabs[tab], false, details)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable private fun HubPoster(
    app: BraviaFamilyApp, show: Show, data: Catalog, modifier: Modifier, initial: Boolean, now: Long, query: String,
    resume: Boolean, focused: (Entry) -> Unit, imageHeight: Dp? = null, choose: (Boolean) -> Unit
) {
    val opera = show.kind == OPERA
    val keys = if (!opera) Modifier else Modifier.onPreviewKeyEvent { event ->
        val key = event.nativeKeyEvent
        val confirm = key.keyCode == KeyEvent.KEYCODE_DPAD_CENTER || key.keyCode == KeyEvent.KEYCODE_ENTER
        if (!confirm && key.keyCode != KeyEvent.KEYCODE_MENU) return@onPreviewKeyEvent false
        if (key.action == KeyEvent.ACTION_UP && !key.isCanceled) {
            if (confirm && key.eventTime - key.downTime >= android.view.ViewConfiguration.getLongPressTimeout()) {
                app.scope.launch { app.repo.db.togglePinned(show.id) }
            } else choose(!confirm)
        }
        true
    }
    LibraryPoster(show.spotlight(data), modifier.then(keys), initial, portrait = !opera && !resume,
        query = query, resume = resume, nowMillis = now, imageHeight = imageHeight,
        focus = { focused(if (opera) show.matchedEpisode(query) ?: show.resume else show.resume) }) { choose(false) }
}

@Composable private fun EmptyShelf(tab: Int, firstTab: String, active: FocusRequester, initial: Boolean, select: (Int) -> Unit) {
    Box(Modifier.fillMaxSize().padding(bottom = 62.dp), contentAlignment = Alignment.Center) {
        Column(Modifier.glass(RoundedCornerShape(24.dp)).padding(32.dp).focusProperties { up = active },
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Label(if (tab == 1) "当前片库已全部看过" else "还没有常看热门记录", type = Type.Section)
            Label(if (tab == 1) "新加入的作品会自动出现在这里" else "重复播放同一部作品 2 次以上（或潮剧长按置顶）后会自动归类到这里",
                type = Type.Meta)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (tab == 1) {
                    Pill("浏览常看热门", initial = initial) { select(2) }
                    Pill("返回$firstTab") { select(0) }
                } else Pill("去看看新入未看", initial = initial) { select(1) }
            }
        }
    }
}

@Composable private fun Discovery(
    app: BraviaFamilyApp, data: Catalog, opera: Boolean, shelves: List<Shelf>, shows: List<Show>, order: OperaSort,
    now: Long, active: FocusRequester, header: Boolean, returnId: String, focused: (Entry?) -> Unit,
    toolbar: () -> Unit, select: (Int) -> Unit, choose: Choose
) {
    val title = if (opera) "全部潮剧" else "全部片库"
    val columns = if (opera) 3 else 4
    val gridRows = remember(shows) { shows.chunked(columns) }
    val sort = remember { FocusRequester() }
    val state = rememberLazyListState()
    // Keep the row as well as the show. A title may appear on several shelves.
    fun firstKey(): String = shelves.firstOrNull()?.let { "${it.title}:${it.cards.first().id}" }
        ?: "$title:${shows.first().id}"
    var requested by remember { mutableStateOf(returnId.ifEmpty { firstKey() }) }
    var pending by remember { mutableStateOf(!header) }
    var activeRow by remember { mutableIntStateOf(-1) }
    LaunchedEffect(shows, shelves, header) {
        if (header || requested.isEmpty()) return@LaunchedEffect
        val shelf = shelves.indexOfFirst { row -> row.cards.any { "${row.title}:${it.id}" == requested } }
        val gridIndex = if (shelf >= 0) -1 else shows.indexOfFirst { "$title:${it.id}" == requested }
        val row = when {
            shelf >= 0 -> shelf
            gridIndex >= 0 -> shelves.size + 1 + gridIndex / columns
            else -> {
                requested = firstKey()
                pending = true
                0
            }
        }
        if (activeRow >= 0 && activeRow != row) pending = true
        if (!pending) return@LaunchedEffect
        withFrameNanos { }
        if (!pending) return@LaunchedEffect
        if (row == 0 || shelves.isEmpty() && row == 1) state.scrollToItem(0)
        else if (state.layoutInfo.visibleItemsInfo.none { it.index == row }) state.scrollToItem(row)
    }
    fun claim(id: String, row: Int, file: Entry?) {
        requested = id
        activeRow = row
        pending = false
        focused(file)
    }
    LazyColumn(state = state, contentPadding = PaddingValues(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(22.dp)) {
        itemsIndexed(shelves, key = { _, row -> row.title }) { n, row ->
            Column {
                Row(Modifier.padding(horizontal = 48.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    Dot(row.color, 5.dp)
                    Label(row.title, type = Type.Section)
                    Label("${row.shows.size} 部", Modifier.background(row.color.copy(.16f), CircleShape)
                        .padding(horizontal = 9.dp, vertical = 3.dp), Type.Badge, color = row.color)
                    Label(row.hint, type = Type.Meta, size = 12)
                }
                val width = if (row.resume) 248.dp else if (opera) 260.dp else 154.dp
                val height = if (row.resume) 140.dp else if (opera) 146.dp else 231.dp
                val start = row.cards.indexOfFirst { "${row.title}:${it.id}" == requested }.coerceAtLeast(0)
                val rail = rememberLazyListState(start)
                LaunchedEffect(requested, pending, start) {
                    if (pending && !header && requested.startsWith(row.title + ":") &&
                        rail.layoutInfo.visibleItemsInfo.none { it.index == start }) rail.scrollToItem(start)
                }
                LazyRow(state = rail, contentPadding = PaddingValues(start = 48.dp, end = 48.dp, top = 14.dp, bottom = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                    val count = row.cards.size + if (row.seeAll) 1 else 0
                    itemsIndexed(row.cards, key = { _, it -> it.id }) { i, show ->
                        val card = Modifier.width(width).rowEdges(i, count)
                            .focusProperties { if (n == 0) up = active }
                        HubPoster(app, show, data, card, pending && !header && requested == "${row.title}:${show.id}",
                            now, "", row.resume, { claim("${row.title}:${show.id}", n, it) }, height) { details ->
                            choose(show, row.cards, row.title, row.resume, details)
                        }
                    }
                    if (row.seeAll) item {
                        TvOsCard({ select(row.tab) }, Modifier.size(width, height)
                            .rowEdges(count - 1, count).focusProperties { if (n == 0) up = active },
                            radius = if (opera) 16.dp else 14.dp, focus = { if (it) claim("", n, null) }) {
                            Box(Modifier.fillMaxSize().glass(RoundedCornerShape(if (opera) 16.dp else 14.dp)),
                                contentAlignment = Alignment.Center) {
                                Label("查看全部 ${row.shows.size} 部 ›", size = 15)
                            }
                        }
                    }
                }
            }
        }
        item(key = "sort") {
            Row(Modifier.fillMaxWidth().padding(horizontal = 48.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Label(title, type = Type.Section)
                Label("${shows.size} 部", type = Type.Meta)
                Spacer(Modifier.weight(1f))
                if (opera) Label("长按确认可置顶", type = Type.Meta, size = 12)
                Control({ app.settings.cycleSort(if (opera) OPERA else CINEMA) },
                    Modifier.height(32.dp).focusRequester(sort).focusProperties { if (shelves.isEmpty()) up = active },
                    rest = PillBarGlassFill, focus = { if (it) { pending = false; toolbar() } }) { ink, selected ->
                    Label("排序：${order.label}", Modifier.then(if (selected) Modifier else Modifier.glass())
                        .padding(horizontal = 14.dp, vertical = 7.dp), size = 14, color = ink, weight = FontWeight.SemiBold)
                }
            }
        }
        itemsIndexed(gridRows) { r, entries ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 48.dp),
                horizontalArrangement = Arrangement.spacedBy(if (opera) 24.dp else 22.dp)) {
                entries.forEachIndexed { i, show ->
                    key(show.id) {
                        val card = Modifier.weight(1f).rowEdges(i, entries.size)
                            .focusProperties { if (r == 0) up = sort }
                        HubPoster(app, show, data, card, pending && !header && "$title:${show.id}" == requested,
                            now, "", false, { claim("$title:${show.id}", shelves.size + 1 + r, it) }) { details ->
                            choose(show, shows, title, false, details)
                        }
                    }
                }
                repeat(columns - entries.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

private fun SyncState.description(): String {
    if (message.isNotBlank()) return message
    if (lastSuccess == 0L) return "尚未同步"
    return java.time.Instant.ofEpochMilli(lastSuccess).atZone(java.time.ZoneId.systemDefault())
        .format(java.time.format.DateTimeFormatter.ofPattern("MM-dd HH:mm:ss"))
}

@Composable private fun HubBar(
    opera: Boolean, count: Int, tab: Int, active: FocusRequester,
    sync: SyncState, fresh: Boolean, frequent: Boolean, refresh: () -> Unit, onFocus: () -> Unit, select: (Int) -> Unit
) {
    val busy = sync.busy
    var showHint by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth().height(76.dp).padding(start = 48.dp, end = 48.dp, top = 10.dp).zIndex(12f),
        contentAlignment = Alignment.Center) {
        Row(Modifier.align(Alignment.CenterStart), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Label(if (opera) "看潮剧" else "夸克影院", type = Type.Page, size = 24, weight = FontWeight.Bold)
            if (count > 0 && !busy) Label("$count 部", type = Type.Meta, size = 13, color = TextTertiary)
            AnimatedVisibility(busy, enter = fadeIn(), exit = fadeOut()) {
                Label("更新中…", Modifier.background(OperaGreen.copy(.12f), CircleShape)
                    .padding(horizontal = 8.dp, vertical = 3.dp), type = Type.Meta, size = 11, color = OperaGreen)
            }
        }
        Row(Modifier.height(42.dp).softShadow(21.dp, 12.dp).background(Color(0xff1a1e28).copy(.78f), CircleShape)
            .topLight(21.dp, .8.dp, .22f).padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            (if (opera) operaTabs else cinemaTabs).forEachIndexed { i, label ->
                Pill(label, Modifier.height(34.dp).onFocusChanged { if (it.isFocused) onFocus() }.then(if (i == tab) Modifier.focusRequester(active) else Modifier),
                    selected = i == tab, segment = true, compact = true, dot = when {
                        i == 1 && fresh -> OperaGreen
                        i == 2 && frequent -> CinemaGold
                        else -> null
                    }) { select(i) }
            }
        }
        Control(refresh, Modifier.align(Alignment.CenterEnd).size(36.dp), rest = Color.White.copy(.13f), focus = { showHint = it; if (it) onFocus() }) { ink, focused ->
            val angle = if (busy) rememberInfiniteTransition(label = "sync").animateFloat(0f, 360f,
                infiniteRepeatable(tween(950, easing = LinearEasing)), label = "refresh") else null
            Box(Modifier.fillMaxSize().then(if (focused) Modifier else Modifier.topLight(18.dp, .6.dp, .24f)), contentAlignment = Alignment.Center) {
                Glyph(Symbol.Refresh, 19.dp, tint = ink, modifier = Modifier.graphicsLayer { rotationZ = angle?.value ?: 0f }, description = "刷新片单")
            }
        }
        var failure by remember { mutableStateOf(false) }
        LaunchedEffect(sync.failed) {
            failure = sync.failed
            if (failure) {
                kotlinx.coroutines.delay(4500)
                failure = false
            }
        }
        if (showHint || (busy && sync.manual) || failure) {
            Label(if (busy) sync.description() else "刷新片单  ·  " + sync.description(), Modifier.align(Alignment.CenterEnd)
                .offset(y = 43.dp).glass(fill = CanvasDeep.copy(.92f)).padding(horizontal = 14.dp, vertical = 6.dp),
                Type.Meta, color = TextPrimary)
        }
    }
}

@Composable private fun EmptyLibrary(
    opera: Boolean, roots: List<Root>, sync: String, busy: Boolean, activeTab: FocusRequester,
    refresh: () -> Unit, initial: Boolean, returnLabel: String, onReturn: () -> Unit
) {
    val status = if (roots.isEmpty()) "在手机管理台选择夸克网盘里的视频目录" else {
        val bound = roots.joinToString("、", limit = 2, truncated = "…") { "/" + it.name }
        val stamp = if (sync.firstOrNull()?.isDigit() == true) "上次同步 " + sync.substringBefore(" · ") else sync
        "已绑定 $bound  ·  $stamp  ·  共 0 部视频"
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 48.dp).padding(bottom = 54.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically)) {
        Glyph(if (opera) Symbol.Opera else Symbol.Cinema, 52.dp, tint = TextSecondary)
        Label(if (roots.isEmpty()) "尚未绑定夸克目录" else if (opera) "潮剧片库暂无影片" else "追剧片库暂无影片", type = Type.Page)
        Label(status, type = Type.Body)
        Label(if (roots.isEmpty()) "返回主页，选中设置并长按确认键 3 秒" else
            "向夸克网盘对应目录放入视频后，点击「刷新片单」即可自动收录", type = Type.Meta)
        Row(Modifier.padding(top = 13.dp).focusProperties { up = activeTab },
            horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            if (roots.isNotEmpty()) Pill(if (busy) "正在同步…" else "立即刷新片单", icon = Symbol.Refresh, initial = initial, click = refresh)
            Pill(returnLabel, icon = Symbol.Left, initial = initial && roots.isEmpty(), click = onReturn)
        }
    }
}

@Composable private fun Folders(
    index: FolderIndex, folder: String, returnId: String, activeTab: FocusRequester,
    header: Boolean, onFocus: () -> Unit, up: () -> Unit, select: (Entry) -> Unit
) {
    val children = remember(index, folder) { index.children(folder) }
    val grid = rememberLazyGridState()
    val ids = remember(children) { children.map { it.fid } }
    val focus = rememberCardFocus(ids, returnId, grid, header)
    Label(index.path(folder), Modifier.padding(start = 48.dp, end = 48.dp, top = 6.dp, bottom = 4.dp), Type.Meta, size = 13)
    if (children.isEmpty()) {
        Column(Modifier.fillMaxSize().padding(bottom = 92.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically)) {
            Image(painterResource(R.drawable.tile_media_folder), null, Modifier.size(128.dp, 72.dp)
                .clip(RoundedCornerShape(12.dp)), contentScale = ContentScale.Crop)
            Label(if (folder.isBlank()) "尚未绑定夸克目录" else "这个目录还没有影片", type = Type.Section)
            Pill(if (folder.isBlank()) "返回栏目" else "返回上一级", Modifier.focusProperties { this.up = activeTab },
                Symbol.Left, initial = !header, click = up)
        }
    } else LazyVerticalGrid(GridCells.Fixed(3), state = grid,
        contentPadding = PaddingValues(horizontal = 48.dp, vertical = 18.dp),
        horizontalArrangement = Arrangement.spacedBy(24.dp), verticalArrangement = Arrangement.spacedBy(22.dp)) {
        itemsIndexed(children, key = { _, it -> it.fid }) { i, file ->
            val title = if (file.folder) file.name else file.name.substringBeforeLast('.')
            val meta = if (file.folder) index.summary(file.fid) else {
                val watch = index.files[file.fid]?.watch(file)
                val state = when {
                    !file.isMeaningfullyWatched(watch) -> "未看"
                    watch != null && watch.playCount >= 2 -> "看过 ${watch.playCount} 遍"
                    watch?.ended == true -> "已看完 ✓"
                    else -> "已看 ${watch?.progressLabel().orEmpty()}"
                }
                listOfNotNull(file.duration.takeIf { it > 0 }?.let(::clock), state).joinToString(" · ")
            }
            val cover = remember(index, file) { index.cover(file) }
            TitledCard(title, { select(file) }, Modifier.fillMaxWidth().rowEdges(i, children.size, 3)
                .focusProperties { if (i < 3) this.up = activeTab }, meta,
                initial = focus.pending && focus.id == file.fid,
                focus = { onFocus(); focus.claim(file.fid, i) }, lift = if (file.folder) Lift.Folder else Lift.Card) {
                if (file.folder) {
                    Image(painterResource(R.drawable.tile_media_folder), null, Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop)
                    // Keep the folder artwork underneath until a real still has decoded.
                    if (cover.isNotBlank()) FolderStill(cover)
                } else {
                    Artwork(title, "视频", cover)
                }
            }
        }
    }
}

@Composable private fun BoxScope.FolderStill(cover: String) {
    var visible by remember(cover) { mutableStateOf(false) }
    RemotePhoto(cover, onLoaded = { visible = true })
    if (visible) {
        Box(Modifier.matchParentSize().background(Brush.radialGradient(
            listOf(Color.Transparent, Color.Black.copy(.52f)), radius = 180f * androidx.compose.ui.platform.LocalDensity.current.density)))
        Box(Modifier.padding(12.dp).background(Color.Black.copy(.42f), RoundedCornerShape(7.dp)).padding(6.dp)) {
            Glyph(Symbol.Folder, 18.dp, tint = TextPrimary)
        }
    }
}

@Composable private fun SearchBar(text: String, activeTab: FocusRequester, opera: Boolean,
                                  initial: Boolean, first: FocusRequester?, onFocus: () -> Unit, change: (String) -> Unit) {
    val requester = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { if (initial) requester.requestFocus() }
    Box(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 12.dp), contentAlignment = Alignment.Center) {
        Row(Modifier.width(640.dp).height(52.dp).glass()
            .then(if (focused) Modifier.border(1.5.dp, TextPrimary.copy(.85f), CircleShape) else Modifier)
            .padding(horizontal = 16.dp).focusProperties { up = activeTab }
            .onPreviewKeyEvent {
                val key = it.nativeKeyEvent
                val target = when (key.keyCode) {
                    KeyEvent.KEYCODE_DPAD_UP -> activeTab
                    KeyEvent.KEYCODE_DPAD_DOWN -> first
                    else -> null
                } ?: return@onPreviewKeyEvent false
                if (key.action == KeyEvent.ACTION_DOWN && key.repeatCount == 0) target.requestFocus()
                true
            },
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Glyph(Symbol.Search, 23.dp, tint = if (focused) TextPrimary else TextSecondary)
            BasicTextField(text, change, Modifier.weight(1f).focusRequester(requester).onFocusChanged { focused = it.isFocused; if (focused) onFocus() },
                textStyle = TextStyle(color = TextPrimary, fontSize = 18.sp), singleLine = true,
                cursorBrush = SolidColor(TextPrimary), decorationBox = { field ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (text.isBlank()) Label(if (opera) "搜索剧名、唱段名或剧团" else "输入片名搜索片库", color = TextTertiary)
                        field()
                    }
                })
            if (text.isNotEmpty()) Control({ requester.requestFocus(); change("") }, Modifier.size(30.dp)) { ink, _ ->
                Glyph(Symbol.Close, 17.dp, tint = ink, description = "清除输入")
            }
        }
    }
}
