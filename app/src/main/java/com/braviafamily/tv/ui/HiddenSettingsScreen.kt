package com.braviafamily.tv.ui

import android.content.*
import android.provider.Settings
import android.view.KeyEvent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.foundation.shape.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.braviafamily.tv.BraviaFamilyApp
import com.braviafamily.tv.data.quark.QrStatus
import com.braviafamily.tv.data.quark.QuarkQrSessionManager
import com.braviafamily.tv.webserver.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.delay

// The settings screen opens while OK is still held on Home. Ignore its tail
// so the newly focused refresh button doesn't receive a stray click.
internal class OpeningPress {
    private var pending = true
    fun consume(code: Int, action: Int, repeat: Int): Boolean {
        if (!pending || (code != KeyEvent.KEYCODE_DPAD_CENTER && code != KeyEvent.KEYCODE_ENTER &&
                code != KeyEvent.KEYCODE_NUMPAD_ENTER)) return false
        if (action == KeyEvent.ACTION_DOWN && repeat == 0) {
            pending = false
            return false
        }
        if (action == KeyEvent.ACTION_UP) pending = false
        return true
    }
}

@Composable fun HiddenSettingsScreen(app: BraviaFamilyApp) {
    val openingPress = remember { OpeningPress() }
    var ip by remember { mutableStateOf(app.ip()) }
    var diagnostics by remember { mutableStateOf(app.diagnostics()) }
    var overlay by remember { mutableStateOf("") }
    val config by app.settings.current.collectAsState()
    val account by app.api.account.collectAsState()
    val scope = rememberCoroutineScope()
    var session by remember { mutableStateOf<QuarkQrSessionManager?>(null) }
    val idle = remember { MutableStateFlow(QrStatus()) }
    val login by (session?.status ?: idle).collectAsState()
    var server by remember { mutableStateOf<LanConsoleServer?>(null) }
    LaunchedEffect(Unit) {
        while (true) { ip = app.ip(); diagnostics = app.diagnostics(); delay(3000) }
    }
    LifecycleResumeEffect(ip) {
        val qr = QuarkQrSessionManager(scope, app.api, ::qrData)
        session = qr
        val active = ip?.let { runCatching { LanConsoleServer(app, it, qr).apply { start(6000, true) } }.getOrNull() }
        server = active
        onPauseOrDispose {
            qr.close()
            session = null
            server = null
            active?.stop()
        }
    }

    fun launch(intent: Intent) {
        runCatching { app.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { Toast.makeText(app, "系统未提供此入口", Toast.LENGTH_LONG).show() }
    }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Scene(Art.Live, shade = Color(0xe0080c14))
        if (overlay.isNotEmpty()) BackHandler { overlay = "" }
        when (overlay) {
            "info" -> DiagnosticsScreen(diagnostics) { overlay = "" }
            "apps" -> {
                val apps = remember {
                    val pm = app.packageManager
                    listOf(Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER).flatMap { category ->
                        pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(category), 0)
                    }.distinctBy { it.activityInfo.packageName }.sortedBy { it.loadLabel(pm).toString() }
                }
                LazyColumn(Modifier.width(500.dp).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(11.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, contentPadding = PaddingValues(vertical = 42.dp)) {
                    item { Chip("返回设置", initial = true) { overlay = "" } }
                    items(apps) { info ->
                        SettingsRow(info.loadLabel(app.packageManager).toString()) {
                            launch(Intent.makeMainActivity(ComponentName(info.activityInfo.packageName, info.activityInfo.name)))
                        }
                    }
                }
            }
            else -> Row(Modifier.fillMaxWidth().onPreviewKeyEvent {
                val event = it.nativeKeyEvent
                openingPress.consume(event.keyCode, event.action, event.repeatCount)
            }.padding(horizontal = 56.dp), horizontalArrangement = Arrangement.spacedBy(38.dp),
                verticalAlignment = Alignment.CenterVertically) {
                LoginPanel(login, server, account?.name, Modifier.weight(1f))
                Column(Modifier.width(420.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    val scanning = login.state in listOf("starting", "waiting", "scanned", "exchanging")
                    SettingsRow(when {
                        scanning -> "取消扫码，返回管理台"
                        account != null -> "扫码切换夸克账号"
                        else -> "扫码登录夸克"
                    }, initial = true) {
                        session?.let { if (scanning) it.cancel() else it.start() }
                    }
                    SettingsRow("立即刷新全部片单") { app.repo.sync() }
                    SettingsRow("开机进入 HDMI " + config.port, if (config.boot) "已开启" else "关") {
                        app.settings.update(config.copy(boot = !config.boot))
                    }
                    SettingsRow("遥控器快捷键", diagnostics["彩键服务"].toString()) {
                        launch(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    }
                    SettingsRow("打开索尼原生系统设置") { launch(Intent(Settings.ACTION_SETTINGS)) }
                    SettingsRow("打开全部已安装应用") { overlay = "apps" }
                    SettingsRow("本机诊断信息") { overlay = "info" }
                    Label("片单  ·  " + diagnostics["片单"], Modifier.padding(start = 12.dp, top = 5.dp),
                        size = 15, color = Soft)
                }
            }
        }
    }
}

@Composable private fun LoginPanel(login: QrStatus, server: LanConsoleServer?, nickname: String?, modifier: Modifier) {
    val scanning = login.state in listOf("starting", "waiting", "scanned", "exchanging")
    val code = if (scanning) login.address else server?.pairingUrl.orEmpty()
    val failed = login.state in listOf("error", "cancelled", "expired")
    Column(modifier.height(454.dp).glass(RoundedCornerShape(24.dp), White.copy(.08f))
        .padding(horizontal = 16.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically)) {
        Label(if (scanning) "夸克扫码登录" else "手机管理台", size = 27, bold = true)
        if (code.isNotBlank()) {
            val bitmap = remember(code) { qrBitmap(code).asImageBitmap() }
            Image(bitmap, if (scanning) "夸克登录二维码" else "管理台配对二维码",
                Modifier.size(220.dp).clip(RoundedCornerShape(16.dp)).background(White).padding(7.dp),
                filterQuality = FilterQuality.None)
        }
        if (scanning) {
            Label(login.message, size = 17, lines = 2, color = Jade)
            Label("请保持此页开启，电视会自动完成登录", size = 15, color = Soft)
        } else {
            if (server != null) Label(server.url, size = 17, font = FontFamily.Monospace)
            else Label("请检查家庭网络及端口 8765", size = 17, color = Gold)
            when {
                failed -> Label(login.message + if (login.code.isBlank()) "" else "（" + login.code + "）",
                    size = 16, color = Gold, lines = 2)
                login.state == "success" -> Label("登录成功！请扫码管理网盘目录", size = 17, color = Jade)
                server != null -> Badge("扫码管理 · 离开设置即关闭", dot = Jade, size = 15,
                    background = Jade.copy(.09f), color = Jade)
            }
        }
        Badge(nickname?.let { "已登录 · " + it } ?: "夸克未登录", size = 14, background = White.copy(.08f),
            color = if (nickname == null) Soft else Jade)
    }
}

@Composable private fun SettingsRow(title: String, status: String = "", initial: Boolean = false, click: () -> Unit) {
    GlassControl(click, Modifier.width(420.dp).height(56.dp), initial = initial, row = true) { ink ->
        Row(Modifier.fillMaxWidth().padding(horizontal = 19.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Label(title, Modifier.weight(1f), size = 20, color = ink)
            if (status.isNotEmpty()) {
                Label(status, Modifier.background(ink.copy(.12f), CircleShape).padding(horizontal = 12.dp, vertical = 4.dp),
                    size = 15, color = ink)
            } else Label("›", size = 27, color = ink.copy(.78f))
        }
    }
}

@Composable private fun DiagnosticsScreen(values: Map<String, Any>, back: () -> Unit) {
    Column(Modifier.width(620.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Label("本机诊断信息", size = 28, bold = true)
        Column(Modifier.fillMaxWidth().glass(RoundedCornerShape(22.dp))
            .padding(horizontal = 24.dp, vertical = 9.dp)) {
            values.entries.forEachIndexed { index, entry ->
                if (index > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(White.copy(.13f)))
                Row(Modifier.padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                    Label(entry.key, Modifier.width(124.dp), size = 16, color = Soft)
                    Label(entry.value.toString(), Modifier.weight(1f), size = 16, lines = 3)
                }
            }
        }
        Chip("返回设置", Modifier.width(174.dp), initial = true, click = back)
    }
}
