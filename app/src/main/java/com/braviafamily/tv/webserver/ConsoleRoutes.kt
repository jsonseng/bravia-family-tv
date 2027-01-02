package com.braviafamily.tv.webserver

import com.braviafamily.tv.BraviaFamilyApp
import com.braviafamily.tv.data.db.*
import com.braviafamily.tv.data.prefs.Root
import com.braviafamily.tv.data.prefs.Settings
import com.braviafamily.tv.data.repository.video
import com.braviafamily.tv.data.quark.*
import com.braviafamily.tv.player.CacheStats
import com.google.gson.*
import kotlinx.coroutines.runBlocking
import java.security.MessageDigest

private const val VALIDATE_TMDB = "/api/tmdb/validate"

data class Backup(val version: Int, val settings: Settings, val history: List<Watch>, val overrides: List<Curation>) {
    companion object {
        // An explicit zero belongs to a new, possibly very short visit. Only infer missing v1 fields.
        fun decode(input: JsonObject, gson: Gson): Backup {
            val data = gson.fromJson(input, Backup::class.java)
            val rows = input.getAsJsonArray("history")
            return data.copy(history = data.history.mapIndexed { index, watch ->
                val row = rows[index].asJsonObject
                fun count(field: String, fallback: Int): Int {
                    val value = row.get(field) ?: return fallback
                    require(value.isJsonPrimitive && value.asJsonPrimitive.isNumber)
                    return value.asBigDecimal.intValueExact()
                }
                val completed = count("completedCount", if (watch.ended) 1 else 0)
                val plays = count("playCount", maxOf(completed, if (watch.ended || watch.position > 0) 1 else 0))
                watch.copy(playCount = plays, completedCount = completed)
            }).validate()
        }
    }

    fun validate(): Backup {
        require(version == 1)
        settings.checked()
        require(history.all { it.fid.length in 1..128 && it.position >= 0 && it.duration >= 0 &&
            it.completedCount >= 0 && it.playCount >= it.completedCount })
        require(overrides.all { it.fid.length in 1..128 && it.title.length <= 120 })
        return this
    }
}

interface ConsoleActions {
    fun extension(path: String, input: JsonObject): Any? = null
    fun state(): Any
    fun clearMediaCache(): Any
    fun login(cookie: String): Any
    fun startQr(): Any
    fun qrStatus(): QrStatus
    fun folders(fid: String): Any
    fun createFolder(parentFid: String, name: String): Root
    fun sync(): Any
    fun edit(value: Curation)
    fun configure(settings: Settings, key: String, psk: String, test: Boolean)
    fun export(): Backup
    fun restore(data: Backup)
}

data class Reply(val code: Int, val json: String)

class ConsoleRoutes(private val actions: ConsoleActions, private val origin: String, private val token: String) {
    private val gson = Gson()

    fun serve(path: String, source: String?, credential: String?, body: String): Reply {
        if (source != origin || credential == null || token.isEmpty() ||
            !MessageDigest.isEqual(credential.toByteArray(), token.toByteArray())) return Reply(403, "{}")
        return try {
            val input = JsonParser.parseString(body).asJsonObject
            val result: Any = when (path) {
                "/api/state" -> actions.state()
                "/api/cache/clear" -> actions.clearMediaCache()
                "/api/login" -> actions.login(input.str("cookie").trim())
                "/api/qr", "/api/quark/qr/start" -> actions.startQr()
                "/api/quark/qr/status" -> actions.qrStatus()
                "/api/poll" -> actions.qrStatus().state == "success"
                "/api/folders" -> actions.folders(input.str("fid").also { require(it.matches(Regex("[a-zA-Z0-9_-]{1,128}"))) })
                "/api/quark/mkdir" -> {
                    val fid = input.str("fid")
                    val name = input.str("name")
                    validateFolder(fid, name)
                    actions.createFolder(fid, name)
                }
                "/api/sync" -> actions.sync()
                "/api/edit" -> {
                    val value = gson.fromJson(input, Curation::class.java)
                    require(value.fid.length in 1..128 && value.title.length <= 120)
                    actions.edit(value)
                    true
                }
                "/api/settings", VALIDATE_TMDB -> {
                    actions.configure(gson.fromJson(input["settings"], Settings::class.java).checked(),
                        input.str("key").trim(), input.str("psk").trim(), path == VALIDATE_TMDB)
                    true
                }
                "/api/backup" -> actions.export()
                "/api/restore" -> {
                    actions.restore(Backup.decode(input, gson))
                    true
                }
                else -> actions.extension(path, input) ?: return Reply(404, "{}")
            }
            Reply(200, gson.toJson(result))
        } catch (e: FolderProblem) {
            Reply(400, gson.toJson(mapOf("error" to e.reason, "code" to e.code)))
        } catch (e: LoginProblem) {
            Reply(400, gson.toJson(mapOf("error" to e.detail, "code" to e.code)))
        } catch (_: Exception) {
            if (path == "/api/cache/clear") Reply(400, """{"error":"媒体缓存未能清空，请稍后刷新重试"}""")
            else if (path == "/api/quark/mkdir") Reply(400, """{"error":"创建结果未确认，请刷新目录检查后再试"}""")
            else Reply(400, """{"error":"操作失败，请检查输入、登录状态和网络，或重新扫码"}""")
        }
    }
}

