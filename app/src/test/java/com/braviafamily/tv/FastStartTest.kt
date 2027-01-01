package com.braviafamily.tv

import com.braviafamily.tv.data.quark.*
import com.braviafamily.tv.player.*
import com.google.gson.JsonParser
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.io.InterruptedIOException
import java.nio.ByteBuffer
import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrl

class FastStartTest {
    private val id = MediaVersion("alice", "movie", 77)
    private val stream = Stream("https://example.org/a", "high", "mp4", size = 200, variant = "video")

    @Test fun changingSignatureDoesNotChangeIdentity() {
        val key = id.key(stream)
        assertTrue(key!!.startsWith("v1:alice:movie:77:high:"))
        assertEquals(key, id.key(stream.copy(url = "https://example.org/b")))
        assertFalse(key.contains("example"))
        assertEquals(id.key(stream.copy(format = "mp4, MOV")), id.key(stream.copy(format = "mov,mp4")))
        for (other in listOf(id.copy(account = "bob"), id.copy(fid = "new"), id.copy(updated = 78))) {
            assertNotEquals(key, other.key(stream))
        }
        for (other in listOf(stream.copy(quality = "direct"), stream.copy(format = "fmp4"),
            stream.copy(size = 201), stream.copy(variant = "other"))) assertNotEquals(key, id.key(other))
        assertNull(id.key(stream.copy(format = "m3u8")))
        assertNotNull(id.copy(updated = 0).key(stream))
        assertNull(id.copy(updated = 0).key(stream.copy(size = 0)))
    }

    @Test fun compositeContainerAndIndexAreKept() {
        val json = JsonParser.parseString("""{"data":{"video_list":[{"resolution":"high","video_info":{
            "format":"mov,mp4,m4a","hls_type":"none","url":"https://example.org/z",
            "size":"10240","moov_size":777,"fps":50}}]}}""").asJsonObject
        val item = QuarkParser.streams(json, "auto").single()
        assertTrue(item.isMp4)
        assertFalse(item.isHls)
        assertEquals(777L, item.indexBytes)
        assertEquals(10240L, item.size)
    }

    @Test fun renewalDoesNotClearTheActiveAccountButRemovalDoes() {
        val store = QuarkCookieStore("dummy=one")
        var cleared = 0
        store.driveSessionLost = { cleared++ }
        val url = "https://drive-pc.quark.cn/".toHttpUrl()
        val renewed = Cookie.Builder().name("dummy").value("two").domain("quark.cn").secure().build()
        store.saveFromResponse(url, listOf(renewed))
        assertEquals(0, cleared)
        store.saveFromResponse(url, listOf(Cookie.parse(url, "dummy=; Domain=quark.cn; Max-Age=0; Path=/; Secure")!!))
        assertEquals(1, cleared)
    }

    @Test fun onlyExplicitRefusalIsRememberedAndManualAlwaysChecks() {
        var time = 10L
        val policy = OriginalPolicy { time }
        assertFalse(policy.refused(id, DriveStatus("23018")))
        assertFalse(policy.refused(id, DriveStatus("403", 400)))
        assertFalse(policy.skip(id, false))
        assertTrue(policy.refused(id, DriveStatus("23018", 400)))
        assertTrue(policy.skip(id, false))
        assertFalse(policy.skip(id, true))
        assertFalse(policy.skip(id.copy(account = "bob"), false))
        assertFalse(policy.skip(id.copy(updated = 78), false))
        time += StartPolicy.refusalMs
        assertFalse(policy.skip(id, false))
        policy.refused(id, DriveStatus("23018", 400))
        policy.success(id)
        assertFalse(policy.skip(id, false))
    }

    @Test fun boundedEvictionAndClockReset() {
        var time = 100L
        val cache = ExpiringMap<Int, Boolean>(2, 5) { time }
        cache.put(1, true)
        cache.put(2, true)
        assertEquals(true, cache.get(1))
        cache.put(3, true)
        assertNull(cache.get(2))
        time = 0
        assertNull(cache.get(1))
    }

    @Test fun twoWaitersShareOneLoadAndOnlyLastCancellationStopsIt() = runBlocking {
        var now = 0L
        val requests = SingleFlight<String, Int>(this) { now }
        var hits = 0
        val gate = CompletableDeferred<Unit>()
        suspend fun resolve() = requests.get("a") { hits++; gate.await(); hits }
        val cold = async { resolve() }
        val click = async { resolve() }
        yield()
        cold.cancelAndJoin()
        gate.complete(Unit)
        assertEquals(1, click.await())
        assertEquals(1, resolve())
        now = StartPolicy.linkMs
        assertEquals(2, resolve())
        requests.invalidate("a")
        assertEquals(3, resolve())
        val started = CompletableDeferred<Unit>()
        val ended = CompletableDeferred<Unit>()
        val abandoned = launch {
            requests.get("b") {
                try { started.complete(Unit); awaitCancellation() } finally { ended.complete(Unit) }
            }
        }
        started.await()
        abandoned.cancelAndJoin()
        withTimeout(1000) { ended.await() }
        assertEquals(4, requests.get("b") { 4 })
    }

