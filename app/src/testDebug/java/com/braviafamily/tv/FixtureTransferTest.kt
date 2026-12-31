package com.braviafamily.tv

import com.braviafamily.tv.data.quark.*
import com.braviafamily.tv.data.repository.MediaFilenameParser
import com.braviafamily.tv.player.seekStep
import com.google.gson.JsonParser
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class FixtureTransferTest {
    private val name = fixtures.keys.first()
    private val file = RemoteFile("new", "parent", name, 4L, "a".repeat(32), false)
    private val run = "f".repeat(32)
    private val receipt = Receipt(run, file)

    private fun client(block: (Request) -> String) = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            .header("ETag", "\""+file.md5+"\"").body(block(request).toResponseBody()).build()
    }.build()

    private fun Request.content() = Buffer().apply { body!!.writeTo(this) }.readUtf8()

    @Test fun instantUploadUsesBothDigestsAndSkipsStorage() {
        val cloud = client { req ->
            when (req.url.encodedPath.substringAfter("clouddrive/")) {
                "file/upload/pre" -> """{"code":0,"data":{"task_id":"task","fid":"new"}}"""
                "file/update/hash" -> {
                    val hashes = JsonParser.parseString(req.content()).asJsonObject
                    assertEquals("5d41402abc4b2a76b9719d911017c592", hashes.str("md5"))
                    assertEquals("aaf4c61ddcc5e8a2dabede0f3b482cd9aea9434d", hashes.str("sha1"))
                    """{"code":0,"data":{"finish":true}}"""
                }
                else -> error("unexpected call")
            }
        }
        assertEquals("new", FixtureTransfer(cloud, client { error("unexpected PUT") })
            .upload("parent", name, "hello".toByteArray()) {})
    }

    @Test fun multipartUsesIsolatedClientAndOrderedCompletion() = multipart("oss-cn-hangzhou.aliyuncs.com")

    @Test fun quarkHostedStorageIsAlsoSupported() = multipart("storage.quark.cn")

    @Test fun unrelatedStorageIsRejectedBeforeAuthorization() {
        assertThrows(IllegalArgumentException::class.java) { multipart("quark.cn.example.org") }
    }

    private fun multipart(host: String) {
        val parts = mutableListOf<String>()
        val metadata = mutableListOf<String>()
        val cloud = client { req ->
            assertEquals("drive-pc.quark.cn", req.url.host)
            val data = when (req.url.encodedPath.substringAfter("clouddrive/")) {
                "file/upload/pre" -> """{"task_id":"task","bucket":"drive","obj_key":"a/b","upload_id":"x",
                    "upload_url":"http://$host","auth_info":"info","callback":{"a":"b"}}"""
                "file/update/hash" -> """{"finish":false}"""
                "file/upload/auth" -> {
                    metadata.add(JsonParser.parseString(req.content()).asJsonObject.str("auth_meta"))
                    """{"auth_key":"example"}"""
                }
                "file/upload/finish" -> """{"fid":"new"}"""
                else -> error("unexpected call")
            }
            """{"code":0,"metadata":{"part_size":3},"data":$data}"""
        }
        val storage = client { req ->
            assertEquals("drive.$host", req.url.host)
            assertTrue(req.url.isHttps)
            assertNull(req.header("Cookie"))
            assertEquals("example", req.header("Authorization"))
            assertTrue(metadata.last().endsWith("/drive/a/b?" + req.url.encodedQuery))
            if (req.method == "PUT") parts.add(req.content()) else {
                assertEquals("POST", req.method)
                assertNotNull(req.header("Content-MD5"))
                assertNotNull(req.header("x-oss-callback"))
                assertTrue(req.content().contains("<PartNumber>2</PartNumber>"))
            }
            ""
        }
        assertEquals("new", FixtureTransfer(cloud, storage).upload("parent", name, "hello".toByteArray()) {})
        assertEquals(listOf("hel","lo"), parts)
        assertEquals(3, metadata.size)
    }

    @Test fun deletionRequiresExactSessionAndUnchangedFile() {
        assertTrue(receipt.permits(run, "parent", file))
        assertFalse(receipt.permits("b".repeat(32), "parent", file))
        assertFalse(receipt.permits(run, "other", file))
        for (different in listOf(file.copy(fid = "old"), file.copy(name = "other"),
            file.copy(folder = true), file.copy(size = 8), file.copy(md5 = "b".repeat(32)),
            file.copy(parent = "other"))) assertFalse(receipt.permits(run, "parent", different))
        val arbitrary = file.copy(name = "__e2e_test_other.mp4")
        assertFalse(Receipt(run, arbitrary).permits(run, "parent", arbitrary))
    }

    @Test fun removeRechecksCloudBeforeSendingOneId() {
        var calls = 0
        var live = file.copy(size = 88)
        val transfer = FixtureTransfer(client { req ->
            when (req.url.encodedPath.substringAfter("clouddrive/")) {
                "file/sort" -> """{"code":0,"data":{"list":[{"fid":"new","file_name":"$name","size":${live.size},"md5":"${live.md5}"}]}}"""
                "file/delete" -> {
                    calls++
                    val body = JsonParser.parseString(req.content()).asJsonObject
                    assertEquals("""["new"]""", body["filelist"].toString())
                    assertEquals(1, body["action_type"].asInt)
                    """{"code":0}"""
                }
                else -> error("unexpected call")
            }
        })
        assertThrows(IllegalArgumentException::class.java) { transfer.remove(receipt, run, "parent") }
        assertEquals(0, calls)
        live = file
        transfer.remove(receipt, run, "parent")
        assertEquals(1, calls)
    }

    @Test fun retryAfterAsyncDeletionDoesNotResendDelete() {
        val transfer = FixtureTransfer(client { req ->
            assertEquals("GET", req.method)
            """{"code":0,"data":{"list":[]},"metadata":{"_total":0}}"""
        })
        transfer.remove(receipt, run, "parent")
    }

    @Test fun staleTotalsDoNotProveAnEmptyDirectory() {
        val transfer = FixtureTransfer(client { req ->
            assertEquals("GET", req.method)
            """{"code":0,"data":{"list":[]},"metadata":{"_total":1}}"""
        })
        assertThrows(IncompleteListing::class.java) { transfer.remove(receipt, run, "parent") }
    }

    @Test fun shortOperaCanSeekWithoutFinishing() {
        assertEquals(9333L, seekStep(true, 28000))
        assertEquals(30000L, seekStep(true, 900000))
        assertEquals(15000L, seekStep(false, 28000))
        assertEquals(15000L, seekStep(false, 0))
    }

    @Test fun episodeNumberIgnoresEmbeddedE2ePrefix() {
        val parsed = MediaFilenameParser.parse(fixtures.keys.single { "HEVC.mp4" in it })
        assertEquals(1, parsed.number)
        assertTrue("4K" in parsed.tags)
        assertTrue(parsed.title.endsWith("星际迷航"))
    }
}
