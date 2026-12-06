package com.bolimot.mindtheclub.database.memberProfile

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface MemberProfileDao {
    @Query("SELECT * FROM MemberProfile WHERE userId = :userId")
    suspend fun get(userId: String): MemberProfile?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(profile: MemberProfile)

    /** Changes whenever a profile is stored: the screens showing members redraw on it. */
    @Query("SELECT MAX(fetchedAt) FROM MemberProfile")
    fun observeLastUpdate(): Flow<Long?>
}
