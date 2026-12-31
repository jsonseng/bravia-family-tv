package com.braviafamily.tv

import com.braviafamily.tv.data.db.*
import com.braviafamily.tv.data.repository.*
import okhttp3.Request
import org.junit.Assert.*
import org.junit.Test

class ShowcaseTest {
    private val url = "https://img1.doubanio.com/view/photo/s_ratio_poster/public/example.jpg"
    private fun entry(kind: String, id: String = "1") = Entry(kind, id, "root", "剧名.mp4", thumbnail = "thumb" + id)

    @Test fun parsePublicEpisodeAndRatingWithoutAssumingBothExist() {
        val json = """{"subjects":[{"title":"正在热播","rate":"","cover":"$url","episodes_info":"更新至8集"},
            {"title":"影片","rate":8.6,"cover":"$url","episodes_info":null}]}"""
        val items = parseTrending(json)
        assertEquals(2, items.size)
        assertEquals("更新至8集", items.first().badge)
        assertEquals("", items.first().rating)
        assertEquals("8.6", items.last().rating)
        assertEquals("", items.last().badge)
    }

    @Test fun failuresCannotBecomePosterSources() {
        for (input in listOf("", "null", "{}", "<html>error</html>", """{"subjects":[]}""")) {
            assertTrue(parseTrending(input).isEmpty())
        }
        for (unsafe in listOf("http://img1.doubanio.com/1.jpg", "https://doubanio.com.example.com/x",
            "https://img1.doubanio.com:8080/x", "https://other.example.com/x", "file:///tmp/photo")) {
            assertTrue(parseTrending("""{"subjects":[{"title":"片名","cover":"$unsafe"}]}""").isEmpty())
        }
    }

    @Test fun clientsNeverForwardAccountHeaders() {
        fun forImage(link: String) = Request.Builder().url(link).header("Cookie", "example")
            .header("Authorization", "example").header("Referer", "https://example.org/").build().publicImageRequest()
        val poster = forImage(url)
        assertNull(poster.header("Cookie"))
        assertNull(poster.header("Authorization"))
        assertEquals("https://movie.douban.com/", poster.header("Referer"))
        assertTrue(poster.header("User-Agent")!!.startsWith("Mozilla/5.0"))
        val unrelated = forImage("https://img1.doubanio.com.example.com/view")
        assertNull(unrelated.header("Referer"))
        assertNull(unrelated.header("Cookie"))
        assertNull(unrelated.header("User-Agent"))
    }

    @Test fun cacheExpiresAfterSixHoursAndRejectsClockRollback() {
        assertTrue(cacheFresh(0))
        assertTrue(cacheFresh(21_599_999))
        assertFalse(cacheFresh(21_600_000))
        assertFalse(cacheFresh(-1))
    }

    @Test fun fiveOfflineCardsPerEntranceWithNoInferredPlayback() {
        for (kind in listOf("tv", OPERA, CINEMA)) {
            val items = showcase(kind, emptyList(), Catalog(), emptyList())
            assertEquals(5, items.map { it.title }.distinct().size)
            assertTrue(items.all { it.show == null && it.cover.isBlank() })
        }
    }

    @Test fun televisionAndMovieResultsAlternateAndToleratePartialOutage() {
        val tv = listOf(Spotlight("剧一"), Spotlight("剧二"))
        val films = listOf(Spotlight("电影"), Spotlight("剧二"), Spotlight("片二"))
        assertEquals(listOf("剧一", "电影", "剧二", "片二"), mixedHighlights(tv, films).map { it.title })
        assertEquals(tv, mixedHighlights(tv, emptyList()))
        assertEquals(films, mixedHighlights(emptyList(), films))
    }

    @Test fun resumePrecedesPinsAndPublicFillNeverPollutesOpera() {
        val pinned = Show("1", "荔镜记", listOf(entry(OPERA)), true, null, emptyList())
        val resume = Show("2", "选段", listOf(entry(OPERA, "2"), entry(OPERA, "3")), false,
            Watch("3", 50, 100), emptyList())
        val movie = Movie("选段", "poster", "scene", "", "", "9.1")
        val items = showcase(OPERA, listOf(pinned, resume), Catalog(movies = mapOf("选段" to movie)), listOf(Spotlight("电影")))
        assertEquals(5, items.size)
        assertEquals(listOf("选段", "荔镜记"), items.take(2).map { it.title })
        assertEquals("thumb3", items.first().cover)
        assertFalse(items.any { it.title == "电影" })
        assertEquals(1, items.count { it.title == "荔镜记" })
    }

    @Test fun cinemaUsesLibraryArtAndFillDoesNotLaunchByName() {
        val show = Show("1", "剧名", listOf(entry(CINEMA)), false, null, listOf("4K", "HDR"))
        val movie = Movie("剧名", "poster", "scene", "", "", "8.4")
        val items = showcase(CINEMA, listOf(show), Catalog(movies = mapOf(show.title to movie)),
            listOf(Spotlight("剧名"), Spotlight("电影")))
        assertSame(show, items.first().show)
        assertEquals("poster", items.first().cover)
        assertEquals("scene", items.first().scene)
        assertEquals("4K · HDR", items.first().badge)
        assertEquals("电影", items[1].title)
        assertNull(items[1].show)
    }
}
