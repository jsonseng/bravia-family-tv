package com.braviafamily.tv.data.quark

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.CancellationException
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.UUID

internal class HttpStatus(val number: Int) : IOException("HTTP $number")
internal class DriveStatus(val number: String, val httpCode: Int? = null) : IOException()
internal class LoginProblem(val detail: String, val code: String = "", val state: String = "error") : IOException(detail)

private fun safeCode(code: String) = code.takeIf { it.matches(Regex("-?[0-9]{1,10}")) }.orEmpty()

// Never echo upstream bodies, URLs, exceptions or HTTP headers to logcat or the LAN.
internal inline fun <T> loginStep(step: String, block: () -> T): T = try {
    block()
} catch (e: CancellationException) {
    throw e
} catch (e: LoginProblem) {
    throw e
} catch (e: HttpStatus) {
    throw LoginProblem(step + "失败，请重试", "HTTP " + e.number)
} catch (e: DriveStatus) {
    throw LoginProblem(step + "失败，请重新授权", safeCode(e.number))
} catch (_: SocketTimeoutException) {
    throw LoginProblem(step + "超时，请检查网络并重试")
} catch (_: Exception) {
    throw LoginProblem(step + "失败，请检查网络或重新扫码")
}

internal class QuarkQrAuthClient(
    private val trial: QuarkApiClient = QuarkCookieStore("").let { QuarkApiClient(it, it.loginClient()) }
) {
    private val http = trial.http
    private var token = ""
    private var ticket = ""

    private fun request(action: String, params: Map<String, String> = emptyMap()) =
        http.json("https://uop.quark.cn/cas/ajax/" + action, mapOf(
            "client_id" to "532", "v" to "1.2", "request_id" to UUID.randomUUID().toString()
        ) + params)

    private fun JsonObject.field(name: String) =
        child("data").child("members").str(name).ifBlank { child("data").str(name) }

    fun begin(): String = loginStep("获取二维码") {
        val reply = request("getTokenForQrcodeLogin")
        val code = safeCode(reply.str("status"))
        token = reply.field("token")
        if (code != "2000000" || token.isBlank()) throw LoginProblem("无法生成登录码，请重试", code)
        "https://su.quark.cn/4_eMHBJ".toHttpUrl().newBuilder()
            .addQueryParameter("token", token).addQueryParameter("client_id", "532")
            .addQueryParameter("ssb", "weblogin").addQueryParameter("uc_param_str", "")
            .addQueryParameter("uc_biz_str", "S:custom|OPT:SAREA@0|OPT:IMMERSIVE@1|OPT:BACK_BTN_STYLE@0")
            .build().toString()
    }

    data class Poll(val state: String, val code: String)

    fun poll(): Poll = loginStep("查询扫码状态") {
        check(token.isNotBlank())
        val reply = request("getServiceTicketByQrcodeToken", mapOf("token" to token))
        val code = safeCode(reply.str("status"))
        val message = reply.str("message").ifBlank { reply.str("msg") }
        val result = reply.field("service_ticket")
        when {
            code == "2000000" && result.isNotBlank() -> {
                ticket = result
                token = ""
                Poll("exchanging", code)
            }
            code == "50004004" || "取消" in message || "拒绝" in message ->
                throw LoginProblem("已取消授权，请重新扫码", code, "cancelled")
            "过期" in message || "失效" in message ->
                throw LoginProblem("二维码已过期，请重新生成", code, "expired")
            "已扫码" in message || "待确认" in message || "等待确认" in message ->
                Poll("scanned", code)
            code == "50004001" -> Poll("waiting", code)
            code == "50004002" -> throw LoginProblem("二维码已过期，请重新生成", code, "expired")
            "失败" in message || message.contains("fail", true) ->
                throw LoginProblem("夸克授权失败，请重新扫码", code)
            code == "50004003" -> Poll("scanned", code)
            code == "2000000" -> throw LoginProblem("夸克未返回授权凭证，请重新扫码", code)
            else -> throw LoginProblem("扫码状态异常，请重新扫码", code)
        }
    }

    fun exchange(): Account {
        val nickname = loginStep("换取网盘凭证") {
            check(ticket.isNotBlank())
            val url = "https://pan.quark.cn/account/info".toHttpUrl().newBuilder()
                .addQueryParameter("st", ticket).addQueryParameter("lw", "scan").build()
            ticket = ""
            http.newCall(Request.Builder().url(url).build()).execute().use { response ->
                if (!response.isSuccessful) throw HttpStatus(response.code)
                // Some redirects finish on an HTML page. The required proof is the drive response below.
                val account = runCatching {
                    JsonParser.parseReader(response.body!!.charStream()).asJsonObject
                }.getOrNull()
                val status = account?.str("status").orEmpty()
                if (status.isNotBlank() && status !in listOf("200", "2000000", "0")) throw DriveStatus(status)
                account?.child("data")?.str("nickname").orEmpty()
            }
        }
        // member and file/sort run on the very same client and collect drive-side cookie rotations.
        return trial.verifyLogin(nickname)
    }

    fun commit(target: QuarkApiClient, account: Account) = target.commitLogin(trial, account)
    fun cancel() = http.dispatcher.cancelAll()
}
