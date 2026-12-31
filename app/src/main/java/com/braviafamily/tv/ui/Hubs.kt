package com.braviafamily.tv.ui

import androidx.activity.compose.BackHandler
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

@Composable fun OperaHubScreen(app: BraviaFamilyApp, data: Catalog, shows: List<Show>,
                               open: (Show) -> Unit, play: (Show, Entry) -> Unit, home: () -> Unit) =
    Hub(app, data, OPERA, shows, open, play, home)

@Composable fun CinemaHubScreen(app: BraviaFamilyApp, data: Catalog, shows: List<Show>,
                                open: (Show) -> Unit, play: (Show, Entry) -> Unit, home: () -> Unit) =
    Hub(app, data, CINEMA, shows, open, play, home)

private val operaTabs = listOf("全部潮剧","置顶常看","最近看过","目录浏览")
private val cinemaTabs = listOf("推荐影院","继续观看","全部目录","搜索")

@Composable private fun Hub(app: BraviaFamilyApp, data: Catalog, kind: String, shows: List<Show>,
                            open: (Show) -> Unit, play: (Show, Entry) -> Unit, home: () -> Unit) {
    val opera = kind == OPERA
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var folder by rememberSaveable { mutableStateOf("") }
    var search by rememberSaveable { mutableStateOf("") }
    var returnId by rememberSaveable { mutableStateOf("") }
    val raw = tab == if (opera) 3 else 2
    val searching = !opera && tab == 3
    val recent = remember(shows) { shows.filter { it.recent != null }.sortedByDescending { it.recent?.updated } }
    val unfinished = remember(recent) { recent.filter { it.recent?.ended == false } }
    val wall = remember(shows, recent, unfinished, opera, tab, search) {
        when {
            opera && tab == 1 -> shows.filter { it.pinned }
            opera && tab == 2 -> recent
            !opera && tab == 1 -> unfinished
            searching -> shows.filter { it.title.contains(search.trim(), true) }
            else -> shows
        }
    }
    val restoreIndex = remember(wall, returnId) { wall.indexOfFirst { it.id == returnId } }
    val sync by app.repo.syncStatus.collectAsState()
    val config by app.settings.current.collectAsState()
    val roots = config.roots(kind)
    val activeTab = remember { FocusRequester() }
    val busy = sync.startsWith("同步中") || sync.startsWith("正在")
    fun refresh() { if (!busy) app.repo.sync() }
    fun choose(show: Show) {
        returnId = show.id
        if (opera && show.episodes.size == 1) play(show, show.resume) else open(show)
    }
    Box(Modifier.fillMaxSize()) {
        Atmosphere(opera && !raw)
        Column(Modifier.fillMaxSize()) {
            HubBar(opera, shows.size, tab, activeTab, sync, busy, ::refresh) { n ->
                returnId = ""
                tab = n
                folder = ""
            }
            if (raw) {
                val index = remember(kind, data.items, shows, roots) { FolderIndex(kind, data.items, shows, roots) }
                fun up() {
                    returnId = folder
                    folder = index.parent(folder)
                }
                BackHandler(folder.isNotEmpty()) { up() }
                key(folder) {
                    Folders(index, folder, returnId, activeTab,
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
                key(tab) { EmptyLibrary(opera, roots, sync, busy, activeTab, ::refresh, home) }
            } else key(tab) {
                if (searching) SearchBar(search, activeTab) { search = it; returnId = "" }
                val grid = rememberLazyGridState()
                val hasRail = tab == 0 && unfinished.isNotEmpty()
                LaunchedEffect(restoreIndex, search) {
                    if (restoreIndex >= 0) grid.scrollToItem(restoreIndex + if (hasRail) 1 else 0)
                    else if (searching) grid.scrollToItem(0)
                }
                if (wall.isEmpty()) {
                    if (!searching) LaunchedEffect(Unit) { activeTab.requestFocus() }
                    Box(Modifier.fillMaxSize().padding(bottom = 90.dp), contentAlignment = Alignment.Center) {
                        Label(when {
                            searching && search.isNotBlank() -> "没有找到匹配的影片"
                            searching -> "片库暂无影片"
                            opera && tab == 1 -> "还没有置顶的潮剧"
                            else -> "还没有观看记录"
                        }, type = Type.Section, color = TextSecondary)
                    }
                } else LazyVerticalGrid(GridCells.Fixed(if (opera) 3 else 4), state = grid,
                    contentPadding = PaddingValues(start = 48.dp, end = 48.dp, top = 10.dp, bottom = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(if (opera) 24.dp else 22.dp),
                    verticalArrangement = Arrangement.spacedBy(22.dp)) {
                    if (hasRail) item(key = "resume", span = { GridItemSpan(maxLineSpan) }) {
                        val hero = unfinished.first()
                        if (opera) ResumeHero(hero, restoreIndex < 0) {
                            returnId = ""
                            play(hero, hero.resume)
                        } else Column {
                            Label("继续观看", type = Type.Section)
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(22.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 14.dp)) {
                                itemsIndexed(unfinished, key = { _, item -> item.id }) { i, show ->
                                    LibraryPoster(show.spotlight(data), Modifier.width(260.dp).rowEdges(i, unfinished.size),
                                        initial = show == hero && restoreIndex < 0, resume = true) {
                                        returnId = ""
                                        play(show, show.resume)
                                    }
                                }
                            }
                        }
                    }
                    itemsIndexed(wall, key = { _, show -> "show:" + show.id }) { i, show ->
                        LibraryPoster(show.spotlight(data), Modifier.fillMaxWidth().rowEdges(i, wall.size, if (opera) 3 else 4),
                            initial = if (restoreIndex >= 0) i == restoreIndex else i == 0 && !hasRail && !searching,
                            portrait = !opera) { choose(show) }
                    }
                }
            }
        }
    }
}

@Composable private fun HubBar(
    opera: Boolean, count: Int, tab: Int, active: FocusRequester,
    sync: String, busy: Boolean, refresh: () -> Unit, select: (Int) -> Unit
) {
    var showHint by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth().height(76.dp).padding(start = 48.dp, end = 48.dp, top = 10.dp).zIndex(12f),
        contentAlignment = Alignment.Center) {
        Row(Modifier.align(Alignment.CenterStart), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Label(if (opera) "看潮剧" else "夸克影院", type = Type.Page, size = 24, weight = FontWeight.Bold)
            if (count > 0) Label("$count 部", type = Type.Meta, size = 13, color = TextTertiary)
        }
        Row(Modifier.height(42.dp).softShadow(21.dp, 12.dp).background(Color(0xff1a1e28).copy(.78f), CircleShape)
            .topLight(21.dp, .8.dp, .22f).padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            (if (opera) operaTabs else cinemaTabs).forEachIndexed { i, label ->
                Pill(label, Modifier.height(34.dp).then(if (i == tab) Modifier.focusRequester(active) else Modifier),
                    selected = i == tab, segment = true, compact = true) { select(i) }
            }
        }
        Control(refresh, Modifier.align(Alignment.CenterEnd).size(36.dp), rest = Color.White.copy(.13f), focus = { showHint = it }) { ink, focused ->
            val angle = if (busy) rememberInfiniteTransition(label = "sync").animateFloat(0f, 360f,
                infiniteRepeatable(tween(950, easing = LinearEasing)), label = "refresh") else null
            Box(Modifier.fillMaxSize().then(if (focused) Modifier else Modifier.topLight(18.dp, .6.dp, .24f)), contentAlignment = Alignment.Center) {
                Glyph(Symbol.Refresh, 19.dp, tint = ink, modifier = Modifier.graphicsLayer { rotationZ = angle?.value ?: 0f }, description = "刷新片单")
            }
        }
        if (showHint || busy) {
            Label(if (busy) sync else "刷新片单  ·  $sync", Modifier.align(Alignment.CenterEnd)
                .offset(y = 43.dp).glass(fill = CanvasDeep.copy(.92f)).padding(horizontal = 14.dp, vertical = 6.dp),
                Type.Meta, color = TextPrimary)
        }
    }
}

@Composable private fun EmptyLibrary(
    opera: Boolean, roots: List<Root>, sync: String, busy: Boolean, activeTab: FocusRequester,
    refresh: () -> Unit, home: () -> Unit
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
            if (roots.isNotEmpty()) Pill(if (busy) "正在同步…" else "立即刷新片单", icon = Symbol.Refresh, initial = true, click = refresh)
            Pill("返回主页", icon = Symbol.Left, initial = roots.isEmpty(), click = home)
        }
    }
}

