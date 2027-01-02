package com.braviafamily.tv

import com.braviafamily.tv.data.db.*
import com.braviafamily.tv.data.repository.*
import com.braviafamily.tv.data.prefs.Settings
import com.braviafamily.tv.hdmi.*
import com.braviafamily.tv.remote.shortcut
import com.braviafamily.tv.remote.ColorKeyHandler
import com.braviafamily.tv.ui.OpeningPress
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class CatalogTest {
    @Test fun clean() {
        assertEquals("样例剧目甲", OperaTitleCleaner.title("[1080P]样例剧目甲.夸克网盘.4K.HEVC.rmvb"))
        assertEquals("样例剧目乙",OperaTitleCleaner.title("《样例剧目乙》【高清】.flv"))
    }
    @Test fun override() {
        assertEquals("潮剧精选", OperaTitleCleaner.title("123.wmv"," 潮剧精选 "))
    }
    @Test fun tags() {
        val parsed = MediaFilenameParser.parse("样例剧集.S02E05.4K.DV.HDR10.mkv")
        assertEquals("样例剧集",parsed.title)
        assertEquals(2,parsed.season)
        assertEquals(5,parsed.number)
        assertEquals(listOf("4K","DV","HDR"),parsed.tags)
    }
    @Test fun chineseNumbers() {
        for ((name,n) in mapOf("第05集" to 5,"第十二集" to 12,"第二十四集" to 24,"E03" to 3,"EP09" to 9)) {
            assertEquals(n,MediaFilenameParser.parse("样例剧集.$name.mp4").number)
        }
    }
    @Test fun movieIsNotASeries() {
        assertNull(MediaFilenameParser.parse("电影.2024.1080P.mp4").number)
    }
    @Test fun groupsSeasonsAndSorts() {
        val videos = listOf("剧.S02E01.mkv","剧.S01E03.4K.mkv","剧.S01E01.mkv","其他.mp4")
            .mapIndexed { i,n -> Entry(CINEMA,i.toString(),"root",n) }
        val shows = Catalog(videos).shows(CINEMA,setOf("root"))
        assertEquals(2,shows.size)
        assertEquals(listOf("2","1","0"),shows.single { it.title=="剧" }.episodes.map { it.fid })
    }
    @Test fun numericFolder() {
        val folder = Entry(CINEMA,"dir","root","电视剧",true)
        val shows = Catalog(listOf(folder,Entry(CINEMA,"1","dir","01.mp4"),Entry(CINEMA,"2","dir","02.mp4")))
            .shows(CINEMA,setOf("root"))
        assertEquals("电视剧",shows.single().title)
    }
    @Test fun operaCuration() {
        val rows = listOf("a","b","c","d").map { Entry(OPERA,it,"0","$it.mp4") }
        val data = Catalog(rows, mapOf("a" to Watch("a",12_000,20_000)),
            mapOf("c" to Curation("c","常看",true), "b" to Curation("b",hidden=true)))
        val shows = data.shows(OPERA,setOf("0"))
        assertEquals(listOf("d","常看","a"),shows.map { it.title })
        assertEquals("常看", shows.single { it.pinned }.title)
        assertEquals("c", shows.sortedWith(hotComparator()).first().id)
        assertEquals(4,data.shows(OPERA,setOf("0"),true).size)
    }
    @Test fun operaFolderOrder() {
        val folder = Entry(OPERA,"f","root","样例合集",true)
        val entries = listOf(folder,Entry(OPERA,"2","f","下集.flv"),Entry(OPERA,"1","f","上集.flv"))
        val show = Catalog(entries).shows(OPERA,setOf("root")).single()
        assertEquals("样例合集",show.title)
        assertEquals("1",show.episodes.first().fid)
    }
    private val sony = Input("com.sony.dtv.tvinput.external/.ExternalTvInputService/demo", "HDMI-1")
    @Test fun opaqueHardwareNumbersAreNotPortNumbers() {
        val opaque = sony.copy(id = sony.id + "/HW1", label = "Receiver")
        assertNull(HdmiPolicy.select(listOf(opaque), "", 1))
        assertEquals(opaque, HdmiPolicy.select(listOf(opaque), opaque.id, 1))
        assertNull(HdmiPolicy.select(listOf(sony), "missing", 1))
        assertNull(HdmiPolicy.select(listOf(sony), "", 2))
        assertEquals(sony, HdmiPolicy.select(listOf(sony), "", 1))
    }
    @Test fun preferSonyExternalWhenTwoServicesExposeSamePort() {
        val other = Input("id2","HDMI 1")
        assertEquals(sony,HdmiPolicy.select(listOf(other,sony),"",1))
        assertEquals(other,HdmiPolicy.select(listOf(other,sony),"id2",1))
    }
    @Test fun hdmiPortBoundary() {
        val one = Input("id","HDMI 1")
        val ten = Input("id10","HDMI 10")
        assertNull(HdmiPolicy.select(listOf(ten),"",1))
        assertEquals(one,HdmiPolicy.select(listOf(ten,one),"",1))
        assertNull(HdmiPolicy.select(listOf(one,one.copy(id="z")),"",1))
    }
    @Test fun fallbackOrder() = runBlocking {
        assertTrue(HdmiPolicy.switch(sony,{true},{error("must skip RPC")}))
        assertTrue(HdmiPolicy.switch(sony,{false},{true}))
        assertFalse(HdmiPolicy.switch(null,{error("missing")},{false}))
    }
    @Test fun onlyColorKeys() {
        val keys = Settings().keys
        assertEquals("opera", shortcut(184,keys))
        for (code in 0..320) if (code !in 183..185) assertNull(shortcut(code,keys))
    }
    @Test fun oneShortcutPerPressAndConsumeMatchingRelease() {
        val events = mutableListOf<String>()
        val handler = ColorKeyHandler { events.add(it) }
        val keys = Settings().keys
        for (code in 183..185) {
            assertTrue(handler.handle(code, 0, 0, keys))
            assertTrue(handler.handle(code, 0, 2, keys))
            assertTrue(handler.handle(code, 1, 0, keys))
            assertFalse(handler.handle(code, 1, 0, keys))
        }
        assertEquals(listOf("tv", "opera", "cinema"), events)
    }
    @Test fun unmappedAndFailedShortcutsPassThrough() {
        val handler = ColorKeyHandler { false }
        for (code in listOf(3,4,19,23,24,25,26,183,184,185,186)) {
            assertFalse(handler.handle(code, 0, 0, Settings().keys))
            assertFalse(handler.handle(code, 1, 0, Settings().keys))
        }
    }
    @Test fun settingsOpeningPressCannotTriggerRefresh() {
        for (ok in listOf(23, 66, 160)) {
            val guard = OpeningPress()
            assertTrue(guard.consume(ok, 0, 3))
            assertFalse(guard.consume(20, 0, 0))
            assertTrue(guard.consume(ok, 1, 0))
            assertFalse(guard.consume(ok, 0, 0))
            assertFalse(guard.consume(ok, 1, 0))
            assertFalse(OpeningPress().consume(ok, 0, 0))
        }
    }
}
