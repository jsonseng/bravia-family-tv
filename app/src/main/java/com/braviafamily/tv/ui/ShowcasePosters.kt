package com.braviafamily.tv.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.RoundedCornerShape
import java.time.Instant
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
    recent?.let { return if (it.ended) "已看完" else "已看 ${it.progressLabel()}" }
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

internal data class PosterBadge(val text: String, val tone: BadgeTone, val leading: Boolean = true)

internal fun Show.posterBadge(nowMillis: Long): PosterBadge? = when {
    isFrequent -> {
        val label = if (pinned) "★ 常看" else "热门"
        val suffix = when {
            totalReplays > 0 && episodes.size == 1 -> " · $maxEpisodePlays 遍"
            totalReplays > 0 -> " · 重看 $totalReplays 次"
            isUnwatched -> " · 未看"
            else -> ""
        }
        PosterBadge(label + suffix, BadgeTone.Frequent, !pinned)
    }
    isNewUnwatched(nowMillis) -> PosterBadge("新入未看", BadgeTone.Fresh)
    isUnwatched -> PosterBadge("未看", BadgeTone.Unseen)
    hasNewUnwatchedEpisode(nowMillis) -> PosterBadge("新集未看", BadgeTone.NewEpisode)
    else -> null
}

internal fun durationLabel(ms: Long): String {
    val minutes = ms / 60_000
    return when {
        ms <= 0 -> ""
        minutes == 0L -> "${(ms / 1000).coerceAtLeast(1)}秒"
        minutes < 60 -> "${minutes}分钟"
        minutes % 60 == 0L -> "${minutes / 60}小时"
        else -> "${minutes / 60}小时${minutes % 60}分"
    }
}

private fun dateLabel(ms: Long, nowMillis: Long): String {
    val today = dayOf(nowMillis)
    return when (val date = dayOf(ms)) {
        today -> "今天"
        today.minusDays(1) -> "昨天"
        else -> shortDate.format(date)
    }
}

internal fun Show.operaMeta(query: String, nowMillis: Long = System.currentTimeMillis()) = posterMeta(query, nowMillis)
internal fun Show.cinemaMeta(query: String, nowMillis: Long = System.currentTimeMillis()) = posterMeta(query, nowMillis)

private fun Show.posterMeta(query: String, nowMillis: Long): String {
    matchedEpisode(query)?.let { return "匹配 · " + it.name.substringBeforeLast('.').replace('_', ' ') }
    val pinnedSuffix = if (pinned) " · 已置顶" else ""
    if (isUnwatched) {
        val date = when {
            isNewUnwatched(nowMillis) -> dateLabel(freshAddedAt, nowMillis).let {
                it + if (it.first().isDigit()) " 新加入" else "新加入"
            }
            freshAddedAt > 0 -> shortDate.format(dayOf(freshAddedAt)) + " 收录"
            else -> null
        }
        val length = if (episodes.size > 1) "共 ${episodes.size} 集" else durationLabel(resume.duration).ifBlank { null }
        return listOfNotNull(date, length).joinToString(" · ").ifBlank { "尚未观看" } + pinnedSuffix
    }
    val watch = recent ?: return ""
    if (isFrequent) {
        val plays = if (episodes.size > 1) "重看 $totalReplays 次" else "看过 $maxEpisodePlays 遍"
        return "$plays · 上次观看 ${dateLabel(watch.updated, nowMillis)}$pinnedSuffix"
    }
    resumeWatch?.let { return "看到 ${it.progressLabel()} · 上次观看 ${dateLabel(it.updated, nowMillis)}" }
    return if (watch.ended) "已看完 ✓ · " + shortDate.format(dayOf(watch.updated))
        else "看过 $maxEpisodePlays 遍 · 上次观看 ${dateLabel(watch.updated, nowMillis)}"
}

@Composable fun LibraryPoster(
    item: Spotlight, modifier: Modifier, initial: Boolean = false, portrait: Boolean = false,
    resume: Boolean = false, compact: Boolean = false, query: String = "", focus: () -> Unit = {},
    nowMillis: Long = System.currentTimeMillis(), imageHeight: Dp? = null, click: () -> Unit
) {
    val show = item.show
    val opera = show.kind == OPERA
    val meta = when {
        compact -> show.compactMeta()
        opera -> show.operaMeta(query, nowMillis)
        else -> show.cinemaMeta(query, nowMillis)
    }
    val match = show.matchedEpisode(query)
    val picture: @Composable BoxScope.() -> Unit = {
        Artwork(show.title, if (opera) "潮剧" else "影院", when {
            match != null -> artwork(match.thumbnail, item.scene)
            portrait -> item.cover
            else -> item.scene
        }, portrait, caption = !resume)
        if (resume) {
            Box(Modifier.matchParentSize().background(bottomScrim))
            Column(Modifier.align(Alignment.BottomStart).padding(start = 14.dp, end = 12.dp, bottom = 17.dp)) {
                Label(show.title)
                show.resumeWatch?.let { Label(it.resumeLabel(), type = Type.Meta, size = 12) }
            }
        }
        val badge = show.posterBadge(nowMillis)
        val rating = item.movie?.rating.orEmpty()
        val right = when {
            !opera && rating.isNotBlank() -> "★ $rating"
            show.episodes.size > 1 -> "共 ${show.episodes.size} 集"
            else -> ""
        }
        Row(Modifier.fillMaxWidth().padding(7.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Box(Modifier.weight(1f)) {
                if (badge != null) StatusBadge(badge.text, badge.tone, leading = badge.leading)
            }
            if (right.isNotEmpty()) StatusBadge(right, BadgeTone.Info)
        }
        val progress = if (match != null) show.watch(match)?.takeIf { match.isInProgress(it) } else show.resumeWatch
        WatchProgress(progress)
    }
    if (resume) {
        val bounds = if (imageHeight == null) modifier.aspectRatio(16f / 9) else modifier.height(imageHeight)
        TvOsCard(click, bounds, initial, focus = { if (it) focus() }, content = picture)
    } else TitledCard(show.title, click, modifier, meta, initial, portrait = portrait, imageHeight = imageHeight,
        focus = focus, content = picture)
}