@Composable private fun Folders(
    index: FolderIndex, folder: String, returnId: String, activeTab: FocusRequester,
    up: () -> Unit, select: (Entry) -> Unit
) {
    val children = remember(index, folder) { index.children(folder) }
    val selected = remember(children, returnId) { children.indexOfFirst { it.fid == returnId }.coerceAtLeast(0) }
    val grid = rememberLazyGridState()
    LaunchedEffect(selected) { if (selected > 0) grid.scrollToItem(selected) }
    Label(index.path(folder), Modifier.padding(start = 48.dp, end = 48.dp, top = 6.dp, bottom = 4.dp), Type.Meta, size = 13)
    if (children.isEmpty()) {
        Column(Modifier.fillMaxSize().padding(bottom = 92.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically)) {
            Image(painterResource(R.drawable.tile_media_folder), null, Modifier.size(128.dp, 72.dp)
                .clip(RoundedCornerShape(12.dp)), contentScale = ContentScale.Crop)
            Label(if (folder.isBlank()) "尚未绑定夸克目录" else "这个目录还没有影片", type = Type.Section)
            Pill(if (folder.isBlank()) "返回栏目" else "返回上一级", Modifier.focusProperties { this.up = activeTab },
                Symbol.Left, initial = true, click = up)
        }
    } else LazyVerticalGrid(GridCells.Fixed(3), state = grid,
        contentPadding = PaddingValues(horizontal = 48.dp, vertical = 18.dp),
        horizontalArrangement = Arrangement.spacedBy(24.dp), verticalArrangement = Arrangement.spacedBy(22.dp)) {
        itemsIndexed(children, key = { _, it -> it.fid }) { i, file ->
            val title = if (file.folder) file.name else file.name.substringBeforeLast('.')
            val meta = if (file.folder) index.summary(file.fid) else if (file.duration > 0) clock(file.duration) else "视频"
            val cover = remember(index, file) { index.cover(file) }
            TitledCard(title, { select(file) }, Modifier.fillMaxWidth().rowEdges(i, children.size, 3), meta,
                initial = i == selected, lift = if (file.folder) Lift.Folder else Lift.Card) {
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

@Composable private fun SearchBar(text: String, activeTab: FocusRequester, change: (String) -> Unit) {
    val requester = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 12.dp), contentAlignment = Alignment.Center) {
        Row(Modifier.width(640.dp).height(52.dp).glass()
            .then(if (focused) Modifier.border(1.5.dp, TextPrimary.copy(.85f), CircleShape) else Modifier)
            .padding(horizontal = 16.dp).focusProperties { up = activeTab },
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Glyph(Symbol.Search, 23.dp, tint = if (focused) TextPrimary else TextSecondary)
            BasicTextField(text, change, Modifier.weight(1f).focusRequester(requester).onFocusChanged { focused = it.isFocused },
                textStyle = TextStyle(color = TextPrimary, fontSize = 18.sp), singleLine = true,
                cursorBrush = SolidColor(TextPrimary), decorationBox = { field ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (text.isBlank()) Label("输入片名搜索片库", color = TextTertiary)
                        field()
                    }
                })
            if (text.isNotEmpty()) Control({ requester.requestFocus(); change("") }, Modifier.size(30.dp)) { ink, _ ->
                Glyph(Symbol.Close, 17.dp, tint = ink, description = "清除输入")
            }
        }
    }
}
