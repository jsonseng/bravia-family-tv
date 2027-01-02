package com.braviafamily.tv.data.repository

import com.braviafamily.tv.data.db.*
import com.braviafamily.tv.data.prefs.OperaSort
import java.text.Collator
import java.util.Locale

private val resolution = Regex("""(?i)(?<!\d)(2160p?|4k|1080[pi]?|720p|UHD|HDR10\+?|HDR|HEVC|[hx]\.?26[45]|AVC|Blu-?Ray|WEB[-. ]?DL|AAC|DTS|杜比视界|Dolby[ .]?Vision|\bDV\b|高清|超清|夸克网盘)""")
private val ext = Regex("""(?i)\.(mp4|mkv|rmvb?|flv|wmv|dat|vob|avi|mov|ts|m2ts|m4v|webm|mpg|mpeg|iso|asf|3gp)$""")
val Entry.video get() = !folder && ext.containsMatchIn(name)
val Entry.subtitle get() = !folder && name.substringAfterLast('.').lowercase() in listOf("srt", "ass", "vtt")
private fun clean(name: String) = name.replace(ext, "").replace(resolution, " ")
    .replace(Regex("""[\[【(（]\s*[]】)）]"""), " ")
    .replace(Regex("""[\s._-]+"""), " ").trim(' ', '《', '》')

object OperaTitleCleaner {
    fun title(name: String, custom: String? = null) = custom?.trim()?.takeIf(String::isNotEmpty)
        ?: clean(name).ifBlank { name.substringBeforeLast('.') }
}

data class Parsed(val title: String, val season: Int, val number: Int?, val tags: List<String>) {
    val episode get() = number?.let { (if (season > 1) "第 $season 季 " else "") + "第 $it 集" }.orEmpty()
}

object MediaFilenameParser {
    private val episode = Regex("""(?i)(?:S(\d{1,2})[ ._-]*)?EP?(\d{1,3})(?![a-z\d])|第\s*([零〇一二两三四五六七八九十百\d]+)\s*[集话期]|^(\d{1,3})$""")
    private fun number(raw: String): Int? {
        raw.toIntOrNull()?.let { return it }
        var value = 0
        var digit = 0
        for (c in raw.replace('两', '二').replace('〇', '零')) {
            when (c) {
                '百', '十' -> { value += maxOf(1, digit) * if (c == '百') 100 else 10; digit = 0 }
                else -> digit = "零一二三四五六七八九".indexOf(c)
            }
        }
        return value + digit
    }

    fun parse(name: String, folder: String = ""): Parsed {
        val source = name.replace(ext, "")
        val match = episode.find(source)
        val groups = match?.groupValues
        val n = groups?.drop(2)?.firstOrNull { it.isNotEmpty() }?.let(::number)
        val title = clean(match?.let { source.take(it.range.first) } ?: source)
            .ifBlank { clean(folder) }.ifBlank { source }
        fun has(pattern: String) = Regex(pattern, RegexOption.IGNORE_CASE).containsMatchIn(name)
        val tags = buildList {
            if (has("2160|4k|uhd")) add("4K") else if (has("1080")) add("1080P")
            if (has("""\bDV\b|Dolby[ .]?Vision|杜比视界""")) add("DV")
            if (has("HDR")) add("HDR")
        }
        return Parsed(title, groups?.get(1)?.toIntOrNull() ?: 1, n, tags)
    }
}

const val NEW_WINDOW_MS = 14L * 24 * 60 * 60 * 1000

fun meaningfulWatchThresholdMs(durationMs: Long) = if (durationMs in 1..29_999L) 3_000L else 10_000L

fun Entry.isInProgress(watch: Watch?) = watch != null && !watch.ended &&
    watch.position >= meaningfulWatchThresholdMs(watch.duration.takeIf { it > 0 } ?: duration)

fun Entry.isMeaningfullyWatched(watch: Watch?) =
    watch != null && (watch.ended || watch.playCount > 0 || isInProgress(watch))

val Entry.freshAddedAt get() = maxOf(firstSeenAt, createdAt.takeIf { it > 0 } ?: updatedAt)

internal fun Parsed.orderNumber(name: String) = number ?: when {
    "上集" in name -> 1
    "中集" in name -> 2
    "下集" in name -> 3
    else -> 0
}

data class ResumeTarget(val file: Entry, val fromStart: Boolean, val nextEpisode: Boolean = false)

