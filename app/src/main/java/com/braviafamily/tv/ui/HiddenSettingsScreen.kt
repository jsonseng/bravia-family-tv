package com.braviafamily.tv.ui

import android.content.*
import android.provider.Settings
import android.view.KeyEvent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.foundation.shape.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.drawWithCache
import com.braviafamily.tv.ui.theme.*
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
// so the newly focused login button doesn't receive a stray click.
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
        Box(Modifier.matchParentSize().drawWithCache {
            val night = Brush.radialGradient(listOf(Color(0xff0d1018), Color(0xff06080e)),
                center = Offset(size.width * .24f, size.height * .2f), radius = size.width * .76f)
            onDrawBehind { drawRect(night) }
        })
        if (overlay.isNotEmpty()) BackHandler { overlay = "" }
        when (overlay) {
            "info" -> DiagnosticsScreen(diagnostics) { overlay = "" }
            "apps" -> AppsScreen(app, ::launch) { overlay = "" }
            else -> Row(Modifier.fillMaxWidth().onPreviewKeyEvent {
                val event = it.nativeKeyEvent
                openingPress.consume(event.keyCode, event.action, event.repeatCount)
            }.padding(horizontal = 50.dp), horizontalArrangement = Arrangement.spacedBy(34.dp),
                verticalAlignment = Alignment.CenterVertically) {
                LoginPanel(login, server, account?.name, Modifier.weight(.40f))
                Column(Modifier.weight(.56f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    val scanning = login.scanning
                    GroupTitle("片库与账号")
                    SettingsRow(Symbol.Person, when {
                        scanning -> "取消扫码，返回管理台"
                        account != null -> "扫码切换夸克账号"
                        else -> "扫码登录夸克"
                    }, initial = true) {
                        session?.let { if (scanning) it.cancel() else it.start() }
                    }
                    SettingsRow(Symbol.Refresh, "立即刷新全部片单") { app.repo.syncAll() }
                    GroupTitle("电视与遥控", grouped = true)
                    SettingsRow(Symbol.TV, "开机进入 HDMI " + config.port, if (config.boot) "已开启" else "已关闭") {
                        app.settings.update(config.copy(boot = !config.boot))
                    }
                    SettingsRow(Symbol.Grid, "遥控器快捷键", diagnostics["彩键服务"].toString()) {
                        launch(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    }
                    GroupTitle("系统与诊断", grouped = true)
                    SettingsRow(Symbol.Gear, "打开索尼原生系统设置") { launch(Intent(Settings.ACTION_SETTINGS)) }
                    SettingsRow(Symbol.Grid, "打开全部已安装应用") { overlay = "apps" }
                    SettingsRow(Symbol.Info, "本机诊断信息") { overlay = "info" }
                    val state by app.repo.syncStatus.collectAsState()
                    Label("片单  ·  $state", Modifier.padding(start = 13.dp, top = 4.dp), Type.Meta, size = 13)
                }
            }
        }
    }
}

private val QrStatus.scanning get() = state in listOf("starting", "waiting", "scanned", "exchanging")

@Composable private fun GroupTitle(label: String, grouped: Boolean = false) {
    Label(label, Modifier.padding(start = 10.dp, top = if (grouped) 10.dp else 0.dp),
        Type.Badge, size = 12, color = TextPrimary.copy(.48f))
}

@Composable private fun LoginPanel(login: QrStatus, server: LanConsoleServer?, nickname: String?, modifier: Modifier) {
    val code = if (login.scanning) login.address else server?.pairingUrl.orEmpty()
    val failed = login.state in listOf("error", "cancelled", "expired")
    Column(modifier.background(Color.White.copy(.055f), RoundedCornerShape(26.dp))
        .topLight(26.dp, .75.dp, .16f).padding(vertical = 24.dp, horizontal = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically)) {
        Label(if (login.scanning) "夸克扫码登录" else "手机管理台", type = Type.Page, size = 25, weight = FontWeight.Bold)
        Label(if (login.scanning) "请用夸克 App 扫码并确认" else "扫码管理片单与设备配置", type = Type.Body, size = 14)
        Spacer(Modifier.height(2.dp))
        Crossfade(code, Modifier.size(196.dp), tween(200), label = "pairing") { address ->
            if (address.isNotBlank()) {
                val bitmap = remember(address) { qrBitmap(address).asImageBitmap() }
                val shape = RoundedCornerShape(17.dp)
                Image(bitmap, if (login.scanning) "夸克登录二维码" else "管理台配对二维码",
                    Modifier.fillMaxSize().softShadow(17.dp, 12.dp).clip(shape).background(Color.White).padding(6.dp),
                    filterQuality = FilterQuality.None)
            }
        }
        if (login.scanning) {
            Label(login.message, lines = 2, color = TextPrimary)
            Label("请保持此页开启，电视会自动完成登录", type = Type.Meta)
        } else {
            if (server != null) Label(server.url, size = 14, mono = true)
            else Label("请检查家庭网络及端口 8765", size = 16, color = CinemaGold)
            when {
                failed -> Label(login.message + if (login.code.isBlank()) "" else "（" + login.code + "）",
                    size = 15, color = CinemaGold, lines = 2)
                login.state == "success" -> Label("登录成功，请扫码管理网盘目录", type = Type.Meta)
                server != null -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Status("离开设置页自动关闭", dot = true)
                    Status(if (nickname != null) "夸克已登录" else "夸克未登录")
                }
            }
        }
        if (server == null || login.scanning || failed || login.state == "success")
            Status(if (nickname != null) "夸克已登录" else "夸克未登录")
    }
}

@Composable private fun Status(text: String, dot: Boolean = false) {
    Row(Modifier.background(Color.White.copy(.11f), CircleShape).padding(horizontal = 9.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        if (dot) Dot(OperaGreen, 5.dp)
        Label(text, type = Type.Badge, size = 11)
    }
}

@Composable private fun SettingsRow(
    icon: Symbol, title: String, status: String = "", initial: Boolean = false, click: () -> Unit
) {
    Control(click, Modifier.fillMaxWidth().height(48.dp), initial = initial, row = true) { ink, active ->
        Row(Modifier.fillMaxWidth().padding(horizontal = 17.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(13.dp)) {
            Glyph(icon, 17.dp, tint = ink)
            Label(title, Modifier.weight(1f), size = 15, color = ink,
                weight = if (active) FontWeight.Bold else FontWeight.Medium)
            if (status.isNotEmpty()) Label(status, type = Type.Meta, color = if (active) Color(0xff3a3f4a) else ink.copy(.56f))
            else Glyph(Symbol.Right, 16.dp, tint = ink.copy(.7f))
        }
    }
}

@Composable private fun DiagnosticsScreen(values: Map<String, Any>, back: () -> Unit) {
    Column(Modifier.width(640.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(18.dp)) {
        Label("本机诊断信息", type = Type.Page)
        Column(Modifier.fillMaxWidth().glass(RoundedCornerShape(22.dp)).padding(horizontal = 24.dp, vertical = 9.dp)) {
            values.entries.forEachIndexed { index, entry ->
                if (index > 0) Box(Modifier.fillMaxWidth().height(.5.dp).background(Color.White.copy(.16f)))
                Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Label(entry.key, Modifier.width(98.dp), Type.Meta)
                    Label(entry.value.toString(), Modifier.weight(1f), size = 14, mono = true, lines = 3)
                }
            }
        }
        Pill("返回设置", icon = Symbol.Left, initial = true, click = back)
    }
}
