package com.braviafamily.tv.data.quark

import com.braviafamily.tv.data.db.Entry
import com.braviafamily.tv.data.prefs.Root
import com.google.gson.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import kotlin.coroutines.resumeWithException

private const val DRIVE = "https://drive-pc.quark.cn/1/clouddrive/"
internal const val AGENT = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/129.0.0.0 Safari/537.36"
private val gson = Gson()
fun JsonObject.str(key: String) = get(key)?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
fun JsonObject.child(key: String) = get(key)?.takeIf { it.isJsonObject }?.asJsonObject ?: JsonObject()

private fun OkHttpClient.jsonCall(url: String, params: Map<String, String>, body: Any?): Call {
    val target = url.toHttpUrl().newBuilder().apply {
        params.forEach { (k, v) -> addQueryParameter(k, v) }
    }.build()
    val req = Request.Builder().url(target).apply {
        body?.let { post(gson.toJson(it).toRequestBody("application/json".toMediaType())) }
    }.build()
    return newCall(req)
}

fun OkHttpClient.json(url: String, params: Map<String, String> = emptyMap(), body: Any? = null): JsonObject =
    jsonCall(url, params, body).execute().readJson()

internal class TranscodingPending : IOException()

private fun JsonObject.transcoding(): Boolean {
    if (str("code") == "21002") return true
    val message = str("message").ifBlank { str("msg") }.lowercase()
    return "video is transcoding" in message || "正在转码" in message || "转码中" in message
}

private fun Response.readJson(): JsonObject = use { response ->
    val path = response.request.url.encodedPath
    val play = path.endsWith("/file/v2/play")
    if (!response.isSuccessful) {
        // A declined original is distinct from an expired media link. Never log the body.
        if (play || response.code == 400 && path.endsWith("/file/download")) {
            val error = runCatching {
                JsonParser.parseString(response.peekBody(8192).string()).asJsonObject
            }.getOrNull()
            if (play && error?.transcoding() == true) throw TranscodingPending()
            if (!play && error?.str("code") == "23018") throw DriveStatus("23018", response.code)
        }
        throw HttpStatus(response.code)
    }
    JsonParser.parseReader(response.body!!.charStream()).asJsonObject.also {
        if (play && it.transcoding()) throw TranscodingPending()
    }
}

// A user can leave the waiting card while a retry is already on the wire.
private suspend fun Call.awaitJson(): JsonObject = suspendCancellableCoroutine { result ->
    result.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) = result.resumeWithException(e)
        override fun onResponse(call: Call, response: Response) {
            result.resumeWith(runCatching { response.readJson() })
        }
    })
}

data class Account(val name: String, val level: String, val used: Long, val total: Long)
data class Stream(
    val url: String, val quality: String = "direct", val format: String = "",
    val hlsType: String = "", val finish: Boolean? = null, val success: Boolean? = null,
    val size: Long = 0, val indexBytes: Long = 0, val variant: String = ""
) {
    private val container get() = format.substringBefore(';').trim().lowercase()
    internal val isMp4 get() = container.split(',').any { it.trim() in listOf("mp4", "fmp4", "video/mp4") }
    val isHls get() = when (container) {
        "m3u8", "hls", "application/vnd.apple.mpegurl", "application/x-mpegurl" -> true
        else -> !isMp4 && (hlsType.trim().lowercase() in setOf("m3u8", "hls") ||
            url.toHttpUrlOrNull()?.encodedPath?.endsWith(".m3u8", true) == true)
    }
}

internal fun epochMillis(raw: String): Long {
    val value = raw.toLongOrNull() ?: return 0
    return when (value) {
        in 1..9_999_999_999L -> value * 1000
        in 10_000_000_000L..9_999_999_999_999L -> value
        else -> 0
    }
}

object QuarkParser {
    fun fileList(json: JsonObject, kind: String, parent: String): List<Entry> =
        json.child("data").getAsJsonArray("list").map { item ->
            val f = item.asJsonObject
            val info = f.child("video_info")
            val thumb = listOf(f, info).flatMap { source ->
                listOf("big_thumbnail", "thumbnail", "preview_url", "preview").map { source.str(it) }
            }.filter { raw ->
                raw.length in 9..4096 && raw.none(Char::isISOControl) && raw.toHttpUrlOrNull()?.let {
                    it.isHttps && it.username.isEmpty() && it.password.isEmpty()
                } == true
            }.distinct().joinToString("\n")
            Entry(kind, f["fid"].asString, parent, f["file_name"].asString,
                f.str("dir") == "true" || f.str("file_type") == "0", thumb,
                ((f.str("duration").ifBlank { info.str("duration") }).toDoubleOrNull()?.times(1000))?.toLong() ?: 0,
                epochMillis(f.str("updated_at")), epochMillis(f.str("created_at")))
        }

