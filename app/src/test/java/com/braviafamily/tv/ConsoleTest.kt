package com.braviafamily.tv

import com.braviafamily.tv.data.db.*
import com.braviafamily.tv.data.quark.QrStatus
import com.braviafamily.tv.data.quark.FolderProblem
import com.braviafamily.tv.data.prefs.*
import com.braviafamily.tv.player.CacheStats
import com.braviafamily.tv.player.StartPolicy
import com.braviafamily.tv.webserver.*
import com.google.gson.Gson
import com.google.gson.JsonParser
import org.junit.Assert.*
import org.junit.Test
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody

class ConsoleTest {
    private val origin = "http://192.0.2.2:8765"
    private val gson = Gson()
    private val fake = object : ConsoleActions {
        var config = Settings()
        var edited: Curation? = null
        var restored: Backup? = null
        var synced = false
        var submitted = ""
        var cache = CacheStats(321L, StartPolicy.diskBytes, 1L shl 30, false)
        var clears = 0
        override fun state() = mapOf("settings" to config) + cache.consoleFields()
        override fun clearMediaCache(): Any {
            clears++
            val previous = cache.usedBytes
            cache = cache.copy(usedBytes = 0, availableStorageBytes = cache.availableStorageBytes + previous)
            return cache.consoleFields() + ("freedBytes" to previous)
        }
        override fun login(cookie: String): Any { submitted = cookie; return true }
        override fun startQr() = mapOf("image" to "qr")
        override fun qrStatus() = QrStatus("success", "已成功", "2000000", 4, address = "must-not-escape")
        override fun folders(fid: String) = listOf(Root(fid,"潮剧"))
        var created = 0
        override fun createFolder(parentFid: String, name: String): Root {
            if (name == "潮剧") throw FolderProblem("已存在同名目录", "33001")
            created++
            return Root(parentFid + "-new", name)
        }
        override fun sync(): Boolean { synced = true; return true }
        override fun edit(value: Curation) { edited = value }
        var validated: Settings? = null
        override fun configure(settings: Settings, key: String, psk: String, test: Boolean) {
            if (test) validated = settings else config = settings
        }
        override fun export() = Backup(1,config,listOf(Watch("a",200,500,123)),listOfNotNull(edited))
        override fun restore(data: Backup) { restored = data }
    }
    private val routes = ConsoleRoutes(fake,origin,"paired")
    private fun send(path: String, body: String = "{}") = routes.serve("/api/$path",origin,"paired",body)
    @Test fun cacheClearRequiresPairedSameOriginPostAndPreservesUserData() {
        fake.config = Settings(opera = listOf(Root("1", "潮剧")), cinema = listOf(Root("2", "追剧")))
        fake.edited = Curation("a", pinned = true, hidden = true)
        fake.submitted = "private-value"
        val before = fake.export()
        val server = LanConsoleServer("127.0.0.1", 0, fake, "客厅影院", "paired")
        server.start()
        try {
            val client = OkHttpClient()
            fun request(path: String, post: Boolean, paired: Boolean = true,
                        source: String? = server.url, code: Int = 200): String {
                val builder = Request.Builder().url("${server.url}/api/$path")
                if (paired) builder.header("X-Family-Token", "paired")
                if (source != null) builder.header("Origin", source)
                if (post) builder.post("{}".toRequestBody("application/json".toMediaType()))
                return client.newCall(builder.build()).execute().use {
                    assertEquals(code, it.code)
                    it.body!!.string()
                }
            }
            val state = JsonParser.parseString(request("state", false)).asJsonObject
            assertEquals(321L, state["mediaCacheUsedBytes"].asLong)
            assertEquals(StartPolicy.diskBytes, state["mediaCacheLimitBytes"].asLong)
            assertEquals(1L shl 30, state["storageAvailableBytes"].asLong)
            assertFalse(state["mediaCacheBypassed"].asBoolean)
            request("cache/clear", false, code = 404)
            request("cache/clear", true, paired = false, code = 403)
            request("cache/clear", true, source = null, code = 403)
            request("cache/clear", true, source = "https://example.org", code = 403)
            assertEquals(0, fake.clears)
            val cleared = JsonParser.parseString(request("cache/clear", true)).asJsonObject
            assertEquals(321L, cleared["freedBytes"].asLong)
            assertEquals(0L, cleared["mediaCacheUsedBytes"].asLong)
            assertEquals((1L shl 30) + 321L, cleared["storageAvailableBytes"].asLong)
            assertEquals(5, cleared.size())
            assertEquals(1, fake.clears)
            assertEquals(before, fake.export())
            assertEquals("private-value", fake.submitted)
            assertNull(fake.restored)
        } finally { server.stop() }
    }
    @Test fun extensionsRequirePairingAndMatchingOrigin() {
        for (route in listOf("upload", "delete-test-file", "test-status")) {
            val path = "/api/quark/$route"
            assertEquals(403, routes.serve(path, origin, null, "{}").code)
            assertEquals(403, routes.serve(path, "http://elsewhere", "paired", "{}").code)
            assertEquals(404, routes.serve(path, origin, "paired", "{}").code)
        }
    }

