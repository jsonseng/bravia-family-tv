package com.braviafamily.tv

import com.braviafamily.tv.data.db.*
import com.braviafamily.tv.data.repository.*
import com.braviafamily.tv.player.*
import org.junit.Assert.*
import org.junit.Test
import kotlinx.coroutines.*

class PlaybackQueueTest {
    private fun file(id: String, name: String = id, parent: String = "r", kind: String = OPERA) =
        Entry(kind, id, parent, "$name.mp4")
    private val root = setOf("r")
    private val one = file("a", "开场")
    private val two = file("b", "第二出")
    private val three = file("c", "压轴")
    private val folder = Entry(OPERA, "d", "r", "剧目", folder = true)
    private val part1 = file("p1","剧目上集","d")
    private val part2 = file("p2","剧目下集","d")
    private val files = listOf(one, two, three, folder, part2, part1)
    private val shows = Catalog(files).shows(OPERA, root)
    private fun byId(id: String) = shows.single { it.id == id }
    private val row = listOf(byId("b"), byId("d"), byId("a"), byId("c"))
    private val source = QueueSource.row("全部潮剧", row)
    private fun PlaybackQueue.ids() = items.map { it.file.fid }

    @Test fun singleFileOperaStartsAtSelectedItemAndKeepsOriginalRowAfterReorder() {
        val queue = PlaybackQueue.build(shows, two, source)!!
        assertEquals(listOf("b","p1","p2","a","c"), queue.ids())
        val live = shows.reversed().visibleItems()
        assertEquals("p1", queue.next(queue.indexOf(two.key), live)?.file?.fid)
        assertEquals("c", queue.next(queue.indexOf(one.key), live)?.file?.fid)
        assertNull(queue.next(queue.indexOf(three.key), live))
        assertNull(queue.next(queue.indexOf(file("missing").key), live))
        assertNull(PlaybackQueue.build(shows, file("missing"), source))
        assertTrue(queue.spansShows)
    }

    @Test fun detailLeadsWithAllEpisodesThenRemainingSourceOnce() {
        val queue = PlaybackQueue.build(shows, part2, source, fromDetail = true)!!
        assertEquals(listOf("p1","p2","b","a","c"), queue.ids())
        val item = queue.items[queue.indexOf(part2.key)]
        assertEquals("d", item.showId)
        assertEquals("剧目", item.showTitle)
        assertEquals(1, item.episodeIndexInShow)
        assertEquals(2, item.showEpisodeCount)
        assertEquals("b", queue.next(1, shows.visibleItems())?.file?.fid)
        val duplicate = QueueSource.row("常看热门", row + row)
        assertEquals(5, PlaybackQueue.build(shows, one, duplicate)!!.items.size)
    }

    @Test fun searchTargetsMatchingEpisodeEvenWhenTheShowResumesSomewhereElse() {
        val match = byId("d").matchedEpisode("剧目 下集")!!
        assertEquals(part1.key, byId("d").resume.key)
        val queue = PlaybackQueue.build(shows, match, QueueSource.row("搜索", row.take(2)))!!
        assertEquals(listOf("b","p1","p2"), queue.ids())
        assertEquals(2, queue.indexOf(match.key))
        assertNull(queue.next(2, shows.visibleItems()))
    }

    @Test fun homeAndGreenKeyUseSmartOperaOnlyEvenWithSameFidInCinema() {
        val cinema = Catalog(listOf(one.copy(kind = CINEMA), file("foreign", kind = CINEMA))).shows(CINEMA, root)
        val queue = PlaybackQueue.build(shows.reversed() + cinema, part1)!!
        assertEquals(listOf("p1","p2") + shows.filterNot { it.id == "d" }.map { it.resume.fid }, queue.ids())
        assertTrue(queue.items.all { it.file.kind == OPERA })
        assertEquals(-1, queue.indexOf(FileKey(CINEMA, "a")))
        assertNull(PlaybackQueue.build(shows, one.copy(kind = CINEMA)))
    }

