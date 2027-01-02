package com.braviafamily.tv.player

import android.os.SystemClock
import com.braviafamily.tv.BraviaFamilyApp
import com.braviafamily.tv.data.db.Entry
import com.braviafamily.tv.data.quark.Stream
import kotlinx.coroutines.*

// All focus changes and player handoffs run on Main. No audio, saved position or second
// media reader is created for a preview. Only the selected card may own a parked player.
internal class PlaybackPrewarmer(private val app: BraviaFamilyApp) {
    val store = MediaStore(app, app.scope)
    val links = SingleFlight<Pair<MediaVersion, String>, List<Stream>>(
        CoroutineScope(SupervisorJob() + Dispatchers.IO), SystemClock::elapsedRealtime)
    val originals = OriginalPolicy(SystemClock::elapsedRealtime)
    private var focusJob: Job? = null
    private var focusTarget: MediaVersion? = null
    private var parked: Playback? = null
    private var playing: Playback? = null

    suspend fun clearAllCache() = store.clearAllCache {
        withContext(Dispatchers.Main.immediate) {
            // A console request can race leaving Settings and starting a real playback.
            check(playing == null)
            clear()
            links.clear()
            originals.clear()
        }
    }

    fun resetAccount() {
        store.rotate()
        links.clear()
        originals.clear()
        app.scope.launch {
            clear()
            playing?.accountLost()
        }
    }

    fun focus(video: Entry) {
        if (playing != null) return
        val target = video.version(store.account)
        if (target == focusTarget) return
        clear()
        focusTarget = target
        focusJob = app.scope.launch {
            delayedAction(StartPolicy.focusMs) {
                if (playing == null && focusTarget == target && app.api.cookies.value.isNotEmpty()) {
                    parked = Playback(app, video, SessionSpeed(), warm = true).also { it.start() }
                }
            }
            // Do not hold a decoder or socket for a forgotten card.
            delay(45_000)
            if (focusTarget == target) clear()
        }
    }

    fun blur(video: Entry) {
        if (focusTarget == video.version(store.account)) clear()
    }

    private fun clear() {
        focusJob?.cancel()
        focusJob = null
        focusTarget = null
        val old = parked
        parked = null
        old?.release()
    }

    fun take(video: Entry, speed: SessionSpeed, restart: Boolean): Playback {
        // A new composition can take the next item before the old onDispose runs.
        playing?.release()
        val matching = parked?.takeIf {
            !it.failed && !it.ended && it.version == video.version(store.account) &&
                it.initialPosition == resumePosition(app.repo.catalog.value.watches[video.fid], restart)
        }
        if (matching != null) parked = null
        clear()
        val session = matching ?: Playback(app, video, speed, restart)
        playing = session
        app.repo.starting.value = true
        session.claim(speed)
        return session
    }

    fun preparing(session: Playback, active: Boolean) {
        if (playing === session) app.repo.starting.value = active
    }

    fun finished(session: Playback) {
        if (playing === session) {
            playing = null
            app.repo.starting.value = false
        }
    }
}
