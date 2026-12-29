package com.example

import com.example.data.model.ChatMessage
import com.example.messenger.MessageOrderingEngine
import com.example.messenger.TelegramAdapter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MessageHistoryAndReplyTest {

    // -------- Reply parsing tests across real Telegram Android formats --------

    @Test
    fun `cleanTelegramMessageText keeps user reply for multiline English header + quote + reply`() {
        val raw = "Replying to Ali\nفردا میای بیرون؟\nآره حتما میام\nSent at 14:22"
        assertEquals("آره حتما میام", TelegramAdapter.cleanTelegramMessageText(raw))
    }

    @Test
    fun `cleanTelegramMessageText keeps user reply for 2-line Persian reply`() {
        val raw = "در پاسخ به علی: فردا میای؟\nآره حتما میام\nارسال شد در 14:22"
        assertEquals("آره حتما میام", TelegramAdapter.cleanTelegramMessageText(raw))
    }

    @Test
    fun `cleanTelegramMessageText keeps user reply when reply clause is trailing`() {
        val raw = "آره میام. In reply to Ali: فردا میای؟. 14:22, Sent."
        assertEquals("آره میام", TelegramAdapter.cleanTelegramMessageText(raw))
    }

    @Test
    fun `cleanTelegramMessageText keeps user reply when body comes before reply line`() {
        val raw = "باشه حله پس\nReplying to Ali: ساعت 5 باشه؟\nSent"
        assertEquals("باشه حله پس", TelegramAdapter.cleanTelegramMessageText(raw))
    }

    @Test
    fun `cleanTelegramMessageText strips Sent and leading quoted reply block`() {
        val raw = "Sent. Reply to Ali: «فردا میای؟», آره میام, 14:22, Seen"
        assertEquals("آره میام", TelegramAdapter.cleanTelegramMessageText(raw))
    }

    @Test
    fun `cleanTelegramMessageText preserves single emoji replies and strips metadata`() {
        assertEquals("👍", TelegramAdapter.cleanTelegramMessageText("Sent, 👍, 10:15"))
    }

    // -------- Chronological ordering & deduplication engine tests --------

    private fun simulateDb(
        initialBatches: List<List<ChatMessage>>
    ): List<MessageOrderingEngine.ExistingRow> {
        var nextId = 1L
        val db = mutableListOf<MessageOrderingEngine.ExistingRow>()
        for (batch in initialBatches) {
            val sorted = db.sortedWith(compareBy({ it.sequenceOrder }, { it.id }))
            val plan = MessageOrderingEngine.planMerge(sorted, batch)

            for (bf in plan.backfills) {
                val idx = db.indexOfFirst { it.id == bf.id }
                if (idx >= 0) {
                    db[idx] = db[idx].copy(
                        dedupHash = bf.newHash,
                        dateLabel = bf.dateLabel,
                        dateIsKnown = true,
                        messageTimestampMillis = bf.timestampMillis
                    )
                }
            }
            for (upd in plan.orderUpdates) {
                val idx = db.indexOfFirst { it.id == upd.id }
                if (idx >= 0) {
                    db[idx] = db[idx].copy(sequenceOrder = upd.newSequenceOrder)
                }
            }
            for (ins in plan.inserts) {
                if (db.none { it.dedupHash == ins.dedupHash }) {
                    db.add(
                        MessageOrderingEngine.ExistingRow(
                            id = nextId++,
                            dedupHash = ins.dedupHash,
                            text = ins.message.text,
                            isOutgoing = ins.message.isOutgoing,
                            timestampHint = ins.message.timestampHint,
                            dateLabel = ins.dateLabel,
                            dateIsKnown = ins.dateIsKnown,
                            messageTimestampMillis = ins.messageTimestampMillis,
                            sequenceOrder = ins.sequenceOrder
                        )
                    )
                }
            }
        }
        return db.sortedWith(compareBy({ it.sequenceOrder }, { it.id }))
    }

    @Test
    fun `messages missing exact date or clock time are never saved`() {
        val mixed = listOf(
            ChatMessage("بدون تاریخ", false, timestampHint = "12:00", dateIsKnown = false),
            ChatMessage("بدون ساعت", true, dateLabel = "امروز", dateIsKnown = true, messageTimestampMillis = 1_760_300_000_000L, timestampHint = null),
            ChatMessage("با تاریخ و ساعت ناقص", true, dateLabel = "امروز", dateIsKnown = true, messageTimestampMillis = 0L, timestampHint = "12:05"),
            ChatMessage("پیام کامل", false, dateLabel = "امروز", dateIsKnown = true, messageTimestampMillis = 1_760_300_120_000L, timestampHint = "12:02")
        )
        val result = simulateDb(listOf(mixed))
        assertEquals(listOf("پیام کامل"), result.map { it.text })
    }

    @Test
    fun `complete messages across days and scrolling directions sort strictly in chronological order`() {
        val todayBatch = listOf(
            ChatMessage("امروز 10:00", false, timestampHint = "10:00", dateLabel = "امروز", dateIsKnown = true, messageTimestampMillis = 1_760_300_000_000L),
            ChatMessage("امروز 10:01 اول", true, timestampHint = "10:01", dateLabel = "امروز", dateIsKnown = true, messageTimestampMillis = 1_760_300_060_000L),
            ChatMessage("امروز 10:01 دوم", true, timestampHint = "10:01", dateLabel = "امروز", dateIsKnown = true, messageTimestampMillis = 1_760_300_060_000L)
        )
        val oldBatch = listOf(
            ChatMessage("25 دسامبر 09:00", false, timestampHint = "09:00", dateLabel = "25 دسامبر", dateIsKnown = true, messageTimestampMillis = 1_760_000_000_000L),
            ChatMessage("25 دسامبر 09:05", true, timestampHint = "09:05", dateLabel = "25 دسامبر", dateIsKnown = true, messageTimestampMillis = 1_760_000_300_000L)
        )
        val yesterdayBatch = listOf(
            ChatMessage("دیروز 21:15", false, timestampHint = "21:15", dateLabel = "دیروز", dateIsKnown = true, messageTimestampMillis = 1_760_200_000_000L)
        )

        val result = simulateDb(listOf(todayBatch, oldBatch, yesterdayBatch))
            .sortedWith(compareBy({ it.messageTimestampMillis }, { it.sequenceOrder }, { it.id }))
        assertEquals(
            listOf("25 دسامبر 09:00", "25 دسامبر 09:05", "دیروز 21:15", "امروز 10:00", "امروز 10:01 اول", "امروز 10:01 دوم"),
            result.map { it.text }
        )
    }

    @Test
    fun `exact duplicates are never saved twice when scrolling back over same messages`() {
        val batch = listOf(
            ChatMessage("سلام", true, timestampHint = "09:00", dateLabel = "امروز", dateIsKnown = true, messageTimestampMillis = 1_760_300_000_000L),
            ChatMessage("خوبی؟", false, timestampHint = "09:01", dateLabel = "امروز", dateIsKnown = true, messageTimestampMillis = 1_760_300_060_000L)
        )
        val laterSameWord = listOf(
            ChatMessage("خوبی؟", false, timestampHint = "09:01", dateLabel = "امروز", dateIsKnown = true, messageTimestampMillis = 1_760_300_060_000L),
            ChatMessage("سلام", true, timestampHint = "15:00", dateLabel = "امروز", dateIsKnown = true, messageTimestampMillis = 1_760_321_600_000L)
        )
        val result = simulateDb(listOf(batch, batch, laterSameWord))
            .sortedWith(compareBy({ it.messageTimestampMillis }, { it.sequenceOrder }, { it.id }))
        assertEquals(
            listOf("سلام", "خوبی؟", "سلام"),
            result.map { it.text }
        )
        assertTrue(result.all { it.dateIsKnown && !it.timestampHint.isNullOrBlank() && it.messageTimestampMillis > 0L })
    }
}
