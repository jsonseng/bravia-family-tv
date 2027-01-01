package com.braviafamily.tv.data.repository

import com.braviafamily.tv.data.db.*
import com.braviafamily.tv.data.prefs.Root
import java.text.Collator
import java.util.Locale
import okhttp3.Request
import okhttp3.HttpUrl

data class Spotlight(val show: Show, val cover: String, val scene: String, val movie: Movie?)

// A single URL in an existing v1 index remains valid. New entries can carry ordered alternatives.
fun artwork(vararg sources: String) = sources.flatMap { it.lines() }.filter { it.isNotBlank() }
    .distinct().joinToString("\n")

fun Show.spotlight(data: Catalog): Spotlight {
    val movie = if (resume.kind == CINEMA) data.movies[title] else null
    val preview = artwork(resume.thumbnail, thumbnail)
    val cover = artwork(movie?.poster.orEmpty(), preview)
    return Spotlight(this, cover, artwork(movie?.backdrop.orEmpty(), preview, cover), movie)
}

fun List<Show>.featured() = sortedWith(
    compareByDescending<Show> { it.resumeWatch?.takeUnless { w -> w.ended }?.updated ?: 0L }
        .thenByDescending { it.pinned }
)

fun List<Show>.upNext() = filter { it.resumeWatch?.ended == false }.sortedByDescending { it.resumeWatch?.updated }

const val PREVIEW_LIMIT = 3

fun showcase(shows: List<Show>, data: Catalog): List<Spotlight> =
    shows.featured().take(PREVIEW_LIMIT).map { it.spotlight(data) }

// Include only indexed videos visible to this library. Propagate the first usable still up the
// folder tree once, including nested folders with no videos of their own.
class FolderIndex(private val kind: String, items: List<Entry>, shows: List<Show>, roots: List<Root>) {
    private val folders = items.filter { it.kind == kind && it.folder }.associateBy { it.fid }
    private val bound = roots.associateBy { it.fid }
    val files = buildMap { shows.forEach { show -> show.episodes.forEach { put(it.fid, show) } } }
    private val names = Collator.getInstance(Locale.CHINA)
    private val order = compareByDescending<Entry> { it.folder }
        .thenComparator { a, b -> names.compare(a.name, b.name) }.thenBy { it.fid }
    private val groups = items.filter { it.kind == kind && (it.folder || it.fid in files) }
        .groupBy { it.parent }.mapValues { it.value.sortedWith(order) }
    private val covers = mutableMapOf<String, String>()

    init {
        for ((id, children) in groups) {
            val first = children.firstOrNull { !it.folder && it.thumbnail.isNotBlank() } ?: continue
            covers[id] = first.thumbnail
        }
        for ((id, still) in covers.toMap()) {
            var next = id
            while (next !in bound) {
                next = folders[next]?.parent ?: break
                if (next.isEmpty() || covers.putIfAbsent(next, still) != null) break
            }
        }
    }

    fun children(folder: String) = if (folder.isEmpty()) bound.values.map { Entry(kind, it.fid, "", it.name, true) }.sortedWith(order)
        else groups[folder].orEmpty()

    fun parent(id: String) = if (id in bound) "" else folders[id]?.parent.orEmpty()
    fun cover(file: Entry) = artwork(covers[file.fid].orEmpty(), file.thumbnail, folders[file.fid]?.thumbnail.orEmpty())
    fun summary(id: String): String {
        val rows = groups[id].orEmpty()
        if (rows.isEmpty()) return "空目录"
        val dirs = rows.count { it.folder }
        return listOfNotNull(if (dirs > 0) "$dirs 个子目录" else null,
            if (rows.size > dirs) "${rows.size - dirs} 个视频" else null).joinToString(" · ")
    }
    fun lineage(id: String): List<String> {
        val result = linkedSetOf<String>()
        var node = id
        while (node.isNotEmpty() && result.add(node)) {
            if (node in bound) return result.toList()
            node = parent(node)
        }
        return emptyList()
    }

    fun path(id: String): String {
        val seen = mutableSetOf<String>()
        val names = mutableListOf<String>()
        var node = id
        while (node.isNotEmpty() && seen.add(node)) {
            names.add(bound[node]?.name ?: folders[node]?.name ?: break)
            node = parent(node)
        }
        return (listOf("已绑定目录") + names.asReversed()).joinToString("   ›   ")
    }
}

// Only a direct GET for a still indexed by the drive is eligible for first-party credentials.
// Re-evaluate each network hop, including signed CDN redirects, on the isolated image client.
private val stillPath = Regex("/1/clouddrive/file/video/(thumbnail|quick|preview)(/[a-zA-Z0-9_-]+)?")
internal fun HttpUrl.driveStill() = isHttps && port == 443 && host == "drive-pc.quark.cn" &&
    username.isEmpty() && password.isEmpty() && stillPath.matches(encodedPath)

internal fun Request.isIndexedStill(origin: HttpUrl, catalog: Catalog): Boolean {
    if (method != "GET" || url != origin || !url.driveStill()) return false
    val target = url.toString()
    return catalog.items.any { row ->
        target in row.thumbnail && row.thumbnail.lineSequence().any { it == target }
    }
}

internal fun Request.publicImageRequest(): Request = newBuilder()
    .removeHeader("Cookie").removeHeader("Authorization").removeHeader("Referer").build()
