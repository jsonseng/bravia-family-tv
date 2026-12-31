package com.braviafamily.tv.hdmi

import android.content.*
import android.media.tv.*
import android.os.SystemClock
import android.widget.Toast
import com.braviafamily.tv.BraviaFamilyApp
import com.braviafamily.tv.data.quark.json
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

data class Input(val id: String, val label: String)

object HdmiPolicy {
    private const val SONY_EXTERNAL = "com.sony.dtv.tvinput.external/.ExternalTvInputService/"
    fun select(inputs: List<Input>, chosen: String, port: Int): Input? {
        if (chosen.isNotEmpty()) return inputs.singleOrNull { it.id == chosen }
        if (port !in 1..8) return null
        // Hardware handles are opaque. Only explicit HDMI port markers are meaningful.
        val marker = Regex("(?i)HDMI[\\s_-]*0?$port(?!\\d)")
        val matches = inputs.filter {
            marker.containsMatchIn(it.label) || marker.containsMatchIn(it.id.substringAfterLast('/'))
        }
        return matches.singleOrNull()
            ?: matches.singleOrNull { it.id.startsWith(SONY_EXTERNAL) }
    }

    suspend fun switch(input: Input?, tif: (String) -> Boolean, rpc: suspend () -> Boolean): Boolean =
        input?.let { tif(it.id) } == true || rpc()
}

class HdmiInputSwitcher(private val app: BraviaFamilyApp) {
    private val local = OkHttpClient.Builder()
        .callTimeout(3, TimeUnit.SECONDS).followRedirects(false)
        .addInterceptor { chain ->
            chain.proceed(chain.request().newBuilder()
                .header("X-Auth-PSK", app.settings.secret("psk")).build())
        }.build()
    private var pending: Job? = null

    fun inputs(): List<Input> = runCatching {
        app.getSystemService(TvInputManager::class.java).tvInputList.filter {
            it.type == TvInputInfo.TYPE_HDMI && it.isPassthroughInput && it.parentId == null
        }.map {
            Input(it.id, listOfNotNull(it.loadLabel(app), it.loadCustomLabel(app)).distinct().joinToString(" · "))
        }
    }.getOrDefault(emptyList())

    fun cancel() { pending?.cancel() }

    fun launch(done: () -> Unit = {}) {
        cancel()
        pending = app.scope.launch {
            val config = app.settings.current.value
            val port = config.port
            val input = HdmiPolicy.select(inputs(), config.hdmi, port)
            val success = HdmiPolicy.switch(input, { id ->
                runCatching {
                    val uri = TvContract.buildChannelUriForPassthroughInput(id)
                    app.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }.isSuccess
            }, {
                withContext(Dispatchers.IO) {
                    if (app.settings.secret("psk").isBlank()) return@withContext false
                    ensureActive()
                    runCatching {
                        val reply = local.json("http://127.0.0.1/sony/avContent", body = mapOf(
                            "method" to "setPlayContent", "version" to "1.0", "id" to 1,
                            "params" to listOf(mapOf("uri" to "extInput:hdmi?port=$port"))
                        ))
                        reply.has("result") && !reply.has("error")
                    }.getOrDefault(false)
                }
            })
            if (!success) Toast.makeText(app, "请按遥控器「输入选择」切到 HDMI $port", Toast.LENGTH_LONG).show()
        }.also { it.invokeOnCompletion { done() } }
    }
}

class BootAndWakeReceiver : BroadcastReceiver() {
    private var offAt: Long? = null
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as BraviaFamilyApp
        val config = app.settings.current.value
        val time = SystemClock.elapsedRealtime()
        val shouldSwitch = when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED -> config.boot && !app.homePressed
            Intent.ACTION_SCREEN_OFF -> {
                offAt = time
                app.homePressed = false
                false
            }
            Intent.ACTION_SCREEN_ON -> {
                val then = offAt
                offAt = null
                then != null && !app.homePressed && config.wakeMinutes > 0 && time - then >= config.wakeMinutes * 60000L
            }
            else -> false
        }
        if (shouldSwitch) {
            val result = goAsync()
            app.hdmi.launch { result.finish() }
        }
    }
}
