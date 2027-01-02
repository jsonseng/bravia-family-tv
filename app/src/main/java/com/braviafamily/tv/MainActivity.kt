package com.braviafamily.tv

import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.tv.material3.MaterialTheme
import com.braviafamily.tv.data.db.*
import com.braviafamily.tv.data.repository.Show
import com.braviafamily.tv.player.*
import com.braviafamily.tv.remote.ColorKeyHandler
import com.braviafamily.tv.ui.*
import kotlinx.coroutines.channels.Channel

private data class Page(
    val route: String, val kind: String = "", val showId: String = "",
    val source: QueueSource = QueueSource(), val playback: PlaybackStart? = null
)

class MainActivity : ComponentActivity() {
    private val requests = Channel<String>(Channel.UNLIMITED)
    private val colorKeys = ColorKeyHandler { target ->
        Log.i("FamilyShortcuts", "foreground -> $target")
        if (target == "tv") {
            (application as BraviaFamilyApp).hdmi.launch()
            true
        } else requests.trySend(target).isSuccess
    }

    private fun colorShortcut(event: KeyEvent): Boolean {
        val keys = (application as BraviaFamilyApp).settings.current.value.keys
        return colorKeys.handle(event.keyCode, event.action, event.repeatCount, keys)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean =
        colorShortcut(event) || super.onKeyDown(keyCode, event)

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean =
        colorShortcut(event) || super.onKeyUp(keyCode, event)

    override fun onPause() {
        colorKeys.clear()
        super.onPause()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val app = application as BraviaFamilyApp
        if (intent.hasCategory(Intent.CATEGORY_HOME)) app.homePressed = true
        app.hdmi.cancel()
        requests.trySend(route(intent))
    }

    private fun route(intent: Intent): String {
        if (intent.hasCategory(Intent.CATEGORY_HOME)) return "home"
        return intent.getStringExtra("route")?.takeIf { it == OPERA || it == CINEMA } ?: "home"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as BraviaFamilyApp
        setContent {
            MaterialTheme {
                androidx.compose.material3.MaterialTheme(colorScheme = darkColorScheme(primary = com.braviafamily.tv.ui.theme.TextPrimary)) {
                    WithPhotos { Family(app, route(intent), requests) }
                }
            }
        }
    }
}

@Composable private fun Family(app: BraviaFamilyApp, initial: String, requests: Channel<String>) {
    val config by app.settings.current.collectAsState()
    val snapshot by app.repo.snapshot.collectAsState()
    val (data, _, opera, cinema) = snapshot
    val latestOpera by rememberUpdatedState(remember(opera) { opera.filterNot { it.isUnwatched }.maxByOrNull { it.lastWatchedAt } })
    val stack = remember { mutableStateListOf(Page("home")).apply { if (initial != "home") add(Page(initial)) } }
    var homeFocus by remember { mutableIntStateOf(if (config.lastFocus) app.settings.lastCard else 0) }
    val page = stack.last()
    val holder = rememberSaveableStateHolder()
    fun back() {
        if (stack.size > 1) {
            holder.removeState(stack.removeAt(stack.lastIndex).route)
        }
    }
    fun start(file: Entry, restart: Boolean, source: QueueSource, fromDetail: Boolean = false) {
        val shows = app.repo.snapshot.value.channelShows(file.kind)
        val queue = PlaybackQueue.build(shows, file, source, fromDetail) ?: return
        val initialItem = queue.items[queue.indexOf(file.key)]
        stack.add(Page("player", playback = PlaybackStart(queue, initialItem, restart)))
    }
    fun play(file: Entry, restart: Boolean, source: QueueSource) = start(file, restart, source)
    fun open(show: Show, source: QueueSource) {
        stack.add(Page("detail", show.kind, show.id, source))
    }
    fun homePlay(show: Show, file: Entry) = start(file, show.smartResume.fromStart, QueueSource())
    LaunchedEffect(Unit) {
        for (target in requests) {
            val resume = latestOpera
            if (target == OPERA && stack.last().route == OPERA && resume != null) homePlay(resume, resume.resume)
            else {
                while (stack.size > 1) back()
                homeFocus = if (app.settings.current.value.lastFocus) app.settings.lastCard else 0
                if (target != "home") stack.add(Page(target))
            }
        }
    }
    BackHandler { back() }
    holder.SaveableStateProvider(page.route) {
        when (page.route) {
            "home" -> HomeScreen(app, data, opera, cinema, homeFocus, { open(it, QueueSource()) }, ::homePlay, { i ->
                homeFocus = i
                app.settings.lastCard = i
                if (i == 0) app.hdmi.launch() else stack.add(Page(if (i == 1) OPERA else CINEMA))
            }) { stack.add(Page("settings")) }
            OPERA -> OperaHubScreen(app, snapshot, ::open, ::play, ::back)
            CINEMA -> CinemaHubScreen(app, snapshot, ::open, ::play, ::back)
            "detail" -> {
                val show = snapshot.channelShows(page.kind).firstOrNull { it.id == page.showId }
                if (show == null) LaunchedEffect(page) { if (stack.last() === page) back() }
                else MediaDetailScreen(app, data, show) { file, restart ->
                    start(file, restart, page.source, fromDetail = true)
                }
            }
            "settings" -> HiddenSettingsScreen(app)
            "player" -> PlayerScreen(app, page.playback!!, snapshot, ::back)
        }
    }
}
