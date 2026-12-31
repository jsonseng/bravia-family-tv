package com.braviafamily.tv.data.repository

import com.braviafamily.tv.data.db.*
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

data class Show(val id: String, val title: String, val episodes: List<Entry>, val pinned: Boolean,
                val recent: Watch?, val tags: List<String>) {
    val resume get() = episodes.firstOrNull { it.fid == recent?.fid } ?: episodes.first()
    val thumbnail get() = episodes.firstOrNull { it.thumbnail.isNotBlank() }?.thumbnail.orEmpty()
}
data class Catalog(
    val items: List<Entry> = emptyList(), val watches: Map<String, Watch> = emptyMap(),
    val edits: Map<String, Curation> = emptyMap(), val movies: Map<String, Movie> = emptyMap()
) {
    fun shows(kind: String, roots: Set<String>, includeHidden: Boolean = false): List<Show> {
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
        val chinese = Collator.getInstance(Locale.CHINA)
        return grouped.mapNotNull { (id, files) ->
            val edit = if (kind == OPERA) edits[id] else null
            if (!includeHidden && edit?.hidden == true) return@mapNotNull null
            val sorted = files.sortedWith(compareBy({ parsed(it).season }, { parsed(it).number ?: when {
                "上集" in it.name -> 1
                "中集" in it.name -> 2
                "下集" in it.name -> 3
                else -> 0
            } }, { it.name }))
            val first = sorted.first()
            val title = if (kind == OPERA) OperaTitleCleaner.title(folders[id]?.name ?: first.name, edit?.title)
                else parsed(first).title
            Show(id, title, sorted, edit?.pinned == true, files.mapNotNull { watches[it.fid] }.maxByOrNull { it.updated },
                files.flatMap { parsed(it).tags }.distinct())
        }.sortedWith(compareByDescending<Show> { it.pinned }.thenByDescending { it.recent?.updated ?: 0L }
            .thenComparator { a, b -> chinese.compare(a.title, b.title) })
    }
}
