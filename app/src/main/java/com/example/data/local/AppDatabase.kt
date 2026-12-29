package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        PersonaEntity::class,
        ContactMemoryEntity::class,
        ChatMessageEntity::class,
        DraftHistoryEntity::class
    ],
    version = 4,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun personaDao(): PersonaDao
    abstract fun contactMemoryDao(): ContactMemoryDao
    abstract fun chatMessageDao(): ChatMessageDao
    abstract fun draftHistoryDao(): DraftHistoryDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `chat_messages` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `contactKey` TEXT NOT NULL,
                        `messengerId` TEXT NOT NULL,
                        `dedupHash` TEXT NOT NULL,
                        `text` TEXT NOT NULL,
                        `isOutgoing` INTEGER NOT NULL,
                        `senderName` TEXT,
                        `timestampHint` TEXT,
                        `sequenceOrder` INTEGER NOT NULL,
                        `capturedAtMillis` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_chat_messages_contactKey_messengerId_dedupHash` " +
                        "ON `chat_messages` (`contactKey`, `messengerId`, `dedupHash`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_chat_messages_contactKey_messengerId_sequenceOrder` " +
                        "ON `chat_messages` (`contactKey`, `messengerId`, `sequenceOrder`)"
                )
                db.execSQL(
                    """
                    UPDATE OR IGNORE `contact_memories`
                    SET `contactKey` = 'contact:' || LOWER(TRIM(SUBSTR(`contactKey`, INSTR(`contactKey`, ':') + 1)))
                    WHERE `contactKey` NOT LIKE 'contact:%' AND INSTR(`contactKey`, ':') > 0
                    """.trimIndent()
                )
            }
        }

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `chat_messages` ADD COLUMN `dateLabel` TEXT")
                db.execSQL("ALTER TABLE `chat_messages` ADD COLUMN `messageTimestampMillis` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("DROP INDEX IF EXISTS `index_chat_messages_contactKey_messengerId_sequenceOrder`")
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_chat_messages_contactKey_messengerId_messageTimestampMillis_sequenceOrder` " +
                        "ON `chat_messages` (`contactKey`, `messengerId`, `messageTimestampMillis`, `sequenceOrder`)"
                )
            }
        }

        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `user_persona` ADD COLUMN `autoLearnedStyle` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `contact_memories` ADD COLUMN `autoStyleNotes` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `contact_memories` ADD COLUMN `lastStyleAnalyzedCount` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `chat_messages` ADD COLUMN `dateIsKnown` INTEGER NOT NULL DEFAULT 0")
            }
        }

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "negar_assistant.db"
                ).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
                    .fallbackToDestructiveMigration(true)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
