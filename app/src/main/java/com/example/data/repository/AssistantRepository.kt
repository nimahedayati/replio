package com.example.data.repository

import com.example.data.local.ChatMessageDao
import com.example.data.local.ChatMessageEntity
import com.example.data.local.ContactMemoryDao
import com.example.data.local.ContactMemoryEntity
import com.example.data.local.ContactMessageCount
import com.example.data.local.DraftHistoryDao
import com.example.data.local.DraftHistoryEntity
import com.example.data.local.PersonaDao
import com.example.data.local.PersonaEntity
import com.example.data.local.SecureConfigStore
import com.example.data.model.AssistantConfig
import com.example.data.model.ChatMessage
import com.example.data.model.ConnectionTestResult
import com.example.data.model.ContactRelation
import com.example.data.model.ConversationSnapshot
import com.example.data.model.DraftReviewResult
import com.example.data.model.DraftReviewVerdict
import com.example.data.model.GenerationResult
import com.example.data.model.MessengerApps
import com.example.data.model.ReplyTone
import com.example.data.remote.OpenAiCompatibleClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

class AssistantRepository(
    private val personaDao: PersonaDao,
    private val contactDao: ContactMemoryDao,
    private val chatMessageDao: ChatMessageDao,
    private val historyDao: DraftHistoryDao,
    private val configStore: SecureConfigStore,
    private val apiClient: OpenAiCompatibleClient
) {
    private val messagePersistMutex = Mutex()
    private val learningScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeStyleLearningKeys = ConcurrentHashMap.newKeySet<String>()
    @Volatile
    private var purgedIncompleteOnce = false

    val configFlow: StateFlow<AssistantConfig> = configStore.config

    val personaFlow: Flow<PersonaEntity> = personaDao.observePersona().map { it ?: PersonaEntity() }

    val contactsFlow: Flow<List<ContactMemoryEntity>> = contactDao.observeAll()

    val messageCountsFlow: Flow<List<ContactMessageCount>> = chatMessageDao.observeAllCounts()

    val recentDraftsFlow: Flow<List<DraftHistoryEntity>> = historyDao.observeRecent()

    fun observeMessagesForContact(contactKey: String, messengerId: String): Flow<List<ChatMessageEntity>> {
        return chatMessageDao.observeMessages(contactKey, messengerId)
    }

    fun getCurrentConfig(): AssistantConfig = configStore.getCurrent()

    fun updateConfig(transform: (AssistantConfig) -> AssistantConfig) = configStore.update(transform)

    fun clearApiKey() = configStore.clearApiKey()

    suspend fun getPersonaOrDefault(): PersonaEntity = personaDao.getPersona() ?: PersonaEntity()

    suspend fun savePersona(persona: PersonaEntity) {
        personaDao.upsert(persona.copy(id = 1, updatedAtMillis = System.currentTimeMillis()))
    }

    suspend fun saveContact(contact: ContactMemoryEntity) {
        val unifiedKey = MessengerApps.normalizeContactKey(contact.displayName)
        contactDao.upsert(contact.copy(contactKey = unifiedKey))
    }

    suspend fun deleteContact(contact: ContactMemoryEntity) {
        chatMessageDao.deleteAllForContact(contact.contactKey)
        contactDao.delete(contact)
    }

    suspend fun clearHistoryForContactAndApp(contactKey: String, messengerId: String) {
        chatMessageDao.deleteForContactAndApp(contactKey, messengerId)
        val existing = contactDao.getByKey(contactKey)
        if (existing != null) {
            val remaining = chatMessageDao.countAllForContact(contactKey)
            contactDao.upsert(existing.copy(messageCountSeen = remaining))
        }
    }

    suspend fun clearUnannotatedContacts() {
        contactDao.clearUnannotatedContacts()
    }

    suspend fun clearAllMemories() {
        chatMessageDao.clearAll()
        contactDao.clearAll()
        historyDao.clearAll()
    }

    /**
     * Syncs real SMS history for a single contact directly from Android's `content://sms`
     * provider (zero Accessibility scraping) and stores it under `(unifiedKey, MessengerApps.SMS)`.
     */
    suspend fun syncSmsForContact(context: android.content.Context, displayName: String): Int {
        if (!com.example.messenger.SmsHistoryReader.hasReadSmsPermission(context)) return 0
        val cleanName = displayName.trim()
        if (cleanName.isBlank()) return 0

        val smsMessages = kotlinx.coroutines.withContext(Dispatchers.IO) {
            com.example.messenger.SmsHistoryReader.readMessagesForContact(context, cleanName, maxMessages = 100)
        }
        if (smsMessages.isEmpty()) return 0

        val snapshot = ConversationSnapshot(
            messengerId = MessengerApps.SMS,
            packageName = "com.google.android.apps.messaging",
            contactName = cleanName,
            isHeaderVerified = true,
            messages = smsMessages,
            signature = "sms_sync_${cleanName}_${smsMessages.size}_${smsMessages.lastOrNull()?.messageTimestampMillis ?: 0L}"
        )
        return persistObservedMessages(snapshot)
    }

    /**
     * Imports recent SMS conversations from `content://sms` into unified contacts with
     * separate SMS message histories (never changing the default SMS app).
     */
    suspend fun syncAllSmsConversations(context: android.content.Context): Int {
        if (!com.example.messenger.SmsHistoryReader.hasReadSmsPermission(context)) return 0
        val threads = kotlinx.coroutines.withContext(Dispatchers.IO) {
            com.example.messenger.SmsHistoryReader.readRecentThreads(context, maxThreads = 50, maxMessagesPerThread = 45)
        }
        var totalSaved = 0
        for (thread in threads) {
            if (thread.displayName.isBlank() || thread.messages.isEmpty()) continue
            val snapshot = ConversationSnapshot(
                messengerId = MessengerApps.SMS,
                packageName = "com.google.android.apps.messaging",
                contactName = thread.displayName,
                isHeaderVerified = true,
                messages = thread.messages,
                signature = "sms_bulk_${thread.displayName}_${thread.messages.size}"
            )
            totalSaved += persistObservedMessages(snapshot)
        }
        return totalSaved
    }

    /**
     * Updates or creates the unified contact record only when the header is strictly verified.
     */
    suspend fun recordObservedContact(
        snapshot: ConversationSnapshot,
        allowCreate: Boolean = false
    ): ContactMemoryEntity? {
        if (!snapshot.isHeaderVerified) return null
        val cleanName = snapshot.contactName.trim()
        if (cleanName.length !in 2..42 || cleanName == "گفتگوی فعال تلگرام") return null

        val unifiedKey = MessengerApps.normalizeContactKey(cleanName)
        val existing = contactDao.getByKey(unifiedKey)
        val snippet = snapshot.messages.lastOrNull()?.text?.take(140)
            ?: snapshot.latestIncomingMessage?.text?.take(140).orEmpty()
        return if (existing == null) {
            if (!allowCreate) return null
            val created = ContactMemoryEntity(
                contactKey = unifiedKey,
                messengerId = snapshot.messengerId,
                displayName = cleanName,
                lastConversationSummary = snippet,
                messageCountSeen = snapshot.messages.size,
                lastSeenAtMillis = snapshot.capturedAtMillis
            )
            contactDao.upsert(created)
            created
        } else {
            val updated = existing.copy(
                displayName = cleanName,
                lastConversationSummary = if (snippet.isNotBlank()) snippet else existing.lastConversationSummary,
                lastSeenAtMillis = snapshot.capturedAtMillis
            )
            contactDao.upsert(updated)
            updated
        }
    }

    /**
     * Captures visible chat messages into local Room storage partitioned by (unified contactKey, messengerId).
     * Uses SHA-256 deduplication + a UNIQUE DB index so duplicate messages are NEVER saved.
     *
     * Date integrity rule:
     * - Stores `dateIsKnown = true` and `dateLabel` ONLY when Telegram actually displayed a real date pill
     *   for that message (or sticky date header). NEVER invents "امروز" (Today) for undated scrolled rows!
     * - Backfills previously undated DB rows if a later scroll reveals their real date pill.
     */
    suspend fun persistObservedMessages(snapshot: ConversationSnapshot): Int {
        if (!snapshot.isHeaderVerified || snapshot.isChannel || snapshot.messages.isEmpty()) return 0
        val cleanName = snapshot.contactName.trim()
        if (cleanName.length !in 2..42 || cleanName == "گفتگوی فعال تلگرام") return 0

        return messagePersistMutex.withLock {
            val unifiedKey = MessengerApps.normalizeContactKey(cleanName)
            val messengerId = snapshot.messengerId.trim().lowercase()

            if (!purgedIncompleteOnce) {
                chatMessageDao.deleteIncompleteMessages()
                purgedIncompleteOnce = true
            }

            recordObservedContact(snapshot, allowCreate = true)

            val existing = chatMessageDao.getMessages(unifiedKey, messengerId)
            val existingRows = existing.map {
                com.example.messenger.MessageOrderingEngine.ExistingRow(
                    id = it.id,
                    dedupHash = it.dedupHash,
                    text = it.text,
                    isOutgoing = it.isOutgoing,
                    timestampHint = it.timestampHint,
                    dateLabel = it.dateLabel,
                    dateIsKnown = it.dateIsKnown,
                    messageTimestampMillis = it.messageTimestampMillis,
                    sequenceOrder = it.sequenceOrder
                )
            }

            val plan = com.example.messenger.MessageOrderingEngine.planMerge(
                existingSorted = existingRows,
                incomingVisibleOrder = snapshot.messages
            )
            if (plan.isEmpty) return@withLock 0

            val now = System.currentTimeMillis()

            // 1) Apply atomic date + hash backfills first so future frames match exact rows without duplicating
            for (bf in plan.backfills) {
                runCatching {
                    chatMessageDao.updateMessageDate(bf.id, bf.newHash, bf.dateLabel, bf.timestampMillis)
                }
            }

            // 2) Rebalance tight sequenceOrder gaps if needed so order stays strictly monotonic
            for (upd in plan.orderUpdates) {
                chatMessageDao.updateSequenceOrder(upd.id, upd.newSequenceOrder)
            }

            // 3) Insert genuinely new rows in exact screen/chronological sequenceOrder
            var insertedCount = 0
            if (plan.inserts.isNotEmpty()) {
                val entities = plan.inserts.map { ins ->
                    ChatMessageEntity(
                        contactKey = unifiedKey,
                        messengerId = messengerId,
                        dedupHash = ins.dedupHash,
                        text = ins.message.text,
                        isOutgoing = ins.message.isOutgoing,
                        senderName = ins.message.senderName,
                        timestampHint = ins.message.timestampHint,
                        dateLabel = ins.dateLabel,
                        dateIsKnown = ins.dateIsKnown,
                        messageTimestampMillis = ins.messageTimestampMillis,
                        sequenceOrder = ins.sequenceOrder,
                        capturedAtMillis = now
                    )
                }
                val insertedIds = chatMessageDao.insertAllIgnore(entities)
                insertedCount = insertedIds.count { it > 0L }

                if (insertedCount > 0) {
                    val totalCount = chatMessageDao.countAllForContact(unifiedKey)
                    val latestSnippet = snapshot.messages.lastOrNull()?.text?.take(140).orEmpty()
                    val contact = contactDao.getByKey(unifiedKey)
                    if (contact != null) {
                        contactDao.upsert(
                            contact.copy(
                                lastConversationSummary = latestSnippet.ifBlank { contact.lastConversationSummary },
                                messageCountSeen = totalCount,
                                lastSeenAtMillis = now
                            )
                        )
                    }

                    // Refresh local zero-cost style DNA whenever new outgoing messages arrived
                    if (entities.any { it.isOutgoing }) {
                        refreshLocalStyleProfiles(unifiedKey, messengerId)
                    }
                }
            }

            insertedCount + plan.backfills.size
        }
    }

    /**
     * Zero-API-cost living style profiler: learns the user's real texting habits both for this specific
     * contact and globally across all chats whenever outgoing messages grow.
     */
    private suspend fun refreshLocalStyleProfiles(unifiedKey: String, messengerId: String) {
        val outgoingForContact = chatMessageDao.getRecentOutgoingForContact(unifiedKey, messengerId, 28)
        val allForContact = chatMessageDao.getRecentMessages(unifiedKey, messengerId, 40)
        val contact = contactDao.getByKey(unifiedKey)

        if (contact != null && outgoingForContact.size >= 3) {
            val report = UserStyleAnalyzer.analyzeOutgoing(outgoingForContact, allForContact)
            if (report != null) {
                // Keep richer AI-generated notes if already present; otherwise store instant local summary
                val shouldUpdateNotes = contact.autoStyleNotes.isBlank() ||
                    contact.lastStyleAnalyzedCount == 0
                if (shouldUpdateNotes) {
                    contactDao.upsert(contact.copy(autoStyleNotes = report.summaryFa))
                }
            }
        }

        // Update global persona auto-learned summary when enough outgoing samples exist
        val globalOutgoing = chatMessageDao.getRecentOutgoingGlobal(45)
        if (globalOutgoing.size >= 6) {
            val globalReport = UserStyleAnalyzer.analyzeOutgoing(globalOutgoing)
            if (globalReport != null) {
                val persona = getPersonaOrDefault()
                if (persona.autoLearnedStyle != globalReport.summaryFa) {
                    personaDao.upsert(
                        persona.copy(
                            id = 1,
                            autoLearnedStyle = globalReport.summaryFa
                        )
                    )
                }
            }
        }

        // Quietly upgrade per-contact memory with LLM synthesis only when needed (>= 12 new outgoing messages)
        if (contact != null) {
            val totalOut = chatMessageDao.countOutgoingForContact(unifiedKey, messengerId)
            val config = configStore.getCurrent()
            if (config.isReadyForRequests &&
                totalOut >= 6 &&
                (contact.lastStyleAnalyzedCount == 0 || totalOut - contact.lastStyleAnalyzedCount >= 12)
            ) {
                maybeRefreshAiStyleMemory(contact, unifiedKey, messengerId, config)
            }
        }
    }

    private fun maybeRefreshAiStyleMemory(
        contact: ContactMemoryEntity,
        unifiedKey: String,
        messengerId: String,
        config: AssistantConfig
    ) {
        if (!config.isReadyForRequests) return
        if (!activeStyleLearningKeys.add(unifiedKey)) return

        learningScope.launch {
            try {
                val outgoing = chatMessageDao.getRecentOutgoingForContact(unifiedKey, messengerId, 26)
                val allMsgs = chatMessageDao.getRecentMessages(unifiedKey, messengerId, 40)
                val totalOut = chatMessageDao.countOutgoingForContact(unifiedKey, messengerId)
                if (outgoing.size < 6) return@launch

                val report = UserStyleAnalyzer.analyzeOutgoing(outgoing, allMsgs)
                val prompt = PromptBuilder.buildStyleLearningPrompt(
                    contactDisplayName = contact.displayName,
                    relationLabelFa = ContactRelation.fromId(contact.relationId).labelFa,
                    outgoingSamples = outgoing.map { it.text },
                    localStatsSummary = report?.summaryFa.orEmpty()
                )
                val result = apiClient.generateReply(config, prompt, temperature = 0.35, maxTokens = 260)
                if (result is GenerationResult.Success) {
                    val note = result.text.trim()
                    if (note.length in 10..420) {
                        val latest = contactDao.getByKey(unifiedKey) ?: contact
                        contactDao.upsert(
                            latest.copy(
                                autoStyleNotes = note,
                                lastStyleAnalyzedCount = totalOut
                            )
                        )
                    }
                }
            } finally {
                activeStyleLearningKeys.remove(unifiedKey)
            }
        }
    }

    /**
     * Merges stored per-app conversation history with the live visible messages so the AI model
     * has true multi-turn context rather than reacting blindly to a single snippet.
     */
    private suspend fun buildContextualHistory(
        snapshot: ConversationSnapshot,
        maxMessages: Int
    ): List<ChatMessage> {
        val unifiedKey = MessengerApps.normalizeContactKey(snapshot.contactName)
        val messengerId = snapshot.messengerId.trim().lowercase()
        val stored = if (snapshot.isHeaderVerified) {
            chatMessageDao.getRecentMessages(unifiedKey, messengerId, maxMessages)
        } else {
            emptyList()
        }

        if (stored.isEmpty()) {
            return snapshot.messages.takeLast(maxMessages)
        }

        val merged = LinkedHashMap<String, ChatMessage>()
        stored.forEach { entity ->
            merged[entity.dedupHash] = ChatMessage(
                text = entity.text,
                isOutgoing = entity.isOutgoing,
                senderName = entity.senderName,
                timestampHint = entity.timestampHint,
                dateLabel = if (entity.dateIsKnown) entity.dateLabel else null,
                dateIsKnown = entity.dateIsKnown,
                messageTimestampMillis = entity.messageTimestampMillis
            )
        }
        snapshot.messages.forEach { msg ->
            val cleaned = msg.text.trim()
            if (cleaned.isNotBlank()) {
                val hash = computeMessageHash(
                    text = cleaned,
                    isOutgoing = msg.isOutgoing,
                    senderName = msg.senderName,
                    dateLabel = if (msg.dateIsKnown) msg.dateLabel else null,
                    timestampHint = msg.timestampHint
                )
                if (!merged.containsKey(hash)) {
                    merged[hash] = msg.copy(text = cleaned)
                }
            }
        }
        return merged.values.toList().takeLast(maxMessages)
    }

    private fun computeMessageHash(
        text: String,
        isOutgoing: Boolean,
        senderName: String?,
        dateLabel: String? = null,
        timestampHint: String? = null
    ): String = com.example.messenger.MessageOrderingEngine.computeMessageHash(
        text = text,
        isOutgoing = isOutgoing,
        senderName = senderName,
        dateLabel = dateLabel,
        timestampHint = timestampHint
    )

    suspend fun isBlockedByKeywords(
        snapshot: ConversationSnapshot,
        extraText: String = "",
        contextMessages: List<ChatMessage> = snapshot.messages
    ): Boolean {
        val raw = configStore.getCurrent().excludedKeywords
        if (raw.isBlank()) return false
        val keywords = raw.split(',', '،', '\n')
            .map { it.trim().lowercase() }
            .filter { it.isNotBlank() }
        if (keywords.isEmpty()) return false
        val recentText = (contextMessages.takeLast(6).joinToString(" ") { it.text } + " " + extraText).lowercase()
        return keywords.any { recentText.contains(it) }
    }

    suspend fun generateReplyForSnapshot(
        snapshot: ConversationSnapshot,
        previousDraft: String? = null,
        refineInstruction: String? = null,
        overrideTone: ReplyTone? = null
    ): GenerationResult {
        val config = configStore.getCurrent()
        val persona = getPersonaOrDefault()
        val unifiedKey = MessengerApps.normalizeContactKey(snapshot.contactName)
        val messengerId = snapshot.messengerId.trim().lowercase()
        val contact = contactDao.getByKey(unifiedKey)

        if (contact != null && !contact.assistantEnabled) {
            return GenerationResult.Error("دستیار برای مخاطب «${contact.displayName}» غیرفعال شده است.")
        }

        // Persist latest visible messages into local per-app history first
        if (snapshot.isHeaderVerified) {
            persistObservedMessages(snapshot)
        } else {
            recordObservedContact(snapshot, allowCreate = false)
        }

        val effectiveHistoryLimit = maxOf(config.contextWindowSize, DEFAULT_AI_HISTORY_LIMIT)
        val historyMessages = buildContextualHistory(snapshot, effectiveHistoryLimit)

        if (isBlockedByKeywords(snapshot, contextMessages = historyMessages)) {
            return GenerationResult.Error("پیام‌های اخیر حاوی کلمه کلیدی حساس هستند و برای حفظ حریم خصوصی به AI ارسال نشدند.")
        }

        // Load real outgoing messages for living per-contact & global style mimicry
        val outgoingForContact = chatMessageDao.getRecentOutgoingForContact(unifiedKey, messengerId, 24)
        val allForContact = chatMessageDao.getRecentMessages(unifiedKey, messengerId, 36)
        val globalOutgoing = chatMessageDao.getRecentOutgoingGlobal(36)
        val contactStyleReport = UserStyleAnalyzer.analyzeOutgoing(outgoingForContact, allForContact)
        val globalStyleReport = UserStyleAnalyzer.analyzeOutgoing(globalOutgoing)

        val messages = PromptBuilder.buildMessages(
            persona = persona,
            contact = contactDao.getByKey(unifiedKey) ?: contact,
            contactDisplayName = snapshot.contactName,
            messengerNameFa = MessengerApps.labelFa(snapshot.messengerId),
            isGroupChat = snapshot.isGroupChat,
            recentMessages = historyMessages,
            previousDraft = previousDraft,
            refineInstruction = refineInstruction,
            overrideTone = overrideTone,
            contactStyleReport = contactStyleReport,
            globalStyleReport = globalStyleReport,
            realContactSamples = contactStyleReport?.realSamples.orEmpty()
        )

        val result = apiClient.generateReply(config, messages)
        if (result is GenerationResult.Success) {
            historyDao.insert(
                DraftHistoryEntity(
                    contactKey = unifiedKey,
                    contactName = snapshot.contactName,
                    lastIncomingPreview = historyMessages.lastOrNull { !it.isOutgoing }?.text?.take(120).orEmpty(),
                    generatedDraft = result.text,
                    refineInstruction = refineInstruction.orEmpty()
                )
            )
            // Quietly refresh AI style memory if enough new messages arrived
            val latestContact = contactDao.getByKey(unifiedKey)
            if (latestContact != null && outgoingForContact.size >= 6 &&
                (latestContact.lastStyleAnalyzedCount == 0 ||
                    outgoingForContact.size - latestContact.lastStyleAnalyzedCount >= 12)
            ) {
                maybeRefreshAiStyleMemory(latestContact, unifiedKey, messengerId, config)
            }
        }
        return result
    }

    /**
     * Reviews the user's own typed draft, warns if the tone/timing feels off,
     * and returns a polished, natural improved version grounded in stored conversation history
     * and the user's real texting DNA with this contact.
     */
    suspend fun reviewAndImproveDraft(
        snapshot: ConversationSnapshot,
        userDraft: String
    ): DraftReviewResult {
        val draft = userDraft.trim()
        if (draft.isBlank()) {
            return DraftReviewResult.Error("متنی در کادر تایپ تلگرام پیدا نشد. ابتدا متن خودتان را بنویسید.")
        }

        val config = configStore.getCurrent()
        val persona = getPersonaOrDefault()
        val unifiedKey = MessengerApps.normalizeContactKey(snapshot.contactName)
        val messengerId = snapshot.messengerId.trim().lowercase()
        val contact = contactDao.getByKey(unifiedKey)

        if (snapshot.isHeaderVerified) {
            persistObservedMessages(snapshot)
        }

        val effectiveHistoryLimit = maxOf(config.contextWindowSize, DEFAULT_AI_HISTORY_LIMIT)
        val historyMessages = buildContextualHistory(snapshot, effectiveHistoryLimit)

        if (isBlockedByKeywords(snapshot, draft, historyMessages)) {
            return DraftReviewResult.Error("متن حاوی کلمه کلیدی حساس است و برای حفظ حریم خصوصی به AI ارسال نشد.")
        }

        val outgoingForContact = chatMessageDao.getRecentOutgoingForContact(unifiedKey, messengerId, 20)
        val allForContact = chatMessageDao.getRecentMessages(unifiedKey, messengerId, 32)
        val contactStyleReport = UserStyleAnalyzer.analyzeOutgoing(outgoingForContact, allForContact)

        val messages = PromptBuilder.buildDraftReviewMessages(
            persona = persona,
            contact = contactDao.getByKey(unifiedKey) ?: contact,
            contactDisplayName = snapshot.contactName,
            messengerNameFa = MessengerApps.labelFa(snapshot.messengerId),
            isGroupChat = snapshot.isGroupChat,
            recentMessages = historyMessages,
            userDraft = draft,
            customImprovePrompt = config.improvePrompt,
            contactStyleReport = contactStyleReport,
            realContactSamples = contactStyleReport?.realSamples.orEmpty()
        )

        return when (val rawResult = apiClient.generateReply(config, messages, temperature = 0.55, maxTokens = 900)) {
            is GenerationResult.Error -> DraftReviewResult.Error(rawResult.messageFa)
            is GenerationResult.Success -> {
                val parsed = parseDraftReviewJson(rawResult.text, fallbackDraft = draft)
                historyDao.insert(
                    DraftHistoryEntity(
                        contactKey = unifiedKey,
                        contactName = snapshot.contactName,
                        lastIncomingPreview = "بررسی متن شما: ${draft.take(80)}",
                        generatedDraft = parsed.improvedText,
                        refineInstruction = parsed.verdict.labelFa
                    )
                )
                DraftReviewResult.Success(
                    verdict = parsed.verdict,
                    feedbackFa = parsed.feedbackFa,
                    improvedText = parsed.improvedText,
                    modelUsed = rawResult.modelUsed
                )
            }
        }
    }

    private fun parseDraftReviewJson(raw: String, fallbackDraft: String): ParsedReview {
        val cleaned = raw
            .replace(Regex("^```json\\s*", RegexOption.IGNORE_CASE), "")
            .replace(Regex("^```\\s*"), "")
            .replace(Regex("\\s*```$"), "")
            .trim()

        val jsonCandidate = if (cleaned.contains('{') && cleaned.contains('}')) {
            cleaned.substring(cleaned.indexOf('{'), cleaned.lastIndexOf('}') + 1)
        } else {
            cleaned
        }

        val obj = runCatching { JSONObject(jsonCandidate) }.getOrNull()
        if (obj != null) {
            val verdict = DraftReviewVerdict.fromRaw(obj.optString("verdict"))
            val feedback = obj.optString("feedback").trim().ifBlank {
                when (verdict) {
                    DraftReviewVerdict.GOOD -> "متن شما خوب و آماده ارسال است."
                    DraftReviewVerdict.CAUTION -> "پیشنهاد می‌شود قبل از ارسال، لحن این پیام را کمی آرام‌تر کنید."
                    DraftReviewVerdict.IMPROVE -> "نسخه روان‌تر و طبیعی‌تر آماده شد."
                }
            }
            val improved = obj.optString("improved").trim().ifBlank { fallbackDraft }
            return ParsedReview(verdict, feedback, improved)
        }

        return ParsedReview(
            verdict = DraftReviewVerdict.IMPROVE,
            feedbackFa = "پیشنهاد بازنویسی متن شما آماده شد:",
            improvedText = cleaned.ifBlank { fallbackDraft }
        )
    }

    private data class ParsedReview(
        val verdict: DraftReviewVerdict,
        val feedbackFa: String,
        val improvedText: String
    )

    suspend fun testConnection(overrideConfig: AssistantConfig? = null): ConnectionTestResult {
        return apiClient.testConnection(overrideConfig ?: configStore.getCurrent())
    }

    companion object {
        private const val ORDER_STEP = 10_000L
        private const val DEFAULT_AI_HISTORY_LIMIT = 32
    }
}
