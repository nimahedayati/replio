package com.example.messenger

import com.example.data.model.ChatMessage
import java.security.MessageDigest

/**
 * Pure, deterministic chronological ordering & deduplication engine for chat messages.
 *
 * Core invariant:
 * - Screen order (`sequenceOrder`) is the SINGLE ground-truth ordering column.
 * - Matched anchors are filtered via Longest Increasing Subsequence (LIS) so a repeated
 *   phrase like "سلام" from an earlier day can NEVER scramble an observed batch backwards.
 * - Scrolling UP always inserts strictly BEFORE existing anchors.
 * - Scrolling DOWN or sending a new message always appends strictly AFTER existing anchors.
 * - When a disconnected chunk arrives with real `dateIsKnown` timestamps, it is placed relative
 *   to existing dated rows — NEVER blindly appended to the bottom with fake `now` timestamps.
 * - Undated rows keep `messageTimestampMillis = 0L` and `dateIsKnown = false` permanently until
 *   a later scroll actually reveals their real Telegram date pill.
 */
object MessageOrderingEngine {

    const val ORDER_STEP = 10_000L
    const val INITIAL_ORDER_BASE = 1_000_000_000_000L

    data class ExistingRow(
        val id: Long,
        val dedupHash: String,
        val text: String,
        val isOutgoing: Boolean,
        val timestampHint: String?,
        val dateLabel: String?,
        val dateIsKnown: Boolean,
        val messageTimestampMillis: Long,
        val sequenceOrder: Long
    )

    data class DateBackfill(
        val id: Long,
        val newHash: String,
        val dateLabel: String,
        val timestampMillis: Long
    )

    data class PlannedInsert(
        val dedupHash: String,
        val message: ChatMessage,
        val sequenceOrder: Long,
        val dateIsKnown: Boolean,
        val dateLabel: String?,
        val messageTimestampMillis: Long
    )

    data class OrderUpdate(
        val id: Long,
        val newSequenceOrder: Long
    )

    data class MergePlan(
        val inserts: List<PlannedInsert>,
        val backfills: List<DateBackfill>,
        val orderUpdates: List<OrderUpdate>
    ) {
        val isEmpty: Boolean get() = inserts.isEmpty() && backfills.isEmpty() && orderUpdates.isEmpty()
    }

    fun computeMessageHash(
        text: String,
        isOutgoing: Boolean,
        senderName: String?,
        dateLabel: String? = null,
        timestampHint: String? = null
    ): String {
        val normalized = normalizeText(text)
        val sender = senderName?.trim()?.lowercase().orEmpty()
        val timePart = timestampHint?.trim().orEmpty()
        val datePart = dateLabel?.trim()?.lowercase().orEmpty()
        val payload = if (timePart.isNotBlank() || datePart.isNotBlank()) {
            "${if (isOutgoing) "O" else "I"}|$sender|$datePart|$timePart|$normalized"
        } else {
            "${if (isOutgoing) "O" else "I"}|$sender|$normalized"
        }
        val digest = MessageDigest.getInstance("SHA-256").digest(payload.toByteArray(Charsets.UTF_8))
        return digest.take(12).joinToString("") { "%02x".format(it) }
    }

    fun textDirKey(isOutgoing: Boolean, timestampHint: String?, text: String): String {
        return "${if (isOutgoing) "O" else "I"}|${timestampHint?.trim().orEmpty()}|${normalizeText(text)}"
    }

    private fun normalizeText(text: String): String = text
        .replace(Regex("[\\u200E\\u200F\\u202A-\\u202E]"), "")
        .replace(Regex("\\s+"), " ")
        .trim()
        .lowercase()

