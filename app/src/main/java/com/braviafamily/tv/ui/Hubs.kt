package com.braviafamily.tv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.graphics.*
import androidx.compose.foundation.shape.*
import androidx.compose.ui.unit.dp
import com.braviafamily.tv.BraviaFamilyApp
import com.braviafamily.tv.data.db.*
import com.braviafamily.tv.data.repository.*

@Composable fun OperaHubScreen(app: BraviaFamilyApp, data: Catalog, shows: List<Show>,
                               open: (Show) -> Unit, play: (Show, Entry) -> Unit, home: () -> Unit) =
    Hub(app, data, OPERA, shows, open, play, home)

@Composable fun CinemaHubScreen(app: BraviaFamilyApp, data: Catalog, shows: List<Show>,
                                open: (Show) -> Unit, play: (Show, Entry) -> Unit, home: () -> Unit) =
    Hub(app, data, CINEMA, shows, open, play, home)

@Composable private fun Hub(app: BraviaFamilyApp, data: Catalog, kind: String, shows: List<Show>,
                            open: (Show) -> Unit, play: (Show, Entry) -> Unit, home: () -> Unit) {
    val opera = kind == OPERA
    val accent = if (opera) Jade else Gold
    val tabs = if (opera) listOf("全部潮剧","置顶常看","最近看过","目录浏览") else listOf("推荐影院","继续观看","全部目录","搜索")
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var folder by rememberSaveable { mutableStateOf("") }
    var search by rememberSaveable { mutableStateOf("") }
    var returnId by rememberSaveable { mutableStateOf("") }
    val raw = tab == if (opera) 3 else 2
    val recent = shows.filter { it.recent != null }.sortedByDescending { it.recent?.updated }
    val hero = recent.firstOrNull()
    val wall = when {
        opera && tab == 1 -> shows.filter { it.pinned }
        opera && tab == 2 || !opera && tab == 1 -> recent
        !opera && tab == 3 -> shows.filter { it.title.contains(search, true) }
        else -> shows
    }
    val restoreIndex = wall.indexOfFirst { it.id == returnId }
    val sync by app.repo.syncStatus.collectAsState()
    val config by app.settings.current.collectAsState()
    val roots = config.roots(kind)
    var focused by remember(tab) { mutableStateOf<Show?>(null) }
    Box(Modifier.fillMaxSize()) {
        Scene(if (opera) Art.Opera else Art.Cinema, focused?.spotlight(data)?.scene.orEmpty(),
            shade = Night.copy(if (shows.isEmpty()) .08f else .36f))
        Column(Modifier.fillMaxSize().padding(horizontal = 36.dp)) {
            Row(Modifier.fillMaxWidth().height(84.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Label(if (opera) "看潮剧" else "夸克追剧", size = 28, bold = true, modifier = Modifier.weight(1f))
                tabs.forEachIndexed { n, title ->
                    Chip(title, selected = n == tab) {
                        returnId = ""
                        tab = n
                        folder = ""
                    }
                }
                Chip("刷新") { app.repo.sync() }
            }
            if (sync.startsWith("同步") || sync.startsWith("正在")) Label(sync, color = Soft)
            if (shows.isEmpty() && !raw && (opera || tab != 3)) {
                Onboarding(opera, roots.isNotEmpty(), home)
            } else if (raw) {
                val parents = data.items.filter { it.kind == kind && it.folder }.associateBy { it.fid }
                val files = shows.flatMap { show -> show.episodes.map { it.fid to show } }.toMap()
                val children = if (folder.isEmpty()) roots.map { Entry(kind, it.fid, "", it.name, true) }
                    else data.items.filter { it.kind == kind && it.parent == folder && (it.folder || it.fid in files) }
                BackHandler(folder.isNotEmpty()) {
                    folder = if (roots.any { it.fid == folder }) "" else parents[folder]?.parent.orEmpty()
                }
                key(folder) {
                    val folderGrid = rememberLazyGridState()
                    val selected = children.indexOfFirst { it.fid == returnId }.coerceAtLeast(0)
                    LaunchedEffect(Unit) { if (selected > 0) folderGrid.scrollToItem(selected) }
                    Label(parents[folder]?.name ?: roots.firstOrNull { it.fid == folder }?.name ?: "已绑定目录", size = 24, color = accent)
                    LazyVerticalGrid(GridCells.Fixed(3), state = folderGrid, contentPadding = PaddingValues(14.dp),
                        horizontalArrangement = Arrangement.spacedBy(22.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                        itemsIndexed(children) { i, file ->
                            GlassControl({
                                if (file.folder) folder = file.fid
                                else { returnId = file.fid; play(files.getValue(file.fid), file) }
                            }, Modifier.height(104.dp), initial = i == selected, row = true,
                                onFocus = { if (it) focused = files[file.fid] }) { ink ->
                                Label((if (file.folder) "目录  " else "▶  ") + file.name, size = 20, lines = 3,
                                    modifier = Modifier.padding(16.dp), color = ink)
                            }
                        }
                    }
                    if (children.isEmpty()) Label("暂无视频，请检查目录并刷新", color = Soft)
                }
            } else {
                if (!opera && tab == 3) OutlinedTextField(search, { search = it }, Modifier.fillMaxWidth(),
                    singleLine = true, label = { Label("输入剧名") })
                key(tab) {
                    val grid = rememberLazyGridState()
                    val hasRail = tab == 0 && hero != null
                    LaunchedEffect(Unit) {
                        if (restoreIndex >= 0) grid.scrollToItem(restoreIndex + if (hasRail) 1 else 0)
                        else if (hasRail) grid.scrollToItem(0)
                    }
                    LazyVerticalGrid(GridCells.Fixed(if (opera) 3 else 4), state = grid, contentPadding = PaddingValues(18.dp),
                        horizontalArrangement = Arrangement.spacedBy(22.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
                        if (tab == 0 && hero != null) item(span = { GridItemSpan(maxLineSpan) }) {
                            if (opera) ResumeHero(hero, restoreIndex < 0, { focused = hero }) { returnId = ""; play(hero, hero.resume) }
                            else Column {
                                Label("继续观看", size = 22, bold = true)
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(20.dp), contentPadding = PaddingValues(12.dp)) {
                                    items(recent, key = { it.id }) { show ->
                                        LibraryPoster(show.spotlight(data), Modifier.width(245.dp),
                                            initial = show == hero && restoreIndex < 0, focus = { focused = show }) {
                                            returnId = ""
                                            play(show, show.resume)
                                        }
                                    }
                                }
                            }
                        }
                        if (wall.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                            Label("这里暂时没有影片", size = 22, color = Soft, modifier = Modifier.padding(24.dp))
                        }
                        itemsIndexed(wall, key = { _, show -> show.id }) { i, show ->
                            LibraryPoster(show.spotlight(data), Modifier.fillMaxWidth(),
                                initial = if (restoreIndex >= 0) i == restoreIndex else i == 0 && !hasRail && tab != 3,
                                portrait = !opera, focus = { focused = show }) {
                                if (opera && show.episodes.size == 1) {
                                    returnId = ""
                                    play(show, show.resume)
                                } else {
                                    returnId = show.id
                                    open(show)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable private fun Onboarding(opera: Boolean, bound: Boolean, home: () -> Unit) {
    val title = when {
        bound -> if (opera) "潮剧目录已绑定" else "追剧目录已绑定"
        opera -> "开启你的潮剧专场"
        else -> "开启你的 4K 夸克影院"
    }
    val steps = if (bound) listOf(
        if (opera) "将潮剧视频保存到夸克网盘的已绑定目录" else "将电影或剧集保存到夸克网盘的已绑定目录",
        "选择右上角「刷新」同步片单", "同步完成后，选中海报即可观看"
    ) else listOf("返回主页，长按右上角「设置」3 秒", "手机扫码登录夸克网盘并绑定目录",
        "自动呈现大字片单与 4K 海报墙")
    Box(Modifier.fillMaxSize().padding(bottom = 48.dp), contentAlignment = Alignment.Center) {
        Column(Modifier.width(760.dp).glass(RoundedCornerShape(24.dp), Color(0xb80e1420))
            .padding(vertical = 28.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(22.dp)) {
            Label(title, size = 31, bold = true, shadow = true)
            Column(verticalArrangement = Arrangement.spacedBy(13.dp)) {
                steps.forEachIndexed { i, text ->
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(28.dp).glass(), contentAlignment = Alignment.Center) {
                            Label((i + 1).toString(), size = 16, bold = true)
                        }
                        Label(text, size = 20, color = White.copy(.91f))
                    }
                }
            }
            Chip("返回主页", Modifier.width(186.dp), initial = true, click = home)
        }
    }
}

@Composable private fun ResumeHero(show: Show, initial: Boolean, focus: () -> Unit, click: () -> Unit) {
    val watch = show.recent ?: return
    PosterFrame(click, Modifier.fillMaxWidth().height(180.dp), initial, zoom = 1.025f,
        onFocus = { if (it) focus() }) {
        Photo(Art.Opera)
        RemotePhoto(show.resume.thumbnail.ifBlank { show.thumbnail }, landscape = true)
        Row(Modifier.fillMaxSize().background(Brush.horizontalGradient(listOf(Night.copy(.92f), Night.copy(.2f))))
            .padding(24.dp), horizontalArrangement = Arrangement.spacedBy(36.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Label("接着上次看", size = 18, color = White)
                Label(show.title, size = 34, bold = true)
                val episode = if (show.episodes.size > 1) episodeLabel(show.resume) + "  " else ""
                Label(episode + clock(watch.position) + " / " + clock(watch.duration), color = Soft)
                Progress(watch.percent()/100f, White)
            }
            Label("▶ 接着看", size = 22, color = Ink, modifier = Modifier.background(Paper, CircleShape)
                .padding(horizontal = 22.dp, vertical = 11.dp), bold = true)
        }
    }
}

fun episodeLabel(file: Entry) = MediaFilenameParser.parse(file.name).episode.ifBlank {
    listOf("上集","中集","下集").firstOrNull { it in file.name } ?: OperaTitleCleaner.title(file.name)
}

@Composable fun MediaDetailScreen(data: Catalog, show: Show, play: (Show, Entry) -> Unit) {
    val opera = show.resume.kind == OPERA
    val movie = if (opera) null else data.movies[show.title]
    val accent = if (opera) Jade else Gold
    val last = show.episodes.maxByOrNull { data.watches[it.fid]?.updated ?: 0L } ?: show.resume
    Box(Modifier.fillMaxSize()) {
        Scene(if (opera) Art.Opera else Art.Cinema, show.spotlight(data).scene, shade = Night.copy(.32f))
        Column(Modifier.fillMaxSize().padding(horizontal = 56.dp, vertical = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Label(show.title, size = 34, bold = true)
            Label(if (opera) "潮剧 · 共 " + show.episodes.size + " 集" else
                listOfNotNull(movie?.year, movie?.rating?.let { "评分 $it" }, show.tags.joinToString("  ")).joinToString("   "),
                size = 20, color = accent)
            if (!movie?.overview.isNullOrBlank()) Label(movie!!.overview, size = 18, color = Soft, lines = 3, modifier = Modifier.fillMaxWidth(.8f))
            Chip(if (data.watches[last.fid] != null) "▶ 继续播放  " + episodeLabel(last) else "▶ 立即播放", initial = true) {
                play(show, last)
            }
            LazyVerticalGrid(GridCells.Fixed(if (opera) 3 else 4), contentPadding = PaddingValues(12.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                items(show.episodes, key = { it.fid }) { file ->
                    val watch = data.watches[file.fid]
                    GlassControl({ play(show, file) }, Modifier.height(80.dp), selected = last == file, row = true) { ink ->
                        val status = if (watch?.ended == true) " ✓" else watch?.let { "  " + it.percent() + "%" }.orEmpty()
                        Label(episodeLabel(file) + status, size = if (opera) 22 else 19,
                            color = ink, lines = 2, modifier = Modifier.padding(12.dp))
                    }
                }
            }
        }
    }
}