    @Test fun loopbackServerAcceptsUtf8AndRequiresPairing() {
        val server = LanConsoleServer("127.0.0.1",0,fake,"客厅影院","paired")
        server.start()
        try {
            val client = OkHttpClient()
            val url = server.url
            val page = Request.Builder().url(url).build()
            client.newCall(page).execute().use {
                assertEquals("客厅影院",it.body!!.string())
                assertEquals("no-store",it.header("Cache-Control"))
            }
            val edit = Curation("f","样例剧目甲")
            val post = Request.Builder().url("$url/api/edit").header("Origin",url)
                .post(gson.toJson(edit).toRequestBody("application/json".toMediaType()))
            client.newCall(post.build()).execute().use { assertEquals(403,it.code) }
            client.newCall(post.header("X-Family-Token","paired").build()).execute().use {
                assertEquals(200,it.code)
                assertEquals(edit,fake.edited)
            }
            val status = Request.Builder().url("$url/api/quark/qr/status")
            client.newCall(status.build()).execute().use { assertEquals(403, it.code) }
            status.header("X-Family-Token", "paired")
            client.newCall(status.build()).execute().use {
                assertEquals(200, it.code)
                assertEquals("no-store", it.header("Cache-Control"))
                val text = it.body!!.string()
                assertTrue(text.contains("2000000"))
                assertFalse(text.contains("must-not-escape"))
            }
            val state = Request.Builder().url("$url/api/state")
            client.newCall(state.build()).execute().use { assertEquals(403, it.code) }
            client.newCall(state.header("X-Family-Token", "paired").build()).execute().use {
                assertEquals(200, it.code)
                assertEquals("no-store", it.header("Cache-Control"))
            }
            client.newCall(state.url("$url/api/quark/mkdir").build()).execute().use { assertEquals(404, it.code) }
            client.newCall(status.header("Origin", "https://example.org").build()).execute().use {
                assertEquals(403, it.code)
            }
            client.newCall(status.url("$url/api/quark/qr/start").build()).execute().use {
                assertEquals(404, it.code)
            }
        } finally { server.stop() }
    }
    @Test fun noAnonymousAccess() {
        assertEquals(403,routes.serve("/api/state",origin,null,"{}").code)
        assertEquals(403,routes.serve("/api/state","https://example.org","paired","{}").code)
        assertEquals(403,routes.serve("/api/state",origin,"wrong","{}").code)
    }
    @Test fun manualLoginIsWriteOnly() {
        val reply = send("login","""{"cookie":"placeholder"}""")
        assertEquals(200,reply.code)
        assertEquals("placeholder",fake.submitted)
        assertFalse(reply.json.contains(fake.submitted))
        assertFalse(send("state").json.contains(fake.submitted))
        assertFalse(send("backup").json.contains(fake.submitted))
    }
    @Test fun qrLogin() {
        assertTrue(send("qr").json.contains("image"))
        assertEquals("true",send("poll").json)
    }
    @Test fun folders() {
        assertTrue(send("folders","""{"fid":"0"}""").json.contains("潮剧"))
        assertEquals(400,send("folders","""{"fid":"/"}""").code)
    }
    @Test fun mkdirRequiresPairingAndExactOrigin() {
        val path = "/api/quark/mkdir"
        val input = """{"fid":"0","name":"追剧"}"""
        assertEquals(403, routes.serve(path, origin, null, input).code)
        assertEquals(403, routes.serve(path, null, "paired", input).code)
        assertEquals(403, routes.serve(path, "https://example.org", "paired", input).code)
        assertEquals(0, fake.created)
        val result = send("quark/mkdir", input)
        assertEquals(200, result.code)
        assertEquals(Root("0-new", "追剧"), gson.fromJson(result.json, Root::class.java))
        assertEquals(1, fake.created)
    }
    @Test fun mkdirRejectsInvalidNamesAndSurfacesDuplicates() {
        for (name in listOf("", " ", ".", "..", "one/two", "a\\b", "a\nb", "x".repeat(121))) {
            val reply = send("quark/mkdir", gson.toJson(Root("0", name)))
            assertEquals(400, reply.code)
        }
        assertEquals(400, send("quark/mkdir", gson.toJson(Root("../","追剧"))).code)
        val duplicate = send("quark/mkdir", gson.toJson(Root("0", "潮剧")))
        assertEquals(400, duplicate.code)
        assertTrue(duplicate.json.contains("33001"))
        assertEquals(0, fake.created)
    }
    @Test fun triggerSync() {
        assertEquals(200,send("sync").code)
        assertTrue(fake.synced)
    }
    @Test fun editOpera() {
        val edit = Curation("a","自定义剧目",pinned=true)
        assertEquals(200,send("edit",gson.toJson(edit)).code)
        assertEquals(edit,fake.edited)
    }
    @Test fun tmdbValidationDoesNotSavePendingSettings() {
        val original = fake.config
        val pending = original.copy(boot = !original.boot)
        val body = gson.toJson(mapOf("settings" to pending))
        assertEquals(404, send("test", body).code)
        assertEquals(200, send("tmdb/validate", body).code)
        assertEquals(pending, fake.validated)
        assertEquals(original, fake.config)
    }
    @Test fun configRoundTrip() {
        val s = Settings(boot=true,opera=listOf(Root("0","根目录")))
        assertEquals(200,send("settings",gson.toJson(mapOf("settings" to s))).code)
        assertEquals(s,fake.config)
        val state = JsonParser.parseString(send("state").json).asJsonObject
        assertEquals(s, gson.fromJson(state["settings"], Settings::class.java))
    }
    @Test fun rejectUnsafeSettings() {
        for (s in listOf(Settings(port=0),Settings(tmdb="http://example.com"),Settings(keys=listOf("home")))) {
            assertEquals(400,send("settings",gson.toJson(mapOf("settings" to s))).code)
        }
        assertEquals(Settings(),fake.config)
    }
    @Test fun restore() {
        val snapshot = send("backup")
        assertEquals(200,send("restore",snapshot.json).code)
        assertEquals(200L,fake.restored!!.history.single().position)
    }
    @Test fun rejectIncompleteRestore() {
        assertEquals(400,send("restore","""{"version":1}""").code)
        assertNull(fake.restored)
    }
    @Test fun badInputAndUnknownRoute() {
        assertEquals(400,send("edit","not JSON").code)
        assertEquals(404,send("unknown").code)
    }