    fun planMerge(
        existingSorted: List<ExistingRow>,
        incomingVisibleOrder: List<ChatMessage>
    ): MergePlan {
        // 1) Keep STRICTLY only messages whose exact DATE and exact CLOCK TIME are fully known!
        // Undated or untimed messages are NEVER saved into persistent history.
        val batchList = mutableListOf<Pair<String, ChatMessage>>()
        val seenBatchHashes = HashSet<String>()
        for (rawMsg in incomingVisibleOrder) {
            val cleaned = rawMsg.text.trim()
            if (cleaned.isBlank()) continue
            val exactTime = rawMsg.timestampHint?.trim().orEmpty()
            val exactDateLabel = rawMsg.dateLabel?.trim().orEmpty()
            val hasExactDate = rawMsg.dateIsKnown &&
                exactDateLabel.isNotBlank() &&
                rawMsg.messageTimestampMillis > 0L
            val hasExactTime = exactTime.isNotBlank()
            if (!hasExactDate || !hasExactTime) continue

            val msg = rawMsg.copy(
                text = cleaned,
                timestampHint = exactTime,
                dateIsKnown = true,
                dateLabel = exactDateLabel,
                messageTimestampMillis = rawMsg.messageTimestampMillis
            )
            val hash = computeMessageHash(
                text = msg.text,
                isOutgoing = msg.isOutgoing,
                senderName = msg.senderName,
                dateLabel = exactDateLabel,
                timestampHint = exactTime
            )
            if (seenBatchHashes.add(hash)) {
                batchList.add(hash to msg)
            }
        }
        if (batchList.isEmpty()) return MergePlan(emptyList(), emptyList(), emptyList())

        val existingByHash = existingSorted.associateBy { it.dedupHash }
        val existingHashSet = existingByHash.keys.toMutableSet()
        val existingUndatedByKey = existingSorted
            .filter { !it.dateIsKnown }
            .groupBy { textDirKey(it.isOutgoing, it.timestampHint, it.text) }

        // 2) Match each incoming item to an existing DB row (Pass 1: exact hash, Pass 2: unique undated backfill)
        val matchedRow = arrayOfNulls<ExistingRow>(batchList.size)
        val backfills = mutableListOf<DateBackfill>()
        val usedExistingIds = HashSet<Long>()

        for (i in batchList.indices) {
            val (hash, msg) = batchList[i]
            val exact = existingByHash[hash]
            if (exact != null) {
                matchedRow[i] = exact
                usedExistingIds.add(exact.id)
                if (!exact.dateIsKnown && msg.dateIsKnown && !msg.dateLabel.isNullOrBlank() && msg.messageTimestampMillis > 0L) {
                    backfills.add(DateBackfill(exact.id, hash, msg.dateLabel, msg.messageTimestampMillis))
                }
            }
        }

        for (i in batchList.indices) {
            if (matchedRow[i] != null) continue
            val (hash, msg) = batchList[i]
            if (!msg.dateIsKnown || msg.dateLabel.isNullOrBlank() || msg.messageTimestampMillis <= 0L) continue
            val key = textDirKey(msg.isOutgoing, msg.timestampHint, msg.text)
            val candidate = existingUndatedByKey[key]
                ?.firstOrNull { it.id !in usedExistingIds }
                ?: continue
            // Only backfill if new hash won't violate the UNIQUE index
            if (existingHashSet.add(hash)) {
                matchedRow[i] = candidate
                usedExistingIds.add(candidate.id)
                backfills.add(DateBackfill(candidate.id, hash, msg.dateLabel, msg.messageTimestampMillis))
            }
        }

        // If every item already exists, return any date backfills without inserting duplicates
        if (matchedRow.all { it != null }) {
            return MergePlan(emptyList(), backfills, emptyList())
        }

        // 3) Keep ONLY a strictly increasing sequence of anchor sequenceOrders (LIS)
        // so a repeated "سلام" or "باشه" from an older day can NEVER scramble this batch!
        val candidateAnchors = batchList.indices.mapNotNull { idx ->
            matchedRow[idx]?.let { row -> idx to row.sequenceOrder }
        }
        val monotonicAnchorIndices = longestIncreasingOrderIndices(candidateAnchors)
        val anchorOrders = Array<Long?>(batchList.size) { idx ->
            if (idx in monotonicAnchorIndices) matchedRow[idx]?.sequenceOrder else null
        }

        // 4) Handle completely disconnected batch (zero anchors matched)
        val existingOrders = existingSorted.map { it.sequenceOrder }
        val minExistingOrder = existingOrders.minOrNull()
        val maxExistingOrder = existingOrders.maxOrNull()

        val inserts = mutableListOf<PlannedInsert>()
        var needsRebalance = false

        if (anchorOrders.all { it == null }) {
            val baseStartOrder = computeDisconnectedBaseOrder(
                existingSorted = existingSorted,
                batch = batchList.map { it.second },
                minExistingOrder = minExistingOrder,
                maxExistingOrder = maxExistingOrder
            )
            // If placing inside a tight range between two existing rows, request rebalance after insert
            if (baseStartOrder.tight) {
                needsRebalance = true
            }
            for (idx in batchList.indices) {
                val (hash, msg) = batchList[idx]
                // Skip exact duplicate rows that were rejected only by LIS
                if (matchedRow[idx] != null) continue
                inserts.add(
                    PlannedInsert(
                        dedupHash = hash,
                        message = msg,
                        sequenceOrder = baseStartOrder.start + (idx * baseStartOrder.step),
                        dateIsKnown = msg.dateIsKnown,
                        dateLabel = msg.dateLabel,
                        messageTimestampMillis = if (msg.dateIsKnown) msg.messageTimestampMillis else 0L
                    )
                )
            }
        } else {
            // 5) Anchor-based insertion: each unmatched run sits strictly between its neighboring anchors!
            var i = 0
            while (i < batchList.size) {
                if (matchedRow[i] != null) {
                    i++
                    continue
                }
                val runStart = i
                while (i < batchList.size && matchedRow[i] == null) {
                    i++
                }
                val runEnd = i
                val runCount = runEnd - runStart

                val leftOrder = (runStart - 1 downTo 0).firstNotNullOfOrNull { anchorOrders[it] }
                val rightOrder = (runEnd until batchList.size).firstNotNullOfOrNull { anchorOrders[it] }

                for (offset in 0 until runCount) {
                    val idx = runStart + offset
                    val (hash, msg) = batchList[idx]
                    val seqOrder = when {
                        leftOrder != null && rightOrder != null -> {
                            val span = rightOrder - leftOrder
                            if (span <= runCount + 1L) {
                                needsRebalance = true
                                leftOrder + offset + 1L
                            } else {
                                leftOrder + ((span * (offset + 1L)) / (runCount + 1L))
                            }
                        }
                        rightOrder != null -> {
                            // User scrolled UP — strictly BEFORE the earliest matched anchor!
                            rightOrder - ((runCount - offset) * ORDER_STEP)
                        }
                        leftOrder != null -> {
                            // New messages at bottom — strictly AFTER the latest matched anchor!
                            val baseAfter = maxOf(leftOrder, maxExistingOrder ?: leftOrder)
                            if (baseAfter == leftOrder) {
                                leftOrder + ((offset + 1L) * ORDER_STEP)
                            } else {
                                // Only insert after leftOrder relative to existing rows after leftOrder:
                                // find next existing order strictly greater than leftOrder
                                val nextExistingAfter = existingSorted.firstOrNull { it.sequenceOrder > leftOrder }?.sequenceOrder
                                if (nextExistingAfter != null) {
                                    val gap = nextExistingAfter - leftOrder
                                    if (gap <= runCount + 1L) {
                                        needsRebalance = true
                                        leftOrder + offset + 1L
                                    } else {
                                        leftOrder + ((gap * (offset + 1L)) / (runCount + 1L))
                                    }
                                } else {
                                    leftOrder + ((offset + 1L) * ORDER_STEP)
                                }
                            }
                        }
                        else -> (maxExistingOrder ?: INITIAL_ORDER_BASE) + ((offset + 1L) * ORDER_STEP)
                    }
                    inserts.add(
                        PlannedInsert(
                            dedupHash = hash,
                            message = msg,
                            sequenceOrder = seqOrder,
                            dateIsKnown = msg.dateIsKnown,
                            dateLabel = msg.dateLabel,
                            messageTimestampMillis = if (msg.dateIsKnown) msg.messageTimestampMillis else 0L
                        )
                    )
                }
            }
        }

        val finalInserts: List<PlannedInsert>
        val orderUpdates: List<OrderUpdate>
        if (needsRebalance) {
            val combined = mutableListOf<Triple<Long?, Long, Int>>() // (existingIdOrNull, tempOrder, insertIdx)
            existingSorted.forEach { row -> combined.add(Triple(row.id, row.sequenceOrder, -1)) }
            inserts.forEachIndexed { idx, ins -> combined.add(Triple(null, ins.sequenceOrder, idx)) }
            combined.sortWith(compareBy<Triple<Long?, Long, Int>> { it.second }.thenBy { it.third })

            val rebalancedUpdates = mutableListOf<OrderUpdate>()
            val adjustedInserts = inserts.toMutableList()
            val wideStep = ORDER_STEP * 10L
            combined.forEachIndexed { pos, (existingId, _, insertIdx) ->
                val newOrder = INITIAL_ORDER_BASE + (pos * wideStep)
                if (existingId != null) {
                    rebalancedUpdates.add(OrderUpdate(existingId, newOrder))
                } else if (insertIdx >= 0) {
                    adjustedInserts[insertIdx] = adjustedInserts[insertIdx].copy(sequenceOrder = newOrder)
                }
            }
            orderUpdates = rebalancedUpdates
            finalInserts = adjustedInserts
        } else {
            orderUpdates = emptyList()
            finalInserts = inserts
        }

        return MergePlan(inserts = finalInserts, backfills = backfills, orderUpdates = orderUpdates)
    }

