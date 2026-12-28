package com.example.data.local

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface PersonaDao {
    @Query("SELECT * FROM user_persona WHERE id = 1 LIMIT 1")
    fun observePersona(): Flow<PersonaEntity?>

    @Query("SELECT * FROM user_persona WHERE id = 1 LIMIT 1")
    suspend fun getPersona(): PersonaEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(persona: PersonaEntity)
}

@Dao
interface ContactMemoryDao {
    @Query("SELECT * FROM contact_memories ORDER BY lastSeenAtMillis DESC")
    fun observeAll(): Flow<List<ContactMemoryEntity>>

    @Query("SELECT * FROM contact_memories WHERE contactKey = :key LIMIT 1")
    suspend fun getByKey(key: String): ContactMemoryEntity?

    @Query("SELECT * FROM contact_memories WHERE contactKey = :key LIMIT 1")
    fun observeByKey(key: String): Flow<ContactMemoryEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(contact: ContactMemoryEntity)

    @Update
    suspend fun update(contact: ContactMemoryEntity)

    @Delete
    suspend fun delete(contact: ContactMemoryEntity)

    @Query("DELETE FROM contact_memories WHERE notes = '' AND customToneId IS NULL AND preferredGreeting = ''")
    suspend fun clearUnannotatedContacts()

    @Query("DELETE FROM contact_memories")
    suspend fun clearAll()
}

@Dao
interface DraftHistoryDao {
    @Query("SELECT * FROM draft_history ORDER BY createdAtMillis DESC LIMIT 50")
    fun observeRecent(): Flow<List<DraftHistoryEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entry: DraftHistoryEntity)

    @Query("DELETE FROM draft_history")
    suspend fun clearAll()
}
