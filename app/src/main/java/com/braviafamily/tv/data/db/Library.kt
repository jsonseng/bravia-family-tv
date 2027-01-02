package com.braviafamily.tv.data.db

import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.braviafamily.tv.data.repository.video
import kotlinx.coroutines.flow.Flow

const val OPERA = "opera"
const val CINEMA = "cinema"

@Entity(primaryKeys = ["kind", "fid"])
data class Entry(
    val kind: String, val fid: String, val parent: String, val name: String,
    val folder: Boolean = false, val thumbnail: String = "", val duration: Long = 0,
    @ColumnInfo(defaultValue = "0") val updatedAt: Long = 0L,
    @ColumnInfo(defaultValue = "0") val createdAt: Long = 0L,
    @ColumnInfo(defaultValue = "0") val firstSeenAt: Long = 0L
)
@Entity
data class Watch(
    @PrimaryKey val fid: String, val position: Long, val duration: Long,
    val updated: Long = System.currentTimeMillis(), val ended: Boolean = false,
    @ColumnInfo(defaultValue = "0") val playCount: Int = 0,
    @ColumnInfo(defaultValue = "0") val completedCount: Int = 0
)
@Entity
data class Curation(
    @PrimaryKey val fid: String, val title: String = "", val pinned: Boolean = false,
    val hidden: Boolean = false
)
@Entity
data class Movie(
    @PrimaryKey val title: String, val poster: String, val backdrop: String,
    val overview: String, val year: String, val rating: String
)

data class SeenEntry(val fid: String, val firstSeenAt: Long)

internal fun preserveFirstSeen(items: List<Entry>, previous: List<SeenEntry>, now: Long): List<Entry> {
    val seen = previous.associate { it.fid to it.firstSeenAt }
    return items.map { file ->
        val time = seen[file.fid] ?: if (seen.isNotEmpty() && file.video) now else 0L
        if (file.firstSeenAt == time) file else file.copy(firstSeenAt = time)
    }
}

// Save events carry deltas. Only the transaction that owns the row can merge them.
data class ProgressUpdate(val watch: Watch, val incrementPlay: Boolean = false, val incrementCompleted: Boolean = false) {
    fun merge(old: Watch?): Watch {
        fun add(n: Int, increment: Boolean) = if (increment && n < Int.MAX_VALUE) n + 1 else n
        val completed = add(old?.completedCount ?: 0, incrementCompleted)
        return watch.copy(playCount = maxOf(completed, add(old?.playCount ?: 0, incrementPlay)), completedCount = completed)
    }
}

@Dao
abstract class Library {
    @Query("SELECT * FROM Entry") abstract fun entries(): Flow<List<Entry>>
    @Query("SELECT * FROM Watch ORDER BY updated DESC") abstract fun watched(): Flow<List<Watch>>
    @Query("SELECT * FROM Curation") abstract fun curated(): Flow<List<Curation>>
    @Query("SELECT * FROM Movie") abstract fun movies(): Flow<List<Movie>>
    @Query("SELECT * FROM Watch") abstract suspend fun history(): List<Watch>
    @Query("SELECT * FROM Curation") abstract suspend fun overrides(): List<Curation>
    @Query("DELETE FROM Entry WHERE kind = :kind") protected abstract suspend fun clearKind(kind: String)
    @Query("SELECT * FROM Curation WHERE fid = :id") protected abstract suspend fun edit(id: String): Curation?
    @Query("DELETE FROM Curation WHERE fid = :id") protected abstract suspend fun removeEdit(id: String)
    @Transaction open suspend fun togglePinned(id: String) {
        val current = edit(id) ?: Curation(id)
        if (current.pinned && current.title.isEmpty() && !current.hidden) removeEdit(id)
        else save(current.copy(pinned = !current.pinned))
    }
    @Query("DELETE FROM Watch") abstract suspend fun clearHistory()
    @Query("DELETE FROM Watch WHERE fid = :fid") abstract suspend fun forget(fid: String)
    @Query("DELETE FROM Curation") abstract suspend fun clearOverrides()
    @Upsert abstract suspend fun putEntries(items: List<Entry>)
    @Query("SELECT fid, firstSeenAt FROM Entry WHERE kind = :kind")
    protected abstract suspend fun seenEntries(kind: String): List<SeenEntry>
    @Query("SELECT * FROM Watch WHERE fid = :fid")
    protected abstract suspend fun watch(fid: String): Watch?
    @Upsert protected abstract suspend fun save(item: Watch)
    @Transaction open suspend fun saveProgress(update: ProgressUpdate) {
        save(update.merge(watch(update.watch.fid)))
    }
    @Upsert abstract suspend fun save(item: Curation)
    @Upsert abstract suspend fun save(item: Movie)
    @Transaction open suspend fun replaceKind(kind: String, items: List<Entry>) {
        require((kind == OPERA || kind == CINEMA) && items.all { it.kind == kind })
        val rows = preserveFirstSeen(items, seenEntries(kind), System.currentTimeMillis())
        clearKind(kind)
        putEntries(rows)
    }
    @Transaction open suspend fun restore(history: List<Watch>, overrides: List<Curation>) {
        clearHistory()
        clearOverrides()
        history.forEach { save(it) }
        overrides.forEach { save(it) }
    }
}

val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE Entry ADD COLUMN updatedAt INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE Entry ADD COLUMN createdAt INTEGER NOT NULL DEFAULT 0")
    }
}

val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE Entry ADD COLUMN firstSeenAt INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE Watch ADD COLUMN playCount INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE Watch ADD COLUMN completedCount INTEGER NOT NULL DEFAULT 0")
        db.execSQL("UPDATE Watch SET playCount = CASE WHEN ended = 1 OR position > 0 THEN 1 ELSE 0 END, " +
            "completedCount = CASE WHEN ended = 1 THEN 1 ELSE 0 END")
    }
}

@Database(entities = [Entry::class, Watch::class, Curation::class, Movie::class], version = 3)
abstract class FamilyDatabase : RoomDatabase() {
    abstract fun library(): Library
}
