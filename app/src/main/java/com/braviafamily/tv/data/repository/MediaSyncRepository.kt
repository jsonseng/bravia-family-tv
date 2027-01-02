package com.braviafamily.tv.data.repository

import com.braviafamily.tv.data.db.*
import com.braviafamily.tv.data.prefs.*
import com.braviafamily.tv.data.quark.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import okhttp3.OkHttpClient
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

data class LibrarySnapshot(
    val catalog: Catalog = Catalog(), val settings: Settings = Settings(),
    val opera: List<Show> = emptyList(), val cinema: List<Show> = emptyList()
)

data class SyncState(
    val busy: Boolean = false, val manual: Boolean = false, val message: String = "",
    val lastSuccess: Long = 0L, val failed: Boolean = false
)

internal fun syncDue(last: Long, now: Long, cooldown: Long) =
    last <= 0L || now < last || now - last > cooldown

// One in-flight scan per channel. A manual refresh takes ownership of any silent scan.
internal class ChannelSync(lastSuccess: Long) {
    private val state = MutableStateFlow(SyncState(lastSuccess = lastSuccess))
    val updates = state.asStateFlow()

    @Synchronized fun begin(force: Boolean): Boolean {
        if (state.value.busy) {
            if (force) state.value = state.value.copy(manual = true)
            return false
        }
        state.value = SyncState(true, force, "正在连接夸克…", state.value.lastSuccess)
        return true
    }

    fun progress(size: Int) {
        state.update { it.copy(message = "同步中 · 已发现 $size 项") }
    }

    @Synchronized fun finish(time: Long, message: String) {
        state.value = SyncState(manual = state.value.manual, message = message, lastSuccess = time)
    }

    @Synchronized fun fail() {
        state.value = state.value.let {
            SyncState(manual = it.manual, lastSuccess = it.lastSuccess, failed = it.manual,
                message = if (it.manual) "同步未完成，已保留原片单。请检查登录、目录和网络" else "")
        }
    }
}

internal inline fun scanChannel(kind: String, roots: List<Root>, list: (String) -> List<Entry>,
                         progress: (Int) -> Unit): List<Entry> {
    require(roots.isNotEmpty())
    val result = linkedMapOf<String, Entry>()
    roots.forEach { result[it.fid] = Entry(kind, it.fid, "", it.name, true) }
    val queue = ArrayDeque(roots.map { it.fid })
    val visited = mutableSetOf<String>()
    while (queue.isNotEmpty()) {
        val parent = queue.removeFirst()
        if (!visited.add(parent)) continue
        for (file in list(parent)) {
            check(file.kind == kind && file.parent == parent)
            if (file.folder) queue.add(file.fid)
            if (file.folder || file.video || file.subtitle) result[file.fid] = file
        }
        progress(result.size)
    }
    return result.values.toList()
}

