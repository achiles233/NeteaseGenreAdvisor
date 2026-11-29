package com.advisor.genre.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "review_history",
    indices = [Index(value = ["cacheKey"], unique = false)]
)
data class ReviewHistoryEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val cacheKey: String,
    val songTitle: String,
    val artist: String,
    val targetGenre: String,
    val verdict: String,
    val confidence: Int,
    val reasoning: String,
    val suggestedGenresCsv: String,
    val audioSource: String,
    val autoSubmitted: Boolean,
    val timestamp: Long = System.currentTimeMillis()
)
