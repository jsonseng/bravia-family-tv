package com.braviafamily.tv.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.RoundedCornerShape
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import com.braviafamily.tv.data.db.*
import com.braviafamily.tv.data.repository.*
import com.braviafamily.tv.ui.theme.*

private val palettes = listOf(
    Triple(0xff2b1419, 0xff120c10, 0xffd47454), Triple(0xff12262b, 0xff0c1218, 0xff489e96),
    Triple(0xff1a1d31, 0xff0d0f19, 0xff7680d8), Triple(0xff2a211b, 0xff120f0e, 0xffbd8650)
)

fun Modifier.artworkFill(title: String) = drawWithCache {
    val (light, dark, accent) = palettes[Math.floorMod(title.hashCode(), palettes.size)]
    val base = Brush.linearGradient(listOf(Color(light), Color(dark)),
        end = Offset(size.width * .7f, size.height))
    val glow = Brush.radialGradient(listOf(Color(accent).copy(.32f), Color.Transparent),
        Offset(size.width * .75f, size.height * .24f), size.maxDimension * .60f)
    onDrawBehind { drawRect(base); drawRect(glow) }
}

val bottomScrim = Brush.verticalGradient(.28f to Color.Transparent, 1f to Color.Black.copy(.74f))

@Composable fun Artwork(title: String, category: String, source: String, portrait: Boolean = false,
                        caption: Boolean = true) {
    Box(Modifier.fillMaxSize().artworkFill(title)) {
        if (caption) Column(Modifier.align(Alignment.BottomStart).padding(start = 14.dp, end = 14.dp, bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Label(category, type = Type.Badge, fontSp = 10.5f, color = Color.White.copy(.54f), spacing = .8f)
            Label(title, size = if (portrait) 20 else 18, weight = FontWeight.SemiBold,
                lines = if (portrait) 4 else 2, color = Color.White.copy(.92f), spacing = -.2f)
        }
        RemotePhoto(source, if (portrait) Slot.Portrait else Slot.Landscape)
    }
}

internal fun Show.compactMeta(): String {
    recent?.let { return if (it.ended) "已看完" else "已看 ${it.percent()}%" }
    val quality = tags.firstOrNull { it == "4K" || it == "1080P" }
    return listOfNotNull(if (episodes.size > 1) "${episodes.size} 集" else null, quality)
        .joinToString(" · ").ifBlank { resume.duration.takeIf { it > 0 }?.let(::clock).orEmpty() }
}

@Composable fun BoxScope.WatchProgress(watch: Watch?) {
    if (watch != null) Progress(watch.percent()/100f,
        Modifier.align(Alignment.BottomCenter).padding(horizontal = 12.dp, vertical = 9.dp), 3.dp)
}

private val shortDate = DateTimeFormatter.ofPattern("MM-dd")
private fun dayOf(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDate()

internal fun Show.operaMeta(query: String, today: LocalDate = LocalDate.now()): String {
    if (query.isNotBlank()) matchedEpisode(query)?.let {
        return "匹配 · " + it.name.substringBeforeLast('.').replace('_', ' ')
    }
    recent?.let {
        val day = when (val date = dayOf(it.updated)) {
            today -> "今天"
            today.minusDays(1) -> "昨天"
            else -> shortDate.format(date)
        }
        val progress = when {
            it.ended -> "已看完 ✓"
            it.percent() == 0 -> "已看 " + clock(it.position)
            else -> "已看 ${it.percent()}%"
        }
        return "上次观看 · $day · $progress"
    }
    val length = if (episodes.size > 1) "共 ${episodes.size} 集" else resume.duration.takeIf { it > 0 }?.let(::clock)
    val added = addedAt.takeIf { it > 0 }?.let { shortDate.format(dayOf(it)) + " 收录" }
    return listOfNotNull(length, added).joinToString(" · ")
}

@Composable fun LibraryPoster(
    item: Spotlight, modifier: Modifier, initial: Boolean = false, portrait: Boolean = false,
    resume: Boolean = false, compact: Boolean = false, query: String = "", focus: () -> Unit = {}, click: () -> Unit
) {
    val show = item.show
    val opera = show.resume.kind == OPERA
    val meta = if (compact) show.compactMeta() else if (opera) show.operaMeta(query) else listOfNotNull(item.movie?.year?.takeIf(String::isNotBlank),
        show.subtitle().takeIf(String::isNotBlank)).joinToString("   ·   ")
    val match = if (opera && query.isNotBlank()) show.matchedEpisode(query) else null
    val picture: @Composable BoxScope.() -> Unit = {
        Artwork(show.title, if (opera) "潮剧" else "影院", when {
            portrait -> item.cover
            match != null -> artwork(match.thumbnail, item.scene)
            else -> item.scene
        }, portrait, caption = !resume)
        if (resume) {
            Box(Modifier.matchParentSize().background(bottomScrim))
            Label(show.title, Modifier.align(Alignment.BottomStart).padding(start = 14.dp, end = 12.dp, bottom = 19.dp))
        } else if (opera) {
            Row(Modifier.padding(10.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                if (show.pinned) Label("★ 常看", Modifier
                    .background(Color.Black.copy(.58f), RoundedCornerShape(6.dp))
                    .background(CinemaGold.copy(.24f), RoundedCornerShape(6.dp))
                    .border(.5.dp, CinemaGold.copy(.40f), RoundedCornerShape(6.dp))
                    .padding(horizontal = 8.dp, vertical = 2.dp), type = Type.Badge, color = CinemaGold, size = 11)
                if (show.episodes.size > 1) Badge("${show.episodes.size} 集")
            }
        } else if (!item.movie?.rating.isNullOrBlank()) {
            Badge(item.movie!!.rating, icon = Symbol.Star, modifier = Modifier.align(Alignment.TopEnd).padding(9.dp))
        }
        WatchProgress(if (resume) show.resumeWatch else show.recent?.takeIf { match == null || it.fid == match.fid })
    }
    if (resume) TvOsCard(click, modifier.aspectRatio(16f / 9), initial, focus = { if (it) focus() }, content = picture)
    else TitledCard(show.title, click, modifier, meta, initial, portrait = portrait, focus = focus, content = picture)
}
