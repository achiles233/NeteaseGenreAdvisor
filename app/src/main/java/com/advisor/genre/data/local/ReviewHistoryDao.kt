package com.advisor.genre.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface ReviewHistoryDao {

    @Query("SELECT * FROM review_history ORDER BY timestamp DESC LIMIT 200")
    fun observeRecent(): Flow<List<ReviewHistoryEntity>>

    @Query("SELECT * FROM review_history WHERE cacheKey = :cacheKey ORDER BY timestamp DESC LIMIT 1")
    suspend fun findLatestByCacheKey(cacheKey: String): ReviewHistoryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: ReviewHistoryEntity): Long

    @Query("UPDATE review_history SET autoSubmitted = :autoSubmitted WHERE id = :id")
    suspend fun markSubmitted(id: Long, autoSubmitted: Boolean)

    @Query("DELETE FROM review_history")
    suspend fun clearAll()
}