    @Test fun directoryUsesNaturalOrderInBothChannelsAndSkipsFoldersSubtitlesAndOtherParents() {
        for (kind in listOf(OPERA, CINEMA)) {
            val nums = listOf("10","2","1").map { file(it, "剧名第${it}集", "d", kind) }
            val rows = listOf(folder.copy(kind = kind), one.copy(kind = kind),
                Entry(kind, "s", "d", "剧名第1集.srt")) + nums
            val channel = Catalog(rows).shows(kind, root)
            val queue = PlaybackQueue.build(channel, nums[1], QueueSource("目录浏览", directory = "d"))!!
            assertEquals(listOf("1","2","10"), queue.ids())
            assertEquals(1, queue.indexOf(nums[1].key))
        }
        val parts = PlaybackQueue.build(shows, part1, QueueSource("目录浏览", directory = "d"))!!
        assertEquals(listOf("p1","p2"), parts.ids())
        val direct = Catalog(listOf(part2, part1)).shows(OPERA, setOf("d"))
        assertEquals(2, direct.size)
        assertEquals(parts.ids(), PlaybackQueue.build(direct, part1, QueueSource("目录浏览", directory = "d"))!!.ids())
    }

    @Test fun cinemaRestrictsNonDirectoryPlaybackToTheCurrentShow() {
        val film = file("film", kind = CINEMA)
        val episodes = listOf("10","2","1").map { file(it,"剧.S01E$it", kind = CINEMA) }
        val channel = Catalog(listOf(film) + episodes).shows(CINEMA, root)
        val rowSource = QueueSource.row("推荐", channel)
        val single = PlaybackQueue.build(channel, film, rowSource, true)!!
        assertEquals(listOf("film"), single.ids())
        assertFalse(single.spansShows)
        assertNull(single.next(0, channel.visibleItems()))
        val series = PlaybackQueue.build(channel, episodes[1], rowSource)!!
        assertEquals(listOf("1","2","10"), series.ids())
        assertEquals("10", series.next(1, channel.visibleItems())?.file?.fid)
        assertNull(series.next(2, channel.visibleItems()))
    }

    @Test fun reindexedFileUsesStableKeyAndLatestMetadataWithoutWrapping() {
        val updated = part2.copy(updatedAt = 99, thumbnail = "changed")
        val live = Catalog(files - part2 + updated, edits = mapOf("d" to Curation("d", "更名"))).shows(OPERA, root)
        val queue = PlaybackQueue.build(live, part2, source, fromDetail = true)!!
        assertEquals(1, queue.indexOf(part2.key))
        assertEquals(1, queue.indexOf(updated.key))
        assertEquals(updated, queue.items[1].file)
        assertEquals("更名", queue.items[1].showTitle)
        assertEquals("b", queue.next(1, live.visibleItems())?.file?.fid)
        assertNull(PlaybackQueue.build(shows, one, QueueSource.row("搜索", row.take(2))))
    }

    @Test fun disappearingOrHiddenTargetsAreSkippedAndTheQueueStops() {
        val queue = PlaybackQueue.build(shows, two, source)!!
        val reduced = Catalog(files - one, edits = mapOf("d" to Curation("d", hidden = true))).shows(OPERA, root)
        assertEquals("c", queue.next(0, reduced.visibleItems())?.file?.fid)
        assertNull(queue.next(0, mapOf(two.key to queue.items.first())))
        assertNull(queue.next(1, emptyMap()))
        assertEquals(0L, resumePosition(Watch("c", 900, 900, ended = true), false))
        assertEquals(510L, resumePosition(Watch("c", 510, 900), false))
    }

    @Test fun promptsNeedAVisibleValidFinishedSessionAndAnAvailableSuccessor() {
        fun prompt(ended: Boolean = true, failed: Boolean = false, next: Boolean = true, visible: Boolean = true,
                   cancelled: Boolean = false, menu: Boolean = false, valid: Boolean = true) =
            shouldPrompt(ended, failed, next, visible, cancelled, menu, valid)
        assertTrue(prompt())
        assertFalse(prompt(ended = false))
        assertFalse(prompt(failed = true))
        assertFalse(prompt(next = false))
        assertFalse(prompt(visible = false))
        assertFalse(prompt(cancelled = true))
        assertFalse(prompt(menu = true))
        assertFalse(prompt(valid = false))
    }

