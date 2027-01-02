package com.braviafamily.tv

import com.braviafamily.tv.data.db.*
import com.braviafamily.tv.data.repository.isMeaningfullyWatched
import com.braviafamily.tv.player.PlaybackCounter
import com.braviafamily.tv.player.playThresholdMs
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ProgressTest {
    // Exercise the production DAO transaction bodies, with in-memory rows instead of Android Room.
    private class Rows : Library() {
        val files = mutableListOf<Entry>()
        val records = mutableMapOf<String, Watch>()
        override fun entries() = emptyFlow<List<Entry>>()
        override fun watched() = emptyFlow<List<Watch>>()
        override fun curated() = emptyFlow<List<Curation>>()
        override fun movies() = emptyFlow<List<Movie>>()
        override suspend fun history() = records.values.toList()
        override suspend fun overrides() = emptyList<Curation>()
        override suspend fun clearKind(kind: String) { files.removeAll { it.kind == kind } }
        override suspend fun seenEntries(kind: String) = files.filter { it.kind == kind }.map { SeenEntry(it.fid, it.firstSeenAt) }
        override suspend fun watch(fid: String) = records[fid]
        override suspend fun edit(id: String): Curation? = null
        override suspend fun removeEdit(id: String) = Unit
        override suspend fun clearHistory() = records.clear()
        override suspend fun forget(fid: String) { records.remove(fid) }
        override suspend fun clearOverrides() = Unit
        override suspend fun putEntries(items: List<Entry>) { files.addAll(items) }
        override suspend fun save(item: Watch) { records[item.fid] = item }
        override suspend fun save(item: Curation) = Unit
        override suspend fun save(item: Movie) = Unit
    }

    private val file = Entry(OPERA, "a", "root", "戏.mp4", duration = 120_000)

    @Test fun firstSyncPreservesLegacyZeroAndOnlyNewVideosGetLocalTime() = runBlocking {
        val db = Rows()
        db.replaceKind(OPERA, listOf(file.copy(firstSeenAt = 999)))
        assertEquals(0L, db.files.single().firstSeenAt)
        db.files.add(file.copy(fid = "old", firstSeenAt = 77))
        val start = System.currentTimeMillis()
        val batch = listOf(file, file.copy(fid = "old"), file.copy(fid = "b"),
            file.copy(fid = "folder", folder = true), file.copy(fid = "s", name = "戏.srt"))
        db.replaceKind(OPERA, batch)
        val seen = db.files.associate { it.fid to it.firstSeenAt }
        assertTrue(seen.getValue("b") in start..System.currentTimeMillis())
        assertEquals(77L, seen.getValue("old"))
        for (id in listOf("a", "folder", "s")) assertEquals(0L, seen.getValue(id))
        db.replaceKind(OPERA, batch.map { it.copy(updatedAt = 421, firstSeenAt = 999) })
        assertEquals(seen, db.files.associate { it.fid to it.firstSeenAt })
        db.replaceKind(CINEMA, listOf(file.copy(kind = CINEMA, fid = "b")))
        assertEquals(0L, db.files.last().firstSeenAt)
        assertEquals(6, db.files.size)
    }

    @Test fun repeatedSavesPauseSeekFinishAndReplayCountOncePerActualSession() = runBlocking {
        val db = Rows()
        repeat(2) { n ->
            val counter = PlaybackCounter()
            suspend fun step(now: Long, position: Long, playing: Boolean, ended: Boolean = false, save: Boolean = true) {
                val progress = Watch("a", position, file.duration, now, ended)
                counter.update(now, playing, progress, save, naturalEnd = ended)?.let { db.saveProgress(it) }
            }
            step(0, 0, true)
            step(10_000, 10_000, true)
            step(11_000, 85_000, false)
            step(45_000, 85_000, true)
            step(48_999, 88_999, true)
            assertEquals(n, db.records.getValue("a").playCount)
            step(49_000, 89_000, true, save = false)
            step(59_000, 99_000, true)
            step(69_000, 109_000, true)
            assertEquals(n + 1, db.records.getValue("a").playCount)
            assertEquals(n, db.records.getValue("a").completedCount)
            repeat(4) { step(80_000L + it, 120_000, false, true) }
            val watch = db.records.getValue("a")
            assertEquals(n + 1, watch.playCount)
            assertEquals(n + 1, watch.completedCount)
            assertEquals(80_003, watch.updated)
        }
    }

    @Test fun accidentalVisitDoesNotCountAndRoutineSaveNeverResetsOldCounts() {
        val counter = PlaybackCounter()
        val initial = Watch("a", 0, 120_000)
        assertNull(counter.update(0, true, initial, false))
        val visit = counter.update(1200, false, initial.copy(position = 1200), true)!!
        assertFalse(file.isMeaningfullyWatched(visit.merge(null)))
        assertEquals(0, visit.merge(null).playCount)
        val saved = visit.merge(initial.copy(playCount = 8, completedCount = 6))
        assertEquals(8, saved.playCount)
        assertEquals(6, saved.completedCount)
        assertEquals(1, ProgressUpdate(initial, incrementCompleted = true).merge(null).playCount)
        assertEquals(Int.MAX_VALUE, ProgressUpdate(initial, true, true).merge(
            initial.copy(playCount = Int.MAX_VALUE, completedCount = Int.MAX_VALUE)).playCount)
    }

    @Test fun shortClipsAndNaturalEndBeforeThreshold() {
        assertEquals(15_000L, playThresholdMs(0))
        assertEquals(1_000L, playThresholdMs(400))
        assertEquals(2_000L, playThresholdMs(5_000))
        assertEquals(3_000L, playThresholdMs(29_999))
        assertEquals(15_000L, playThresholdMs(30_000))
        for (duration in listOf(400L, 180_000L)) {
            val c = PlaybackCounter()
            val watch = Watch("a", duration - 200, duration)
            c.update(0, true, watch, false)
            val ended = watch.copy(position = duration, ended = true)
            val first = c.update(200, false, ended, true, naturalEnd = true)!!
            assertTrue(first.incrementPlay && first.incrementCompleted)
            val last = c.update(300, false, ended, true, naturalEnd = true)!!
            assertFalse(last.incrementPlay || last.incrementCompleted)
        }
        val clip = Watch("a", 1, 5_000)
        val c = PlaybackCounter()
        c.update(0, true, clip, false)
        assertNull(c.update(1_999, true, clip, false))
        assertTrue(c.update(2_000, true, clip, false)!!.incrementPlay)
    }

    @Test fun jumpingStraightToEndAndSubsequentSavesDoNotInventANaturalCompletion() {
        val c = PlaybackCounter()
        val initial = Watch("a", 0, 90_000)
        c.update(0, true, initial, false)
        val ended = initial.copy(position = 90_000, ended = true)
        repeat(3) {
            val update = c.update(500L + it, false, ended, true)!!
            assertFalse(update.incrementPlay)
            assertFalse(update.incrementCompleted)
        }
    }
}
