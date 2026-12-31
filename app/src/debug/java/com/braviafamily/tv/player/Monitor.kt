@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
package com.braviafamily.tv.player

import android.util.Log
import androidx.media3.common.Player
import androidx.media3.common.text.CueGroup
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import com.braviafamily.tv.data.db.Entry
import com.braviafamily.tv.data.quark.fixtures
import okhttp3.Request
import okhttp3.Response

private const val TAG = "FamilyProbe"
@Volatile private var testing = false

// Synthetic fixture telemetry only. Never emit a URL, file ID, header value, name or subtitle.
internal fun reportTransfer(request: Request, response: Response) {
    if (!testing) return
    val stage = when {
        request.url.encodedPath.endsWith("/file/download") -> "download"
        request.url.encodedPath.endsWith("/file/v2/play") -> "hls"
        else -> "content"
    }
    val sent = request.header("Cookie").orEmpty().split(';').any { it.trim().startsWith("__puus=") }
    val refresh = response.headers("Set-Cookie").any { it.startsWith("__puus=", true) }
    Log.i(TAG, "$stage http=${response.code} session=$sent rotated=$refresh")
}

internal fun monitorPlayback(player: ExoPlayer, video: Entry): (String, Long) -> Unit {
    if (video.name !in fixtures) return { _, _ -> }
    testing = true
    player.addAnalyticsListener(object : AnalyticsListener {
        override fun onVideoDecoderInitialized(eventTime: AnalyticsListener.EventTime, decoderName: String,
                                               initializedTimestampMs: Long, initializationDurationMs: Long) {
            Log.i(TAG, "video-decoder=$decoderName")
        }
        override fun onAudioDecoderInitialized(eventTime: AnalyticsListener.EventTime, decoderName: String,
                                               initializedTimestampMs: Long, initializationDurationMs: Long) {
            Log.i(TAG, "audio-decoder=$decoderName")
        }
    })
    player.addListener(object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_READY) Log.i(TAG, "READY pos=${player.currentPosition}")
        }
        override fun onCues(cueGroup: CueGroup) {
            if (cueGroup.cues.isNotEmpty()) Log.i(TAG, "subtitle-visible count=${cueGroup.cues.size}")
        }
    })
    var last = -1L
    return { event, position ->
        if (event != "tick" || position / 2000 != last) {
            last = position / 2000
            val v = player.videoFormat
            val a = player.audioFormat
            val counters = player.videoDecoderCounters
            counters?.ensureUpdated()
            Log.i(TAG, "$event pos=$position playing=${player.isPlaying} " +
                "size=${v?.width}x${v?.height} video=${v?.sampleMimeType} audio=${a?.sampleMimeType} " +
                "frames=${counters?.renderedOutputBufferCount} dropped=${counters?.droppedBufferCount}")
        }
        if (event == "release") testing = false
    }
}
