package com.braviafamily.tv.player

import com.braviafamily.tv.data.db.Entry
import com.braviafamily.tv.data.quark.DriveStatus
import com.braviafamily.tv.data.quark.Stream
import kotlinx.coroutines.*
import java.security.MessageDigest

internal object StartPolicy {
    const val focusMs = 350L
    const val spinnerMs = 250L
    const val handoffMs = 4_000L

    fun waitForPicture(warm: Boolean, loaded: Boolean, previewReady: Boolean) =
        warm && loaded && !previewReady

    const val subtitleMs = 1_200L
    const val linkMs = 6 * 60_000L
    const val refusalMs = 24 * 60 * 60_000L
    const val startMs = 750
    const val rebufferMs = 2_000
    const val minMs = 6_000
    const val maxMs = 15_000
    const val heapBytes = 12 * 1024 * 1024
    const val diskBytes = 192L * 1024 * 1024
    const val fragmentBytes = 2L * 1024 * 1024
    const val leadBytes = 4L * 1024 * 1024
    const val maxIndexBytes = 18L * 1024 * 1024
}

internal fun digest(value: String): String = MessageDigest.getInstance("SHA-256")
    .digest(value.toByteArray()).take(16).joinToString("") {
        (it.toInt() and 255).toString(16).padStart(2, '0')
    }

internal data class MediaVersion(val account: String, val fid: String, val updated: Long) {
    fun key(stream: Stream): String? {
        if (stream.isHls || (updated <= 0 && stream.size <= 0)) return null
        // The service can reorder the comma-separated list of container aliases.
        val format = stream.format.lowercase().split(',').map { it.trim() }
            .filter { it.isNotEmpty() }.distinct().sorted().joinToString(",").ifEmpty { "original" }
        val container = digest("$format|${stream.hlsType}|${stream.variant}|${stream.size}")
        return "v1:$account:$fid:${updated.takeIf { it > 0 } ?: stream.size}:${stream.quality}:$container"
    }
}

internal fun Entry.version(account: String) = MediaVersion(account, fid, updatedAt)

internal class ExpiringMap<K, V>(private val capacity: Int, private val ttl: Long, private val now: () -> Long) {
    private val values = LinkedHashMap<K, Pair<Long, V>>(capacity, .75f, true)

    @Synchronized fun get(key: K): V? {
        val entry = values[key] ?: return null
        if (now() - entry.first in 0 until ttl) return entry.second
        values.remove(key)
        return null
    }

    @Synchronized fun put(key: K, value: V) {
        values[key] = now() to value
        if (values.size > capacity) values.remove(values.keys.first())
    }

    @Synchronized fun remove(key: K) { values.remove(key) }
    @Synchronized fun clear() = values.clear()
}

internal class OriginalPolicy(now: () -> Long) {
    private val declined = ExpiringMap<MediaVersion, Boolean>(256, StartPolicy.refusalMs, now)
    fun skip(key: MediaVersion, manual: Boolean) = !manual && declined.get(key) == true
    fun refused(key: MediaVersion, error: DriveStatus): Boolean {
        if (error.number != "23018" || error.httpCode != 400) return false
        declined.put(key, true)
        return true
    }
    fun success(key: MediaVersion) = declined.remove(key)
    fun clear() = declined.clear()
}

// The last departing waiter cancels the network call. A cancelled result cannot repopulate the cache.
internal class SingleFlight<K, V>(private val scope: CoroutineScope, now: () -> Long) {
    private class Pending<V>(val task: Deferred<V>, var users: Int = 0)
    private val ready = ExpiringMap<K, V>(32, StartPolicy.linkMs, now)
    private val running = mutableMapOf<K, Pending<V>>()

    suspend fun get(key: K, request: suspend () -> V): V {
        val flight = synchronized(this) {
            ready.get(key)?.let { return it }
            running.getOrPut(key) {
                Pending(scope.async(start = CoroutineStart.LAZY) { request() })
            }.also { it.users++ }
        }
        try {
            val value = flight.task.await()
            synchronized(this) {
                if (running[key] === flight) ready.put(key, value)
            }
            return value
        } finally {
            synchronized(this) {
                if (--flight.users == 0 && running[key] === flight) {
                    running.remove(key)
                    flight.task.cancel()
                }
            }
        }
    }

    @Synchronized fun invalidate(key: K) {
        ready.remove(key)
        running.remove(key)?.task?.cancel()
    }

    @Synchronized fun clear() {
        ready.clear()
        val old = running.values.toList()
        running.clear()
        old.forEach { it.task.cancel() }
    }
}

internal suspend fun <T> optionalSubtitles(timeout: Long = StartPolicy.subtitleMs, find: suspend () -> List<T>): List<T> =
    withTimeoutOrNull(timeout) {
        try { find() } catch (e: CancellationException) { throw e } catch (_: Exception) { emptyList() }
    }.orEmpty()

internal suspend fun delayedAction(ms: Long, action: () -> Unit) {
    delay(ms)
    currentCoroutineContext().ensureActive()
    action()
}
