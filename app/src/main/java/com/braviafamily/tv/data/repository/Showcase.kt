package com.braviafamily.tv.data.repository

import android.content.Context
import com.braviafamily.tv.data.db.CINEMA
import com.braviafamily.tv.data.db.OPERA
import com.google.gson.JsonParser
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.concurrent.TimeUnit

data class Spotlight(
    val title: String, val cover: String = "", val scene: String = "",
    val rating: String = "", val badge: String = "", val show: Show? = null
)

fun Show.spotlight(data: Catalog): Spotlight {
    val movie = if (resume.kind == CINEMA) data.movies[title] else null
    val preview = resume.thumbnail.ifBlank { thumbnail }
    val cover = movie?.poster.orEmpty().ifBlank { preview }
    val scene = movie?.backdrop.orEmpty().ifBlank { preview.ifBlank { cover } }
    val badge = when {
        resume.kind == CINEMA && tags.isNotEmpty() -> tags.joinToString(" · ")
        pinned -> "置顶"
        episodes.size > 1 -> "共 " + episodes.size + " 集"
        else -> ""
    }
    return Spotlight(title, cover, scene, movie?.rating.orEmpty(), badge, this)
}

private val classics = listOf("春草闯堂", "荔镜记", "苏六娘", "辞郎洲", "陈三五娘")
private val channels = listOf("综合频道", "电视剧场", "电影频道", "综艺频道", "少儿频道")
private val genres = listOf("剧情佳作", "悬疑剧场", "纪录片", "合家欢", "科幻电影")

fun List<Show>.featured(): List<Show> = sortedWith(
    compareByDescending<Show> { it.recent?.takeUnless { w -> w.ended }?.updated ?: 0L }
        .thenByDescending { it.pinned }
)

// Public suggestions are browsing links only. A title match must never start a different file.
fun showcase(kind: String, shows: List<Show>, data: Catalog, trending: List<Spotlight>): List<Spotlight> {
    val local = shows.featured().take(5).map { it.spotlight(data) }
    val suggestions = if (kind == OPERA) emptyList() else trending
    val fallback = when (kind) {
        OPERA -> classics
        CINEMA -> genres
        else -> channels
    }.mapIndexed { i, title ->
        Spotlight(title, badge = when (kind) {
            OPERA -> if (i % 2 == 0) "经典全本" else "潮剧名段"
            CINEMA -> "影院精选"
            else -> "电视直播"
        })
    }
    return (local + suggestions + fallback).distinctBy { it.title }.take(5)
}

internal const val SIX_HOURS = 6 * 60 * 60 * 1000L
internal fun cacheFresh(age: Long) = age in 0 until SIX_HOURS
private const val DESKTOP = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 " +
    "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

private fun HttpUrl.isDoubanImage() = isHttps && host.endsWith(".doubanio.com") &&
    port == 443 && username.isEmpty() && password.isEmpty()

// Also run on redirects. The image client never shares Quark's playback stack or cookie store.
internal fun Request.publicImageRequest(): Request = newBuilder()
    .removeHeader("Cookie").removeHeader("Authorization").removeHeader("Referer").apply {
        if (url.isDoubanImage()) {
            header("Referer", "https://movie.douban.com/")
            header("User-Agent", DESKTOP)
        }
    }.build()

internal fun parseTrending(raw: String): List<Spotlight> = runCatching {
    JsonParser.parseString(raw).asJsonObject.getAsJsonArray("subjects").take(8).mapNotNull { item ->
        if (!item.isJsonObject) return@mapNotNull null
        val obj = item.asJsonObject
        fun field(key: String) = obj.get(key)?.takeIf { it.isJsonPrimitive }?.asString.orEmpty().trim().take(80)
        val title = field("title")
        val cover = obj.get("cover")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
        if (title.isEmpty() || cover.toHttpUrlOrNull()?.isDoubanImage() != true) return@mapNotNull null
        Spotlight(title, cover, cover, field("rate"), field("episodes_info"))
    }
}.getOrDefault(emptyList())

internal fun mixedHighlights(tv: List<Spotlight>, films: List<Spotlight>) =
    (0 until maxOf(tv.size, films.size)).flatMap { listOfNotNull(tv.getOrNull(it), films.getOrNull(it)) }
        .distinctBy { it.title }

class Trending(context: Context, scope: CoroutineScope) {
    private val disk = context.getSharedPreferences("public-posters", Context.MODE_PRIVATE)
    private val client = OkHttpClient.Builder().cookieJar(CookieJar.NO_COOKIES)
        .followRedirects(false).callTimeout(8, TimeUnit.SECONDS).build()

    private fun load(type: String, tag: String): String {
        val url = HttpUrl.Builder().scheme("https").host("movie.douban.com").addPathSegments("j/search_subjects")
            .addQueryParameter("type", type).addQueryParameter("tag", tag)
            .addQueryParameter("page_limit", "8").addQueryParameter("page_start", "0").build()
        val request = Request.Builder().url(url).header("User-Agent", DESKTOP)
            .header("Referer", "https://movie.douban.com/" + if (type == "tv") "tv/" else "explore").build()
        return client.newCall(request).execute().use {
            if (it.isSuccessful) it.peekBody(128 * 1024L).string() else ""
        }
    }

    private fun feed(type: String, tag: String) = flow {
        val key = type + tag
        val stamp = key + "-updated"
        val age = System.currentTimeMillis() - disk.getLong(stamp, 0L)
        val cached = parseTrending(disk.getString(key, "").orEmpty())
        emit(cached)
        if (cached.isNotEmpty() && cacheFresh(age)) delay(SIX_HOURS - age)
        while (currentCoroutineContext().isActive) {
            val raw = runCatching { load(type, tag) }.getOrDefault("")
            val fresh = parseTrending(raw)
            if (fresh.isNotEmpty()) {
                disk.edit().putString(key, raw).putLong(stamp, System.currentTimeMillis()).apply()
                emit(fresh)
            }
            // Keep the last valid response on network failure. Never replace it with an error page.
            delay(if (fresh.isEmpty()) 15 * 60_000L else SIX_HOURS)
        }
    }.flowOn(Dispatchers.IO)

    private val sharing = SharingStarted.WhileSubscribed(30_000)
    val domestic = feed("tv", "国产剧").stateIn(scope, sharing, emptyList())
    val cinema = combine(feed("tv", "热门"), feed("movie", "热门"), ::mixedHighlights)
        .stateIn(scope, sharing, emptyList())
}
