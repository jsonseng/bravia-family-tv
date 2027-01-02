package com.braviafamily.tv.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.shape.RoundedCornerShape
import com.braviafamily.tv.BraviaFamilyApp
import kotlinx.coroutines.launch
import com.braviafamily.tv.data.db.*
import com.braviafamily.tv.data.repository.*
import com.braviafamily.tv.ui.theme.*

@Composable fun MediaDetailScreen(app: BraviaFamilyApp, data: Catalog, show: Show, play: (Entry, Boolean) -> Unit) {
    val opera = show.resume.kind == OPERA
    val movie = if (opera) null else data.movies[show.title]
    val last = show.resume
    var focused by remember(show.id) { mutableStateOf<Entry?>(null) }
    WarmFocus(app, show.episodes.firstOrNull { it.fid == focused?.fid } ?: last)
    val pinned = data.edits[show.id]?.pinned == true
    val watch = data.watches[last.fid]
    val now = remember(show) { System.currentTimeMillis() }
    val grid = rememberLazyGridState()
    Box(Modifier.fillMaxSize()) {
        if (!movie?.backdrop.isNullOrBlank()) Scene(Art.Cinema, movie!!.backdrop, .18f)
        else Atmosphere(opera)
        Row(Modifier.padding(start = 48.dp, top = 24.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Glyph(Symbol.Left, 14.dp, tint = TextSecondary)
            Label(if (opera) "看潮剧" else "夸克影院", type = Type.Meta, size = 13)
        }
        // Three wider opera thumbnails need a little more headroom than the four-column film grid.
        val anchor = if (opera) 264.dp else 292.dp
        Box(Modifier.fillMaxWidth().height(anchor).padding(horizontal = 48.dp),
            contentAlignment = Alignment.BottomStart) {
            Column {
                Label(show.title, type = Type.Hero, size = 38, color = Color.White)
                Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    show.posterBadge(now)?.let { StatusBadge(it.text, it.tone, leading = it.leading) }
                    if (show.episodes.size > 1 && show.unwatchedEpisodeCount > 0)
                        InfoTag("余 ${show.unwatchedEpisodeCount} 集未看")
                    movie?.year?.takeIf(String::isNotBlank)?.let { InfoTag(it) }
                    movie?.rating?.takeIf(String::isNotBlank)?.let { InfoTag(it) }
                    InfoTag("共 ${show.episodes.size} 集")
                    show.tags.take(if (show.episodes.size > 1) 2 else 4).forEach { InfoTag(it) }
                    InfoTag("自动选流")
                }
                Label(movie?.overview?.takeIf(String::isNotBlank)
                    ?: "夸克网盘 · 支持记忆续播、外挂字幕与画质切换",
                    Modifier.padding(top = 10.dp).widthIn(max = 540.dp), Type.Body, size = 14, lines = 3)
                Row(Modifier.padding(top = 12.dp).onFocusChanged { if (it.hasFocus) focused = null }, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    val number = show.episodes.indexOfFirst { it.fid == last.fid } + 1
                    val suffix = if (show.episodes.size > 1) " · 第 $number 集" else ""
                    val label = when {
                        show.isUnwatched -> "立即播放"
                        show.hasInProgress -> "继续观看$suffix"
                        show.smartResume.nextEpisode -> "播放下一集$suffix"
                        else -> "从头播放"
                    }
                    Pill(label, Modifier.widthIn(max = 440.dp).height(38.dp), Symbol.Play,
                        compact = true, initial = true) { play(last, show.smartResume.fromStart) }
                    if (opera) Control(
                        click = { app.scope.launch { app.repo.db.togglePinned(show.id) } },
                        modifier = Modifier.height(38.dp),
                        rest = if (pinned) CinemaGold.copy(.19f) else Color.White.copy(.14f)
                    ) { ink, focused ->
                        Label(if (pinned) "★ 已置顶" else "☆ 置顶常看", Modifier.padding(horizontal = 18.dp),
                            size = 14, weight = FontWeight.SemiBold, color = if (pinned && !focused) CinemaGold else ink)
                    }
                    if (watch != null && show.hasInProgress) Pill("从头播放", Modifier.height(38.dp), compact = true) { play(last, true) }
                }
            }
        }
        Column(Modifier.fillMaxSize().padding(top = anchor + 28.dp)) {
            Row(Modifier.padding(start = 48.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Label("选集", type = Type.Section, size = 17, weight = FontWeight.Bold)
                Label("共 ${show.episodes.size} 集", type = Type.Meta, size = 12, color = TextTertiary)
            }
            LazyVerticalGrid(GridCells.Fixed(if (opera) 3 else 4), state = grid,
                contentPadding = PaddingValues(horizontal = 48.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                itemsIndexed(show.episodes, key = { _, file -> file.fid }) { i, file ->
                    val history = data.watches[file.fid]
                    Episode(file, i + 1, history, Modifier.rowEdges(i, show.episodes.size, if (opera) 3 else 4),
                        focus = { focused = file }) { play(file, !file.isInProgress(history)) }
                }
            }
        }
    }
}

@Composable private fun InfoTag(text: String) {
    Label(text, Modifier.background(Color.White.copy(.13f), RoundedCornerShape(6.dp))
        .padding(horizontal = 8.dp, vertical = 3.dp), type = Type.Badge, size = 11, color = TextPrimary.copy(.88f))
}

@Composable private fun Episode(file: Entry, number: Int, watch: Watch?, modifier: Modifier, focus: () -> Unit, play: () -> Unit) {
    val duration = watch?.duration?.takeIf { it > 0 } ?: file.duration
    val label = episodeLabel(file)
    val unseen = !file.isMeaningfullyWatched(watch)
    val count = watch?.playCount ?: 0
    val meta = when {
        unseen -> listOf("尚未观看", durationLabel(duration)).filter { it.isNotEmpty() }.joinToString(" · ")
        watch?.ended == true -> "已看完 ✓" + if (count > 0) " · 看过 $count 遍" else ""
        else -> "已看 ${watch?.progressLabel().orEmpty()}"
    }
    TitledCard(label, play, modifier.fillMaxWidth(), meta, radius = 12.dp, focus = focus) {
        Box(Modifier.matchParentSize().artworkFill(file.name))
        RemotePhoto(file.thumbnail)
        Label("E" + number.toString().padStart(2, '0'), Modifier.padding(start = 9.dp, top = 8.dp)
            .background(Color.Black.copy(.45f), RoundedCornerShape(6.dp)).padding(horizontal = 7.dp, vertical = 2.dp),
            type = Type.Badge, fontSp = 10.5f, weight = FontWeight.Bold)
        val corner = Modifier.align(Alignment.TopEnd).padding(7.dp)
        if (unseen) StatusBadge("未看", BadgeTone.Fresh, corner)
        else if (count >= 2) StatusBadge("看过 $count 遍", BadgeTone.Frequent, corner)
        if (watch?.ended == true) {
            Box(Modifier.align(Alignment.BottomEnd).padding(9.dp)
                .background(Color.Black.copy(.45f), RoundedCornerShape(8.dp)).padding(4.dp)) {
                Glyph(Symbol.Check, 14.dp, description = "已看完")
            }
        } else if (file.isInProgress(watch)) WatchProgress(watch)
    }
}
