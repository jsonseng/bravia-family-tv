package com.braviafamily.tv

import com.braviafamily.tv.data.db.*
import com.braviafamily.tv.data.prefs.Root
import com.braviafamily.tv.data.quark.QuarkParser
import com.braviafamily.tv.data.repository.*
import com.braviafamily.tv.player.resumePosition
import com.braviafamily.tv.ui.compactMeta
import com.google.gson.JsonParser
import okhttp3.Request
import org.junit.Assert.*
import org.junit.Test

class ShowcaseTest {
    private fun entry(id: String, parent: String = "root", thumb: String = "thumb$id") =
        Entry(OPERA, id, parent, "剧名$id.mp4", thumbnail = thumb)
    private fun show(id: String, recent: Watch? = null, pinned: Boolean = false) =
        Show(id, "剧名$id", listOf(entry(id)), pinned, recent, emptyList())

    @Test fun emptyLibraryHasNoFakeEntrances() {
        assertTrue(showcase(emptyList(), Catalog()).isEmpty())
    }

    @Test fun keepOnlyThreePlayableChoicesInResumeAndPinOrder() {
        val list = listOf(show("1", Watch("1", 30, 30, 400, true)), show("2"), show("3"),
            show("4", Watch("4", 12_000, 30_000, 100)), show("5", pinned = true), show("6", Watch("6", 15_000, 30_000, 300)))
        assertEquals(listOf("6","4","5"), showcase(list, Catalog()).map { it.show.id })
        assertEquals(listOf("6","4"), list.upNext().map { it.id })
    }

    @Test fun narrowPostersUseOneShortMetadataLine() {
        val series = show("1").copy(episodes = listOf(entry("1"), entry("2")), tags = listOf("1080P", "HDR"))
        assertEquals("2 集 · 1080P", series.compactMeta())
        assertEquals("已看 68%", series.copy(recent = Watch("1", 68, 100)).compactMeta())
        assertEquals("已看完", series.copy(recent = Watch("1", 100, 100, ended = true)).compactMeta())
        assertEquals("", show("1").compactMeta())
    }

    @Test fun titleCollisionsDoNotChangeThePlayableFile() {
        val list = listOf(show("a"), show("b").copy(title = "剧名a"))
        assertEquals(listOf("a", "b"), showcase(list, Catalog()).map { it.show.resume.fid })
    }

    @Test fun movieArtIsCinemaOnlyWithSeparateVideoFallback() {
        val opera = show("1").copy(episodes = listOf(entry("1"), entry("2")), recent = Watch("2", 5_000, 20_000))
        val movie = Movie(opera.title, "poster", "scene", "", "", "9.1")
        val data = Catalog(movies = mapOf(opera.title to movie))
        assertEquals(listOf("thumb2","thumb1"), opera.spotlight(data).cover.lines())
        val film = opera.copy(episodes = opera.episodes.map { it.copy(kind = CINEMA) })
        assertEquals(listOf("poster","thumb2","thumb1"), film.spotlight(data).cover.lines())
        assertEquals(listOf("scene","thumb2","thumb1","poster"), film.spotlight(data).scene.lines())
        assertEquals("thumb1", show("1").spotlight(Catalog()).scene)
    }

    @Test fun thumbnailFallbackRejectsUnusableFields() {
        val json = JsonParser.parseString("""{"data":{"list":[{"fid":"x","file_name":"x.mp4",
            "big_thumbnail":"https://img.example/1","thumbnail":"https://img.example/2",
            "preview_url":"http://img.example/3","preview":{"other":"x"},
            "video_info":{"thumbnail":"https://img.example/2","preview_url":"https://img.example/4"}}]}}""")
        val urls = QuarkParser.fileList(json.asJsonObject, CINEMA, "root").single().thumbnail.lines()
        assertEquals(listOf("https://img.example/1","https://img.example/2","https://img.example/4"), urls)
    }

    @Test fun imageRequestsAreIsolatedForEveryHostAndRedirect() {
        val poster = Request.Builder().url("https://img.example/1").header("Cookie","example")
            .header("Authorization","example").header("Referer","example").build().publicImageRequest()
        for (key in listOf("Cookie","Authorization","Referer")) assertNull(poster.header(key))
    }

    @Test fun onlyDirectFirstPartyIndexedThumbnailsCanUseDriveSession() {
        val url = "https://drive-pc.quark.cn/1/clouddrive/file/video/thumbnail?fid=a"
        fun request(value: String) = Request.Builder().url(value).build()
        val shot = request(url)
        val catalog = Catalog(listOf(entry("a", thumb = "https://img.example/a\n$url")))
        assertTrue(shot.isIndexedStill(shot.url, catalog))
        assertFalse(shot.isIndexedStill(shot.url, Catalog()))
        assertFalse(shot.isIndexedStill(request("https://img.example").url, catalog))
        assertFalse(shot.isIndexedStill(shot.url, Catalog(listOf(entry("a", thumb = url + "b")))))
        for (invalid in listOf(url.replace("https:", "http:"), url.replace(".cn/", ".cn.example/"),
            url.replace(".cn/", ".cn:444/"), url.replace("thumbnail", "download"))) {
            val other = request(invalid)
            assertFalse(other.isIndexedStill(other.url, Catalog(listOf(entry("x", thumb = invalid)))))
        }
    }

    @Test fun directoriesPropagateVisibleStillsAndIgnoreHiddenItemsAndSubtitles() {
        val sub = Entry(OPERA,"sub","root","剧目",true)
        val entries = listOf(sub, entry("hidden"), entry("1","sub",""), entry("2","sub"),
            entry("ignored").copy(name = "movie.srt"), entry("other").copy(kind = CINEMA))
        val visible = show("2").copy(episodes = entries.slice(2..3))
        val folders = FolderIndex(OPERA, entries, listOf(visible), listOf(Root("root","潮剧")))
        assertEquals("thumb2", folders.cover(folders.children("").single()))
        assertEquals("thumb2", folders.cover(sub))
        assertEquals("1 个子目录", folders.summary("root"))
        assertEquals("2 个视频", folders.summary("sub"))
        assertEquals("已绑定目录   ›   潮剧   ›   剧目", folders.path("sub"))
        assertEquals("root", folders.parent("sub"))
        assertEquals("", folders.parent("root"))
    }

    @Test fun emptyDirectoriesAndCyclicMetadataAreBounded() {
        val folder = Entry(OPERA,"x","x","子目录",true)
        val folders = FolderIndex(OPERA, listOf(folder), emptyList(), listOf(Root("root","潮剧")))
        assertEquals("空目录", folders.summary("root"))
        assertEquals("", folders.cover(folder))
        assertEquals("已绑定目录   ›   子目录", folders.path("x"))
    }

    @Test fun restartNeverClearsTheStoredWatch() {
        val watch = Watch("x", 3210, 4000)
        assertEquals(0L, resumePosition(watch, true))
        assertEquals(3210L, resumePosition(watch, false))
        assertEquals(0L, resumePosition(watch.copy(ended = true), false))
        assertEquals(0L, resumePosition(null, false))
    }
}
