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
import androidx.compose.foundation.lazy.LazyRow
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

@Composable fun OperaHubScreen(app: BraviaFamilyApp, snapshot: LibrarySnapshot,
                               open: (Show) -> Unit, play: (Show, Entry) -> Unit, home: () -> Unit) =
    Hub(app, snapshot, OPERA, snapshot.opera, open, play, home)

@Composable fun CinemaHubScreen(app: BraviaFamilyApp, snapshot: LibrarySnapshot,
                                open: (Show) -> Unit, play: (Show, Entry) -> Unit, home: () -> Unit) =
    Hub(app, snapshot, CINEMA, snapshot.cinema, open, play, home)

@Composable internal fun WarmFocus(app: BraviaFamilyApp, entry: Entry?) {
    if (entry == null) return
    androidx.lifecycle.compose.LifecycleResumeEffect(entry.fid, entry.updatedAt) {
        app.fast.focus(entry)
        onPauseOrDispose { app.fast.blur(entry) }
    }
}

private val operaTabs = listOf("全部潮剧","最近看过","置顶常看","目录浏览","搜索")
private val cinemaTabs = listOf("推荐影院","继续观看","全部目录","搜索")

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
    focusFirst: Boolean = true, rail: Boolean = false
): CardFocus {
    val focus = remember {
        val initial = returnId.ifEmpty { if (focusFirst) ids.firstOrNull().orEmpty() else "" }
        CardFocus(initial, !header)
    }
    val onToolbar by rememberUpdatedState(header)
    LaunchedEffect(ids, rail) {
        if (header || ids.isEmpty()) return@LaunchedEffect
        val target = ids.indexOf(focus.id)
        if (target < 0 && !focusFirst && focus.id.isEmpty()) return@LaunchedEffect
        val next = if (target < 0) focus.index.coerceIn(ids.indices) else target
        val absolute = next + if (rail) 1 else 0
        val changed = focus.id != ids[next]
        focus.id = ids[next]
        focus.index = next
        // LazyGrid holds the first visible stable key and pixel offset. Only intervene for a
        // deleted item or a move outside the viewport (e.g. a newly watched title moved up).
        withFrameNanos { }
        if (focus.id != ids[next] || onToolbar) return@LaunchedEffect
        val offscreen = grid.layoutInfo.visibleItemsInfo.none { it.index == absolute }
        if (offscreen) grid.scrollToItem(absolute)
        if (offscreen || changed) focus.pending = true
    }
    return focus
}

@Composable private fun SortRow(order: OperaSort, active: FocusRequester, sort: FocusRequester, onFocus: () -> Unit, change: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 48.dp, end = 48.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Control(change, Modifier.height(32.dp).focusRequester(sort).focusProperties { up = active },
            rest = Color.White.copy(.11f), focus = { if (it) onFocus() }) { ink, _ ->
            Label("⇅  " + order.label, Modifier.padding(horizontal = 14.dp), size = 13, color = ink,
                weight = FontWeight.SemiBold)
        }
        Label(order.hint, type = Type.Meta, size = 12, color = Color.White.copy(.50f))
        Spacer(Modifier.weight(1f))
        Label("长按确认查看详情", type = Type.Meta, size = 12, color = TextTertiary)
    }
}