internal fun CacheStats.consoleFields() = mapOf(
    "mediaCacheUsedBytes" to usedBytes,
    "mediaCacheLimitBytes" to maxBytes,
    "storageAvailableBytes" to availableStorageBytes,
    "mediaCacheBypassed" to bypassedLowStorage
)

class FamilyActions(private val app: BraviaFamilyApp, private val session: QuarkQrSessionManager) : ConsoleActions {
    private val store = app.settings
    private val repo = app.repo
    private val db = repo.db

    override fun extension(path: String, input: JsonObject) = buildRoute(app, path, input)

    override fun state(): Any {
        val catalog = repo.catalog.value
        val config = store.current.value
        val shows = catalog.shows(OPERA, config.opera.map { it.fid }.toSet(), true)
        return mapOf("settings" to config, "inputs" to app.hdmi.inputs(), "account" to app.api.account.value,
            "diagnostics" to app.diagnostics(), "hasKey" to store.secret("tmdbKey").isNotEmpty(),
            "videoCounts" to listOf(OPERA, CINEMA).associateWith { kind ->
                catalog.items.count { it.kind == kind && it.video }
            },
            "operas" to shows.map { (catalog.edits[it.id] ?: Curation(it.id)).copy(title = it.title) }) +
            // A storage read failure must not disable unrelated management and backup tools.
            runCatching { runBlocking { app.cacheStats().consoleFields() } }.getOrDefault(emptyMap())
    }

    override fun clearMediaCache(): Any = runBlocking {
        val result = app.clearMediaCache()
        result.stats.consoleFields() + ("freedBytes" to result.freedBytes)
    }

    override fun login(cookie: String): Account {
        if (cookie.isBlank()) return loginStep("检查会员与容量") { app.api.member() }
        session.cancel()
        return app.api.login(cookie)
    }
    override fun startQr() = session.start()
    override fun qrStatus() = session.status.value
    override fun folders(fid: String) = app.api.list("", fid).filter { it.folder }.map {
        mapOf("fid" to it.fid, "name" to it.name)
    }
    override fun createFolder(parentFid: String, name: String) = app.api.createFolder(parentFid, name)
    override fun sync() = repo.syncAll()
    override fun edit(value: Curation) = runBlocking { db.save(value) }

    override fun configure(settings: Settings, key: String, psk: String, test: Boolean) {
        val changed = settings.tmdb != store.current.value.tmdb
        if (test) {
            require(key.isNotBlank() || !changed)
            return repo.testTmdb(settings, key.ifBlank { store.secret("tmdbKey") })
        }
        if (key.isNotEmpty() || changed) store.store("tmdbKey", key)
        if (psk.isNotEmpty()) store.store("psk", psk)
        store.update(settings)
    }

    override fun export() = runBlocking { Backup(1, store.current.value, db.history(), db.overrides()) }
    override fun restore(data: Backup) {
        runBlocking { db.restore(data.history, data.overrides) }
        configure(data.settings, "", "", false)
    }
}
