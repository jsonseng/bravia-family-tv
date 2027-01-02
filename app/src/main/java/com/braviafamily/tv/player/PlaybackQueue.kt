package com.braviafamily.tv.player

import com.braviafamily.tv.data.db.*
import com.braviafamily.tv.data.prefs.OperaSort
import com.braviafamily.tv.data.repository.*
import java.text.Collator
import java.util.Locale
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

data class FileKey(val kind: String, val fid: String)
val Entry.key get() = FileKey(kind, fid)

data class QueueItem(
    val showId: String, val showTitle: String, val file: Entry,
    val episodeIndexInShow: Int, val showEpisodeCount: Int
) {
    val key get() = file.key
}

data class QueueSource(
    val label: String = "",
    val showIds: List<String>? = null,
    val directory: String? = null
) {
    companion object {
        fun row(label: String, shows: List<Show>) = QueueSource(label, shows.map { it.id })
    }
}

fun LibrarySnapshot.channelShows(kind: String) = if (kind == OPERA) opera else cinema

fun List<Show>.visibleItems(): Map<FileKey, QueueItem> = buildMap {
    for (show in this@visibleItems) show.episodes.forEachIndexed { i, file ->
        put(file.key, QueueItem(show.id, show.title, file, i, show.episodes.size))
    }
}

private fun directoryOrder(items: List<QueueItem>): List<QueueItem> {
    val parsed = items.associate { it.key to MediaFilenameParser.parse(it.file.name) }
    val names = Collator.getInstance(Locale.CHINA)
    return items.sortedWith(compareBy<QueueItem> { parsed.getValue(it.key).season }
        .thenBy { parsed.getValue(it.key).orderNumber(it.file.name) }
        .thenComparator { a, b -> names.compare(a.file.name, b.file.name) }
        .thenBy { it.file.fid })
}

class PlaybackQueue private constructor(val items: List<QueueItem>, val sourceLabel: String) {
    val spansShows = items.any { it.showId != items.first().showId }
    private val indices = items.mapIndexed { i, item -> item.key to i }.toMap()
    fun indexOf(key: FileKey) = indices[key] ?: -1

    // The order is frozen. Availability, names, thumbnails and file revisions stay live.
    fun next(index: Int, visible: Map<FileKey, QueueItem>): QueueItem? {
        if (index !in items.indices) return null
        for (i in index + 1 until items.size) visible[items[i].key]?.let { return it }
        return null
    }

    companion object {
        fun build(shows: List<Show>, file: Entry, source: QueueSource = QueueSource(),
                  fromDetail: Boolean = false, nowMillis: Long = System.currentTimeMillis()): PlaybackQueue? {
            val channel = shows.filter { it.kind == file.kind }
            val visible = channel.visibleItems()
            val current = visible[file.key] ?: return null
            val byId = channel.associateBy { it.id }
            val selected = byId.getValue(current.showId)
            val ordered = when {
                source.directory != null -> directoryOrder(visible.values.filter { it.file.parent == source.directory })
                file.kind == CINEMA -> selected.episodes.map { visible.getValue(it.key) }
                else -> {
                    val row = source.showIds?.mapNotNull(byId::get)
                        ?: channel.sortedWith(showOrder(OperaSort.SMART, nowMillis))
                    val order = if (fromDetail || source.showIds == null) listOf(selected) + row else row
                    order.flatMap { show -> show.episodes.map { visible.getValue(it.key) } }
                }
            }
            if (ordered.none { it.key == file.key }) return null
            val seen = hashSetOf<FileKey>()
            val label = source.label.ifBlank {
                if (fromDetail || file.kind == CINEMA) "合集选集" else "潮剧精选"
            }
            return PlaybackQueue(buildList { ordered.forEach { if (seen.add(it.key)) add(it) } }, label)
        }
    }
}

data class PlaybackStart(val queue: PlaybackQueue, val initial: QueueItem, val restart: Boolean)

internal fun shouldPrompt(ended: Boolean, failed: Boolean, hasNext: Boolean, visible: Boolean,
                          cancelled: Boolean, menuOpen: Boolean, validSession: Boolean) =
    validSession && ended && !failed && hasNext && visible && !cancelled && !menuOpen

internal enum class PlayerBackAction { CloseMenu, CancelCountdown, Exit }

internal fun playerBackAction(menuOpen: Boolean, prompt: Boolean) = when {
    menuOpen -> PlayerBackAction.CloseMenu
    prompt -> PlayerBackAction.CancelCountdown
    else -> PlayerBackAction.Exit
}

// Cancel before the countdown's last frame, but finish navigation on key-up so that
// the same press cannot also dismiss the page beneath the player.
internal class PlayerBackKey {
    private var pending: PlayerBackAction? = null

    fun down(action: PlayerBackAction, repeatCount: Int): PlayerBackAction? {
        if (repeatCount != 0) return null
        pending = action.takeUnless { it == PlayerBackAction.CancelCountdown }
        return action.takeIf { it == PlayerBackAction.CancelCountdown }
    }

    fun up(cancelled: Boolean): PlayerBackAction? {
        val action = pending
        pending = null
        return action.takeUnless { cancelled }
    }
}

internal suspend fun nextCountdown(frameMillis: suspend () -> Long, progress: (Float) -> Unit, play: () -> Unit) {
    val start = frameMillis()
    do {
        val elapsed = frameMillis() - start
        currentCoroutineContext().ensureActive()
        progress((1f - elapsed / 5_000f).coerceIn(0f, 1f))
    } while (elapsed < 5_000L)
    currentCoroutineContext().ensureActive()
    play()
}

// Main-thread guard shared by remote actions and the countdown for one active item.
internal class SwitchGuard {
    private var consumed = false
    var cancelled = false
        private set
    fun cancel() { cancelled = true }
    fun allowReplay() { cancelled = false }
    fun claim(automatic: Boolean): Boolean {
        if (consumed || automatic && cancelled) return false
        consumed = true
        return true
    }
}
