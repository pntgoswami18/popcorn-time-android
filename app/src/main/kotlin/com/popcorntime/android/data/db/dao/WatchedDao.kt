package com.popcorntime.android.data.db.dao

import androidx.room.*
import com.popcorntime.android.data.db.entity.BookmarkedEntity
import com.popcorntime.android.data.db.entity.LibraryItemEntity
import com.popcorntime.android.data.db.entity.WatchedEntity
import com.popcorntime.android.data.db.entity.WatchlistEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface WatchedDao {
    @Query("SELECT imdbId FROM watched")
    fun observeAll(): Flow<List<String>>

    @Query("SELECT EXISTS(SELECT 1 FROM watched WHERE imdbId = :imdbId)")
    suspend fun isWatched(imdbId: String): Boolean

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: WatchedEntity)

    @Query("DELETE FROM watched WHERE imdbId = :imdbId")
    suspend fun delete(imdbId: String)
}

@Dao
interface BookmarkedDao {
    @Query("SELECT imdbId FROM bookmarked")
    fun observeAll(): Flow<List<String>>

    @Query("SELECT EXISTS(SELECT 1 FROM bookmarked WHERE imdbId = :imdbId)")
    suspend fun isBookmarked(imdbId: String): Boolean

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: BookmarkedEntity)

    @Query("DELETE FROM bookmarked WHERE imdbId = :imdbId")
    suspend fun delete(imdbId: String)
}

@Dao
interface WatchlistDao {
    @Query("SELECT COUNT(*) > 0 FROM watchlist WHERE imdbId = :imdbId")
    suspend fun isInWatchlist(imdbId: String): Boolean

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: WatchlistEntity)

    @Query("DELETE FROM watchlist WHERE imdbId = :imdbId")
    suspend fun delete(imdbId: String)
}

@Dao
interface LibraryItemDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: LibraryItemEntity)

    // Joins rather than `IN (:ids)`: SQLite before 3.32 (Android 11 and older) allows only
    // 999 variables, and every watched episode is a row of its own.
    @Query(
        "SELECT library_items.* FROM library_items " +
            "INNER JOIN watched ON watched.imdbId = library_items.imdbId ORDER BY library_items.imdbId"
    )
    fun observeWatched(): Flow<List<LibraryItemEntity>>

    @Query(
        "SELECT library_items.* FROM library_items " +
            "INNER JOIN bookmarked ON bookmarked.imdbId = library_items.imdbId ORDER BY library_items.imdbId"
    )
    fun observeBookmarked(): Flow<List<LibraryItemEntity>>

    @Query(
        "SELECT library_items.* FROM library_items " +
            "INNER JOIN watchlist ON watchlist.imdbId = library_items.imdbId ORDER BY library_items.imdbId"
    )
    fun observeWatchlist(): Flow<List<LibraryItemEntity>>

    @Query("SELECT * FROM library_items WHERE imdbId = :imdbId")
    suspend fun getById(imdbId: String): LibraryItemEntity?
}
