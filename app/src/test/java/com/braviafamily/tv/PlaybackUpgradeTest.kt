package com.braviafamily.tv

import com.braviafamily.tv.data.quark.*
import com.braviafamily.tv.player.*
import com.google.gson.JsonParser
import kotlinx.coroutines.*
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class PlaybackUpgradeTest {
    private val ready = """{"code":0,"data":{"video_list":[
        {"resolution":"super","format":"other","url":"https://example.org/other"},
        {"resolution":"4k","format":"m3u8","url":"https://example.org/list"},
        {"resolution":"normal","format":"fmp4","url":"https://example.org/n"},
        {"resolution":"4k","format":"fmp4","url":"https://example.org/movie"},
        {"resolution":"super","format":"mov,mp4,m4a,3gp,3g2,mj2","url":"https://example.org/s"},
        {"resolution":"high","format":"mp4","url":"https://example.org/h"},
        {"resolution":"2k","format":"m3u8","url":"https://example.org/2"},
        {"resolution":"low","url":"https://example.org/l"},
        {"resolution":"4k","format":"mp4","url":"https://example.org/movie"}
    ]}}"""

    private fun client(reply: (Request) -> Pair<Int, String>): QuarkApiClient {
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val (code, body) = reply(chain.request())
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code)
                .message("test").body(body.toResponseBody()).build()
        }.build()
        return QuarkApiClient(QuarkCookieStore(""), http)
    }

    @Test fun cloudRequestAndRankPreserveAlternatives() = runBlocking {
        var sent: Request? = null
        val streams = client { sent = it; 200 to ready }.cloud("sample", "auto")
        assertTrue(sent!!.url.encodedPath.endsWith("/file/v2/play"))
        val body = Buffer().apply { sent!!.body!!.writeTo(this) }.readUtf8()
        val payload = JsonParser.parseString(body).asJsonObject
        assertEquals("fmp4,m3u8", payload.str("supports"))
        assertEquals("normal,high,super,2k,4k", payload.str("resolutions"))
        assertEquals(listOf("4k","4k","2k","super","super","high","normal","low"), streams.map { it.quality })
        assertEquals("fmp4", streams[0].format)
        assertEquals("m3u8", streams[1].format)
        assertTrue(streams[3].isMp4)
        val manual = Attempt("4k", 8000, false, candidates = streams)
        val retry = manual.recover()!!
        assertEquals(streams[1], retry.candidates.first())
        assertEquals(8000L, retry.position)
        assertFalse(retry.play)
        assertNull(retry.recover())
        assertEquals("2k", retry.copy(quality = "auto").recover()!!.candidates.first().quality)
    }

    @Test fun onlyExplicitPlaylistsGetHlsMime() {
        val raw = Stream("https://example.org/video?next=.m3u8", format = "other", hlsType = "none")
        assertFalse(raw.isHls)
        assertFalse(raw.copy(format = "mov,mp4,m4a,3gp,3g2,mj2", hlsType = "hls").isHls)
        assertFalse(raw.copy(format = "video/mp4; codecs=avc1").isHls)
        assertTrue(raw.copy(hlsType = "HLS").isHls)
        assertTrue(raw.copy(format = "application/vnd.apple.mpegurl; charset=utf-8").isHls)
        assertTrue(raw.copy(url = "https://example.org/a.M3U8?x=1").isHls)
    }

    @Test fun recognizesHttpAndEnvelopePendingOnlyForPlay() {
        for ((status, json) in listOf(
            400 to """{"code":21002}""", 200 to """{"status":400,"code":"21002"}""",
            400 to """{"message":"Video is transcoding"}""", 200 to """{"msg":"云端正在转码"}"""
        )) {
            val api = client { status to json }
            assertThrows(TranscodingPending::class.java) { runBlocking { api.cloud("sample", "auto") } }
            if (status == 400) assertThrows(HttpStatus::class.java) { api.direct("sample") }
        }
        val denied = client { 403 to """{"code":403,"message":"not accessible"}""" }
        assertThrows(HttpStatus::class.java) { runBlocking { denied.cloud("sample", "auto") } }
    }

    @Test fun retriesUntilReadyAndCanResumeImmediately() = runBlocking {
        var count = 0
        val api = client { if (++count < 3) 400 to """{"code":21002}""" else 200 to ready }
        val visible = mutableListOf<Int>()
        val streams = withTimeout(2_000) {
            awaitCloud(onWait = { visible += it.attempt; it.retry() }) { api.cloud("sample", "auto") }
        }
        assertEquals(listOf(1, 2), visible)
        assertEquals("4k", streams.first().quality)
        assertEquals(3, count)
    }

    @Test fun firstReadyReplyStartsWithAvailableTiersOnly() = runBlocking {
        val partial = """{"code":0,"data":{"video_list":[
            {"resolution":"4k","accessable":true},
            {"resolution":"super","video_info":{"format":"m3u8","url":"https://example.org/cloud"}}
        ]}}"""
        var count = 0
        val api = client { if (++count == 1) 400 to """{"code":21002}""" else 200 to partial }
        var elapsed = 0L
        val result = awaitCloud(onWait = { assertEquals(1, it.attempt) }, pause = { elapsed += it.intervalMs }) {
            api.cloud("sample", "auto")
        }
        assertEquals(3_000L, elapsed)
        assertEquals("super", result.single().quality)
        assertEquals(2, count)
    }

    @Test fun leavingCancelsAnInFlightPlayRequest() = runBlocking {
        val started = CompletableDeferred<Call>()
        val unblock = CountDownLatch(1)
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            started.complete(chain.call())
            unblock.await(5, TimeUnit.SECONDS)
            throw java.io.IOException("test complete")
        }.build()
        val job = launch { QuarkApiClient(QuarkCookieStore(""), http).cloud("sample", "auto") }
        try {
            val inFlight = withTimeout(3_000) { started.await() }
            job.cancelAndJoin()
            assertTrue(inFlight.isCanceled())
        } finally {
            unblock.countDown()
        }
    }

    @Test fun timeoutWaitsExactlyEightIntervalsAndNeverRetriesOtherErrors() {
        var elapsed = 0L
        var calls = 0
        assertThrows(TranscodingPending::class.java) {
            runBlocking {
                awaitCloud(onWait = { assertEquals(calls, it.attempt); assertEquals(8, it.maxAttempts) },
                    pause = { elapsed += it.intervalMs }) {
                    calls++
                    throw TranscodingPending()
                }
            }
        }
        assertEquals(9, calls)
        assertEquals(24_000L, elapsed)
        assertThrows(DriveStatus::class.java) {
            runBlocking { awaitCloud(onWait = { fail() }) { throw DriveStatus("403") } }
        }
    }

    @Test fun leavingDuringWaitCancelsTheLoop() = runBlocking {
        val visible = CompletableDeferred<TranscodingWait>()
        var calls = 0
        val job = launch {
            awaitCloud(onWait = { visible.complete(it) }) { calls++; throw TranscodingPending() }
        }
        val wait = visible.await()
        job.cancelAndJoin()
        wait.retry()
        assertEquals(1, calls)
        assertTrue(job.isCancelled)
        assertFalse(job.children.any())
    }

    @Test fun resolutionUsesLiveDimensionsAndResetsOnSwitch() {
        for ((dimensions, label) in listOf(
            (3840 to 1600) to "2160p", (1600 to 2000) to "2160p", (3600 to 1200) to "2160p",
            (2400 to 1000) to "1440p", (1900 to 1300) to "1440p", (1800 to 800) to "1080p",
            (1428 to 1080) to "1080p", (1440 to 810) to "720p", (1200 to 576) to "720p",
            (900 to 680) to "720p", (960 to 540) to "540p", (720 to 576) to "576p", (640 to 480) to "480p"
        )) {
            val q = QualityState("direct", true, dimensions.first, dimensions.second)
            assertEquals("原画 · $label", q.badge)
            assertEquals(label in listOf("2160p","1440p"), q.premium)
            assertEquals("", q.copy(ready = false).badge)
        }
        assertEquals("云端 4K · 2160p", QualityState("4k", true, 3840, 2160).badge)
        assertEquals("云端 2K · 1440p", QualityState("2k", true, 2560, 1440).badge)
        assertEquals("云端超清 · 1080p", QualityState("super", true, 1920, 1080).badge)
        assertEquals("云端高清 · 576p", QualityState("high", true, 720, 576).badge)
        val fresh = QualityState("super")
        assertEquals(0, fresh.width)
        assertEquals(0, fresh.height)
        assertEquals("云端超清", fresh.copy(ready = true).badge)
    }

    @Test fun speedFollowsMediaAndEpisodesWithinOneScreenOnly() {
        val speed = SessionSpeed()
        assertEquals(listOf(.5f, .75f, 1f, 1.25f, 1.5f, 2f), playbackSpeeds)
        val applied = mutableListOf<Float>()
        speed.attach { applied += it }
        playbackSpeeds.forEach { rate -> speed.select(rate) { applied += it } }
        speed.attach { applied += it }
        val nextEpisode = mutableListOf<Float>()
        speed.attach { nextEpisode += it }
        assertEquals(listOf(1f) + playbackSpeeds + 2f, applied)
        assertEquals(listOf(2f), nextEpisode)
        assertThrows(IllegalArgumentException::class.java) { speed.select(.9f) { fail() } }
        assertEquals(1f, SessionSpeed().value)
    }
}
