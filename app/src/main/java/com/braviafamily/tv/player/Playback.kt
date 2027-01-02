package com.braviafamily.tv.player

import android.net.Uri
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.compose.runtime.*
import androidx.media3.common.*
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import com.braviafamily.tv.data.quark.DriveStatus
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import com.braviafamily.tv.BraviaFamilyApp
import com.braviafamily.tv.data.db.Entry
import com.braviafamily.tv.data.db.Watch
import com.braviafamily.tv.data.quark.Stream
import com.braviafamily.tv.data.quark.TranscodingPending
import com.braviafamily.tv.data.repository.subtitle
import kotlinx.coroutines.*

fun initialQuality(name: String) = if (name.substringAfterLast('.').lowercase() in
    listOf("rmvb","rm","flv","wmv","dat","vob")) "auto" else "direct"

// A single press on a short clip should leave time to watch after the seek.
fun seekStep(opera: Boolean, duration: Long): Long {
    val standard = if (opera) 30_000L else 15_000L
    return if (duration in 1..45_000L) minOf(standard, duration / 3) else standard
}

fun seekTarget(position: Long, duration: Long, delta: Long): Long {
    val limit = when {
        duration <= 0 -> Long.MAX_VALUE
        delta > 0 && duration <= 45_000L -> (duration - 2_000L).coerceAtLeast(position)
        else -> duration
    }
    return (position + delta).coerceIn(0L, limit)
}

internal val qualityNames = linkedMapOf("direct" to "原画直连", "auto" to "流畅云转码",
    "4k" to "4K", "2k" to "2K", "super" to "超清", "high" to "高清", "normal" to "标清", "low" to "流畅")

internal data class QualityState(
    val mode: String, val ready: Boolean = false, val width: Int = 0, val height: Int = 0
) {
    private val resolution get() = when {
        height >= 2000 || width >= 3600 -> "2160p"
        height >= 1300 || width >= 2400 -> "1440p"
        height >= 1000 || width >= 1800 -> "1080p"
        height >= 680 || width >= 1200 -> "720p"
        height > 0 -> "${height}p"
        else -> ""
    }
    val premium get() = mode == "4k" || mode == "2k" || resolution in listOf("2160p", "1440p")
    val badge: String get() {
        if (!ready) return ""
        val label = when (mode) {
            "direct" -> if (resolution.isEmpty()) "原画直连" else "原画"
            "4k", "2k" -> "云端 " + qualityNames.getValue(mode)
            "auto" -> "云端"
            else -> "云端" + qualityNames.getValue(mode)
        }
        return if (resolution.isEmpty()) label else "$label · $resolution"
    }
}

internal val playbackSpeeds = listOf(.5f, .75f, 1f, 1.25f, 1.5f, 2f)

// Owned by the player screen, above its per-episode composition.
internal class SessionSpeed {
    var value by mutableFloatStateOf(1f)
        private set

    fun select(speed: Float, apply: (Float) -> Unit) {
        require(speed in playbackSpeeds)
        value = speed
        attach(apply)
    }

    fun attach(apply: (Float) -> Unit) = apply(value)
}

internal class TranscodingWait(val attempt: Int, val maxAttempts: Int) {
    private val immediate = CompletableDeferred<Unit>()
    val intervalMs = 3_000L
    fun retry() { immediate.complete(Unit) }
    suspend fun pause() { withTimeoutOrNull(intervalMs) { immediate.await() } }
}

internal suspend fun awaitCloud(
    onWait: (TranscodingWait) -> Unit,
    pause: suspend (TranscodingWait) -> Unit = { it.pause() },
    request: suspend () -> List<Stream>
): List<Stream> {
    val maxAttempts = 8
    var retries = 0
    while (true) {
        currentCoroutineContext().ensureActive()
        try {
            return request()
        } catch (pending: TranscodingPending) {
            if (retries == maxAttempts) throw pending
            val wait = TranscodingWait(++retries, maxAttempts)
            onWait(wait)
            pause(wait)
        }
    }
}

