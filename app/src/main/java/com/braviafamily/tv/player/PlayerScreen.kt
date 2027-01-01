@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.braviafamily.tv.player

import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.focus.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.media3.common.*
import androidx.media3.ui.PlayerView
import com.braviafamily.tv.BraviaFamilyApp
import com.braviafamily.tv.data.db.Entry
import com.braviafamily.tv.data.db.OPERA
import com.braviafamily.tv.data.repository.Show
import com.braviafamily.tv.ui.*
import com.braviafamily.tv.ui.theme.*
import kotlinx.coroutines.delay
import kotlin.math.abs

private enum class Menu(val title: String, val icon: Symbol) {
    Controls("操作", Symbol.Grid), Episodes("选集", Symbol.Grid), Quality("清晰度", Symbol.Quality),
    Speed("倍速", Symbol.Speed), Audio("音轨", Symbol.Audio), Captions("字幕", Symbol.Captions)
}

@Composable fun PlayerScreen(app: BraviaFamilyApp, show: Show, initial: Entry, restart: Boolean, back: () -> Unit) {
    var file by remember { mutableStateOf(initial) }
    var fromStart by remember { mutableStateOf(restart) }
    val speed = remember { SessionSpeed() }
    key(file.fid) {
        val session = remember { app.fast.take(file, speed, fromStart) }
        val next = remember { show.episodes.getOrNull(show.episodes.indexOf(file) + 1) }
        val focus = remember { FocusRequester() }
        var menu by remember { mutableStateOf<Menu?>(null) }
        var control by remember { mutableStateOf(Menu.Episodes) }
        val wait = session.transcodingWait
        var interaction by remember { mutableIntStateOf(0) }
        var hud by remember { mutableStateOf(true) }
        var skip by remember { mutableLongStateOf(0) }
        var visible by remember { mutableStateOf(true) }
        var cancelled by remember { mutableStateOf(false) }
        val prompt = session.ended && next != null && visible && !cancelled && menu == null
        fun select(target: Entry) {
            menu = null
            fromStart = false
            if (target == file) {
                if (session.ended) session.toggle()
            } else file = target
        }
        DisposableEffect(session) {
            session.start()
            onDispose { session.release() }
        }
        LifecycleResumeEffect(session) {
            visible = true
            session.visible(true)
            onPauseOrDispose { visible = false; session.visible(false) }
        }
        LaunchedEffect(menu, prompt, session.failed, wait != null) {
            if (wait != null) menu = null
            else if (menu == null && !prompt && !session.failed) focus.requestFocus()
        }
        LaunchedEffect(session) {
            while (true) { delay(250); session.tick() }
        }
        LaunchedEffect(interaction, session.playing) {
            hud = true
            delay(1200)
            skip = 0
            delay(2300)
            hud = false
        }
        LaunchedEffect(session.ended) { if (!session.ended) cancelled = false }
        fun dismissMenu() {
            menu = if (menu == Menu.Controls || session.failed) null else Menu.Controls
            interaction++
        }
        BackHandler {
            if (menu != null && wait == null) dismissMenu()
            else { session.save(); back() }
        }
        Box(Modifier.fillMaxSize().background(CanvasBlack).focusRequester(focus)
            .onPreviewKeyEvent { e ->
                val key = e.nativeKeyEvent
                if (wait != null) return@onPreviewKeyEvent false
                // A focused child may otherwise consume Back just to move focus to its parent.
                if (key.keyCode == KeyEvent.KEYCODE_BACK && menu != null) {
                    if (key.action == KeyEvent.ACTION_UP) dismissMenu()
                    return@onPreviewKeyEvent true
                }
                if (menu != null || key.action != KeyEvent.ACTION_DOWN) return@onPreviewKeyEvent false
                if (session.failed && key.keyCode in listOf(KeyEvent.KEYCODE_DPAD_UP,
                        KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_MENU)) {
                    menu = Menu.Quality
                    return@onPreviewKeyEvent true
                }
                if (prompt || session.failed) return@onPreviewKeyEvent false
                when (key.keyCode) {
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE ->
                        if (key.repeatCount == 0) session.toggle()
                    KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        if (key.repeatCount % 3 == 0) {
                            val unit = seekStep(file.kind == OPERA, session.duration)
                            val direction = if (key.keyCode == KeyEvent.KEYCODE_DPAD_LEFT) -1 else 1
                            skip = session.seek(direction * unit * (1 + key.repeatCount / 8).coerceAtMost(5))
                        }
                    }
                    KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_MENU -> menu = Menu.Controls
                    else -> return@onPreviewKeyEvent false
                }
                interaction++
                true
            }.focusable(enabled = menu == null && !prompt && !session.failed && wait == null)) {
            Video(session)
            if (wait != null) TranscodingCard(wait, back)
            else if ((session.status.isNotEmpty() || session.firstFramePending) && menu == null) {
                PlaybackStatus(session) { menu = Menu.Quality }
            }
            AnimatedVisibility(session.notice.isNotEmpty(), Modifier.align(Alignment.TopCenter)
                .padding(top = 36.dp), enter = fadeIn(), exit = fadeOut()) {
                Label(session.notice, Modifier.glass().padding(horizontal = 20.dp, vertical = 11.dp),
                    type = Type.Body, size = 15, color = TextPrimary)
            }
            if (prompt && next != null) {
                UpNext(next, Modifier.align(Alignment.BottomEnd).padding(36.dp), { select(next) }) { cancelled = true }
            } else if (hud || !session.playing || menu != null) {
                Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(hudGradient)
                    .padding(start = 48.dp, end = 48.dp, top = if (skip == 0L) 78.dp else 40.dp, bottom = 25.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Label(show.title, Modifier.widthIn(max = 380.dp), Type.Page, size = 23, weight = FontWeight.Bold)
                        if (show.episodes.size > 1) Label(episodeLabel(file), Modifier.widthIn(max = 140.dp), Type.Meta)
                        if (wait != null) PlayerBadge("准备中")
                        else if (session.quality.isNotBlank()) {
                            if (session.premium) PlayerBadge(session.quality, CinemaGold, CinemaGold.copy(.20f))
                            else PlayerBadge(session.quality)
                        }
                        if (session.speed != 1f) PlayerBadge("${session.speed}x", Color(0xff70c0ff), Color(0xff0a84ff).copy(.24f))
                        if (session.tracks.isTypeSelected(C.TRACK_TYPE_TEXT)) Badge("字幕已开", icon = Symbol.Captions)
                    }
                    Timeline(session, skip)
                    if (wait != null) Spacer(Modifier.height(40.dp))
                    else menu?.let { current ->
                        Drawer(current, control, session, show, { target ->
                            if (target != null && target != Menu.Controls) control = target
                            menu = target
                            interaction++
                        }, ::select)
                    }
                }
            }
        }
    }
}

