package com.braviafamily.tv.data.quark

import com.braviafamily.tv.BraviaFamilyApp
import com.braviafamily.tv.data.db.*
import com.google.gson.Gson
import com.google.gson.JsonObject
import kotlinx.coroutines.runBlocking
import java.util.Base64

internal val fixtures = mapOf(
    "__e2e_test_样例剧目甲_1080p.mp4" to OPERA,
    "__e2e_test_样例剧集_S01E01_4K_HEVC.mp4" to CINEMA,
    "__e2e_test_样例剧集_S01E01_4K_HEVC.srt" to CINEMA
)

internal data class RemoteFile(
    val fid: String, val parent: String, val name: String, val size: Long, val md5: String, val folder: Boolean
)

internal data class Receipt(val run: String, val file: RemoteFile, val removalAccepted: Boolean = false) {
    fun permits(session: String, bound: String, current: RemoteFile) =
        run == session && run.matches(Regex("[a-f0-9]{32}")) && file == current &&
            !file.folder && file.fid.isNotBlank() && file.fid != "0" && file.fid != bound &&
            file.parent == bound && bound.isNotBlank() && bound != "0" && file.size in 1L..3_100_000L &&
            file.name.startsWith("__e2e_test_") && file.name in fixtures
}

// One test run spans multiple openings of Settings. Only the TV creates and persists receipts.
// Closing Settings rotates the LAN token without losing the ability to clean up this run.
internal object FixtureSession {
    private const val KEY = "fixture-receipts"
    private val gson = Gson()

    @Synchronized fun request(app: BraviaFamilyApp, path: String, input: JsonObject): Any? {
        if (path !in setOf("/api/quark/upload", "/api/quark/delete-test-file", "/api/quark/test-status")) return null
        val run = input.str("run")
        require(run.matches(Regex("[a-f0-9]{32}")))
        val config = app.settings.current.value
        check(app.api.account.value != null)
        val transfer = FixtureTransfer(app.api.http.newBuilder().followRedirects(false).retryOnConnectionFailure(false).build())
        val receipts = gson.fromJson(app.settings.secret(KEY).ifBlank { "[]" }, Array<Receipt>::class.java).toMutableList()
        require(receipts.all { it.run == run })
        fun persist() = app.settings.store(KEY, if (receipts.isEmpty()) "" else gson.toJson(receipts))
        fun parent(kind: String): String {
            val root = config.roots(kind).single()
            require(root.name == (if (kind == OPERA) "潮剧" else "追剧") && root.fid != "0")
            return root.fid
        }
        var stage = "inspect"
        try {
            return when (path) {
                "/api/quark/test-status" -> {
                    val history = runBlocking { app.repo.db.history() }
                    val files = app.repo.catalog.value.items
                    mapOf("receipts" to receipts.map { receipt ->
                        val item = receipt.file
                        val saved = history.firstOrNull { it.fid == item.fid }
                        mapOf("name" to item.name, "fid" to item.fid,
                            "indexed" to files.any { it.fid == item.fid },
                            "position" to (saved?.position ?: 0), "ended" to (saved?.ended ?: false))
                    }, "items" to listOf(OPERA, CINEMA).associateWith { transfer.entries(parent(it)).size })
                }
                "/api/quark/upload" -> {
                    val name = input.str("name")
                    val kind = fixtures.getValue(name)
                    val parent = parent(kind)
                    val before = transfer.entries(parent)
                    require(before.none { it.name == name } && receipts.none { it.file.name == name })
                    val bytes = Base64.getDecoder().decode(input.str("data"))
                    require(bytes.size in 1..3_100_000)
                    val digest = bytes.digest("MD5").hex()
                    val fid = transfer.upload(parent, name, bytes) { stage = it }
                    stage = "verify"
                    val file = awaitEntry {
                        transfer.entries(parent).singleOrNull {
                            !it.folder && it.name == name && before.none { old -> old.fid == it.fid } &&
                                it.size == bytes.size.toLong() && (it.md5.isBlank() || it.md5 == digest) &&
                                (it.fid == fid || fid.isBlank() && it.md5 == digest)
                        }
                    }
                    val receipt = Receipt(run, file)
                    check(receipt.permits(run, parent, file))
                    receipts.add(receipt)
                    persist()
                    mapOf("fid" to file.fid, "bytes" to file.size)
                }
                else -> {
                    val receipt = receipts.single { it.file.fid == input.str("fid") }
                    val file = receipt.file
                    val parent = parent(fixtures.getValue(file.name))
                    stage = "delete"
                    val index = receipts.indexOf(receipt)
                    if (!receipt.removalAccepted) {
                        transfer.remove(receipt, run, parent)
                        receipts[index] = receipt.copy(removalAccepted = true)
                        persist()
                    }
                    stage = "verify-delete"
                    awaitEntry { true.takeIf { transfer.entries(parent).none { it.fid == file.fid } } }
                    stage = "forget"
                    runBlocking { app.repo.db.forget(file.fid) }
                    receipts.removeAt(index)
                    persist()
                    true
                }
            }
        } catch (e: Exception) {
            val detail = when (e) {
                is DriveStatus -> e.number.takeIf { it.matches(Regex("-?[0-9]{1,10}")) } ?: "drive"
                is HttpStatus -> "http-" + e.number
                else -> e.javaClass.simpleName
            }
            throw FolderProblem("测试操作未完成", "$stage-$detail")
        }
    }

    private fun <T> awaitEntry(probe: () -> T?): T {
        for (ms in listOf(0L, 400L, 900L, 1500L, 2500L, 3500L, 5000L, 6000L, 8000L, 9000L)) {
            if (ms > 0) Thread.sleep(ms)
            try {
                probe()?.let { return it }
            } catch (_: IncompleteListing) {
                // Metadata totals and directory pages can converge at different times.
            }
        }
        error("Unconfirmed fixture")
    }
}
