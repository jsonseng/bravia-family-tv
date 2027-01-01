package com.braviafamily.tv.data.quark

import com.google.gson.Gson
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.io.IOException
import java.util.concurrent.TimeUnit

// Saved only through SettingsStore's encrypted envelope. Keep host-only scope and path on restart.
// Old installations and manual entry supply a plain Cookie request header, without attributes.
class QuarkCookieStore(initial: String, private val persist: (String) -> Unit = {}) : CookieJar {
    private val drive = "https://drive-pc.quark.cn/1/clouddrive/".toHttpUrl()
    private val gson = Gson()
    private data class Scoped(val host: String, val attributes: String)
    private var entries: List<Cookie> = when {
        initial.startsWith("scoped-v1:") -> runCatching {
            gson.fromJson(initial.substringAfter(":"), Array<Scoped>::class.java).mapNotNull {
                Cookie.parse("https://${it.host}/".toHttpUrl(), it.attributes)
            }
        }.getOrDefault(emptyList())
        else -> initial.split(';').mapNotNull {
            if ('=' !in it) null else Cookie.parse(drive, it.trim() + "; Domain=quark.cn; Path=/; Secure")
        }
    }

    val value: String get() = header(drive)

    private fun trusted(url: HttpUrl) = url.isHttps && url.port == 443 &&
        (url.host == "quark.cn" || url.host.endsWith(".quark.cn"))

    @Synchronized override fun loadForRequest(url: HttpUrl): List<Cookie> {
        if (!trusted(url)) return emptyList()
        val now = System.currentTimeMillis()
        return entries.filter { it.expiresAt > now && it.matches(url) }.sortedByDescending { it.path.length }
    }

    private fun header(url: HttpUrl) = loadForRequest(url).joinToString("; ") { it.name + "=" + it.value }

    internal var driveSessionLost: () -> Unit = {}

    private fun update(next: List<Cookie>) {
        if (entries == next) return
        persist("scoped-v1:" + gson.toJson(next.map { Scoped(it.domain, it.toString()) }))
        val hadSession = value.isNotEmpty()
        entries = next
        if (hadSession && value.isEmpty()) driveSessionLost()
    }

    @Synchronized internal fun adopt(trial: QuarkCookieStore) {
        val now = System.currentTimeMillis()
        update(trial.entries.filter { it.expiresAt > now && !it.domain.endsWith("uop.quark.cn") })
    }

    @Synchronized override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        if (!trusted(url) || cookies.isEmpty()) return
        val now = System.currentTimeMillis()
        val merged = entries.filter { it.expiresAt > now }.toMutableList()
        for (cookie in cookies) {
            val index = merged.indexOfFirst {
                it.name == cookie.name && it.domain == cookie.domain && it.path == cookie.path
            }
            if (cookie.expiresAt <= now) {
                if (index >= 0) merged.removeAt(index)
            } else if (index >= 0) merged[index] = cookie else merged.add(cookie)
        }
        update(merged)
    }

    @Synchronized fun accept(url: HttpUrl, headers: Headers, sent: String) {
        if (sent == header(url)) saveFromResponse(url, Cookie.parseAll(url, headers))
    }

    fun decorate(request: Request): Request = request.newBuilder().removeHeader("Cookie")
        .header("User-Agent", AGENT).header("Referer", "https://pan.quark.cn/")
        .apply { header(request.url).takeIf { it.isNotBlank() }?.let { header("Cookie", it) } }.build()

    // A distinct client per login attempt. OkHttp's bridge calls the same jar on every redirect hop.
    fun loginClient() = OkHttpClient.Builder().cookieJar(this).followSslRedirects(false)
        .callTimeout(12, TimeUnit.SECONDS).addNetworkInterceptor { chain ->
            if (!trusted(chain.request().url)) throw IOException("非夸克登录地址")
            chain.proceed(chain.request().newBuilder().header("User-Agent", AGENT)
                .header("Referer", "https://pan.quark.cn/").build())
        }.build()

    // Playback requests can outlive a login change. Ignore cookies from a superseded request.
    fun client() = OkHttpClient.Builder().followSslRedirects(false).addNetworkInterceptor { chain ->
        val req = decorate(chain.request())
        val response = chain.proceed(req)
        if (trusted(req.url)) accept(req.url, response.headers, req.header("Cookie").orEmpty())
        com.braviafamily.tv.player.reportTransfer(req, response)
        response
    }.build()
}
