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
import androidx.compose.foundation.shape.CircleShape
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

@Composable fun LibraryPoster(
    item: Spotlight, modifier: Modifier, initial: Boolean = false, portrait: Boolean = false,
    resume: Boolean = false, compact: Boolean = false, focus: () -> Unit = {}, click: () -> Unit
) {
    val show = item.show
    val opera = show.resume.kind == OPERA
    val meta = if (compact) show.compactMeta() else listOfNotNull(item.movie?.year?.takeIf(String::isNotBlank),
        show.subtitle().takeIf(String::isNotBlank)).joinToString("   ·   ")
    val picture: @Composable BoxScope.() -> Unit = {
        Artwork(show.title, if (opera) "潮剧" else "影院", if (portrait) item.cover else item.scene, portrait, caption = !resume)
        if (resume) {
            Box(Modifier.matchParentSize().background(bottomScrim))
            Label(show.title, Modifier.align(Alignment.BottomStart).padding(start = 14.dp, end = 12.dp, bottom = 19.dp))
        } else if (opera) {
            Row(Modifier.padding(10.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                if (show.pinned) Badge("置顶", icon = Symbol.Star)
                if (show.episodes.size > 1) Badge("${show.episodes.size} 集")
            }
        } else if (!item.movie?.rating.isNullOrBlank()) {
            Badge(item.movie!!.rating, icon = Symbol.Star, modifier = Modifier.align(Alignment.TopEnd).padding(9.dp))
        }
        WatchProgress(show.recent)
    }
    if (resume) TvOsCard(click, modifier.aspectRatio(16f / 9), initial, focus = { if (it) focus() }, content = picture)
    else TitledCard(show.title, click, modifier, meta, initial, portrait = portrait, focus = focus, content = picture)
}

@Composable fun ResumeHero(show: Show, initial: Boolean, click: () -> Unit) {
    val watch = show.recent ?: return
    val dark = Color(0xff11131c)
    var active by remember { mutableStateOf(false) }
    TvOsCard(click, Modifier.fillMaxWidth().height(186.dp), initial, Lift.Wide, 22.dp, {
        active = it
    }) {
        Box(Modifier.matchParentSize().background(dark))
        Box(Modifier.align(Alignment.CenterEnd).fillMaxHeight().fillMaxWidth(.64f).artworkFill(show.title)) {
            RemotePhoto(artwork(show.resume.thumbnail, show.thumbnail), Slot.Hero)
        }
        Box(Modifier.matchParentSize().background(Brush.horizontalGradient(
            0f to dark, .42f to dark.copy(.92f), .72f to Color.Transparent)))
        Column(Modifier.align(Alignment.CenterStart).padding(start = 32.dp).widthIn(max = 420.dp)) {
            Label("继续观看", type = Type.Badge, size = 12, spacing = .4f, color = Color.White.copy(.62f))
            Label(show.title, Modifier.padding(top = 3.dp), type = Type.Page, size = 26,
                weight = FontWeight.Bold, color = Color.White)
            val episode = if (show.episodes.size > 1) episodeLabel(show.resume) else null
            val time = clock(watch.position) + " / " + clock(watch.duration)
            Label(listOfNotNull(episode, show.tags.firstOrNull(), time).joinToString("  ·  "),
                Modifier.padding(top = 4.dp), type = Type.Meta, size = 13, color = Color.White.copy(.72f))
            Progress(watch.percent()/100f, Modifier.padding(top = 10.dp).width(220.dp))
            val ink = if (active) FocusInk else TextPrimary
            Row(Modifier.padding(top = 14.dp).background(if (active) FocusPillSurface else Color.White.copy(.16f), CircleShape)
                .padding(horizontal = 18.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Glyph(Symbol.Play, 14.dp, tint = ink)
                Label("继续观看", color = ink, size = 14, weight = FontWeight.Bold)
            }
        }
    }
}
