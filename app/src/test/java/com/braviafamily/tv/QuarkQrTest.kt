package com.braviafamily.tv

import com.braviafamily.tv.data.quark.*
import com.google.gson.Gson
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import okhttp3.*
import okhttp3.Headers.Companion.headersOf
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class QuarkQrTest {
    private val waiting = """{"status":50004001}"""
    private val scanned = """{"status":"50004003","message":"已扫码，等待确认"}"""
    private val confirmed = """{"status":2000000,"data":{"members":{"service_ticket":"test-st"}}}"""
    private val goodRoot = """{"status":200,"code":0,"data":{"list":[]}}"""
    private val goodMember = """{"status":200,"code":0,"data":{"total_capacity":100,"use_capacity":27,"member_type":"VIP"}}"""

    // No internet calls. The interceptor supplies the same endpoint shapes as the browser flow.
    private inner class Script(
        val polls: List<String>, val root: String = goodRoot, val member: String = goodMember,
        val ticketHttp: Int = 200, val gate: CountDownLatch? = null
    ) {
        val jar = QuarkCookieStore("")
        val calls = CopyOnWriteArrayList<String>()
        private var n = 0
        private val ids = mutableSetOf<String>()
        val trial = QuarkApiClient(jar, jar.loginClient().newBuilder().addInterceptor { chain ->
            val request = chain.request()
            val url = request.url
            val step = url.encodedPath.substringAfterLast('/')
            calls.add(step)
            val sent = jar.loadForRequest(url).map { it.name }
            if (url.host == "uop.quark.cn") {
                check(url.queryParameter("client_id") == "532" && url.queryParameter("v") == "1.2")
                check(ids.add(requireNotNull(url.queryParameter("request_id"))))
            }
            fun save(vararg cookies: String) {
                val headers = Headers.Builder().apply { cookies.forEach { add("Set-Cookie", it) } }.build()
                jar.saveFromResponse(url, Cookie.parseAll(url, headers))
            }
            val body = when (step) {
                "getTokenForQrcodeLogin" -> {
                    save("only_uop=demo; Path=/", "common=demo; Domain=.quark.cn; Path=/")
                    """{"status":2000000,"data":{"members":{"token":"test-qr"}}}"""
                }
                "getServiceTicketByQrcodeToken" -> {
                    check(url.queryParameter("token") == "test-qr" && "only_uop" in sent)
                    polls.getOrNull(n++) ?: waiting
                }
                "info" -> {
                    check(url.host == "pan.quark.cn" && url.queryParameter("st") == "test-st")
                    check(url.queryParameter("lw") == "scan" && "only_uop" !in sent && "common" in sent)
                    save("__pus=example; Domain=.quark.cn; Path=/; Secure", "pan_only=example; Path=/")
                    """{"data":{"nickname":"测试用户"}}"""
                }
                "config" -> {
                    check("__pus" in sent && "pan_only" !in sent)
                    """{"status":200,"code":0}"""
                }
                "member" -> {
                    check(url.host == "drive-pc.quark.cn" && url.queryParameter("fetch_identity") == "true")
                    check("__pus" in sent && "pan_only" !in sent)
                    save("__puus=test; Domain=.quark.cn; Path=/; Secure")
                    member
                }
                "sort" -> {
                    check("__puus" in sent && url.queryParameter("pdir_fid") == "0")
                    gate?.await(2, TimeUnit.SECONDS)
                    save("__puus=rotated; Domain=.quark.cn; Path=/; Secure")
                    root
                }
                else -> error("unexpected path")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(if (step == "info") ticketHttp else 200).message("fixture")
                .body(body.toResponseBody()).build()
        }.build())
        fun auth() = QuarkQrAuthClient(trial)
    }

    private fun manager(scope: CoroutineScope, script: Script, target: QuarkApiClient,
                        ttl: Long = 2000L) =
        QuarkQrSessionManager(scope, target, { "fixture-image" }, script::auth, 10, ttl)

    private suspend fun QuarkQrSessionManager.terminal() = withTimeout(3500) {
        status.first { it.state in listOf("success", "expired", "cancelled", "error") }
    }

    @Test fun unattendedTvCompletesWithoutAnyBrowserPoll() = runBlocking {
        var saved = ""
        val live = QuarkApiClient(QuarkCookieStore("") { saved = it })
        val script = Script(listOf(waiting, scanned, confirmed))
        val manager = manager(this, script, live)
        manager.start()
        // No requests to the web console are made between start and completion.
        val result = manager.terminal()
        assertEquals("success", result.state)
        assertEquals(3, result.checks)
        assertEquals("测试用户", live.account.value?.name)
        assertEquals("VIP", result.account?.level)
        assertEquals(27L, result.account?.used)
        assertEquals(listOf("info", "config", "member", "sort"), script.calls.takeLast(4))
        val restored = QuarkCookieStore(saved)
        assertTrue(restored.value.contains("__pus=example"))
        assertTrue(restored.value.contains("__puus=rotated"))
        assertFalse(restored.value.contains("pan_only"))
        assertTrue(restored.loadForRequest("https://pan.quark.cn/".toHttpUrl()).any { it.name == "pan_only" })
        assertFalse(saved.contains("only_uop"))
        val wire = Gson().toJson(result)
        assertFalse(listOf("test-qr", "test-st", "__pus", "__puus", "fixture-image").any { it in wire })
        manager.close()
    }

    @Test fun alternateTicketShapeAndScannedStateDoNotThrow() {
        val alternate = """{"status":"2000000","data":{"service_ticket":"test-st"}}"""
        val auth = Script(listOf(waiting, scanned, alternate)).auth()
        auth.begin()
        assertEquals("waiting", auth.poll().state)
        assertEquals("scanned", auth.poll().state)
        assertEquals("exchanging", auth.poll().state)
        assertEquals("测试用户", auth.exchange().name)
    }

    @Test fun statusWithoutTicketIsExplicitAndSecretFree() = runBlocking {
        for ((raw, expected) in listOf(
            """{"status":50004002}""" to "expired",
            """{"status":50004004}""" to "cancelled",
            """{"status":50004003,"message":"授权失败 sensitive"}""" to "error",
            """{"status":2000000,"data":{}}""" to "error",
            """{"status":987654,"message":"sensitive"}""" to "error"
        )) {
            val manager = manager(this, Script(listOf(raw)), QuarkApiClient(QuarkCookieStore("")))
            manager.start()
            val terminal = manager.terminal()
            assertEquals(expected, terminal.state)
            assertTrue(terminal.code.isNotBlank())
            assertFalse(Gson().toJson(terminal).contains("sensitive"))
            assertNull(terminal.image)
            manager.close()
        }
    }

    @Test fun emptyOrRejectedRootMustNotReplaceTheAccount() = runBlocking {
        val account = Account("已有账号", "普通", 5, 100)
        val previous = QuarkApiClient(QuarkCookieStore("previous=example")).apply { this.account.value = account }
        for (root in listOf("{}", """{"status":200,"code":0,"data":{}}""",
            """{"status":401,"code":31001,"message":"sensitive"}""")) {
            val manager = manager(this, Script(listOf(confirmed), root), previous)
            manager.start()
            val result = manager.terminal()
            assertEquals("error", result.state)
            assertTrue(result.message.contains("验证网盘目录"))
            if ("31001" in root) assertEquals("31001", result.code)
            assertEquals("previous=example", previous.cookies.value)
            assertEquals(account, previous.account.value)
            manager.close()
        }
    }

    @Test fun ticketAndMemberFailuresSurfaceOnlyStageAndCode() = runBlocking {
        val client = QuarkApiClient(QuarkCookieStore(""))
        for ((script, code) in listOf(
            Script(listOf(confirmed), ticketHttp = 403) to "HTTP 403",
            Script(listOf(confirmed), member = """{"status":403,"code":9001}""") to "9001"
        )) {
            val manager = manager(this, script, client)
            manager.start()
            val result = manager.terminal()
            assertEquals("error", result.state)
            assertEquals(code, result.code)
            assertNull(client.account.value)
            assertTrue(client.cookies.value.isEmpty())
            manager.close()
        }
    }

    @Test fun timeoutAndSettingsExitCancelPolling() = runBlocking {
        val script = Script(emptyList())
        val live = QuarkApiClient(QuarkCookieStore(""))
        val manager = manager(this, script, live, 150)
        manager.start()
        assertEquals("expired", manager.terminal().state)
        val count = script.calls.size
        delay(50)
        assertEquals(count, script.calls.size)
        manager.close()
        assertEquals("idle", manager.status.value.state)
    }

    @Test fun closingDuringVerificationCannotCommitCredentials() = runBlocking {
        val gate = CountDownLatch(1)
        val script = Script(listOf(confirmed), gate = gate)
        val live = QuarkApiClient(QuarkCookieStore(""))
        val manager = manager(this, script, live)
        manager.start()
        withTimeout(1500) { while ("sort" !in script.calls) delay(5) }
        manager.close()
        gate.countDown()
        delay(75)
        assertNull(live.account.value)
        assertEquals("idle", manager.status.value.state)
    }

    @Test fun loginJarCarriesOnlyMatchingCookiesAcrossRedirects() {
        val jar = QuarkCookieStore("")
        val client = jar.loginClient()
        val pan = "https://pan.quark.cn/account/info".toHttpUrl()
        val hop = "https://pan.quark.cn/account/redirect".toHttpUrl()
        val drive = "https://drive-pc.quark.cn/1/clouddrive/member".toHttpUrl()
        val headers = headersOf("Set-Cookie", "shared=example; Domain=.quark.cn; Path=/",
            "Set-Cookie", "local=example; Path=/account; Secure")
        client.cookieJar.saveFromResponse(pan, Cookie.parseAll(pan, headers))
        assertEquals(setOf("shared", "local"), client.cookieJar.loadForRequest(hop).map { it.name }.toSet())
        assertEquals("shared", client.cookieJar.loadForRequest(drive).single().name)
        assertTrue(client.cookieJar.loadForRequest("https://example.org".toHttpUrl()).isEmpty())
    }
}