data class Attempt(
    val quality: String, val position: Long, val play: Boolean, val retries: Int = 0,
    val candidates: List<Stream> = emptyList()
) {
    // Reacquire an expired link twice. Each cloud alternative is tried at most once per batch.
    fun recover(status: Int? = null): Attempt? = when {
        status in listOf(401, 403, 410) && retries < 2 -> copy(retries = retries + 1, candidates = emptyList())
        quality == "direct" -> Attempt("auto", position, play)
        candidates.size > 1 && (quality == "auto" || candidates[0].quality == candidates[1].quality) ->
            copy(candidates = candidates.drop(1))
        else -> null
    }
}

fun resumePosition(previous: Watch?, restart: Boolean) =
    previous?.takeUnless { it.ended || restart }?.position ?: 0L

fun subtitles(video: Entry, files: List<Entry>) = files.filter {
    val prefix = video.name.substringBeforeLast('.')
    val base = it.name.substringBeforeLast('.')
    it.kind == video.kind && it.parent == video.parent && it.subtitle && base.startsWith(prefix, true) &&
        (base.length == prefix.length || base[prefix.length] in " ._-([（【")
}

@OptIn(UnstableApi::class)
internal class Playback(
    private val app: BraviaFamilyApp, val video: Entry, private var sessionSpeed: SessionSpeed,
    restart: Boolean = false, private var warm: Boolean = false
) : Player.Listener {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val previous = app.repo.catalog.value.watches[video.fid]
    private val fast = app.fast
    val version = video.version(fast.store.account)
    val initialPosition = resumePosition(previous, restart)
    private val budget = WarmBudget(warm)
    private val clicked = CompletableDeferred<Unit>()
    private var counter = PlaybackCounter()
    private var soughtToEnd = false
    private var started = false
    private var released = false
    private var invalidAccount = false
    private var verifying: Job? = null
    private var notification: Job? = null
    var notice by mutableStateOf("")
        private set
    private val initial = if (fast.originals.skip(version, false)) "auto" else initialQuality(video.name)
    private var attempt = Attempt(initial, initialPosition, true)
    private var loading: Job? = null
    private var loaded = false
    val player = ExoPlayer.Builder(app)
        .setMediaSourceFactory(DefaultMediaSourceFactory(fast.store.factory(app.api.http, budget)))
        .setLoadControl(DefaultLoadControl.Builder()
            .setBufferDurationsMs(StartPolicy.minMs, StartPolicy.maxMs, StartPolicy.startMs, StartPolicy.rebufferMs)
            .setTargetBufferBytes(StartPolicy.heapBytes)
            .build())
        .apply {
            // This BRAVIA switches SF to 50 Hz while the renderer still schedules on a 60 Hz grid.
            if (android.os.Build.MANUFACTURER.equals("Sony", true) && android.os.Build.MODEL == "BRAVIA 4K VH22") {
                setVideoChangeFrameRateStrategy(C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF)
            }
        }
        .setAudioAttributes(AudioAttributes.DEFAULT, true)
        .build()
    private val report: ((String, Long) -> Unit)? = monitorPlayback(player, video)
    var position by mutableLongStateOf(attempt.position)
    var duration by mutableLongStateOf(previous?.duration ?: video.duration)
    var ended by mutableStateOf(false)
    var playing by mutableStateOf(false)
    var firstFramePending by mutableStateOf(true)
        private set
    var status by mutableStateOf("")
    var failed by mutableStateOf(false)
        private set
    private var display by mutableStateOf(QualityState(attempt.quality))
    val quality get() = display.badge
    val premium get() = display.premium
    val videoWidth get() = display.width
    val videoHeight get() = display.height
    val speed get() = sessionSpeed.value
    val canSwitch get() = !invalidAccount && !released && version.account == fast.store.account
    fun setSpeed(speed: Float) = sessionSpeed.select(speed, player::setPlaybackSpeed)
    var transcodingWait by mutableStateOf<TranscodingWait?>(null)
        private set
    var cloudQualities by mutableStateOf<Set<String>>(emptySet())
        private set
    val mode get() = display.mode
    var tracks by mutableStateOf(Tracks.EMPTY)
    private var foreground = !warm
    private var wanted = true

    // Media3 can report READY on its internal placeholder before a long GOP has been decoded.
    // Give a paused preview one real buffer to render into. No playback clock or sound runs.
    private var previewTexture: android.graphics.SurfaceTexture? = null
    private var previewSurface: android.view.Surface? = null
    private var previewReady = false
    private var awaitingPicture = false
    private var handoffTimeout: Job? = null

    private fun prepareSurface() {
        if (!warm || previewSurface != null) return
        runCatching {
            val texture = android.graphics.SurfaceTexture(false)
            previewTexture = texture
            val surface = android.view.Surface(texture)
            previewSurface = surface
            player.setVideoSurface(surface)
        }.onFailure { detachPreview() }
    }

    // take() can release this session before Compose disposes its AndroidView.
    private var attachedView: PlayerView? = null
    fun bindView(view: PlayerView?) {
        if (attachedView === view) return
        attachedView?.player = null
        attachedView = view
        if (view != null) {
            view.player = player
            detachPreview()
        }
    }

    private fun detachPreview() {
        previewSurface?.release()
        previewSurface = null
        previewTexture?.release()
        previewTexture = null
    }

    private fun resumeAfterHandoff() {
        if (!awaitingPicture) return
        awaitingPicture = false
        handoffTimeout?.cancel()
        if (loaded && !released) player.playWhenReady = foreground && wanted
    }

    fun claim(speed: SessionSpeed) {
        awaitingPicture = StartPolicy.waitForPicture(warm, loaded, previewReady)
        if (awaitingPicture) {
            // Some audio-only or device-specific renderers need the clock to produce output.
            handoffTimeout = scope.launch { delay(StartPolicy.handoffMs); resumeAfterHandoff() }
        }
        warm = false
        sessionSpeed = speed
        budget.claim()
        clicked.complete(Unit)
        if (started) sessionSpeed.attach(player::setPlaybackSpeed)
    }

    fun start() {
        if (started) return
        started = true
        report?.invoke("start", position)
        player.addListener(this)
        prepare(attempt)
        scope.launch {
            while (isActive) {
                delay(10_000)
                if (player.isPlaying) save()
            }
        }
    }

    private suspend fun resolve(next: Attempt): List<Stream> {
        if (next.candidates.isNotEmpty()) return next.candidates
        val key = version to next.quality
        if (next.quality == "direct") {
            // Apply policy on the owning player's context, never from a cancelled shared load.
            return try {
                fast.links.get(key) { listOf(app.api.original(video.fid)) }
                    .also { fast.originals.success(version) }
            } catch (error: DriveStatus) {
                currentCoroutineContext().ensureActive()
                fast.originals.refused(version, error)
                throw error
            }
        }
        return awaitCloud(onWait = { transcodingWait = it }, pause = {
            fast.preparing(this, false)
            clicked.await()
            it.pause()
        }) {
            fast.links.get(key) { app.api.cloud(video.fid, next.quality) }
        }.also { cloud ->
            transcodingWait = null
            cloudQualities = cloud.mapTo(mutableSetOf()) { it.quality }
        }
    }

    private suspend fun externalSubtitles() = optionalSubtitles {
        val files = app.repo.subtitles.value[video.kind to video.parent].orEmpty()
        subtitles(video, files).mapNotNull { file ->
            currentCoroutineContext().ensureActive()
            val stream = try { app.api.original(file.fid) }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { return@mapNotNull null }
            val mime = when (file.name.substringAfterLast('.').lowercase()) {
                "srt" -> MimeTypes.APPLICATION_SUBRIP
                "ass" -> MimeTypes.TEXT_SSA
                else -> MimeTypes.TEXT_VTT
            }
            MediaItem.SubtitleConfiguration.Builder(Uri.parse(stream.url))
                .setMimeType(mime).setLabel(file.name).setSelectionFlags(C.SELECTION_FLAG_DEFAULT).build()
        }
    }

    private fun prepare(next: Attempt) {
        firstFramePending = true
        previewReady = false
        handoffTimeout?.cancel()
        awaitingPicture = false
        fast.preparing(this, true)
        loading?.cancel()
        transcodingWait = null
        attempt = next
        display = QualityState(next.quality)
        tracks = Tracks.EMPTY
        failed = false
        position = next.position
        wanted = next.play
        loaded = false
        ended = false
        status = "正在准备播放…"
        player.stop()
        player.clearMediaItems()
        loading = scope.launch {
            try {
                val captions = async(Dispatchers.IO) { externalSubtitles() }
                val candidates = resolve(next)
                ensureActive()
                attempt = next.copy(candidates = candidates)
                val stream = candidates.first()
                if (stream.isHls) clicked.await()
                budget.indexBytes = stream.indexBytes
                val external = captions.await()
                val item = withContext(Dispatchers.Default) {
                    MediaItem.Builder().setUri(stream.url).setSubtitleConfigurations(external)
                        .setCustomCacheKey(version.key(stream))
                        .apply { if (stream.isHls) setMimeType(MimeTypes.APPLICATION_M3U8) }
                        .build()
                }
                ensureActive()
                if (version.account != fast.store.account) return@launch
                display = QualityState(stream.quality)
                prepareSurface()
                player.setMediaItem(item, position)
                sessionSpeed.attach(player::setPlaybackSpeed)
                player.playWhenReady = foreground && wanted
                loaded = true
                player.prepare()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: TranscodingPending) {
                ensureActive()
                transcodingWait = null
                fast.preparing(this@Playback, false)
                failed = true
                status = "云端仍在准备高画质，请稍后重试"
            } catch (_: Exception) {
                report?.invoke("prepare-failed", position)
                ensureActive()
                transcodingWait = null
                recover(null, "暂时无法播放，请重试或切换画质")
            }
        }
    }

    override fun onRenderedFirstFrame() {
        if (previewSurface != null) {
            previewReady = true
            return
        }
        firstFramePending = false
        resumeAfterHandoff()
        fast.preparing(this, false)
    }

    override fun onPlayerError(error: PlaybackException) {
        val statusCode = generateSequence<Throwable>(error) { it.cause }
            .filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()?.responseCode
        if (statusCode in listOf(401, 403, 410)) fast.links.invalidate(version to attempt.quality)
        report?.invoke("error-" + error.errorCode, position)
        recover(statusCode, "播放中断，请重试或切换画质")
    }

    private fun recover(statusCode: Int?, message: String) {
        tick()
        val next = attempt.copy(position = position, play = wanted).recover(statusCode)
        if (next != null) prepare(next) else {
            fast.preparing(this, false)
            loaded = false
            display = QualityState(mode)
            failed = true
            status = message
            player.stop()
        }
    }

    override fun onVideoSizeChanged(videoSize: VideoSize) {
        if (loaded && videoSize.width > 0 && videoSize.height > 0) {
            display = display.copy(width = videoSize.width, height = videoSize.height)
        }
    }

    override fun onTracksChanged(tracks: Tracks) {
        this.tracks = tracks
        if (!loaded) return
        if (videoWidth == 0 || videoHeight == 0) {
            tracks.groups.firstOrNull { it.type == C.TRACK_TYPE_VIDEO && it.isSelected }?.let { group ->
                val selected = (0 until group.length).singleOrNull { group.isTrackSelected(it) }
                val format = selected?.let { group.getTrackFormat(it) }
                if (format != null && format.width > 0 && format.height > 0) {
                    display = display.copy(width = format.width, height = format.height)
                }
            }
        }
        val unsupported = listOf(C.TRACK_TYPE_AUDIO, C.TRACK_TYPE_VIDEO).any { type ->
            val groups = tracks.groups.filter { it.type == type }
            groups.isNotEmpty() && groups.none { it.isSupported }
        }
        if (unsupported) {
            val current = attempt
            scope.launch {
                yield()
                if (loaded && current === attempt) recover(null, "当前音视频格式不支持，请切换画质")
            }
        }
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        playing = isPlaying
        if (isPlaying) tick() else save()
    }

    override fun onPlaybackStateChanged(state: Int) {
        if (!loaded) return
        when (state) {
            Player.STATE_IDLE -> Unit
            Player.STATE_BUFFERING -> status = "正在缓冲…"
            Player.STATE_READY -> { display = display.copy(ready = true); status = ""; tick() }
            Player.STATE_ENDED -> {
                status = ""
                firstFramePending = false
                ended = true
                record(save = true, naturalEnd = !soughtToEnd)
            }
        }
    }

    fun tick() = record(save = false)
    fun save() = record(save = true)

    private fun record(save: Boolean, naturalEnd: Boolean = false) {
        if (released || invalidAccount) return
        if (loaded) {
            position = player.currentPosition.coerceAtLeast(0)
            if (player.duration > 0) duration = player.duration
            report?.invoke("tick", position)
        }
        if (warm) return
        val watch = Watch(video.fid, position, duration, ended = ended)
        counter.update(SystemClock.elapsedRealtime(), loaded && player.isPlaying, watch, save, naturalEnd)?.let(app::save)
    }

    private fun notifyViewer(message: String) {
        notification?.cancel()
        notice = message
        notification = scope.launch { delay(3_000); notice = "" }
    }

    fun switch(mode: String) {
        if (invalidAccount) return
        verifying?.cancel()
        if (mode != "direct") {
            tick()
            prepare(Attempt(mode, position, wanted))
            return
        }
        // Verify before touching the current media item, even with an active refusal.
        verifying = scope.launch {
            fast.links.invalidate(version to "direct")
            try {
                val stream = app.api.original(video.fid)
                ensureActive()
                fast.originals.success(version)
                tick()
                prepare(Attempt("direct", position, wanted, candidates = listOf(stream)))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is DriveStatus && fast.originals.refused(version, e)) {
                    notifyViewer("该片源受网盘大文件限制，已保持当前画质")
                } else notifyViewer("原画暂不可用，已保持当前画质")
            }
        }
    }

    fun accountLost() {
        invalidAccount = true
        ended = false
        loading?.cancel()
        verifying?.cancel()
        budget.cancel()
        loaded = false
        player.stop()
        player.clearMediaItems()
        failed = true
        status = "账号已更换，请返回片库重新播放"
        fast.preparing(this, false)
    }

    fun toggle() {
        if (invalidAccount) return
        if (player.playerError != null || !loaded && loading?.isActive != true) {
            prepare(Attempt(attempt.quality, position, true))
            return
        }
        if (ended) {
            counter = PlaybackCounter()
            seek(-position)
            wanted = true
        } else wanted = !wanted
        if (loaded) player.playWhenReady = wanted && foreground && !awaitingPicture
        if (!wanted) save()
    }

    fun seek(delta: Long): Long {
        ended = false
        val before = position
        position = seekTarget(position, duration, delta)
        soughtToEnd = duration > 0 && position >= duration
        report?.invoke("seek", position)
        if (loaded) player.seekTo(position)
        return position - before
    }

    fun visible(value: Boolean) {
        if (released) return
        foreground = value
        if (loaded) player.playWhenReady = value && wanted && !awaitingPicture
        if (!value) save()
    }

    fun release() {
        if (released) return
        save()
        released = true
        budget.cancel()
        fast.finished(this)
        scope.cancel()
        report?.invoke("release", position)
        player.removeListener(this)
        bindView(null)
        player.stop()
        player.release()
        detachPreview()
    }
}
