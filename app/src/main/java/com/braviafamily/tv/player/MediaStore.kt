@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.braviafamily.tv.player

import android.content.Context
import android.net.Uri
import android.os.StatFs
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.*
import androidx.media3.datasource.cache.*
import androidx.media3.datasource.okhttp.OkHttpDataSource
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import java.io.File
import java.io.InterruptedIOException
import java.nio.ByteBuffer
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CountDownLatch

// The paused player owns the same loader, seek map and cached spans after the click.
// Park only the loader thread at the read limit. Release always opens the gate first.
internal class WarmBudget(warm: Boolean) {
    private val latch = CountDownLatch(if (warm) 1 else 0)
    @Volatile private var cancelled = false
    private var consumed = 0L
    @Volatile var indexBytes = 0L

    // Quark can omit moov_size. Inspect only the first ftyp + moov headers, without extra I/O.
    fun inspect(bytes: ByteArray, offset: Int, count: Int) {
        if (latch.count == 0L || count < 16) return
        val data = ByteBuffer.wrap(bytes, offset, count).slice()
        val next = data.int
        if (data.int != 0x66747970 || next !in 8..(count - 8)) return
        if (data.getInt(next + 4) == 0x6d6f6f76) {
            indexBytes = data.getInt(next).toLong().coerceIn(0, StartPolicy.maxIndexBytes)
        }
    }

    fun claim() = latch.countDown()
    fun cancel() { cancelled = true; claim() }
    fun ensureOpen() { if (cancelled) throw InterruptedIOException() }

    @Synchronized fun reserve(size: Int): Int {
        if (latch.count == 0L) return size
        val remaining = StartPolicy.leadBytes + indexBytes.coerceIn(0, StartPolicy.maxIndexBytes) - consumed
        return minOf(size.toLong(), remaining.coerceAtLeast(0)).toInt().also { consumed += it }
    }

    @Synchronized fun refund(size: Int) { if (latch.count > 0) consumed -= size }

    fun awaitClick() {
        try { latch.await() } catch (_: InterruptedException) { throw InterruptedIOException() }
        ensureOpen()
    }
}

internal data class CacheStats(
    val usedBytes: Long, val maxBytes: Long, val availableStorageBytes: Long, val bypassedLowStorage: Boolean
)

internal data class CacheClearResult(val stats: CacheStats, val freedBytes: Long)

internal fun formatCacheBytes(bytes: Long): String {
    if (bytes <= 0) return "0 MB"
    val unit = when {
        bytes >= (1L shl 30) -> "GB" to (1L shl 30)
        bytes >= (1L shl 20) -> "MB" to (1L shl 20)
        else -> "KB" to 1024L
    }
    val value = String.format(Locale.ROOT, "%.1f", bytes.toDouble() / unit.second).removeSuffix(".0")
    return (if (value == "0") "<0.1" else value) + " " + unit.first
}

// ExoPlayer can return from release before its loader has committed the final fragment.
// Bypass new disk opens during a clear and wait for every existing source to close.
internal class MediaCache(
    private val directory: File, private val available: () -> Long,
    open: () -> Cache, private val deleteIdle: () -> Unit
) {
    private val initialSpace = runCatching(available).getOrNull()
    private val lowStorage = initialSpace != null && initialSpace < 2 * StartPolicy.diskBytes
    private val cache = if (initialSpace == null || lowStorage) null else runCatching(open).getOrNull()
    private val operations = Mutex()
    private val users = MutableStateFlow(0)
    private var clearing = false

    @Synchronized fun acquire(budget: WarmBudget): Cache? {
        budget.ensureOpen()
        if (clearing || cache == null) return null
        users.value++
        return cache
    }

    @Synchronized fun release() { users.value-- }

    suspend fun purgeOthers(account: String) = operations.withLock {
        if (cache != null) cache.keys.filterNot { it.startsWith("v1:$account:") }.forEach(cache::removeResource)
    }

    private fun usedBytes() = cache?.cacheSpace ?:
        directory.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    private fun snapshot() = CacheStats(usedBytes(), StartPolicy.diskBytes, available(), lowStorage)
    suspend fun stats() = operations.withLock { snapshot() }

    suspend fun clear(stopWarmup: suspend () -> Unit) = operations.withLock {
        synchronized(this) { clearing = true }
        try {
            stopWarmup()
            check(withTimeoutOrNull(8_000) { users.first { it == 0 } } != null)
            val before = usedBytes()
            if (cache != null) cache.keys.toList().forEach(cache::removeResource)
            else if (directory.exists()) deleteIdle()
            val after = snapshot()
            CacheClearResult(after, (before - after.usedBytes).coerceAtLeast(0L))
        } finally {
            synchronized(this) { clearing = false }
        }
    }
}