    fun direct(json: JsonObject): Stream {
        val data = json["data"]
        val row = if (data.isJsonArray) data.asJsonArray.first().asJsonObject else data.asJsonObject
        return Stream(valid(row.str("download_url")), size = row.str("size").toLongOrNull() ?: 0)
    }

    fun hls(json: JsonObject, quality: String) = streams(json, quality).first()

    fun streams(json: JsonObject, quality: String): List<Stream> {
        val ranks = listOf("4k", "2k", "super", "high", "normal", "low")
        val rows = json.child("data").get("video_list")?.takeIf { it.isJsonArray }?.asJsonArray
            ?: throw IOException("暂无转码")
        val streams = rows.mapNotNull { element ->
            val row = element.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
            val info = row.child("video_info")
            fun field(key: String) = info.str(key).ifBlank { row.str(key) }
            fun flag(value: String) = when (value.lowercase()) {
                "0", "false" -> false
                "1", "true" -> true
                else -> null
            }
            if (listOf("accessable", "accessible", "finish", "success").any {
                    flag(row.str(it)) == false || flag(info.str(it)) == false
                }) return@mapNotNull null
            val url = field("url").takeIf(::secure) ?: return@mapNotNull null
            val label = row.str("resolution").ifBlank { info.str("resolution") }.lowercase()
            if (label !in ranks) return@mapNotNull null
            Stream(url, label, field("format"), field("hls_type"), flag(field("finish")), flag(field("success")),
                field("size").toLongOrNull() ?: 0, field("moov_size").toLongOrNull() ?: 0,
                listOf("width", "height", "fps", "codec", "bitrate", "update_time", "duration", "rotate",
                    "file_format", "moov_size", "moov_behind").joinToString("|") { field(it) })
        }.sortedWith(compareBy<Stream> { if (it.quality == quality) -1 else ranks.indexOf(it.quality) }
            .thenBy { when {
                it.isMp4 -> 0
                it.isHls -> 1
                else -> 2
            } }).distinctBy { it.url }
        if (streams.isEmpty()) throw IOException("暂无转码")
        return streams
    }

    private fun secure(url: String) = url.toHttpUrlOrNull()?.let {
        it.isHttps && it.username.isEmpty() && it.password.isEmpty()
    } == true
    private fun valid(url: String) = url.also { require(secure(it)) }
}

internal class FolderProblem(val reason: String, val code: String = "") : IOException(reason)

internal fun validateFolder(parentFid: String, name: String) {
    if (!parentFid.matches(Regex("[a-zA-Z0-9_-]{1,128}"))) throw FolderProblem("上级目录无效，请刷新目录")
    if (name.isBlank() || name != name.trim() || name.length > 120 || name.endsWith('.') ||
        name.any { it.isISOControl() || it in "\\/:*?\"<>|" }) {
        throw FolderProblem("请输入有效的文件夹名称，不能包含路径或特殊符号")
    }
}

class QuarkApiClient(val cookies: QuarkCookieStore, val http: OkHttpClient = cookies.client()) {
    internal var accountChanged: () -> Unit = {}
    private val folderWrites by lazy { http.newBuilder().retryOnConnectionFailure(false).followRedirects(false).build() }
    val account = MutableStateFlow<Account?>(null)
    private val pc = mapOf("pr" to "ucpro", "fr" to "pc", "uc_param_str" to "")
    private fun drive(path: String, params: Map<String, String> = emptyMap(), body: Any? = null) =
        checked(http.json(DRIVE + path, pc + params, body))

    private fun checked(json: JsonObject): JsonObject {
        if (json.str("status") !in listOf("", "200") || json.str("code") !in listOf("", "0")) {
            if (json.str("status") in listOf("401", "403") && account.value != null) {
                account.value = null
                accountChanged()
            }
            throw DriveStatus(json.str("code").takeUnless { it == "0" || it.isBlank() } ?: json.str("status"))
        }
        return json
    }

    fun member(fallbackName: String = ""): Account {
        val d = drive("member", mapOf("fetch_subscribe" to "true", "_ch" to "home",
            "fetch_identity" to "true")).child("data")
        val total = d.str("total_capacity").toLongOrNull() ?: throw IOException("未返回容量")
        val name = d.str("nickname").ifBlank { d.child("user_info").str("nickname") }.ifBlank { fallbackName }.ifBlank {
            runCatching { http.json("https://pan.quark.cn/account/info").child("data").str("nickname") }.getOrDefault("")
        }
        return Account(name.ifBlank { "夸克网盘" },
            d.str("member_type").ifBlank { d.str("vip_type") }.ifBlank { "普通用户" },
            d.str("use_capacity").toLongOrNull() ?: 0L, total).also { account.value = it }
    }