private val hudGradient = Brush.verticalGradient(0f to CanvasBlack.copy(0f), .46f to CanvasBlack.copy(.48f),
    1f to CanvasBlack.copy(.88f))

@Composable private fun PlayerBadge(text: String, ink: Color = TextPrimary, fill: Color = Color.White.copy(.14f)) {
    Label(text, Modifier.background(fill, CircleShape).topLight(11.dp, .6.dp, .22f)
        .padding(horizontal = 9.dp, vertical = 3.dp), Type.Badge, size = 11, color = ink, weight = FontWeight.Bold)
}

@Composable private fun Video(session: Playback) {
    AndroidView(factory = { context ->
        PlayerView(context).apply {
            useController = false
            isFocusable = false
            keepScreenOn = true
            player = session.player
            session.detachPreview()
        }
    }, modifier = Modifier.fillMaxSize(), onRelease = { it.player = null })
}

// Keep both reads of the ticking state inside the time display, away from the native view and menu.
@Composable private fun ColumnScope.Timeline(session: Playback, skip: Long) {
    val position = session.position
    val duration = session.duration
    val progress = (position.toFloat() / duration.coerceAtLeast(1)).coerceIn(0f, 1f)
    val height by animateDpAsState(if (skip == 0L) 6.dp else 10.dp, label = "scrubbing")
    if (skip != 0L) {
        Badge((if (skip > 0) "+" else "−") + (abs(skip) / 1000) + " 秒",
            icon = if (skip > 0) Symbol.Forward else Symbol.Rewind,
            modifier = Modifier.align(Alignment.CenterHorizontally).heightIn(min = 28.dp))
    }
    val diameter by animateDpAsState(if (skip == 0L) 12.dp else 14.dp, label = "playhead")
    Box(Modifier.fillMaxWidth().height(14.dp), contentAlignment = Alignment.Center) {
        Progress(progress, height = height)
        Canvas(Modifier.matchParentSize()) {
            val at = Offset(size.width * progress, center.y)
            val radius = diameter.toPx() / 2
            val halo = radius * 2.3f
            drawCircle(Brush.radialGradient(listOf(Color.White.copy(.42f), Color.Transparent),
                at, halo), halo, at)
            drawCircle(Color.White, radius, at)
        }
    }
    Box(Modifier.fillMaxWidth()) {
        Label(clock(position), Modifier.align(Alignment.CenterStart), size = 13)
        Row(Modifier.align(Alignment.Center), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            Glyph(if (session.playing) Symbol.Play else Symbol.Pause, 16.dp)
            Label(when {
                session.ended -> "已播完"
                session.playing -> "播放中"
                session.status.isNotEmpty() -> "等待播放"
                else -> "已暂停"
            }, type = Type.Meta, color = TextPrimary)
        }
        Label("−" + clock(duration - position) + "   /   " + clock(duration), Modifier.align(Alignment.CenterEnd), size = 13)
    }
}