internal class MediaStore(private val context: Context, private val scope: CoroutineScope) {
    // One random namespace per verified login. It survives credential rotation and process death.
    private val prefs = context.getSharedPreferences("media-namespace", Context.MODE_PRIVATE)
    @Volatile var account = prefs.getString("account", null) ?: newNamespace()
        private set

    private fun newNamespace() = digest(UUID.randomUUID().toString()).also {
        prefs.edit().putString("account", it).apply()
    }

    private val disk by lazy {
        val root = context.cacheDir
        val dir = File(root, "media_cache")
        val database by lazy { StandaloneDatabaseProvider(context) }
        MediaCache(dir, { StatFs(root.path).availableBytes }, open = {
            val cache = SimpleCache(dir, LeastRecentlyUsedCacheEvictor(StartPolicy.diskBytes), database)
            try {
                cache.checkInitialization()
                cache
            } catch (error: Exception) {
                cache.release()
                throw error
            }
        }, deleteIdle = {
            check(!SimpleCache.isCacheFolderLocked(dir))
            SimpleCache.delete(dir, database)
        })
    }

    fun initialize() {
        scope.launch(Dispatchers.IO) { disk.purgeOthers(account) }
    }

    fun rotate() {
        account = newNamespace()
        initialize()
    }

    suspend fun cacheStats() = withContext(Dispatchers.IO) { disk.stats() }

    suspend fun clearAllCache(stopWarmup: suspend () -> Unit) =
        withContext(Dispatchers.IO) { disk.clear(stopWarmup) }

    fun factory(http: OkHttpClient, budget: WarmBudget): DataSource.Factory {
        val httpFactory = OkHttpDataSource.Factory(http)
        // Charge upstream reads only. Already cached bytes must not stall a long seek on the gate.
        val upstream = DataSource.Factory {
            val network = httpFactory.createDataSource()
            object : DataSource by network {
                override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                    if (length == 0) return 0
                    budget.ensureOpen()
                    val allowed = budget.reserve(length)
                    if (allowed == 0) budget.awaitClick()
                    val count = network.read(buffer, offset, if (allowed == 0) length else allowed)
                    if (allowed > 0 && count < allowed) budget.refund(allowed - count.coerceAtLeast(0))
                    return count
                }
            }
        }
        return DataSource.Factory {
            object : DataSource {
                private val listeners = mutableListOf<TransferListener>()
                private var source: DataSource? = null
                private var usingDisk = false
                private var inspect = false
                override fun addTransferListener(transferListener: TransferListener) {
                    listeners.add(transferListener)
                    source?.addTransferListener(transferListener)
                }
                override fun open(dataSpec: DataSpec): Long {
                    val key = dataSpec.key
                    inspect = dataSpec.position == 0L
                    // Playlists, their segments, unversioned streams and subtitles never share a URL key.
                    val cache = if (key?.startsWith("v1:$account:") == true) disk.acquire(budget) else null
                    usingDisk = cache != null
                    return try {
                        openSource(dataSpec, cache)
                    } catch (error: Throwable) {
                        close()
                        throw error
                    }
                }

                private fun openSource(dataSpec: DataSpec, cache: Cache?): Long {
                    val next = if (cache == null) upstream.createDataSource() else runCatching {
                        CacheDataSource.Factory().setCache(cache)
                            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
                            .setCacheWriteDataSinkFactory(CacheDataSink.Factory().setCache(cache)
                                .setFragmentSize(StartPolicy.fragmentBytes))
                            .setUpstreamDataSourceFactory {
                                // Keep redirect targets out of persistent cache metadata.
                                object : DataSource by upstream.createDataSource() {
                                    override fun getUri(): Uri = dataSpec.uri
                                }
                            }.createDataSource()
                    }.getOrElse { upstream.createDataSource() }
                    source = next
                    listeners.forEach(next::addTransferListener)
                    return try {
                        next.open(if (cache == null) dataSpec else dataSpec.buildUpon()
                            .setFlags(dataSpec.flags or DataSpec.FLAG_ALLOW_CACHE_FRAGMENTATION).build())
                    } catch (_: Cache.CacheException) {
                        runCatching { next.close() }
                        val direct = upstream.createDataSource()
                        listeners.forEach(direct::addTransferListener)
                        source = direct
                        direct.open(dataSpec)
                    }
                }

                override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                    val count = checkNotNull(source).read(buffer, offset, length)
                    if (inspect && count > 0) {
                        budget.inspect(buffer, offset, count)
                        inspect = false
                    }
                    return count
                }

                override fun getUri() = source?.uri
                override fun getResponseHeaders() = source?.responseHeaders.orEmpty()
                override fun close() {
                    val previous = source
                    source = null
                    try {
                        previous?.close()
                    } finally {
                        if (usingDisk) {
                            usingDisk = false
                            disk.release()
                        }
                    }
                }
            }
        }
    }
}
