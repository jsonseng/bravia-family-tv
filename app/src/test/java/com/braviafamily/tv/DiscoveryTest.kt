package com.braviafamily.tv

import com.braviafamily.tv.data.db.*
import com.braviafamily.tv.data.prefs.OperaSort
import com.braviafamily.tv.data.repository.*
import com.braviafamily.tv.ui.*
import com.braviafamily.tv.ui.theme.BadgeTone
import org.junit.Assert.*
import org.junit.Test

class DiscoveryTest {
    private val now = 1_800_000_000_000L
    private val cutoff = now - NEW_WINDOW_MS
    private fun entry(id: String, date: Long = 0, kind: String = OPERA) =
        Entry(kind, id, "root", "$id.mp4", duration = 90_000, createdAt = date)
    private fun done(id: String, n: Int = 1, updated: Long = now) =
        Watch(id, 90_000, 90_000, updated, true, n, n)
    private fun partial(id: String, updated: Long = now) = Watch(id, 25_000, 90_000, updated)
    private fun album(counts: List<Int>, kind: String = OPERA, pinned: Boolean = false): Show {
        val files = counts.indices.map { entry("e$it", now, kind) }
        val watches = counts.mapIndexedNotNull { i, n -> if (n > 0) done("e$i", n, now - i) else null }
        return Show("album", "戏", files, pinned, watches.firstOrNull(), emptyList(), watches.associateBy { it.fid })
    }

    @Test fun meaningfulThresholdsIgnoreAccidentalVisitsButRespectActualPlays() {
        val file = entry("f")
        assertFalse(file.isMeaningfullyWatched(null))
        assertFalse(file.isMeaningfullyWatched(Watch("f", 9_999, 0)))
        assertTrue(file.isInProgress(Watch("f", 10_000, 0)))
        assertFalse(file.isInProgress(Watch("f", 2_999, 29_999)))
        assertTrue(file.isInProgress(Watch("f", 3_000, 29_999)))
        assertFalse(file.isInProgress(Watch("f", 3_000, 30_000)))
        assertTrue(file.copy(duration = 12_000).isInProgress(Watch("f", 3_000, 0)))
        assertTrue(file.isMeaningfullyWatched(Watch("f", 0, 0, ended = true)))
        assertTrue(file.isMeaningfullyWatched(Watch("f", 1, 0, playCount = 1)))
        assertFalse(file.isInProgress(done("f")))
    }

    @Test fun freshWindowIncludesBoundaryAndFutureButNotUnknownOrUnrelatedUpdates() {
        val files = listOf(entry("edge", cutoff), entry("old", cutoff - 1).copy(updatedAt = now),
            entry("future", now + 60_000), entry("unknown"), entry("fallback").copy(updatedAt = cutoff),
            entry("local", cutoff - 1).copy(firstSeenAt = now))
        val shows = Catalog(files).shows(OPERA, setOf("root"), nowMillis = now)
        assertEquals(setOf("edge","future","fallback","local"), shows.filter { it.isNewUnwatched(now) }.map { it.id }.toSet())
        assertTrue(shows.all { it.isUnwatched })
        assertEquals(now, shows.single { it.id == "local" }.freshAddedAt)
        assertEquals(cutoff - 1, shows.single { it.id == "old" }.freshAddedAt)
    }

    @Test fun bingeWatchingDoesNotBecomeFrequentUntilOneEpisodeRepeats() {
        for (kind in listOf(OPERA, CINEMA)) {
            val binge = album(List(20) { 1 }, kind)
            assertEquals(20, binge.totalPlays)
            assertEquals(1, binge.maxEpisodePlays)
            assertEquals(0, binge.totalReplays)
            assertFalse(binge.isFrequent)
            assertNull(binge.posterBadge(now))
            val popular = album(listOf(1, 3, 2, 0), kind)
            assertEquals(6, popular.totalPlays)
            assertEquals(3, popular.totalReplays)
            assertTrue(popular.isFrequent)
            assertEquals("热门 · 重看 3 次", popular.posterBadge(now)?.text)
            assertEquals("热门 · 2 遍", album(listOf(2), kind).posterBadge(now)?.text)
        }
    }

