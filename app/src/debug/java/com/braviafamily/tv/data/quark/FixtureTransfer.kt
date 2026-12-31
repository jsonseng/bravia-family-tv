package com.braviafamily.tv.data.quark

import com.google.gson.JsonObject
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.*
import java.util.concurrent.TimeUnit

private const val API = "https://drive-pc.quark.cn/1/clouddrive/"
private const val OSS_AGENT = "aliyun-sdk-js/6.6.1 Chrome 98.0.4758.80 on Windows 10 64-bit"
private val pc = mapOf("pr" to "ucpro", "fr" to "pc")
internal class IncompleteListing : IOException()

internal fun ByteArray.digest(algorithm: String) = MessageDigest.getInstance(algorithm).digest(this)
internal fun ByteArray.hex() = joinToString("") { "%02x".format(it) }
private fun ByteArray.base64() = Base64.getEncoder().encodeToString(this)

// Both checksums are wire fields required by Quark's upload API. The receipt guard
// independently pins the exact file and session. No account data goes to the OSS client.
internal class FixtureTransfer(
    private val http: OkHttpClient,
    private val oss: OkHttpClient = OkHttpClient.Builder().followRedirects(false)
        .cookieJar(CookieJar.NO_COOKIES).retryOnConnectionFailure(false)
        .callTimeout(45, TimeUnit.SECONDS).build()
) {
    private fun action(path: String, body: Map<String, Any>): JsonObject {
        val json = http.json(API + path, pc, body)
        if (json.str("code") != "0" || json.str("status") !in listOf("", "200")) {
            throw DriveStatus(json.str("code"))
        }
        return json
    }

    fun entries(parent: String): List<RemoteFile> {
        val result = linkedMapOf<String, RemoteFile>()
        var page = 1
        while (true) {
            val response = http.json(API + "file/sort", pc + mapOf("pdir_fid" to parent,
                "_page" to page++.toString(), "_size" to "100", "_fetch_total" to "1"))
            check(response.str("code") == "0")
            val list = response.child("data").getAsJsonArray("list")
            val previous = result.size
            for (element in list) {
                val row = element.asJsonObject
                val file = RemoteFile(row.str("fid"), row.str("pdir_fid").ifBlank { parent },
                    row.str("file_name"), row.str("size").toLongOrNull() ?: -1L, row.str("md5").lowercase(),
                    row.str("dir") == "true" || row.str("file_type") == "0")
                check(file.fid.isNotBlank() && file.parent == parent)
                result[file.fid] = file
            }
            val total = response.child("metadata").str("_total").toIntOrNull()
            if (total != null && result.size >= total || total == null && list.size() < 100) break
            if (result.size <= previous) throw IncompleteListing()
        }
        return result.values.toList()
    }

    fun upload(parent: String, name: String, bytes: ByteArray, step: (String) -> Unit): String {
        val mime = if (name.endsWith(".mp4")) "video/mp4" else "application/x-subrip"
        val now = System.currentTimeMillis()
        step("prepare")
        val result = action("file/upload/pre", mapOf(
            "pdir_fid" to parent, "file_name" to name, "size" to bytes.size, "format_type" to mime,
            "dir_name" to "", "l_created_at" to now, "l_updated_at" to now, "ccp_hash_update" to true
        ))
        val pre = result.child("data")
        val task = pre.required("task_id")
        step("checksums")
        val hashes = mapOf("task_id" to task, "md5" to bytes.digest("MD5").hex(), "sha1" to bytes.digest("SHA-1").hex())
        // The PC API uses file/update/hash, separate from its file/upload/* methods.
        val match = action("file/update/hash", hashes).child("data")
        if (match.str("finish") == "true") return match.str("fid").ifBlank { pre.required("fid") }
        val partSize = result.child("metadata").str("part_size").toIntOrNull() ?: bytes.size
        require(partSize > 0)
        val tags = mutableListOf<String>()
        var offset = 0
        while (offset < bytes.size) {
            val count = minOf(partSize, bytes.size - offset)
            val part = bytes.toRequestBody(mime.toMediaType(), offset, count)
            val tag = send(pre, part, step, partNumber = tags.size + 1)
            require(tag.matches(Regex("[0-9a-fA-F]{32}")))
            tags.add(tag)
            offset += count
        }
        val xml = buildString {
            append("<CompleteMultipartUpload>")
            tags.forEachIndexed { i, tag ->
                append("<Part><PartNumber>").append(i + 1)
                    .append("</PartNumber><ETag>\"").append(tag).append("\"</ETag></Part>")
            }
            append("</CompleteMultipartUpload>")
        }.toByteArray()
        send(pre, xml.toRequestBody("application/xml".toMediaType()), step, checksum = xml.digest("MD5").base64())
        step("finish")
        val completed = action("file/upload/finish", mapOf(
            "task_id" to task, "obj_key" to pre.required("obj_key")
        )).child("data")
        return completed.str("fid").ifBlank { pre.str("fid") }
    }

    private fun send(pre: JsonObject, body: RequestBody, step: (String) -> Unit,
                     partNumber: Int? = null, checksum: String = ""): String {
        val method = if (partNumber == null) "POST" else "PUT"
        step("prepare-$method")
        val bucket = pre.required("bucket")
        val key = pre.required("obj_key")
        step("resolve-storage")
        val endpoint = pre.required("upload_url").toHttpUrl()
        val host = endpoint.host
        require(host.endsWith(".quark.cn") || host.endsWith(".aliyuncs.com"))
        step("validate-bucket")
        require(bucket.matches(Regex("[a-z0-9-]+")))
        step("target-$method")
        val uploadId = pre.required("upload_id")
        val target = HttpUrl.Builder().scheme("https").host("$bucket.$host").addPathSegments(key)
        if (partNumber != null) target.addQueryParameter("partNumber", partNumber.toString())
        val url = target.addQueryParameter("uploadId", uploadId).build()
        val date = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("GMT")
        }.format(Date())
        val metadata = sortedMapOf("x-oss-date" to date, "x-oss-user-agent" to OSS_AGENT)
        if (partNumber == null) {
            val callback = pre.child("callback")
            require(callback.size() > 0)
            metadata["x-oss-callback"] = callback.toString().toByteArray().base64()
        }
        val resource = "/$bucket/$key?" + (partNumber?.let { "partNumber=$it&" } ?: "") + "uploadId=$uploadId"
        val payload = (listOf(method, checksum, body.contentType().toString(), date) +
            metadata.map { (k, v) -> "$k:$v" } + resource).joinToString("\n")
        step("authorize-$method")
        val authorization = action("file/upload/auth", mapOf("task_id" to pre.required("task_id"),
            "auth_info" to pre.required("auth_info"), "auth_meta" to payload)).child("data").required("auth_key")
        val req = Request.Builder().url(url).method(method, body)
            .header("Authorization", authorization).header("Referer", "https://pan.quark.cn/")
        metadata.forEach { (k, v) -> req.header(k, v) }
        if (checksum.isNotBlank()) req.header("Content-MD5", checksum)
        step("oss-$method")
        return oss.newCall(req.build()).execute().use { response ->
            if (!response.isSuccessful) throw HttpStatus(response.code)
            response.header("ETag").orEmpty().trim('"')
        }
    }

    fun remove(receipt: Receipt, run: String, parent: String) {
        require(receipt.permits(run, parent, receipt.file))
        // A previous request can complete in Quark after the TV timed out. In that case
        // settle only the local receipt. Never issue a second write for a missing ID.
        val live = entries(parent).singleOrNull { it.fid == receipt.file.fid } ?: return
        require(receipt.permits(run, parent, live))
        action("file/delete", mapOf("action_type" to 1, "filelist" to listOf(live.fid), "exclude_fids" to emptyList<String>()))
    }

    private fun JsonObject.required(name: String) = str(name).ifBlank { throw IOException("Missing upload field") }
}
