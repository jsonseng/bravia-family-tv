package com.braviafamily.tv

import com.braviafamily.tv.data.db.*
import com.braviafamily.tv.data.prefs.*
import com.braviafamily.tv.data.repository.*
import com.braviafamily.tv.ui.operaMeta
import com.google.gson.Gson
import org.junit.Assert.*
import org.junit.Test

class OperaLibraryTest {
    private val root = Root("root", "目录")
    private val files = listOf(
        Entry(OPERA, "z", "root", "子.mp4", createdAt = 500),
        Entry(OPERA, "pin", "root", "丁.mp4", createdAt = 10),
        Entry(OPERA, "seen", "root", "丙.mp4", updatedAt = 200),
        Entry(OPERA, "album", "root", "合集", true),
        Entry(OPERA, "part1", "album", "01_测试甲_甲.mp4", createdAt = 50),
        Entry(OPERA, "part2", "album", "02_测试乙_ABC.mp4", createdAt = 400)
    )
    private val data = Catalog(files, mapOf(
        "part1" to Watch("part1", 20_000, 40_000, 10),
        "part2" to Watch("part2", 40_000, 40_000, 50, true),
        "seen" to Watch("seen", 30, 30, 45, true)
    ), mapOf("pin" to Curation("pin", "安", true)))

    @Test fun allOrdersAndStableTies() {
        fun ids(mode: OperaSort) = data.shows(OPERA, setOf(root.fid), sort = mode).map { it.id }
        assertEquals(listOf("z", "pin", "album", "seen"), ids(OperaSort.SMART))
        assertEquals(listOf("z", "album", "seen", "pin"), ids(OperaSort.RECENT_ADDED))
        assertEquals(listOf("pin", "seen", "album", "z"), ids(OperaSort.TITLE))
        val ties = Catalog(listOf(files.first(), files.first().copy(fid = "a")))
        assertEquals(listOf("a","z"), ties.shows(OPERA, setOf(root.fid)).map { it.id })
        assertEquals(OperaSort.SMART, Gson().fromJson("{}", Settings::class.java).operaSort)
        assertEquals(OperaSort.SMART, OperaSort.SMART.next().next().next().next())
    }

    @Test fun groupKeepsLastWatchButResumesUnfinishedEpisodeAndSearchesOriginal() {
        val shows = data.shows(OPERA, setOf(root.fid))
        val album = shows.single { it.id == "album" }
        assertEquals(50L, album.lastWatchedAt)
        assertEquals("part1", album.resume.fid)
        assertEquals("album", shows.upNext().single().id)
        assertTrue(album.matches("测 试甲"))
        assertTrue(album.matches("测试乙abc"))
        assertTrue(album.operaMeta("测试乙").contains("测试乙"))
        assertFalse(album.matches("无匹配"))
        assertTrue(shows.single { it.pinned }.matches("安"))
        assertTrue(shows.single { it.pinned }.matches("丁.mp4"))
        val finished = data.copy(watches = data.watches - "part1")
        assertEquals("part1", finished.shows(OPERA, setOf(root.fid)).single { it.id == "album" }.resume.fid)
    }

    @Test fun folderOrderingAndAncestryAreDeterministic() {
        val folders = FolderIndex(OPERA, files.reversed(), data.shows(OPERA, setOf(root.fid)), listOf(root))
        assertEquals(listOf("album","seen","pin","z"), folders.children("root").map { it.fid })
        assertEquals(listOf("album","root"), folders.lineage("album"))
        assertTrue(folders.lineage("missing").isEmpty())
    }

    @Test fun scanIsScopedAndRejectsPartialOrForeignResults() {
        val visited = mutableListOf<String>()
        val scanned = scanChannel(OPERA, listOf(root), { parent ->
            visited.add(parent)
            files.filter { it.parent == parent }
        }, {})
        assertEquals(listOf("root","album"), visited)
        assertTrue(scanned.all { it.kind == OPERA })
        assertEquals(files.size + 1, scanned.size)
        assertThrows(IllegalStateException::class.java) {
            scanChannel(OPERA, listOf(root), { listOf(files.first().copy(kind = CINEMA)) }, {})
        }
        assertThrows(IllegalArgumentException::class.java) { scanChannel(OPERA, emptyList(), { files }, {}) }
    }

    @Test fun independentCooldownAndVisibleManualJoin() {
        for (cooldown in listOf(20_000L, 30_000L, 60_000L)) {
            assertFalse(syncDue(100, 100 + cooldown, cooldown))
            assertTrue(syncDue(100, 101 + cooldown, cooldown))
            assertTrue(syncDue(0, 10, cooldown))
        }
        val opera = ChannelSync(100)
        val cinema = ChannelSync(200)
        assertTrue(opera.begin(false))
        assertFalse(opera.begin(false))
        assertFalse(opera.begin(true))
        assertTrue(opera.updates.value.manual)
        assertFalse(cinema.updates.value.busy)
        opera.fail()
        assertTrue(opera.updates.value.failed)
        assertEquals(100L, opera.updates.value.lastSuccess)
        assertTrue(opera.begin(false))
        opera.fail()
        assertFalse(opera.updates.value.failed)
        assertTrue(opera.updates.value.message.isEmpty())
        assertEquals(200L, cinema.updates.value.lastSuccess)
    }
}
