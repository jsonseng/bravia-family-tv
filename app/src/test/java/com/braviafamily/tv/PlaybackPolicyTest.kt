package com.braviafamily.tv

import com.braviafamily.tv.data.db.OPERA
import com.braviafamily.tv.data.quark.*
import com.braviafamily.tv.player.*
import com.google.gson.JsonParser
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test

class PlaybackPolicyTest {
    @Test fun rejectedOriginalAndFailedPrepareRecoverWithState() {
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).code(400).message("Bad Request")
                .protocol(Protocol.HTTP_1_1)
                .body("""{"status":400,"code":23018,"data":null}""".toResponseBody("application/json".toMediaType()))
                .build()
        }.build()
        val client = QuarkApiClient(QuarkCookieStore(""), http)
        val error = assertThrows(DriveStatus::class.java) { client.direct("sample") }
        assertEquals("23018", error.number)
        val expected = Attempt("auto", 1234, false)
        val original = Attempt("direct", 1234, false)
        assertEquals(expected, original.recover())
        assertEquals(expected, original.recover(500))
        assertEquals(expected, original.recover(403)!!.recover(403)!!.recover(403))
        assertNull(expected.recover())
    }

    @Test fun actualContainerAndAvailableRowsDriveBoundedRecovery() {
        val json = JsonParser.parseString("""{"data":{"video_list":[
            {"resolution":"super","accessable":true,"video_info":{"format":"other","hls_type":"none",
                "success":true,"finish":true,"url":"https://example.org/stream"}},
            {"resolution":"high","video_info":{"format":"m3u8","url":"https://example.org/live.m3u8"}},
            {"resolution":"2k","video_info":{"format":"mp4","finish":false,"url":"https://example.org/notyet"}},
            {"resolution":"4k","success":0,"url":"https://example.org/bad"},
            {"resolution":"normal","accessable":false,"url":"https://example.org/private"},
            {"resolution":"normal","url":"http://example.org/insecure"}
        ]}}""").asJsonObject
        val candidates = QuarkParser.streams(json, "auto")
        assertEquals(listOf("super","high"), candidates.map { it.quality })
        assertEquals(true, candidates.first().finish)
        assertEquals("none", candidates.first().hlsType)
        assertFalse(candidates.first().isHls)
        assertTrue(candidates.last().isHls)
        assertTrue(Stream("https://example.org/l.M3U8?x=1").isHls)
        assertFalse(Stream("https://example.org/s.m3u8", format = "fmp4").isHls)
        assertFalse(Stream("https://example.org/s.mp4", format = "mp4").isHls)
        val fallback = Attempt("auto", 9000, true, candidates = candidates).recover()!!
        assertEquals(listOf(candidates.last()), fallback.candidates)
        assertEquals(9000L, fallback.position)
        assertNull(fallback.recover())
        assertEquals("high", QuarkParser.hls(json, "high").quality)
    }

    @Test fun badgeOnlyAppearsWhenTheCurrentStreamIsReady() {
        val cloud = QualityState("high", true)
        assertEquals("云转码 · 高清", cloud.badge)
        val pending = QualityState("direct")
        assertEquals("", pending.badge)
        assertEquals("原画直连", pending.copy(ready = true).badge)
        assertEquals("", QualityState("auto").badge)
    }

    @Test fun shortSeekUsesActualDistanceAndLeavesRoomAtEnd() {
        for (duration in listOf(29_999L, 30_000L, 30_001L, 30_500L, 45_000L)) {
            assertEquals(duration / 3, seekStep(true, duration))
            assertEquals(duration - 2_000L, seekTarget(duration - 3_000L, duration, seekStep(true, duration)))
            assertEquals(duration - 1_000L, seekTarget(duration - 1_000L, duration, 50_000))
        }
        assertEquals(0L, seekTarget(500, 30_500, -10_000))
        assertEquals(30_000L, seekStep(true, 45_001))
        assertEquals(15_000L, seekStep(false, 90_000))
    }

    @Test fun cloudTimesUseRemoteFieldsAndNormalizeSeconds() {
        val json = JsonParser.parseString("""{"data":{"list":[
            {"fid":"sample","file_name":"clip.mp4","created_at":1700000000,
            "updated_at":"1700000001234","l_created_at":1234567890}
        ]}}""").asJsonObject
        val entry = QuarkParser.fileList(json, OPERA, "root").single()
        assertEquals(1700000000000L, entry.createdAt)
        assertEquals(1700000001234L, entry.updatedAt)
        assertEquals(0L, epochMillis("unknown"))
        assertEquals(0L, epochMillis("-1"))
    }
}
