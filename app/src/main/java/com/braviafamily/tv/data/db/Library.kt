package com.braviafamily.tv.data.db

import androidx.room.*
import kotlinx.coroutines.flow.Flow

const val OPERA = "opera"
const val CINEMA = "cinema"

@Entity(primaryKeys = ["kind", "fid"])
data class Entry(
    val kind: String, val fid: String, val parent: String, val name: String,
    val folder: Boolean = false, val thumbnail: String = "", val duration: Long = 0
)
@Entity
data class Watch(
    @PrimaryKey val fid: String, val position: Long, val duration: Long,
    val updated: Long = System.currentTimeMillis(), val ended: Boolean = false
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

@Dao
abstract class Library {
    @Query("SELECT * FROM Entry") abstract fun entries(): Flow<List<Entry>>
    @Query("SELECT * FROM Watch ORDER BY updated DESC") abstract fun watched(): Flow<List<Watch>>
    @Query("SELECT * FROM Curation") abstract fun curated(): Flow<List<Curation>>
    @Query("SELECT * FROM Movie") abstract fun movies(): Flow<List<Movie>>
    @Query("SELECT * FROM Watch") abstract suspend fun history(): List<Watch>
    @Query("SELECT * FROM Curation") abstract suspend fun overrides(): List<Curation>
    @Query("DELETE FROM Entry") abstract suspend fun clearIndex()
    @Query("DELETE FROM Watch") abstract suspend fun clearHistory()
    @Query("DELETE FROM Watch WHERE fid = :fid") abstract suspend fun forget(fid: String)
    @Query("DELETE FROM Curation") abstract suspend fun clearOverrides()
    @Upsert abstract suspend fun putEntries(items: List<Entry>)
    @Upsert abstract suspend fun save(item: Watch)
    @Upsert abstract suspend fun save(item: Curation)
    @Upsert abstract suspend fun save(item: Movie)
    @Transaction open suspend fun replace(items: List<Entry>) {
        clearIndex()
        putEntries(items)
    }
    @Transaction open suspend fun restore(history: List<Watch>, overrides: List<Curation>) {
        clearHistory()
        clearOverrides()
        history.forEach { save(it) }
        overrides.forEach { save(it) }
    }
}

@Database(entities = [Entry::class, Watch::class, Curation::class, Movie::class], version = 1)
abstract class FamilyDatabase : RoomDatabase() {
    abstract fun library(): Library
}
