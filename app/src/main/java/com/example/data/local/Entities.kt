package com.example.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "user_persona")
data class PersonaEntity(
    @PrimaryKey val id: Int = 1,
    val displayName: String = "",
    val bio: String = "",
    val defaultToneId: String = "friendly",
    val defaultLengthId: String = "short",
    val languagePrefId: String = "auto",
    val emojiLevel: Int = 1, // 0 = none, 1 = subtle, 2 = expressive
    val customRules: String = "از زیاده‌گویی و لحن رباتی پرهیز کن. طبیعی و مثل یک انسان واقعی بنویس.",
    val styleSamples: String = "سلام خوبی؟ الان دستم بنده، یکم دیگه می‌بینم و خبرت می‌کنم.\nحتماً رفیق، دمت گرم!",
    val autoLearnedStyle: String = "",
    val updatedAtMillis: Long = System.currentTimeMillis()
)

@Entity(tableName = "contact_memories")
data class ContactMemoryEntity(
    @PrimaryKey val contactKey: String,
    val messengerId: String = "telegram",
    val displayName: String,
    val relationId: String = "acquaintance",
    val customToneId: String? = null,
    val notes: String = "",
    val lastConversationSummary: String = "",
    val preferredGreeting: String = "",
    val autoStyleNotes: String = "",
    val lastStyleAnalyzedCount: Int = 0,
    val assistantEnabled: Boolean = true,
    val messageCountSeen: Int = 0,
    val lastSeenAtMillis: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "chat_messages",
    indices = [
        Index(value = ["contactKey", "messengerId", "dedupHash"], unique = true),
        Index(value = ["contactKey", "messengerId", "messageTimestampMillis", "sequenceOrder"])
    ]
)
data class ChatMessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val contactKey: String,
    val messengerId: String,
    val dedupHash: String,
    val text: String,
    val isOutgoing: Boolean,
    val senderName: String? = null,
    val timestampHint: String? = null,
    val dateLabel: String? = null,
    val dateIsKnown: Boolean = false,
    val messageTimestampMillis: Long = 0L,
    val sequenceOrder: Long,
    val capturedAtMillis: Long = System.currentTimeMillis()
)

data class ContactMessageCount(
    val contactKey: String,
    val messengerId: String,
    val count: Int
)

@Entity(tableName = "draft_history")
data class DraftHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val contactKey: String,
    val contactName: String,
    val lastIncomingPreview: String,
    val generatedDraft: String,
    val refineInstruction: String = "",
    val insertedToInput: Boolean = false,
    val createdAtMillis: Long = System.currentTimeMillis()
)
