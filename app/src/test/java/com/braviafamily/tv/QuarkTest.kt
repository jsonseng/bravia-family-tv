package com.braviafamily.tv

import com.braviafamily.tv.data.db.*
import com.braviafamily.tv.data.quark.*
import com.braviafamily.tv.player.*
import com.google.gson.JsonParser
import okhttp3.Headers.Companion.headersOf
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.junit.Assert.*
import org.junit.Test

class QuarkTest {
    private fun json(text: String) = JsonParser.parseString(text).asJsonObject
    private val source = "https://drive-pc.quark.cn/1/clouddrive/file/download".toHttpUrl()

    @Test fun listMetadataAndFolders() {
        val rows = QuarkParser.fileList(json("""{"data":{"list":[
            {"fid":"d","file_name":"目录","file_type":0},
            {"fid":"f","file_name":"春草.mp4","file_type":1,"video_info":{"duration":8.25},"big_thumbnail":"https://img.quark.cn/p"}
        ]}}"""), OPERA, "0")
        assertTrue(rows.first().folder)
        assertEquals(8250L, rows.last().duration)
        assertEquals("https://img.quark.cn/p", rows.last().thumbnail)
        assertEquals("0", rows.last().parent)
    }
    @Test fun directUrl() {
        assertEquals("https://dl.quark.cn/s", QuarkParser.direct(
            json("""{"data":[{"download_url":"https://dl.quark.cn/s"}]}""")).url)
    }
    @Test(expected = IllegalArgumentException::class) fun rejectInsecureStream() {
        QuarkParser.direct(json("""{"data":[{"download_url":"http://example.org"}]}"""))
    }
    @Test fun transcodeRanking() {
        val response = json("""{"data":{"video_list":[
            {"resolution":"high","video_info":{"url":"https://dl.quark.cn/h"}},
            {"resolution":"4k","accessable":false,"video_info":{"url":"https://dl.quark.cn/4k"}},
            {"resolution":"super","url":"https://dl.quark.cn/s"},
            {"resolution":"2k","video_info":{"url":"https://dl.quark.cn/2k"}}]}}""")
        assertEquals("2k", QuarkParser.hls(response,"auto").quality)
        assertEquals("super", QuarkParser.hls(response,"super").quality)
    }
    @Test fun cookieRotatesAndPersists() {
        var saved = ""
        val store = QuarkCookieStore("a=one; __puus=old") { saved = it }
        store.accept(source, headersOf("Set-Cookie","__puus=new==; Domain=.quark.cn; Path=/; HttpOnly",
            "Set-Cookie","b=two; Secure; Path=/"), store.value)
        val restored = QuarkCookieStore(saved)
        assertEquals("a=one; __puus=new==; b=two", restored.value)
        val request = restored.decorate(Request.Builder().url("https://dl.quark.cn/s")
            .header("Range","bytes=121-").build())
        // The drive-only cookie must not leak to the CDN.
        assertEquals("a=one; __puus=new==",request.header("Cookie"))
        assertEquals("bytes=121-",request.header("Range"))
        assertEquals("https://pan.quark.cn/",request.header("Referer"))
        assertNotNull(request.header("User-Agent"))
    }
    @Test fun expiredCookieRemoved() {
        val store = QuarkCookieStore("a=one; __puus=old")
        store.accept(source,headersOf("Set-Cookie","__puus=gone; Domain=.quark.cn; Path=/; Max-Age=0"),store.value)
        assertEquals("a=one",store.value)
    }
    @Test fun staleResponseCannotOverwriteNewLogin() {
        val store = QuarkCookieStore("a=other")
        store.accept(source,headersOf("Set-Cookie","__puus=stale"),"a=previous")
        assertEquals("a=other",store.value)
    }
    @Test fun headersStayOnQuark() {
        for (url in listOf("https://quark.cn.example.org","http://cdn.quark.cn","https://other.example")) {
            val request = Request.Builder().url(url).header("Cookie","a=one").build()
            assertNull(QuarkCookieStore("a=one").decorate(request).header("Cookie"))
        }
    }
    @Test fun refreshIsBoundedAndExact() {
        for (status in listOf(401,403,410)) {
            val attempt = Attempt("direct", 9876543, false)
            val retry = attempt.recover(status,false)!!
            assertEquals(attempt.copy(retries = 1),retry)
            assertNull(retry.recover(status,false)!!.recover(status,false))
        }
    }
    @Test fun fallbackOnlyOnceOnDecodeFailure() {
        val first = Attempt("direct", 843, true)
        assertNull(first.recover(500,false))
        val hls = first.recover(null,true)!!
        assertEquals("auto",hls.quality)
        assertEquals(843L,hls.position)
        assertNull(hls.recover(null,true))
    }
    @Test fun legacyFormats() {
        for (ext in listOf("rmvb","WMV","FLV","dat","VOB")) assertEquals("auto", initialQuality("潮剧.$ext"))
        assertEquals("direct",initialQuality("原画.mkv"))
    }
    @Test fun matchingSubtitlesOnly() {
        val f = Entry(CINEMA,"1","0","电影1.mkv")
        val all = listOf("电影1.SRT","电影1.zh.ass","电影1-双语.vtt","电影10.srt","电影1.txt").map { f.copy(name=it) }
        assertEquals(all.take(3),subtitles(f,all + all.first().copy(parent="elsewhere")))
    }
}
