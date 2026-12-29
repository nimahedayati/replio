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
interface ChatMessageDao {
    @Query(
        "SELECT * FROM chat_messages " +
            "WHERE contactKey = :contactKey AND messengerId = :messengerId " +
            "AND dateIsKnown = 1 AND messageTimestampMillis > 0 AND timestampHint IS NOT NULL AND timestampHint != '' " +
            "ORDER BY messageTimestampMillis ASC, sequenceOrder ASC, id ASC"
    )
    fun observeMessages(contactKey: String, messengerId: String): Flow<List<ChatMessageEntity>>

    @Query(
        "SELECT contactKey, messengerId, COUNT(*) AS count " +
            "FROM chat_messages " +
            "WHERE dateIsKnown = 1 AND messageTimestampMillis > 0 AND timestampHint IS NOT NULL AND timestampHint != '' " +
            "GROUP BY contactKey, messengerId"
    )
    fun observeAllCounts(): Flow<List<ContactMessageCount>>

    @Query(
        "SELECT * FROM chat_messages " +
            "WHERE contactKey = :contactKey AND messengerId = :messengerId " +
            "AND dateIsKnown = 1 AND messageTimestampMillis > 0 AND timestampHint IS NOT NULL AND timestampHint != '' " +
            "ORDER BY messageTimestampMillis ASC, sequenceOrder ASC, id ASC"
    )
    suspend fun getMessages(contactKey: String, messengerId: String): List<ChatMessageEntity>

    @Query(
        "SELECT * FROM (" +
            "SELECT * FROM chat_messages " +
            "WHERE contactKey = :contactKey AND messengerId = :messengerId " +
            "AND dateIsKnown = 1 AND messageTimestampMillis > 0 AND timestampHint IS NOT NULL AND timestampHint != '' " +
            "ORDER BY messageTimestampMillis DESC, sequenceOrder DESC, id DESC LIMIT :limit" +
            ") ORDER BY messageTimestampMillis ASC, sequenceOrder ASC, id ASC"
    )
    suspend fun getRecentMessages(
        contactKey: String,
        messengerId: String,
        limit: Int
    ): List<ChatMessageEntity>

    @Query(
        "SELECT COUNT(*) FROM chat_messages WHERE contactKey = :contactKey " +
            "AND dateIsKnown = 1 AND messageTimestampMillis > 0 AND timestampHint IS NOT NULL AND timestampHint != ''"
    )
    suspend fun countAllForContact(contactKey: String): Int

    @Query(
        "SELECT COUNT(*) FROM chat_messages " +
            "WHERE contactKey = :contactKey AND messengerId = :messengerId AND isOutgoing = 1"
    )
    suspend fun countOutgoingForContact(contactKey: String, messengerId: String): Int

    @Query(
        "SELECT * FROM chat_messages " +
            "WHERE contactKey = :contactKey AND messengerId = :messengerId AND isOutgoing = 1 " +
            "ORDER BY messageTimestampMillis DESC, sequenceOrder DESC, id DESC LIMIT :limit"
    )
    suspend fun getRecentOutgoingForContact(
        contactKey: String,
        messengerId: String,
        limit: Int
    ): List<ChatMessageEntity>

    @Query(
        "SELECT * FROM chat_messages WHERE isOutgoing = 1 " +
            "ORDER BY capturedAtMillis DESC, id DESC LIMIT :limit"
    )
    suspend fun getRecentOutgoingGlobal(limit: Int): List<ChatMessageEntity>

    @Query(
        "UPDATE chat_messages SET dedupHash = :newHash, dateLabel = :dateLabel, dateIsKnown = 1, messageTimestampMillis = :timestampMillis " +
            "WHERE id = :id"
    )
    suspend fun updateMessageDate(id: Long, newHash: String, dateLabel: String, timestampMillis: Long)

    @Query("UPDATE chat_messages SET sequenceOrder = :newOrder WHERE id = :id")
    suspend fun updateSequenceOrder(id: Long, newOrder: Long)

    @Query(
        "DELETE FROM chat_messages " +
            "WHERE dateIsKnown = 0 OR messageTimestampMillis <= 0 OR dateLabel IS NULL OR dateLabel = '' " +
            "OR timestampHint IS NULL OR timestampHint = ''"
    )
    suspend fun deleteIncompleteMessages()

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAllIgnore(messages: List<ChatMessageEntity>): List<Long>

    @Query(
        "DELETE FROM chat_messages WHERE contactKey = :contactKey AND messengerId = :messengerId"
    )
    suspend fun deleteForContactAndApp(contactKey: String, messengerId: String)

    @Query("DELETE FROM chat_messages WHERE contactKey = :contactKey")
    suspend fun deleteAllForContact(contactKey: String)

    @Query("DELETE FROM chat_messages")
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
