package com.braviafamily.tv.player

import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.media3.common.*
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import com.braviafamily.tv.BraviaFamilyApp
import com.braviafamily.tv.data.db.Entry
import com.braviafamily.tv.data.db.OPERA
import com.braviafamily.tv.data.repository.Show
import com.braviafamily.tv.ui.*
import kotlinx.coroutines.delay

@OptIn(UnstableApi::class)
@Composable fun PlayerScreen(app: BraviaFamilyApp, show: Show, initial: Entry, back: () -> Unit) {
    var file by remember { mutableStateOf(initial) }
    key(file.fid) {
        val session = remember { Playback(app, file) }
        val next = show.episodes.getOrNull(show.episodes.indexOf(file) + 1)
        val focus = remember { FocusRequester() }
        var menu by remember { mutableStateOf("") }
        var elapsed by remember { mutableIntStateOf(0) }
        var countdown by remember { mutableIntStateOf(0) }
        var visible by remember { mutableStateOf(true) }
        val opera = file.kind == OPERA
        val accent = if (opera) Jade else Gold

        DisposableEffect(session) {
            session.start()
            onDispose { session.release() }
        }
        LifecycleResumeEffect(session) {
            visible = true
            session.visible(true)
            onPauseOrDispose { visible = false; session.visible(false) }
        }
        LaunchedEffect(menu) {
            if (menu.isEmpty()) focus.requestFocus()
        }
        LaunchedEffect(session) {
            while (true) {
                delay(250)
                session.tick()
                if (elapsed < 15) elapsed++
            }
        }
        LaunchedEffect(session.ended, visible) {
            if (session.ended && next != null && visible) {
                menu = ""
                for (second in 5 downTo 1) { countdown = second; delay(1000) }
                file = next
            } else countdown = 0
        }
        BackHandler {
            if (menu.isNotEmpty()) menu = ""
            else { session.save(); back() }
        }
        Box(Modifier.fillMaxSize().background(Color.Black).focusRequester(focus)
            .onPreviewKeyEvent { e ->
                val key = e.nativeKeyEvent
                if (menu.isNotEmpty() || key.action != KeyEvent.ACTION_DOWN) return@onPreviewKeyEvent false
                when (key.keyCode) {
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE ->
                        if (key.repeatCount == 0) session.toggle()
                    KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        val unit = seekStep(opera, session.duration)
                        val sign = if (key.keyCode == KeyEvent.KEYCODE_DPAD_LEFT) -1 else 1
                        if (key.repeatCount % 3 == 0) session.seek(sign * unit * (1 + key.repeatCount / 8).coerceAtMost(5))
                    }
                    KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_MENU -> menu = "操作"
                    else -> return@onPreviewKeyEvent false
                }
                elapsed = 0
                true
            }.focusable()) {
            AndroidView(factory = { context ->
                PlayerView(context).apply {
                    useController = false
                    isFocusable = false
                    keepScreenOn = true
                    player = session.player
                }
            }, modifier = Modifier.fillMaxSize(), onRelease = { it.player = null })
            if (session.status.isNotEmpty()) Label(session.status, size = 24, lines = 2, modifier = Modifier.align(Alignment.Center)
                .background(Night.copy(.9f)).padding(20.dp))
            if (elapsed < 14 || !session.playing || menu.isNotEmpty()) {
                Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Night.copy(.9f))
                    .padding(vertical = 20.dp, horizontal = 42.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Label(show.title + if (show.episodes.size > 1) " · " + episodeLabel(file) else "", size = 28,bold = true)
                    Progress(session.position.toFloat()/session.duration.coerceAtLeast(1),accent)
                    Label((if (session.playing) "▶  " else "Ⅱ  ") + clock(session.position) + " / " +
                        clock(session.duration) + "    " + session.quality, size = 24)
                    if (menu.isEmpty()) Label("确认 暂停 / 播放     左右 快进快退     上下 选集与设置", color = Soft)
                    else Drawer(menu, session, show, { menu = it }, { file = it; menu = "" })
                }
            }
            if (countdown > 0 && next != null) Label("即将播放下一集 " + episodeLabel(next) +
                " · " + countdown + " 秒 · 按返回取消", size = 24, modifier = Modifier.align(Alignment.TopCenter)
                .padding(top = 28.dp).background(Night.copy(.9f)).padding(16.dp))
        }
    }
}

@OptIn(UnstableApi::class)
@Composable private fun Drawer(menu: String, playback: Playback, show: Show,
                               navigate: (String) -> Unit, play: (Entry) -> Unit) {
    val player = playback.player
    val entries = mutableListOf<Pair<String, () -> Unit>>()
    fun action(name: String, run: () -> Unit) { entries.add(name to run) }
    when (menu) {
        "操作" -> {
            listOf("选集","清晰度","音轨","字幕").forEach { action(it) { navigate(it) } }
            if (playback.video.kind != OPERA) {
                action("跳过片头 90 秒") { playback.seek(90_000); navigate("") }
                val next = show.episodes.getOrNull(show.episodes.indexOf(playback.video) + 1)
                if (next != null) action("跳过片尾") { play(next) }
            }
        }
        "选集" -> show.episodes.forEach { file -> action(episodeLabel(file)) { play(file) } }
        "清晰度" -> mapOf("direct" to "原画直连", "auto" to "流畅云转码", "4k" to "4K",
            "2k" to "2K", "super" to "超清", "high" to "高清").forEach { (key, label) ->
            action(label) { playback.switch(key); navigate("") }
        }
        else -> {
            val type = if (menu == "字幕") C.TRACK_TYPE_TEXT else C.TRACK_TYPE_AUDIO
            action(if (type == C.TRACK_TYPE_TEXT) "关闭字幕" else "自动选择") {
                player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                    .clearOverridesOfType(type).setTrackTypeDisabled(type, type == C.TRACK_TYPE_TEXT).build()
                navigate("")
            }
            playback.tracks.groups.filter { it.type == type }.forEach { group ->
                for (i in 0 until group.length) {
                    val f = group.getTrackFormat(i)
                    if (group.isTrackSupported(i)) action((if (group.isTrackSelected(i)) "✓ " else "") +
                        (f.label ?: f.language ?: menu + " " + entries.size) + " " + f.codecs.orEmpty()) {
                        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                            .setTrackTypeDisabled(type,false)
                            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, i)).build()
                        navigate("")
                    }
                }
            }
        }
    }
    key(menu) {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp), contentPadding = PaddingValues(12.dp)) {
            itemsIndexed(entries) { i, pair -> Chip(pair.first, initial = i == 0, modifier = Modifier.widthIn(max = 360.dp), click = pair.second) }
        }
    }
}