    @Test fun backCancelsCountdownOnDownAndNextPressExitsEvenWithReplayFocused() {
        val key = PlayerBackKey()
        val countdown = playerBackAction(menuOpen = false, prompt = true)
        assertEquals(PlayerBackAction.CancelCountdown, key.down(countdown, 0))
        val ended = playerBackAction(menuOpen = false, prompt = false)
        assertNull(key.down(ended, 1))
        assertNull(key.up(cancelled = false))
        assertNull(key.down(ended, 0))
        assertEquals(PlayerBackAction.Exit, key.up(cancelled = false))
        assertNull(key.up(cancelled = false))
    }

    @Test fun menuTakesPriorityAndPlayingExitsOnlyOnceOnAnUncancelledPress() {
        val key = PlayerBackKey()
        for (prompt in listOf(false, true)) {
            assertNull(key.down(playerBackAction(menuOpen = true, prompt), 0))
            assertEquals(PlayerBackAction.CloseMenu, key.up(cancelled = false))
        }
        val playing = playerBackAction(menuOpen = false, prompt = false)
        assertNull(key.down(playing, 0))
        assertNull(key.up(cancelled = true))
        assertNull(key.down(playing, 0))
        assertNull(key.down(playing, 2))
        assertEquals(PlayerBackAction.Exit, key.up(cancelled = false))
        assertNull(key.up(cancelled = false))
    }

    @Test fun queueAndUpNextUseEpisodeNamesWithinAShowAndShowTitlesAcrossShows() {
        val first = QueueItem("d", "合集", part1, 0, 2)
        val second = first.copy(file = part2.copy(name = "02_山间来信.mp4", duration = 1_080_000), episodeIndexInShow = 1)
        val other = QueueItem("a", "下一部剧", one.copy(duration = 7_200_000), 0, 1)
        val now = 1_800_000_000_000L
        assertEquals("02 山间来信", second.titleFor(first))
        assertEquals("第 2/2 集 · 未看 · 18分钟", second.upNextMeta(first, null, now))
        val watched = Watch("p2", 19_000, 1_080_000, ended = true)
        assertEquals("第 2/2 集 · 已看 · 18分钟", second.upNextMeta(first, watched, now))
        assertEquals("下一部剧", other.titleFor(second))
        assertEquals("上次看到 00:19 · 2小时", other.upNextMeta(second, Watch("a", 19_000, 7_200_000), now))
    }

    @Test fun cancelBlocksTimerButNotManualNextAndConcurrentTriggersOnlyAdvanceOnce() {
        val cancelled = SwitchGuard()
        cancelled.cancel()
        assertFalse(cancelled.claim(true))
        assertTrue(cancelled.claim(false))
        assertFalse(cancelled.claim(true))
        for (first in listOf(true, false)) {
            val guard = SwitchGuard()
            assertTrue(guard.claim(first))
            assertFalse(guard.claim(!first))
            assertFalse(guard.claim(first))
        }
        val replay = SwitchGuard()
        replay.cancel()
        replay.allowReplay()
        assertTrue(replay.claim(true))
    }

    @Test fun countdownRunsForFiveSecondsAndLeavingDuringTheLastFrameCancels() = runBlocking {
        val frames = listOf(500L, 1_500L, 3_000L, 5_499L, 5_500L).iterator()
        val values = mutableListOf<Float>()
        var plays = 0
        nextCountdown({ frames.next() }, { values.add(it) }) { plays++ }
        assertEquals(1, plays)
        assertEquals(.8f, values.first(), .0001f)
        assertEquals(.5f, values[1], .0001f)
        assertTrue(values[2] > 0f)
        assertEquals(0f, values.last())
        val last = CompletableDeferred<Unit>()
        val delayJob = launch {
            var first = true
            nextCountdown({
                if (first) { first = false; 0L } else {
                    last.complete(Unit)
                    awaitCancellation()
                }
            }, {}) { plays++ }
        }
        withTimeout(1000) { last.await() }
        delayJob.cancelAndJoin()
        assertEquals(1, plays)
    }
}