    @Test fun badgesAreExclusiveAndPartialSeriesGetNewEpisodeBadge() {
        for (kind in listOf(OPERA, CINEMA)) {
            val show = album(listOf(1, 0), kind)
            assertEquals(1, show.unwatchedEpisodeCount)
            assertTrue(show.hasNewUnwatchedEpisode(now))
            assertFalse(show.hasNewUnwatchedEpisode(now + NEW_WINDOW_MS + 1))
            assertEquals(BadgeTone.NewEpisode, show.posterBadge(now)?.tone)
            assertEquals(BadgeTone.Fresh, album(listOf(0), kind).posterBadge(now)?.tone)
            assertEquals(BadgeTone.Unseen, album(listOf(0), kind).posterBadge(now + NEW_WINDOW_MS + 1)?.tone)
            assertEquals(BadgeTone.Frequent, album(listOf(2, 0), kind).posterBadge(now)?.tone)
            assertTrue(show.operaMeta("e1", now).startsWith("匹配 · e1"))
            assertTrue(show.cinemaMeta("e1", now).startsWith("匹配 · e1"))
        }
        assertEquals("★ 常看 · 未看", album(listOf(0), pinned = true).posterBadge(now)?.text)
        assertEquals("★ 常看", album(listOf(1), pinned = true).posterBadge(now)?.text)
        assertEquals("★ 常看 · 重看 2 次", album(listOf(2, 2), pinned = true).posterBadge(now)?.text)
        assertEquals("★ 常看 · 3 遍", album(listOf(3), pinned = true).posterBadge(now)?.text)
    }

    @Test fun belowOnePercentUsesClockInsteadOfZeroOnBothChannels() {
        val watch = Watch("e0", 18_000, 7_200_000, now)
        assertEquals("上次看到 00:18", watch.resumeLabel())
        assertEquals("上次看到 01:05", watch.copy(position = 65_000).resumeLabel())
        assertEquals("上次看到 01:11", watch.copy(position = 71_999).resumeLabel())
        assertEquals("上次看到 1%", watch.copy(position = 72_000).resumeLabel())
        assertEquals("上次看到 10%", watch.copy(position = 720_000).resumeLabel())
        assertEquals("00:18", watch.copy(duration = 0).progressLabel())
        for (kind in listOf(OPERA, CINEMA)) {
            val show = Catalog(listOf(entry("e0", kind = kind)), mapOf("e0" to watch)).shows(kind, setOf("root")).single()
            assertEquals("已看 00:18", show.compactMeta())
            assertEquals("看到 00:18 · 上次观看 今天", show.operaMeta("", now))
            assertEquals(show.operaMeta("", now), show.cinemaMeta("", now))
        }
    }

    @Test fun smartOrderAndIndependentAlternativesApplyToBothChannels() {
        for (kind in listOf(OPERA, CINEMA)) {
            val files = listOf("a","b","c","d","e","f","g").mapIndexed { i, id ->
                entry(id, if (i < 2) now - i else cutoff - i, kind)
            }
            val history = listOf(partial("d"), done("e",2), done("f",1), done("g",1,now - 50))
            val catalog = Catalog(files.reversed(), history.associateBy { it.fid })
            fun ids(sort: OperaSort) = catalog.shows(kind, setOf("root"), sort = sort, nowMillis = now).map { it.id }
            assertEquals(listOf("a","b","c","d","e","f","g"), ids(OperaSort.SMART))
            assertEquals("e", ids(OperaSort.MOST_PLAYED).first())
            assertEquals(files.map { it.fid }, ids(OperaSort.RECENT_ADDED))
            assertEquals(files.map { it.fid }, ids(OperaSort.TITLE))
        }
        assertEquals(listOf("未看优先","最新收录","常看热度","按片名"), OperaSort.entries.map { it.label })
    }

    @Test fun hotComparatorBreaksTiesByPinReplaysPeakTotalTimeTitleAndId() {
        val input = listOf(album(listOf(2, 2)).copy(id = "lowerPeak"),
            album(listOf(3, 1)).copy(id = "morePlays"), album(listOf(3)).copy(id = "peak"),
            album(listOf(1), pinned = true).copy(id = "pin"), album(listOf(5)).copy(id = "most"))
        assertEquals(listOf("pin","most","morePlays","peak","lowerPeak"), input.sortedWith(hotComparator()).map { it.id })
        fun single(id: String, title: String, time: Long) =
            Show(id, title, listOf(entry(id)), false, done(id, 2, time), emptyList())
        val ties = listOf(single("a","阿",0), single("c","安",1), single("d","丁",1), single("b","安",1))
        assertEquals(listOf("b","c","d","a"), ties.sortedWith(hotComparator()).map { it.id })
    }

    @Test fun smartResumePrefersRealProgressThenNextUnseenThenFirst() {
        val files = (1..4).map { entry("$it") }
        fun target(vararg history: Watch) = Show("r", "戏", files, false, history.maxByOrNull { it.updated },
            emptyList(), history.associateBy { it.fid }).smartResume
        assertEquals(ResumeTarget(files[0], true), target())
        assertEquals(ResumeTarget(files[0], true), target(*files.map { done(it.fid) }.toTypedArray()))
        assertEquals(ResumeTarget(files[2], true, true), target(done("1"), done("2", updated = now - 100)))
        assertEquals(ResumeTarget(files[1], false), target(partial("1", now - 50), partial("2", now - 10), done("3")))
        assertEquals(ResumeTarget(files[0], true), target(Watch("2", 200, 90_000)))
    }
}
