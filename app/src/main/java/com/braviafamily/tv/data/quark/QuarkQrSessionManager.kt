package com.braviafamily.tv.data.quark

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

data class QrStatus(
    val state: String = "idle", val message: String = "", val code: String = "",
    val checks: Int = 0, val account: Account? = null, val image: String? = null,
    @Transient val address: String = ""
) {
    override fun toString() = "QrStatus(state=$state, code=$code, checks=$checks)"
}

// One active attempt per resumed Settings screen. Neither the browser nor a status read drives it.
class QuarkQrSessionManager internal constructor(
    private val scope: CoroutineScope, private val target: QuarkApiClient,
    private val encode: (String) -> String, private val create: () -> QuarkQrAuthClient = { QuarkQrAuthClient() },
    private val intervalMs: Long = 2_000, private val lifetimeMs: Long = 180_000
) {
    private val current = MutableStateFlow(QrStatus())
    val status = current.asStateFlow()
    private var active: QuarkQrAuthClient? = null
    private var task: Job? = null
    private var closed = false

    @Synchronized fun start(): QrStatus {
        check(!closed)
        cancel()
        val auth = create()
        active = auth
        current.value = QrStatus("starting", "正在生成登录二维码…")
        task = scope.launch(Dispatchers.IO) { run(auth) }
        return current.value
    }

    @Synchronized fun cancel() {
        task?.cancel()
        task = null
        active?.cancel()
        active = null
        current.value = QrStatus()
    }

    @Synchronized fun close() {
        closed = true
        cancel()
    }

    @Synchronized private fun publish(auth: QuarkQrAuthClient, state: QrStatus) {
        if (active === auth) current.value = state
    }

    private suspend fun run(auth: QuarkQrAuthClient) {
        var checks = 0
        try {
            withTimeout(lifetimeMs) {
                val address = auth.begin()
                ensureActive()
                val waiting = QrStatus("waiting", "请用手机夸克 App 扫描上方二维码登录",
                    image = encode(address), address = address)
                publish(auth, waiting)
                var scanned = false
                while (isActive) {
                    delay(intervalMs)
                    val reply = auth.poll()
                    checks++
                    ensureActive()
                    if (reply.state == "exchanging") {
                        publish(auth, QrStatus("exchanging", "正在获取夸克网盘凭证…", reply.code, checks))
                        val account = auth.exchange()
                        // A replaced or expired attempt must never overwrite the active account.
                        synchronized(this@QuarkQrSessionManager) {
                            ensureActive()
                            if (active === auth) {
                                auth.commit(target, account)
                                current.value = QrStatus("success", "登录成功，已可选择目录！",
                                    reply.code, checks, account)
                            }
                        }
                        return@withTimeout
                    }
                    scanned = scanned || reply.state == "scanned"
                    publish(auth, waiting.copy(state = if (scanned) "scanned" else "waiting",
                        message = if (scanned) "已扫码，请在手机点击确认" else waiting.message,
                        checks = checks, code = reply.code))
                }
            }
        } catch (_: TimeoutCancellationException) {
            publish(auth, QrStatus("expired", "二维码已超时，请重新生成", checks = checks))
        } catch (e: CancellationException) {
            throw e
        } catch (e: LoginProblem) {
            publish(auth, QrStatus(e.state, e.detail, e.code, checks))
        } catch (_: Exception) {
            publish(auth, QrStatus("error", "登录未完成，请重新生成二维码", checks = checks))
        } finally {
            synchronized(this) {
                if (active === auth) active = null
            }
        }
    }
}