data class Show(val id: String, val title: String, val episodes: List<Entry>, val pinned: Boolean,
                val recent: Watch?, val tags: List<String>, private val history: Map<String, Watch> = emptyMap()) {
    val kind get() = episodes.first().kind
    fun watch(file: Entry) = history[file.fid] ?: recent?.takeIf { it.fid == file.fid }
    private val unseen = episodes.filterNot { it.isMeaningfullyWatched(watch(it)) }
    val unwatchedEpisodeCount get() = unseen.size
    val isUnwatched get() = unwatchedEpisodeCount == episodes.size
    val freshAddedAt = episodes.maxOf { it.freshAddedAt }
    fun isNewUnwatched(nowMillis: Long) =
        isUnwatched && freshAddedAt > 0 && freshAddedAt >= nowMillis - NEW_WINDOW_MS
    fun hasNewUnwatchedEpisode(nowMillis: Long) = !isUnwatched &&
        unseen.any { it.freshAddedAt > 0 && it.freshAddedAt >= nowMillis - NEW_WINDOW_MS }

    val maxEpisodePlays = episodes.maxOf { watch(it)?.playCount ?: 0 }
    val totalPlays = episodes.sumOf { watch(it)?.playCount ?: 0 }
    val totalReplays = episodes.sumOf { ((watch(it)?.playCount ?: 0) - 1).coerceAtLeast(0) }
    val isFrequent get() = pinned || maxEpisodePlays >= 2
    val lastWatchedAt get() = recent?.updated ?: 0L
    val resumeWatch = episodes.mapNotNull { file -> watch(file)?.takeIf { file.isInProgress(it) } }
        .maxByOrNull { it.updated }
    val hasInProgress get() = resumeWatch != null
    val smartResume: ResumeTarget = run {
        val partial = resumeWatch
        if (partial != null) return@run ResumeTarget(episodes.first { it.fid == partial.fid }, false)
        if (recent?.ended == true) {
            val index = episodes.indexOfFirst { it.fid == recent.fid }
            if (index >= 0) for (i in index + 1 until episodes.size) {
                val file = episodes[i]
                if (!file.isMeaningfullyWatched(watch(file))) return@run ResumeTarget(file, true, true)
            }
        }
        ResumeTarget(episodes.first(), true)
    }
    val resume get() = smartResume.file
    val thumbnail get() = episodes.firstOrNull { it.thumbnail.isNotBlank() }?.thumbnail.orEmpty()
}

private fun String.searchKey() = filterNot { it == '_' || it.isWhitespace() }.lowercase()

fun Show.matchedEpisode(query: String): Entry? {
    val key = query.searchKey()
    return if (key.isEmpty()) null else episodes.firstOrNull { it.name.searchKey().contains(key) }
}

fun Show.matches(query: String) = title.searchKey().contains(query.searchKey()) || matchedEpisode(query) != null

private fun titleComparator(): Comparator<Show> {
    val chinese = Collator.getInstance(Locale.CHINA)
    return Comparator<Show> { a, b -> chinese.compare(a.title, b.title) }.thenBy { it.id }
}

fun hotComparator() = compareByDescending<Show> { it.pinned }
    .thenByDescending { it.totalReplays }.thenByDescending { it.maxEpisodePlays }
    .thenByDescending { it.totalPlays }.thenByDescending { it.lastWatchedAt }.then(titleComparator())

private fun Show.priority(nowMillis: Long) = when {
    isNewUnwatched(nowMillis) -> 0
    isUnwatched -> 1
    hasInProgress -> 2
    isFrequent -> 3
    else -> 4
}

fun showOrder(sort: OperaSort, nowMillis: Long = System.currentTimeMillis()): Comparator<Show> {
    val byTitle = titleComparator()
    val byDate = compareByDescending<Show> { it.freshAddedAt }.then(byTitle)
    val byRecent = compareByDescending<Show> { it.lastWatchedAt }.then(byTitle)
    val hot = hotComparator()
    return when (sort) {
        OperaSort.SMART -> compareBy<Show> { it.priority(nowMillis) }.thenComparator { a, b ->
            when (a.priority(nowMillis)) {
                0, 1 -> byDate
                3 -> hot
                else -> byRecent
            }.compare(a, b)
        }
        OperaSort.RECENT_ADDED -> byDate
        OperaSort.MOST_PLAYED -> hot
        OperaSort.TITLE -> byTitle
    }
}

data class Catalog(
    val items: List<Entry> = emptyList(), val watches: Map<String, Watch> = emptyMap(),
    val edits: Map<String, Curation> = emptyMap(), val movies: Map<String, Movie> = emptyMap()
) {
    fun shows(kind: String, roots: Set<String>, includeHidden: Boolean = false,
              sort: OperaSort = OperaSort.SMART, nowMillis: Long = System.currentTimeMillis()): List<Show> {
        val folders = items.filter { it.kind == kind && it.folder }.associateBy { it.fid }
        val videos = items.filter { it.kind == kind && it.video }.filter { file ->
            var id = file.parent
            val seen = mutableSetOf<String>()
            while (id !in roots && seen.add(id)) id = folders[id]?.parent ?: break
            id in roots
        }
        val parsedNames = videos.associate { it.fid to
            MediaFilenameParser.parse(it.name, folders[it.parent]?.name.orEmpty()) }
        fun parsed(f: Entry) = parsedNames.getValue(f.fid)
        val grouped = videos.groupBy { f ->
            val p = parsed(f)
            when {
                kind == OPERA && f.parent !in roots -> f.parent
                kind == CINEMA && p.number != null -> f.parent + ":" + p.title
                else -> f.fid
            }
        }
        return grouped.mapNotNull { (id, files) ->
            val edit = if (kind == OPERA) edits[id] else null
            if (!includeHidden && edit?.hidden == true) return@mapNotNull null
            val sorted = files.sortedWith(compareBy({ parsed(it).season }, { parsed(it).orderNumber(it.name) }, { it.name }, { it.fid }))
            val first = sorted.first()
            val title = if (kind == OPERA) OperaTitleCleaner.title(folders[id]?.name ?: first.name, edit?.title)
                else parsed(first).title
            val history = sorted.mapNotNull { watches[it.fid] }
            val latest = history.maxByOrNull { it.updated }
            Show(id, title, sorted, edit?.pinned == true, latest,
                files.flatMap { parsed(it).tags }.distinct(), history.associateBy { it.fid })
        }.sortedWith(showOrder(sort, nowMillis))
    }
}
