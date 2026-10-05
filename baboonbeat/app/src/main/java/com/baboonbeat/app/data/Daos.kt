package com.baboonbeat.app.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface ShowDao {
    @Query("SELECT * FROM shows WHERE kind = :kind ORDER BY title")
    fun observeByKind(kind: String): Flow<List<Show>>

    @Query("SELECT * FROM shows WHERE feedUrl = :id")
    fun observeById(id: String): Flow<Show?>

    @Query("SELECT * FROM shows")
    suspend fun all(): List<Show>

    // One-shot variants for the MediaLibraryService (background service, no Flows).
    @Query("SELECT * FROM shows WHERE kind = :kind ORDER BY title")
    suspend fun byKind(kind: String): List<Show>

    @Query("SELECT * FROM shows WHERE feedUrl = :id")
    suspend fun byId(id: String): Show?

    @Query("SELECT * FROM shows WHERE title LIKE '%' || :q || '%' ORDER BY title LIMIT 10")
    suspend fun searchByTitle(q: String): List<Show>

    @Query("SELECT COUNT(*) FROM shows")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(shows: List<Show>)

    @Insert(onConflict = OnConflictStrategy.IGNORE) // local books: never clobber prefs on rescan
    suspend fun insertIgnore(show: Show)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(show: Show)

    @Query("DELETE FROM shows WHERE feedUrl = :id")
    suspend fun deleteById(id: String)

    @Query("UPDATE shows SET speedPreset = :speed WHERE feedUrl = :id")
    suspend fun updateSpeed(id: String, speed: Float)

    @Query("UPDATE shows SET skipSilence = :skip WHERE feedUrl = :id")
    suspend fun updateSkipSilence(id: String, skip: Boolean)

    @Query("UPDATE shows SET skipIntroSec = :sec WHERE feedUrl = :id")
    suspend fun updateSkipIntro(id: String, sec: Int)
}

@Dao
interface EpisodeDao {
    @Query("SELECT * FROM episodes WHERE showId = :showId ORDER BY publishedAt DESC")
    fun observeByShow(showId: String): Flow<List<Episode>>

    @Query("SELECT * FROM episodes WHERE showId = :showId ORDER BY publishedAt ASC") // audiobook chapters: chapter 1 first
    fun observeByShowAsc(showId: String): Flow<List<Episode>>

    @Insert(onConflict = OnConflictStrategy.IGNORE) // keep saved progress on re-parse
    suspend fun upsertAll(items: List<Episode>)

    // One-shot variants for the MediaLibraryService (background service, no Flows).
    @Query("SELECT * FROM episodes WHERE showId = :showId ORDER BY publishedAt DESC")
    suspend fun byShowDesc(showId: String): List<Episode>

    @Query("SELECT * FROM episodes WHERE showId = :showId ORDER BY publishedAt ASC")
    suspend fun byShowAsc(showId: String): List<Episode>

    @Query("SELECT * FROM episodes WHERE id = :id")
    suspend fun episodeById(id: String): Episode?

    @Query("SELECT * FROM episodes WHERE title LIKE '%' || :q || '%' ORDER BY publishedAt DESC LIMIT 25")
    suspend fun searchByTitle(q: String): List<Episode>

    @Query("DELETE FROM episodes WHERE showId = :showId")
    suspend fun deleteByShow(showId: String)

    @Query("UPDATE episodes SET positionMs = :pos WHERE id = :id")
    suspend fun updatePosition(id: String, pos: Long)

    @Query("UPDATE episodes SET isFinished = 1, positionMs = 0 WHERE id = :id")
    suspend fun markFinished(id: String)
}
