package com.bolimot.mindtheclub.database.chatTimer

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface ChatTimerDao {
    @Query("SELECT * FROM ChatTimer WHERE chatId = :chatId")
    suspend fun get(chatId: String): ChatTimer?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(timer: ChatTimer)

    @Query("DELETE FROM ChatTimer WHERE chatId = :chatId")
    suspend fun delete(chatId: String)

    @Query("SELECT * FROM ChatTimer")
    suspend fun getAll(): List<ChatTimer>
}
