package com.braviafamily.tv.data.repository

import com.braviafamily.tv.data.db.*
import com.braviafamily.tv.data.prefs.*
import com.braviafamily.tv.data.quark.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import okhttp3.OkHttpClient
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

class MediaSyncRepository(
    val db: Library, private val settings: SettingsStore, private val api: QuarkApiClient,
    private val scope: CoroutineScope
) {
    val catalog = combine(db.entries(), db.watched(), db.curated(), db.movies()) { files, watches, edits, movies ->
        Catalog(files, watches.associateBy { it.fid }, edits.associateBy { it.fid }, movies.associateBy { it.title })
    }.flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.Eagerly, Catalog())

    // Library scans, filename parsing and collation stay off the TV's main thread.
    val shelves = combine(catalog.map { it.copy(movies = emptyMap()) }.distinctUntilChanged(),
        settings.current) { source, config ->
        source.shows(OPERA, config.opera.map { it.fid }.toSet()) to
            source.shows(CINEMA, config.cinema.map { it.fid }.toSet())
    }.flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.WhileSubscribed(5000),
        emptyList<Show>() to emptyList<Show>())

    val syncStatus = MutableStateFlow(settings.lastSync.ifBlank { "尚未同步" })
    private val lock = Mutex()
    private var enrichJob: Job? = null
    private val metadata = OkHttpClient.Builder().followRedirects(false).build()

    fun testTmdb(config: Settings, key: String) {
        check(metadata.json(config.tmdb.trimEnd('/') + "/configuration",
            mapOf("api_key" to key)).has("images"))
    }

    fun sync(): Boolean {
        if (!lock.tryLock()) return false
        syncStatus.value = "正在连接夸克…"
        scope.launch(Dispatchers.IO) {
            try {
                val config = settings.current.value
                check((config.opera + config.cinema).isNotEmpty())
                api.member()
                val result = linkedMapOf<Pair<String, String>, Entry>()
                for (kind in listOf(OPERA, CINEMA)) {
                    // Keep configured root names for numeric episodes like "05.mp4".
                    config.roots(kind).forEach { root ->
                        result.putIfAbsent(kind to root.fid, Entry(kind, root.fid, "", root.name, true))
                    }
                    val queue = ArrayDeque(config.roots(kind).map { it.fid })
                    val visited = mutableSetOf<String>()
                    while (queue.isNotEmpty()) {
                        val parent = queue.removeFirst()
                        if (!visited.add(parent)) continue
                        for (file in api.list(kind, parent)) {
                            if (file.folder) queue.add(file.fid)
                            if (file.folder || file.video || file.subtitle) result[kind to file.fid] = file
                        }
                        syncStatus.value = "同步中 · 已发现 " + result.size + " 项"
                    }
                }
                val files = result.values.toList()
                check(config == settings.current.value)
                db.replace(files)
                settings.lastSync = LocalDateTime.now().format(DateTimeFormatter.ofPattern("MM-dd HH:mm")) +
                    " · 已同步 " + files.count { it.video } + " 部视频"
                syncStatus.value = settings.lastSync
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
            } catch (_: Exception) {
                syncStatus.value = "同步未完成，已保留原片单。请检查登录、目录和网络"
            } finally {
                lock.unlock()
            }
        }
        return true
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
