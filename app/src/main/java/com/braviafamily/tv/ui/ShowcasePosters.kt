package com.braviafamily.tv.ui

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.braviafamily.tv.data.db.OPERA
import com.braviafamily.tv.data.repository.*

private val dyes = listOf(0xff892d29, 0xff18504a, 0xff80421e, 0xff58334c, 0xff2d4259)
private val gilt = Color(0xffffe5aa)

@Composable private fun Playbill(art: Art, item: Spotlight, index: Int) {
    val tone = Color(dyes[index % dyes.size])
    val opera = art == Art.Opera
    val gold = if (opera) gilt else White
    Photo(art, alignment = BiasAlignment(if (opera) .06f + index % 5 * .22f else index % 5 * .46f - .8f, 0f))
    Box(Modifier.fillMaxSize().background(Brush.linearGradient(
        listOf(tone.copy(.56f), tone.copy(.22f), Night.copy(.84f))))) {
        if (opera) {
            Box(Modifier.fillMaxSize().padding(6.dp).border(1.dp, gilt.copy(.45f), RoundedCornerShape(10.dp)))
        }
        Column(Modifier.align(Alignment.Center).padding(bottom = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            item.title.take(4).forEach {
                Label(it.toString(), size = 22, color = gold, bold = true, shadow = true, font = FontFamily.Serif)
            }
        }
    }
}

// The focus target outside Crossfade stays mounted even if a network response replaces a placeholder.
@Composable fun TopPoster(item: Spotlight, art: Art, index: Int, modifier: Modifier,
                          focus: () -> Unit, click: () -> Unit) {
    var active by remember { mutableStateOf(false) }
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        PosterFrame(click, Modifier.fillMaxWidth().aspectRatio(2f / 3f), radius = 14.dp, dim = .03f,
            onFocus = { active = it; if (it) focus() }) {
            Crossfade(art to item, Modifier.fillMaxSize(), tween(420), label = "top-poster") { (base, poster) ->
                Box(Modifier.fillMaxSize()) {
                    var unavailable by remember(poster.cover) { mutableStateOf(false) }
                    if (poster.cover.isBlank() || unavailable) Playbill(base, poster, index)
                    else {
                        Photo(base)
                        RemotePhoto(poster.cover, failed = { unavailable = true })
                    }
                    if (poster.rating.isNotBlank()) {
                        Label("★ " + poster.rating, Modifier.align(Alignment.TopEnd).padding(6.dp)
                            .background(Ink.copy(.82f), CircleShape).padding(horizontal = 7.dp, vertical = 3.dp),
                            size = 12, color = gilt, bold = true)
                    }
                    if (poster.badge.isNotBlank()) {
                        Label(poster.badge, Modifier.align(Alignment.BottomCenter).padding(6.dp)
                            .background(Ink.copy(.78f), CircleShape).padding(horizontal = 7.dp, vertical = 3.dp),
                            size = 12, color = if (base == Art.Opera) gilt else White)
                    }
                    poster.show?.recent?.let {
                        Box(Modifier.align(Alignment.BottomCenter).padding(horizontal = 8.dp)) {
                            Progress(it.percent() / 100f, White, 4.dp)
                        }
                    }
                }
            }
        }
        Crossfade(item.title, animationSpec = tween(420), label = "top-caption") {
            Label(it, Modifier.padding(top = 9.dp), size = 15, color = if (active) White else White.copy(.9f),
                bold = active, shadow = true)
        }
    }
}

@Composable fun LibraryPoster(item: Spotlight, modifier: Modifier, initial: Boolean = false,
                              portrait: Boolean = false, focus: () -> Unit = {}, click: () -> Unit) {
    val show = item.show ?: return
    val opera = show.resume.kind == OPERA
    Column(modifier) {
        PosterFrame(click, Modifier.fillMaxWidth().aspectRatio(if (portrait) 2f / 3f else 16f / 9f),
            initial, dim = .09f, onFocus = { if (it) focus() }) {
            Photo(if (opera) Art.Opera else Art.Cinema)
            RemotePhoto(if (portrait) item.cover else item.scene, landscape = !portrait)
            Box(Modifier.matchParentSize().background(bottomScrim))
            Row(Modifier.padding(10.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                if (opera) {
                    if (show.pinned) Badge("置顶")
                    val duration = show.recent?.duration ?: show.resume.duration
                    if (duration > 0L) Badge(clock(duration))
                    else if (show.episodes.size > 1) Badge("共 " + show.episodes.size + " 集")
                } else show.tags.take(3).forEach { Badge(it, size = 12) }
            }
            if (!portrait) Label(show.title, Modifier.align(Alignment.BottomStart).padding(15.dp),
                size = if (opera) 24 else 20, lines = 2, bold = true, shadow = true)
            show.recent?.let {
                Box(Modifier.align(Alignment.BottomCenter).padding(horizontal = 12.dp, vertical = 5.dp)) {
                    Progress(it.percent() / 100f, White, 4.dp)
                }
            }
        }
        if (portrait) Label(show.title, Modifier.height(68.dp).padding(top = 12.dp),
            size = 20, lines = 2, bold = true, shadow = true)
    }
}
