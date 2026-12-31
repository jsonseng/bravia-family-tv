package com.braviafamily.tv.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.shape.RoundedCornerShape
import com.braviafamily.tv.player.initialQuality
import com.braviafamily.tv.data.db.*
import com.braviafamily.tv.data.repository.*
import com.braviafamily.tv.ui.theme.*

@Composable fun MediaDetailScreen(data: Catalog, show: Show, play: (Entry, Boolean) -> Unit) {
    val opera = show.resume.kind == OPERA
    val movie = if (opera) null else data.movies[show.title]
    val last = remember(show, data.watches) {
        show.episodes.maxByOrNull { data.watches[it.fid]?.updated ?: 0L } ?: show.resume
    }
    val watch = data.watches[last.fid]
    val resume = watch != null && !watch.ended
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
                    movie?.year?.takeIf(String::isNotBlank)?.let { InfoTag(it) }
                    movie?.rating?.takeIf(String::isNotBlank)?.let { InfoTag(it) }
                    if (show.pinned) InfoTag("置顶")
                    InfoTag("共 ${show.episodes.size} 集")
                    show.tags.take(4).forEach { InfoTag(it) }
                    InfoTag(if (initialQuality(last.name) == "direct") "原画直连" else "云转码")
                }
                Label(movie?.overview?.takeIf(String::isNotBlank)
                    ?: "夸克网盘原画直连 · 支持记忆续播、外挂字幕与画质切换",
                    Modifier.padding(top = 10.dp).widthIn(max = 540.dp), Type.Body, size = 14, lines = 3)
                Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    val label = if (!resume) "立即播放" else if (show.episodes.size == 1) "继续观看"
                        else "继续观看 · " + episodeLabel(last)
                    Pill(label, Modifier.widthIn(max = 440.dp).height(38.dp), Symbol.Play,
                        compact = true, initial = true) { play(last, false) }
                    if (watch != null) Pill("从头播放", Modifier.height(38.dp), compact = true) { play(last, true) }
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
                    Episode(file, i + 1, data.watches[file.fid], Modifier.rowEdges(i, show.episodes.size, if (opera) 3 else 4)) { play(file, false) }
                }
            }
        }
    }
}

@Composable private fun InfoTag(text: String) {
    Label(text, Modifier.background(Color.White.copy(.13f), RoundedCornerShape(6.dp))
        .padding(horizontal = 8.dp, vertical = 3.dp), type = Type.Badge, size = 11, color = TextPrimary.copy(.88f))
}

@Composable private fun Episode(file: Entry, number: Int, watch: Watch?, modifier: Modifier, play: () -> Unit) {
    val duration = watch?.duration ?: file.duration
    val label = episodeLabel(file)
    val meta = listOfNotNull(if (duration > 0) clock(duration) else null,
        watch?.let { if (it.ended) "已看完" else "已看 ${it.percent()}%" }).joinToString("   ·   ")
    TitledCard(label, play, modifier.fillMaxWidth(), meta, radius = 12.dp) {
        Box(Modifier.matchParentSize().artworkFill(file.name))
        RemotePhoto(file.thumbnail)
        Label("E" + number.toString().padStart(2, '0'), Modifier.padding(start = 9.dp, top = 8.dp)
            .background(Color.Black.copy(.45f), RoundedCornerShape(6.dp)).padding(horizontal = 7.dp, vertical = 2.dp),
            type = Type.Badge, fontSp = 10.5f, weight = FontWeight.Bold)
        if (watch?.ended == true) {
            Box(Modifier.align(Alignment.BottomEnd).padding(9.dp)
                .background(Color.Black.copy(.45f), RoundedCornerShape(8.dp)).padding(4.dp)) {
                Glyph(Symbol.Check, 14.dp, description = "已看完")
            }
        } else WatchProgress(watch)
    }
}