@Composable private fun BoxScope.TranscodingCard(wait: TranscodingWait, back: () -> Unit) {
    Box(Modifier.matchParentSize().background(Brush.radialGradient(
        listOf(Color(0xff263958), Color(0xff0d1423), Color(0xff070a12)))))
    Column(Modifier.align(Alignment.Center).offset(y = (-32).dp).width(440.dp)
        .softShadow(24.dp, 30.dp).background(Color(0xff141720).copy(.84f), RoundedCornerShape(24.dp))
        .topLight(24.dp, .75.dp, .22f).padding(horizontal = 28.dp, vertical = 26.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        val spin = rememberInfiniteTransition(label = "transcoding")
        val angle by spin.animateFloat(0f, 360f, infiniteRepeatable(tween(950, easing = LinearEasing)),
            label = "rotation")
        Canvas(Modifier.size(40.dp).padding(1.5.dp)) {
            val stroke = Stroke(3.dp.toPx(), cap = StrokeCap.Round)
            drawCircle(Color.White.copy(.18f), style = stroke)
            drawArc(TextPrimary, angle, 90f, false, style = stroke)
        }
        Spacer(Modifier.height(14.dp))
        Label("云端正在准备高画质", size = 18, weight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        Label("新入库影片正在转码就绪，将自动开始播放（第 ${wait.attempt} 次重试）",
            type = Type.Meta, color = TextPrimary.copy(.68f), fontSp = 12.5f, lines = 2)
        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PlayerPill(Option("立即重试", null, false, wait::retry), initial = true, segment = false)
            PlayerPill(Option("返回", null, false, back), initial = false, segment = false)
        }
    }
}

@Composable private fun BoxScope.PlaybackStatus(session: Playback, quality: () -> Unit) {
    if (!session.failed) {
        var visible by remember { mutableStateOf(false) }
        LaunchedEffect(session) { delayedAction(StartPolicy.spinnerMs) { visible = true } }
        AnimatedVisibility(visible, Modifier.align(Alignment.Center), enter = fadeIn(tween(140))) {
            Box(Modifier.size(74.dp).glass(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(Modifier.size(34.dp), color = TextPrimary, strokeWidth = 3.dp)
            }
        }
    } else {
        Column(Modifier.align(Alignment.Center).glass(RoundedCornerShape(22.dp)).padding(25.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(17.dp)) {
            Label(session.status, type = Type.Section)
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Pill("重试播放", icon = Symbol.Refresh, initial = true) { session.toggle() }
                Pill("切换画质", icon = Symbol.Quality, click = quality)
            }
        }
    }
}

@Composable private fun UpNext(next: Entry, modifier: Modifier, play: () -> Unit, cancel: () -> Unit) {
    var seconds by remember { mutableIntStateOf(5) }
    LaunchedEffect(next) {
        for (n in 5 downTo 1) { seconds = n; delay(1000) }
        play()
    }
    Column(modifier.width(310.dp).glass(RoundedCornerShape(20.dp), CanvasDeep.copy(.82f)).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Label("下一集 · $seconds 秒后自动播放", type = Type.Section)
        Label(episodeLabel(next), type = Type.Meta)
        Progress(seconds / 5f)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Pill("立即播放", icon = Symbol.Play, initial = true, click = play)
            Pill("取消", click = cancel)
        }
    }
}

private data class Option(val name: String, val icon: Symbol?, val selected: Boolean, val run: () -> Unit)

@Composable private fun PlayerPill(item: Option, initial: Boolean, segment: Boolean = true) {
    Control(item.run, Modifier.widthIn(max = 340.dp), initial, item.selected, segment = segment) { ink, active ->
        Row(Modifier.padding(horizontal = if (segment) 13.dp else 16.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            val icon = if (item.selected) Symbol.Check else item.icon
            if (icon != null) Glyph(icon, 16.dp, tint = ink)
            Label(item.name, size = 13, color = if (!active && segment && !item.selected) TextPrimary.copy(.84f) else ink,
                weight = if (active) FontWeight.Bold else FontWeight.Medium)
        }
    }
}

@Composable private fun Drawer(
    menu: Menu, control: Menu, playback: Playback, show: Show, navigate: (Menu?) -> Unit, play: (Entry) -> Unit
) {
    val player = playback.player
    val entries = mutableListOf<Option>()
    fun action(name: String, icon: Symbol? = null, selected: Boolean = false, run: () -> Unit) {
        entries.add(Option(name, icon, selected, run))
    }
    when (menu) {
        Menu.Controls -> {
            Menu.entries.drop(1).forEach {
                val title = if (it == Menu.Speed && playback.speed != 1f) "${playback.speed}x 倍速" else it.title
                action(title, it.icon) { navigate(it) }
            }
            if (playback.video.kind != OPERA) {
                action("跳过片头", Symbol.Forward) { playback.seek(90_000); navigate(null) }
                val next = show.episodes.getOrNull(show.episodes.indexOf(playback.video) + 1)
                if (next != null) action("跳过片尾", Symbol.Forward) { play(next) }
            }
        }
        Menu.Episodes -> show.episodes.forEach { file ->
            action(episodeLabel(file), selected = playback.video == file) { play(file) }
        }
        Menu.Speed -> playbackSpeeds.forEach { speed ->
            action(if (speed == 1f) "1.0x 正常" else "${speed}x", selected = playback.speed == speed) {
                playback.setSpeed(speed)
                navigate(Menu.Controls)
            }
        }
        Menu.Quality -> qualityNames.filterKeys { it == "direct" || it == "auto" || it in playback.cloudQualities }
            .forEach { (mode, label) ->
            action(label, selected = playback.mode == mode) { playback.switch(mode); navigate(null) }
        }
        else -> {
            val type = if (menu == Menu.Captions) C.TRACK_TYPE_TEXT else C.TRACK_TYPE_AUDIO
            action(if (type == C.TRACK_TYPE_TEXT) "关闭字幕" else "自动选择",
                selected = !playback.tracks.isTypeSelected(type)) {
                player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                    .clearOverridesOfType(type).setTrackTypeDisabled(type, type == C.TRACK_TYPE_TEXT).build()
                navigate(null)
            }
            playback.tracks.groups.filter { it.type == type }.forEach { group ->
                for (i in 0 until group.length) {
                    val f = group.getTrackFormat(i)
                    if (group.isTrackSupported(i)) action((f.label ?: f.language ?: menu.title + " " + entries.size) +
                        " " + f.codecs.orEmpty(), selected = group.isTrackSelected(i)) {
                        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                            .setTrackTypeDisabled(type,false)
                            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, i)).build()
                        navigate(null)
                    }
                }
            }
        }
    }
    key(menu) {
        val selected = if (menu == Menu.Controls) control.ordinal - 1
            else entries.indexOfFirst { it.selected }.coerceAtLeast(0)
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            val bar = Modifier.softShadow(20.dp, 18.dp).background(Color(0xff14171e).copy(.84f), CircleShape)
                .topLight(20.dp, .75.dp, .22f)
            if (menu == Menu.Controls || menu == Menu.Speed || menu == Menu.Quality) {
                Row(bar.padding(5.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    entries.forEachIndexed { i, item -> PlayerPill(item, i == selected) }
                }
            } else {
                LazyRow(bar, rememberLazyListState(selected), horizontalArrangement = Arrangement.spacedBy(4.dp),
                    contentPadding = PaddingValues(5.dp)) {
                    itemsIndexed(entries) { i, item -> PlayerPill(item, i == selected) }
                }
            }
        }
    }
}
