@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.braviafamily.tv.player

import android.content.Context
import android.net.Uri
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.*
import androidx.media3.datasource.cache.*
import androidx.media3.datasource.okhttp.OkHttpDataSource
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import java.io.File
import java.io.InterruptedIOException
import java.util.UUID
import java.nio.ByteBuffer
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

    @Synchronized fun reserve(size: Int): Int {
        if (latch.count == 0L) return size
        val remaining = StartPolicy.leadBytes + indexBytes.coerceIn(0, StartPolicy.maxIndexBytes) - consumed
        return minOf(size.toLong(), remaining.coerceAtLeast(0)).toInt().also { consumed += it }
    }

    @Synchronized fun refund(size: Int) { if (latch.count > 0) consumed -= size }

    fun awaitClick() {
        try { latch.await() } catch (_: InterruptedException) { throw InterruptedIOException() }
        if (cancelled) throw InterruptedIOException()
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
        runCatching {
            val dir = File(context.cacheDir, "media_cache")
            if (android.os.StatFs(context.cacheDir.path).availableBytes < 2 * StartPolicy.diskBytes) return@runCatching null
            SimpleCache(dir, LeastRecentlyUsedCacheEvictor(StartPolicy.diskBytes),
                StandaloneDatabaseProvider(context)).also { it.checkInitialization() }
        }.getOrNull()
    }

    fun initialize() {
        scope.launch(Dispatchers.IO) { purgeOtherAccounts() }
    }

    fun rotate() {
        account = newNamespace()
        initialize()
    }

    private fun purgeOtherAccounts() {
        val cache = disk ?: return
        cache.keys.filterNot { it.startsWith("v1:$account:") }.forEach(cache::removeResource)
    }

    fun factory(http: OkHttpClient, budget: WarmBudget): DataSource.Factory {
        val httpFactory = OkHttpDataSource.Factory(http)
        // Charge upstream reads only. Already cached bytes must not stall a long seek on the gate.
        val upstream = DataSource.Factory {
            val network = httpFactory.createDataSource()
            object : DataSource by network {
                override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                    if (length == 0) return 0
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
                private var inspect = false
                override fun addTransferListener(transferListener: TransferListener) {
                    listeners.add(transferListener)
                    source?.addTransferListener(transferListener)
                }
                override fun open(dataSpec: DataSpec): Long {
                    val key = dataSpec.key
                    inspect = dataSpec.position == 0L
                    // Playlists, their segments, unversioned streams and subtitles never share a URL key.
                    val cache = if (key?.startsWith("v1:$account:") == true) disk else null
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
                    previous?.close()
                }
            }
        }
    }
}