class MediaSyncRepository(
    val db: Library, private val settings: SettingsStore, private val api: QuarkApiClient,
    private val scope: CoroutineScope
) {
    internal val starting = MutableStateFlow(false)
    val catalog = combine(db.entries(), db.watched(), db.curated(), db.movies()) { files, watches, edits, movies ->
        Catalog(files, watches.associateBy { it.fid }, edits.associateBy { it.fid }, movies.associateBy { it.title })
    }.flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.Eagerly, Catalog())

    internal val subtitles = catalog.map { it.items }.distinctUntilChanged().map { items ->
        items.filter { it.subtitle }.groupBy { it.kind to it.parent }
    }.flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.Eagerly, emptyMap())

    // Publish the rows and their derived shows together. Movie artwork changes need no re-sort.
    val snapshot = combine(catalog, settings.current) { source, config -> source to config }
        .runningFold(LibrarySnapshot()) { previous, (data, config) ->
            if (previous.settings == config && previous.catalog.copy(movies = data.movies) == data) {
                previous.copy(catalog = data)
            } else LibrarySnapshot(data, config,
                data.shows(OPERA, config.opera.map { it.fid }.toSet(), sort = config.operaSort),
                data.shows(CINEMA, config.cinema.map { it.fid }.toSet(), sort = config.cinemaSort))
        }.flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.Eagerly, LibrarySnapshot())

    private val channels = listOf(OPERA, CINEMA).associateWith { ChannelSync(settings.lastSuccess(it)) }
    fun channel(kind: String) = channels.getValue(kind).updates
    val syncStatus = combine(channel(OPERA), channel(CINEMA)) { opera, cinema ->
        val states = listOf(opera, cinema)
        when {
            states.any { it.busy } -> "同步中 · " + channels.keys.filter { channel(it).value.busy }
                .joinToString("、") { if (it == OPERA) "潮剧" else "追剧" }
            states.any { it.failed } -> states.first { it.failed }.message
            else -> settings.lastSync.ifBlank { "尚未同步" }
        }
    }.stateIn(scope, SharingStarted.Eagerly, settings.lastSync.ifBlank { "尚未同步" })
    private var enrichJob: Job? = null
    private val metadata = OkHttpClient.Builder().followRedirects(false).build()

    fun testTmdb(config: Settings, key: String) {
        check(metadata.json(config.tmdb.trimEnd('/') + "/configuration",
            mapOf("api_key" to key)).has("images"))
    }

    fun syncAll(force: Boolean = true): Boolean {
        val bound = channels.keys.filter { settings.current.value.roots(it).isNotEmpty() }
        return bound.map { syncChannel(it, force) }.any { it }
    }

    fun syncChannel(kind: String, force: Boolean = false, cooldownMs: Long = 30_000): Boolean {
        val scan = channels.getValue(kind)
        val config = settings.current.value
        val roots = config.roots(kind)
        if (roots.isEmpty() || (!force && api.cookies.value.isEmpty())) return false
        if (!force && !syncDue(settings.lastSuccess(kind), System.currentTimeMillis(), cooldownMs)) return false
        if (!scan.begin(force)) return true
        scope.launch(Dispatchers.IO) {
            try {
                check(api.cookies.value.isNotEmpty())
                suspend fun yieldToPlayer() {
                    if (!force && starting.value) {
                        withTimeoutOrNull(15_000) { starting.first { !it } }
                    }
                }
                yieldToPlayer()
                api.member()
                val files = scanChannel(kind, roots, { yieldToPlayer(); api.list(kind, it) }, scan::progress)
                ensureActive()
                check(roots == settings.current.value.roots(kind))
                db.replaceKind(kind, files)
                val now = System.currentTimeMillis()
                settings.markSynced(kind, now)
                val stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("MM-dd HH:mm:ss"))
                val label = if (kind == OPERA) "潮剧" else "追剧"
                val summary = "$stamp · ${label}已同步 " + files.count { it.video } + " 部视频"
                settings.lastSync = summary
                if (kind == CINEMA) refreshMetadata(config, files)
                scan.finish(now, summary)
            } catch (cancelled: CancellationException) {
                scan.fail()
                throw cancelled
            } catch (_: Exception) {
                scan.fail()
            }
        }
        return true
    }

    private fun refreshMetadata(config: Settings, files: List<Entry>) {
        enrichJob?.cancel()
        val key = settings.secret("tmdbKey")
        if (key.isNotEmpty()) enrichJob = scope.launch(Dispatchers.IO) {
            val titles = Catalog(files).shows(CINEMA, config.cinema.map { it.fid }.toSet())
            for (show in titles.distinctBy { it.title }) {
                ensureActive()
                runCatching { enrich(config, key, show) }
                delay(300)
            }
        }
    }

    private suspend fun enrich(config: Settings, key: String, show: Show) {
        val series = show.episodes.size > 1 || MediaFilenameParser.parse(show.resume.name).number != null
        val path = if (series) "tv" else "movie"
        val reply = metadata.json(config.tmdb.trimEnd('/') + "/search/" + path,
            mapOf("api_key" to key, "query" to show.title, "language" to "zh-CN"))
        val hit = reply.getAsJsonArray("results").firstOrNull()?.asJsonObject ?: return
        fun image(key: String) = hit.str(key).takeIf { it.startsWith('/') }
            ?.let { config.images.trimEnd('/') + it }.orEmpty()
        db.save(Movie(show.title, image("poster_path"), image("backdrop_path"),
            hit.str("overview"), hit.str(if (series) "first_air_date" else "release_date").take(4),
            hit.str("vote_average").take(3)))
    }
}