    @Test fun cancelledFocusAndShortLoadNeverShowOrWarm() = runBlocking {
        assertEquals(350L, StartPolicy.focusMs)
        assertEquals(250L, StartPolicy.spinnerMs)
        for (ms in listOf(StartPolicy.focusMs, StartPolicy.spinnerMs)) {
            var fired = false
            val pending = launch(start = CoroutineStart.UNDISPATCHED) { delayedAction(ms) { fired = true } }
            pending.cancelAndJoin()
            assertFalse(fired)
            delayedAction(1) { fired = true }
            assertTrue(fired)
        }
    }

    @Test fun manualClearCancelsPendingLinksAndForgetsCachedLinksAndRefusals() = runBlocking {
        val links = SingleFlight<String, Int>(this) { 0L }
        val originals = OriginalPolicy { 0L }
        originals.refused(id, DriveStatus("23018", 400))
        assertTrue(originals.skip(id, false))
        assertEquals(1, links.get("ready") { 1 })
        val started = CompletableDeferred<Unit>()
        val pending = async {
            links.get("loading") {
                started.complete(Unit)
                awaitCancellation()
            }
        }
        started.await()
        links.clear()
        originals.clear()
        withTimeout(1000) { pending.join() }
        assertTrue(pending.isCancelled)
        assertFalse(originals.skip(id, false))
        assertEquals(2, links.get("ready") { 2 })
        assertEquals(3, links.get("loading") { 3 })
    }

    @Test fun captionsOverlapLookupAndTimeoutIndependently() = runBlocking {
        val video = CompletableDeferred<Int>()
        val captions = async(start = CoroutineStart.UNDISPATCHED) {
            optionalSubtitles<Int>(30) { video.complete(5); awaitCancellation() }
        }
        assertEquals(5, video.await())
        assertTrue(captions.await().isEmpty())
        assertTrue(optionalSubtitles<Int> { error("unavailable") }.isEmpty())
        assertEquals(listOf(7), optionalSubtitles { listOf(7) })
        assertEquals(1200L, StartPolicy.subtitleMs)
    }

    @Test fun budgetIncludesExactlyOneHeaderAndTheLeadIn() {
        val gate = WarmBudget(true)
        val header = ByteBuffer.allocate(40).putInt(32).putInt(0x66747970)
        header.position(32)
        header.putInt(17_854_930).putInt(0x6d6f6f76)
        gate.inspect(header.array(), 0, 40)
        assertEquals(17_854_930 + StartPolicy.leadBytes.toInt(), gate.reserve(Int.MAX_VALUE))
        gate.refund(6)
        assertEquals(6, gate.reserve(100))
        assertEquals(0, gate.reserve(100))
        gate.claim()
        gate.awaitClick()
        assertEquals(100, gate.reserve(100))
        val cancelled = WarmBudget(true)
        cancelled.indexBytes = Long.MAX_VALUE
        assertEquals(22 * 1024 * 1024, cancelled.reserve(Int.MAX_VALUE))
        cancelled.cancel()
        assertThrows(InterruptedIOException::class.java) { cancelled.awaitClick() }
    }

    @Test fun onlyAnUnfinishedPreviewNeedsAnAudioClockGate() {
        assertTrue(StartPolicy.waitForPicture(warm = true, loaded = true, previewReady = false))
        assertFalse(StartPolicy.waitForPicture(warm = true, loaded = true, previewReady = true))
        assertFalse(StartPolicy.waitForPicture(warm = true, loaded = false, previewReady = false))
        assertFalse(StartPolicy.waitForPicture(warm = false, loaded = true, previewReady = false))
        assertEquals(4000L, StartPolicy.handoffMs)
    }

    @Test fun loadLimitsAreConsistent() {
        assertTrue(StartPolicy.startMs in 600..800)
        assertEquals(2000, StartPolicy.rebufferMs)
        assertTrue(StartPolicy.minMs >= StartPolicy.rebufferMs)
        assertTrue(StartPolicy.maxMs >= StartPolicy.minMs)
        assertTrue(StartPolicy.heapBytes < 16 * 1024 * 1024)
        assertEquals(192L * 1024 * 1024, StartPolicy.diskBytes)
    }
}