    @Test fun oldBackupInfersMissingCountsAndUnknownSortsFallBack() {
        val legacy = """{"version":1,"settings":{"operaSort":"FUTURE","cinemaSort":null},"overrides":[],
            "history":[{"fid":"a","position":0,"duration":33,"ended":false},
            {"fid":"b","position":4,"duration":33,"ended":false},{"fid":"c","position":0,"duration":33,"ended":true}]}"""
        assertEquals(200, send("restore", legacy).code)
        val restored = fake.restored!!
        assertEquals(Settings(), restored.settings)
        assertEquals(listOf(0, 1, 1), restored.history.map { it.playCount })
        assertEquals(listOf(0, 0, 1), restored.history.map { it.completedCount })
        assertEquals(200, send("settings", """{"settings":{"cinemaSort":"FUTURE"}}""").code)
        assertEquals(OperaSort.SMART, fake.config.cinemaSort)
    }

    @Test fun backupCountsAndBothSortsSurviveRoundTripIncludingExplicitZero() {
        val config = Settings(operaSort = OperaSort.MOST_PLAYED, cinemaSort = OperaSort.TITLE)
        val original = Backup(1, config, listOf(Watch("a", 300, 900, 1, false, 0, 0),
            Watch("b", 900, 900, 2, true, 4, 3)), listOf(Curation("a", pinned = true)))
        assertEquals(200, send("restore", gson.toJson(original)).code)
        assertEquals(original, fake.restored)
        val exported = JsonParser.parseString(send("backup").json).asJsonObject["history"].asJsonArray[0].asJsonObject
        assertEquals(0, exported["playCount"].asInt)
        assertEquals(0, exported["completedCount"].asInt)
        for (value in listOf("-1", "0.5", "2147483648", "null", "\"5\"")) {
            val malformed = gson.toJson(original).replace("\"playCount\":4", "\"playCount\":$value")
            assertEquals(400, send("restore", malformed).code)
        }
        assertEquals(original, fake.restored)
    }
}