@Composable private fun Hub(app: BraviaFamilyApp, snapshot: LibrarySnapshot, kind: String, shows: List<Show>,
                            open: (Show) -> Unit, play: (Show, Entry) -> Unit, home: () -> Unit) {
    var target by remember { mutableStateOf<Entry?>(null) }
    WarmFocus(app, target)
    val data = snapshot.catalog
    val opera = kind == OPERA
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var folder by rememberSaveable { mutableStateOf("") }
    var ancestry by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    var search by rememberSaveable { mutableStateOf("") }
    var returnId by rememberSaveable { mutableStateOf("") }
    var header by remember { mutableStateOf(false) }
    val raw = tab == if (opera) 3 else 2
    val searching = tab == if (opera) 4 else 3
    val recent = remember(shows) { shows.filter { it.recent != null }.sortedByDescending { it.lastWatchedAt } }
    val unfinished = remember(shows) { shows.upNext() }
    val wall = remember(shows, recent, unfinished, opera, tab, search) {
        when {
            opera && tab == 1 -> recent
            opera && tab == 2 -> shows.filter { it.pinned }
            !opera && tab == 1 -> unfinished
            searching -> shows.filter { if (opera) it.matches(search) else it.title.contains(search.trim(), true) }
            else -> shows
        }
    }
    LaunchedEffect(header, tab, raw) { if (header || raw) target = null }
    val sync by app.repo.channel(kind).collectAsState()
    val config = snapshot.settings
    val roots = config.roots(kind)
    val activeTab = remember { FocusRequester() }
    LaunchedEffect(kind) { app.repo.syncChannel(kind) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { app.repo.syncChannel(kind, cooldownMs = 60_000) }
    fun browse() { app.repo.syncChannel(kind, cooldownMs = 20_000) }
    fun refresh() { app.repo.syncChannel(kind, force = true) }
    fun choose(show: Show, details: Boolean = false) {
        returnId = show.id
        if (!details && opera && show.episodes.size == 1) play(show, show.resume) else open(show)
    }
    Box(Modifier.fillMaxSize()) {
        Atmosphere(opera && !raw)
        Column(Modifier.fillMaxSize()) {
            HubBar(opera, shows.size, tab, activeTab, sync, ::refresh, { header = true }) { n ->
                if (n == if (opera) 3 else 2) browse()
                if (n != tab || folder.isNotEmpty()) {
                    header = false
                    returnId = ""
                    tab = n
                    folder = ""
                    ancestry = emptyList()
                }
            }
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
                            play(index.files.getValue(file.fid), file)
                        }
                    }
                }
            } else if (shows.isEmpty() && !searching) {
                key(tab) { EmptyLibrary(opera, roots, sync.description(), sync.busy, activeTab, ::refresh, home, !header) }
            } else key(tab) {
                val sort = remember { FocusRequester() }
                val sortable = opera && tab == 0 && shows.size >= 2
                if (sortable) {
                    SortRow(config.operaSort, activeTab, sort, { header = true }) {
                        app.settings.cycleOperaSort()
                    }
                }
                val firstResult = remember { FocusRequester() }
                if (searching) SearchBar(search, activeTab, opera, returnId.isEmpty(),
                    firstResult.takeIf { wall.isNotEmpty() }, { header = true }) {
                    search = it
                    returnId = ""
                }
                val grid = rememberLazyGridState()
                // Only an explicit change of order should reset the scroll anchor.
                var previousOrder by remember { mutableStateOf(config.operaSort) }
                LaunchedEffect(config.operaSort) {
                    if (sortable && previousOrder != config.operaSort) grid.scrollToItem(0)
                    previousOrder = config.operaSort
                }
                val hasRail = !opera && tab == 0 && unfinished.isNotEmpty()
                val ids = remember(wall) { wall.map { it.id } }
                val focus = rememberCardFocus(ids, returnId, grid, header, !searching && !hasRail, hasRail)
                LaunchedEffect(search) { if (searching && returnId.isEmpty()) grid.scrollToItem(0) }
                if (wall.isEmpty()) {
                    if (!searching && !header) LaunchedEffect(Unit) { activeTab.requestFocus() }
                    Box(Modifier.fillMaxSize().padding(bottom = 90.dp), contentAlignment = Alignment.Center) {
                        Label(when {
                            searching && search.isNotBlank() -> "没有找到匹配的影片"
                            searching -> "片库暂无影片"
                            opera && tab == 2 -> "还没有置顶的潮剧"
                            else -> "还没有观看记录"
                        }, type = Type.Section, color = TextSecondary)
                    }
                } else LazyVerticalGrid(GridCells.Fixed(if (opera) 3 else 4), state = grid,
                    contentPadding = PaddingValues(start = 48.dp, end = 48.dp, top = 10.dp, bottom = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(if (opera) 24.dp else 22.dp),
                    verticalArrangement = Arrangement.spacedBy(22.dp)) {
                    if (hasRail) item(key = "resume", span = { GridItemSpan(maxLineSpan) }) {
                        Column {
                            Label("继续观看", type = Type.Section)
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(22.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 14.dp)) {
                                itemsIndexed(unfinished, key = { _, item -> item.id }) { i, show ->
                                    LibraryPoster(show.spotlight(data), Modifier.width(260.dp).rowEdges(i, unfinished.size),
                                        initial = i == 0 && !header && focus.pending && focus.id.isEmpty(),
                                        resume = true, focus = { target = show.resume; header = false; focus.claim("", 0) }) {
                                        returnId = ""
                                        play(show, show.resume)
                                    }
                                }
                            }
                        }
                    }
                    itemsIndexed(wall, key = { _, show -> "show:" + show.id }) { i, show ->
                        val card = Modifier.fillMaxWidth().rowEdges(i, wall.size, if (opera) 3 else 4)
                            .then(if (searching && i == 0) Modifier.focusRequester(firstResult) else Modifier)
                            .focusProperties {
                                if (sortable && i < 3) up = sort
                                else if (opera && !searching && i < 3) up = activeTab
                            }
                            .onPreviewKeyEvent { event ->
                                val key = event.nativeKeyEvent
                                val confirm = key.keyCode == KeyEvent.KEYCODE_DPAD_CENTER || key.keyCode == KeyEvent.KEYCODE_ENTER
                                if (opera && (confirm || key.keyCode == KeyEvent.KEYCODE_MENU)) {
                                    if (key.action == KeyEvent.ACTION_UP && !key.isCanceled) {
                                        choose(show, !confirm || key.eventTime - key.downTime >= android.view.ViewConfiguration.getLongPressTimeout())
                                    }
                                    true
                                } else false
                            }
                        LibraryPoster(show.spotlight(data), card,
                            initial = focus.pending && focus.id == show.id,
                            portrait = !opera, query = if (searching) search else "",
                            focus = { target = show.resume; header = false; focus.claim(show.id, i) }) { choose(show) }
                    }
                }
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
    sync: SyncState, refresh: () -> Unit, onFocus: () -> Unit, select: (Int) -> Unit
) {
    val busy = sync.busy
    var showHint by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth().height(76.dp).padding(start = 48.dp, end = 48.dp, top = 10.dp).zIndex(12f),
        contentAlignment = Alignment.Center) {
        Row(Modifier.align(Alignment.CenterStart), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Label(if (opera) "看潮剧" else "夸克影院", type = Type.Page, size = 24, weight = FontWeight.Bold)
            if (count > 0) Label("$count 部", type = Type.Meta, size = 13, color = TextTertiary)
            AnimatedVisibility(busy, enter = fadeIn(), exit = fadeOut()) {
                Label("更新中…", Modifier.background(OperaGreen.copy(.12f), CircleShape)
                    .padding(horizontal = 8.dp, vertical = 3.dp), type = Type.Meta, size = 11, color = OperaGreen)
            }
        }
        Row(Modifier.height(42.dp).softShadow(21.dp, 12.dp).background(Color(0xff1a1e28).copy(.78f), CircleShape)
            .topLight(21.dp, .8.dp, .22f).padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            (if (opera) operaTabs else cinemaTabs).forEachIndexed { i, label ->
                Pill(label, Modifier.height(34.dp).onFocusChanged { if (it.isFocused) onFocus() }.then(if (i == tab) Modifier.focusRequester(active) else Modifier),
                    selected = i == tab, segment = true, compact = true) { select(i) }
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
    refresh: () -> Unit, home: () -> Unit, initial: Boolean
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
            Pill("返回主页", icon = Symbol.Left, initial = initial && roots.isEmpty(), click = home)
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
            val meta = if (file.folder) index.summary(file.fid) else if (file.duration > 0) clock(file.duration) else "视频"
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