    // A successful HTTP response or account profile alone does not grant drive access.
    internal fun verifyLogin(name: String = ""): Account {
        // Some accounts receive the drive cookie on config, others on member or file/sort.
        if (cookies.loadForRequest(DRIVE.toHttpUrl()).none { it.name == "__puus" }) {
            runCatching { drive("config") }
        }
        val verified = loginStep("获取会员信息") { member(name) }
        loginStep("验证网盘目录") {
            val root = drive("file/sort", mapOf("pdir_fid" to "0", "_page" to "1",
                "_size" to "1", "_fetch_total" to "1"))
            check(root.str("status") == "200" && root.str("code") in listOf("", "0"))
            check(root.child("data").get("list")?.isJsonArray == true)
            check(cookies.loadForRequest(DRIVE.toHttpUrl()).isNotEmpty())
        }
        return verified
    }

    internal fun commitLogin(trial: QuarkApiClient, verified: Account): Account {
        loginStep("保存登录凭证") { cookies.adopt(trial.cookies) }
        accountChanged()
        account.value = verified
        return verified
    }

    fun login(input: String): Account {
        val trial = loginStep("读取手动凭证") {
            require('=' in input && input.length <= 16384 && input.all { it.code in 32..126 })
            val jar = QuarkCookieStore(input.trim())
            QuarkApiClient(jar, jar.loginClient())
        }
        return commitLogin(trial, trial.verifyLogin())
    }

    @Synchronized fun createFolder(parentFid: String, folderName: String): Root {
        validateFolder(parentFid, folderName)
        // Re-read before writing, including after a double tap or an ambiguous network failure.
        if (list("", parentFid).any { it.name == folderName }) {
            throw FolderProblem("已存在同名文件或目录，请直接选择已有目录")
        }
        val response = folderWrites.json(DRIVE + "file", mapOf("pr" to "ucpro", "fr" to "pc"), mapOf(
            "pdir_fid" to parentFid, "file_name" to folderName, "dir_path" to "", "dir_init_lock" to false
        ))
        val code = response.str("code")
        if (code != "0" || response.str("status") !in listOf("", "200")) {
            val numeric = code.takeUnless { it == "0" || it.isBlank() } ?: response.str("status")
            throw FolderProblem("夸克未能创建目录，请检查同名文件和写入权限",
                numeric.takeIf { it.matches(Regex("-?[0-9]{1,10}")) }.orEmpty())
        }
        val data = response.child("data")
        val fid = data.str("fid")
        if (fid.matches(Regex("[a-zA-Z0-9_-]{1,128}")) && fid != parentFid && data.str("file_name") == folderName) {
            return Root(fid, folderName)
        }
        // A successful creation can precede its appearance in file/sort. Only retry the read.
        // The preflight established that this exact name was absent in this parent.
        for (waitMs in listOf(0L, 350L, 750L, 1_500L, 2_500L)) {
            if (waitMs > 0) Thread.sleep(waitMs)
            val children = try {
                list("", parentFid)
            } catch (e: IOException) {
                if (e is DriveStatus || e is HttpStatus) throw e
                continue
            }
            val created = children.singleOrNull { it.folder && it.name == folderName } ?: continue
            if (created.fid != parentFid && created.fid.matches(Regex("[a-zA-Z0-9_-]{1,128}"))) {
                return Root(created.fid, created.name)
            }
        }
        throw FolderProblem("未能确认创建结果，请刷新目录后查看")
    }

    fun list(kind: String, parent: String): List<Entry> {
        val files = linkedMapOf<String, Entry>()
        var page = 1
        while (true) {
            val json = drive("file/sort", mapOf("pdir_fid" to parent, "_page" to page++.toString(),
                "_size" to "100", "_fetch_total" to "1", "_sort" to "file_type:asc,file_name:asc"))
            check(json.str("code") == "0" && json.child("data").get("list")?.isJsonArray == true)
            val batch = QuarkParser.fileList(json, kind, parent)
            val previous = files.size
            batch.forEach { files[it.fid] = it }
            val total = json.child("metadata").str("_total").toIntOrNull()
            if (total != null && files.size >= total || total == null && batch.size < 100) break
            check(files.size > previous) { "夸克分页异常" }
        }
        return files.values.toList()
    }

    fun direct(fid: String) =
        QuarkParser.direct(drive("file/download", body = mapOf("fids" to listOf(fid))))

    internal suspend fun original(fid: String): Stream {
        val reply = http.jsonCall(DRIVE + "file/download", pc, mapOf("fids" to listOf(fid))).awaitJson()
        return QuarkParser.direct(checked(reply))
    }

    suspend fun cloud(fid: String, quality: String): List<Stream> {
        val response = http.jsonCall(DRIVE + "file/v2/play", pc, mapOf(
            "fid" to fid, "resolutions" to "normal,high,super,2k,4k", "supports" to "fmp4,m3u8"
        )).awaitJson()
        return QuarkParser.streams(checked(response), quality)
    }
}
