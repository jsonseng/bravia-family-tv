@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.braviafamily.tv

import androidx.media3.datasource.cache.Cache
import com.braviafamily.tv.player.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.InterruptedIOException
import java.lang.reflect.Proxy

class MediaStoreTest {
    @get:Rule val temp = TemporaryFolder()
    private val limit = 192L shl 20
    private val spans = mutableMapOf("first" to 120L, "second" to 512L)

    // Model only the three Media3 operations allowed during diagnostics. Unrelated
    // calls (including releasing the live cache) fail the test.
    private val cache = Proxy.newProxyInstance(Cache::class.java.classLoader, arrayOf(Cache::class.java)) {
        _, method, args ->
        when (method.name) {
            "getCacheSpace" -> spans.values.sum()
            "getKeys" -> spans.keys
            "removeResource" -> spans.remove(args[0])
            else -> error("Unexpected cache operation ${method.name}")
        }
    } as Cache

    @Test fun unitsUseBinarySizesAndKeepSmallNonzeroValuesVisible() {
        assertEquals("0 MB", formatCacheBytes(0))
        assertEquals("<0.1 KB", formatCacheBytes(1))
        assertEquals("1.5 KB", formatCacheBytes(1536))
        assertEquals("21.8 MB", formatCacheBytes(22_858_957))
        assertEquals("192 MB", formatCacheBytes(limit))
        assertEquals("1.5 GB", formatCacheBytes(1536L shl 20))
    }

    @Test fun clearWaitsForTheFinalFragmentAndKeepsTheCacheReusable() = runBlocking {
        val dir = temp.newFolder("media_cache")
        dir.resolve("metadata").writeText("excluded from cacheSpace")
        var free = limit * 2
        val store = MediaCache(dir, { free }, { cache }, { fail("Cannot delete a live cache") })
        assertEquals(CacheStats(632, limit, free, false), store.stats())
        val budget = WarmBudget(true)
        assertSame(cache, store.acquire(budget))
        val clear = async(start = CoroutineStart.UNDISPATCHED) { store.clear { budget.cancel() } }
        assertFalse(clear.isCompleted)
        assertNull(store.acquire(WarmBudget(true)))
        assertThrows(InterruptedIOException::class.java) { store.acquire(budget) }
        spans["last"] = 99L
        free += 731L
        store.release()
        val result = withTimeout(1000) { clear.await() }
        assertEquals(731L, result.freedBytes)
        assertEquals(CacheStats(0, limit, free, false), result.stats)
        assertTrue(spans.isEmpty())
        assertTrue(dir.resolve("metadata").isFile)
        assertEquals(0L, store.clear {}.freedBytes)
        assertSame(cache, store.acquire(WarmBudget(true)))
        spans["next"] = 2048L
        store.release()
        assertEquals(2048L, store.stats().usedBytes)
    }

    @Test fun lowStorageUsesOnlyTheIdleDirectoryAndKeepsUserData() = runBlocking {
        val dir = temp.newFolder("media_cache")
        val nested = dir.resolve("0").apply { mkdir() }
        val chunk = nested.resolve("fragment").apply { writeBytes(ByteArray(101)) }
        val index = dir.resolve("index").apply { writeBytes(ByteArray(32)) }
        val protected = listOf("login", "roots", "history", "curation").map {
            temp.newFile(it).apply { writeText(name) }
        }
        var free = limit * 2 - 1
        var opened = false
        val store = MediaCache(dir, { free }, { opened = true; cache }, {
            assertTrue(chunk.delete())
            assertTrue(index.delete())
        })
        assertEquals(CacheStats(133, limit, free, true), store.stats())
        free += 1024
        assertTrue(store.stats().bypassedLowStorage)
        assertNull(store.acquire(WarmBudget(true)))
        assertFalse(opened)
        val result = store.clear {}
        assertEquals(133L, result.freedBytes)
        assertEquals(0L, result.stats.usedBytes)
        protected.forEach { assertEquals(it.name, it.readText()) }
    }

    @Test fun failureDoesNotPretendToClearOrLeaveTheCachePaused() = runBlocking {
        val dir = temp.newFolder("media_cache")
        val store = MediaCache(dir, { limit * 3 }, { cache }, { fail() })
        assertTrue(runCatching { store.clear { error("playing") } }.isFailure)
        assertSame(cache, store.acquire(WarmBudget(false)))
        store.release()
        assertEquals(632L, store.stats().usedBytes)
        dir.resolve("fragment").writeBytes(ByteArray(24))
        val unavailable = MediaCache(dir, { limit * 3 }, { error("initialization failed") }, {})
        val result = unavailable.clear {}
        assertEquals(0L, result.freedBytes)
        assertEquals(24L, result.stats.usedBytes)
        assertFalse(result.stats.bypassedLowStorage)
    }
}
