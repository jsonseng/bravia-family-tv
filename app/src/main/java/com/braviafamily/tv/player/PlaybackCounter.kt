package com.braviafamily.tv.player

import com.braviafamily.tv.data.db.ProgressUpdate
import com.braviafamily.tv.data.db.Watch

internal fun playThresholdMs(duration: Long) = if (duration in 1..29_999L)
    minOf(3_000L, (duration * .4).toLong().coerceAtLeast(1_000L)) else 15_000L

// Only elapsed time between playing callbacks counts. Position changes, seeks, preparation
// and pauses cannot add media time. A retry or rendition change retains the same counter.
internal class PlaybackCounter {
    private var playingSince: Long? = null
    private var realPlayedMs = 0L
    private var countedPlayThisSession = false
    private var countedCompletedThisSession = false
    private var started = false

    fun update(now: Long, playing: Boolean, watch: Watch, save: Boolean, naturalEnd: Boolean = false): ProgressUpdate? {
        playingSince?.let { realPlayedMs += (now - it).coerceAtLeast(0) }
        playingSince = if (playing) now else null
        if (playing) started = true
        val completed = naturalEnd && watch.ended && !countedCompletedThisSession && (started || watch.duration in 1..29_999L)
        val play = !countedPlayThisSession && (completed || realPlayedMs >= playThresholdMs(watch.duration))
        if (completed) countedCompletedThisSession = true
        if (play) countedPlayThisSession = true
        if (!play && !completed && (!save || watch.position <= 0 && !watch.ended)) return null
        return ProgressUpdate(watch, play, completed)
    }
}