    private data class BasePlacement(val start: Long, val step: Long, val tight: Boolean)

    private fun computeDisconnectedBaseOrder(
        existingSorted: List<ExistingRow>,
        batch: List<ChatMessage>,
        minExistingOrder: Long?,
        maxExistingOrder: Long?
    ): BasePlacement {
        if (existingSorted.isEmpty() || minExistingOrder == null || maxExistingOrder == null) {
            return BasePlacement(INITIAL_ORDER_BASE, ORDER_STEP, tight = false)
        }

        val batchDated = batch.filter { it.dateIsKnown && it.messageTimestampMillis > 0L }
        val existingDated = existingSorted.filter { it.dateIsKnown && it.messageTimestampMillis > 0L }

        if (batchDated.isNotEmpty() && existingDated.isNotEmpty()) {
            val batchMinTs = batchDated.minOf { it.messageTimestampMillis }
            val batchMaxTs = batchDated.maxOf { it.messageTimestampMillis }
            val existingMin = existingDated.first()
            val existingMax = existingDated.last()

            return when {
                batchMaxTs < existingMin.messageTimestampMillis -> {
                    // Strictly older chunk — place BEFORE the earliest existing message!
                    BasePlacement(minExistingOrder - (batch.size * ORDER_STEP), ORDER_STEP, tight = false)
                }
                batchMinTs > existingMax.messageTimestampMillis -> {
                    // Strictly newer chunk — place AFTER the latest existing message!
                    BasePlacement(maxExistingOrder + ORDER_STEP, ORDER_STEP, tight = false)
                }
                else -> {
                    // Somewhere in the middle between two dated existing rows
                    val before = existingDated.lastOrNull { it.messageTimestampMillis <= batchMinTs }
                    val after = existingDated.firstOrNull { it.messageTimestampMillis >= batchMaxTs }
                    if (before != null && after != null && after.sequenceOrder > before.sequenceOrder) {
                        val gap = after.sequenceOrder - before.sequenceOrder
                        val needed = batch.size + 1L
                        if (gap > needed) {
                            val step = gap / needed
                            BasePlacement(before.sequenceOrder + step, step, tight = false)
                        } else {
                            BasePlacement(before.sequenceOrder + 1L, 1L, tight = true)
                        }
                    } else {
                        BasePlacement(maxExistingOrder + ORDER_STEP, ORDER_STEP, tight = false)
                    }
                }
            }
        }

        // No real dates to compare: keep safe monotonic order after existing tail
        return BasePlacement(maxExistingOrder + ORDER_STEP, ORDER_STEP, tight = false)
    }

    private fun longestIncreasingOrderIndices(anchors: List<Pair<Int, Long>>): Set<Int> {
        if (anchors.isEmpty()) return emptySet()
        val n = anchors.size
        val dp = IntArray(n) { 1 }
        val prev = IntArray(n) { -1 }
        var bestLen = 1
        var bestEnd = 0
        for (i in 0 until n) {
            for (j in 0 until i) {
                if (anchors[j].second < anchors[i].second && dp[j] + 1 > dp[i]) {
                    dp[i] = dp[j] + 1
                    prev[i] = j
                }
            }
            if (dp[i] > bestLen) {
                bestLen = dp[i]
                bestEnd = i
            }
        }
        val keep = HashSet<Int>()
        var cur = bestEnd
        while (cur != -1) {
            keep.add(anchors[cur].first)
            cur = prev[cur]
        }
        return keep
    }
}
