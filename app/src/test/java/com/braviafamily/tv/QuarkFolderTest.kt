package com.braviafamily.tv

import com.braviafamily.tv.data.prefs.Root
import com.braviafamily.tv.data.quark.*
import com.google.gson.JsonParser
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class QuarkFolderTest {
    private val empty = """{"status":200,"code":0,"data":{"list":[]}}"""
    private val existing = """{"status":200,"code":0,"data":{"list":[{"fid":"new","file_name":"追剧","dir":true}]}}"""
    private val success = """{"status":200,"code":0,"data":{"fid":"new","file_name":"追剧"}}"""
    private var writes = 0
    private var reads = 0

    private fun fake(reply: String, first: String = empty, delayed: Boolean = false): QuarkApiClient {
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            val data = when (req.method) {
                "GET" -> {
                    assertEquals("/1/clouddrive/file/sort", req.url.encodedPath)
                    assertEquals("0", req.url.queryParameter("pdir_fid"))
                    when (++reads) {
                        1 -> first
                        2 -> if (delayed) empty else existing
                        else -> existing
                    }
                }
                "POST" -> {
                    assertEquals("https://drive-pc.quark.cn/1/clouddrive/file?pr=ucpro&fr=pc", req.url.toString())
                    val buffer = Buffer()
                    req.body!!.writeTo(buffer)
                    assertEquals(JsonParser.parseString(
                        """{"pdir_fid":"0","file_name":"追剧","dir_path":"","dir_init_lock":false}"""
                    ), JsonParser.parseString(buffer.readUtf8()))
                    writes++
                    reply
                }
                else -> error("unexpected method")
            }
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200)
                .message("fixture").body(data.toResponseBody()).build()
        }.build()
        return QuarkApiClient(QuarkCookieStore(""), http)
    }

    @Test fun returnsConfirmedDirectory() {
        assertEquals(Root("new", "追剧"), fake(success).createFolder("0", "追剧"))
        assertEquals(1, writes)
        assertEquals(1, reads)
    }

    @Test fun partialSuccessCanOnlyTriggerARead() {
        val partial = """{"code":0,"data":{"fid":"new"}}"""
        assertEquals(Root("new", "追剧"), fake(partial).createFolder("0", "追剧"))
        assertEquals(1, writes)
        assertEquals(2, reads)
    }

    @Test fun delayedVisibilityOnlyRetriesTheListing() {
        val response = """{"status":200,"code":0,"data":{}}"""
        val root = fake(response, delayed = true).createFolder("0", "追剧")
        assertEquals(Root("new", "追剧"), root)
        assertEquals(3, reads)
        assertEquals(1, writes)
    }

    @Test fun sameNamePreventsAnyWrite() {
        assertThrows(FolderProblem::class.java) { fake(success, existing).createFolder("0", "追剧") }
        assertEquals(0, writes)
    }

    @Test fun rejectedAndMissingCodesAreNotSuccess() {
        val error = assertThrows(FolderProblem::class.java) {
            fake("""{"status":200,"code":33001,"message":"private fixture"}""").createFolder("0", "追剧")
        }
        assertEquals("33001", error.code)
        assertFalse(error.reason.contains("private fixture"))
        reads = 0
        assertThrows(FolderProblem::class.java) { fake("""{"status":200,"data":{}}""").createFolder("0", "追剧") }
        assertEquals(2, writes)
    }

    @Test fun malformedListingFailsClosed() {
        assertThrows(IllegalStateException::class.java) { fake(success, "{}").createFolder("0", "追剧") }
        assertEquals(0, writes)
    }
}
