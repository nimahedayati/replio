package com.example.data.repository

import com.example.data.local.ContactMemoryDao
import com.example.data.local.ContactMemoryEntity
import com.example.data.local.DraftHistoryDao
import com.example.data.local.DraftHistoryEntity
import com.example.data.local.PersonaDao
import com.example.data.local.PersonaEntity
import com.example.data.local.SecureConfigStore
import com.example.data.model.AssistantConfig
import com.example.data.model.ConnectionTestResult
import com.example.data.model.ConversationSnapshot
import com.example.data.model.DraftReviewResult
import com.example.data.model.DraftReviewVerdict
import com.example.data.model.GenerationResult
import com.example.data.model.ReplyTone
import com.example.data.remote.OpenAiCompatibleClient
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map

class AssistantRepository(
    private val personaDao: PersonaDao,
    private val contactDao: ContactMemoryDao,
    private val historyDao: DraftHistoryDao,
    private val configStore: SecureConfigStore,
    private val apiClient: OpenAiCompatibleClient
) {
    private val moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
    private val jsonMapAdapter = moshi.adapter<Map<String, Any?>>(
        Types.newParameterizedType(Map::class.java, String::class.java, Any::class.java)
    )

    val configFlow: StateFlow<AssistantConfig> = configStore.config

    val personaFlow: Flow<PersonaEntity> = personaDao.observePersona().map { it ?: PersonaEntity() }

    val contactsFlow: Flow<List<ContactMemoryEntity>> = contactDao.observeAll()

    val recentDraftsFlow: Flow<List<DraftHistoryEntity>> = historyDao.observeRecent()

    fun getCurrentConfig(): AssistantConfig = configStore.getCurrent()

    fun updateConfig(transform: (AssistantConfig) -> AssistantConfig) = configStore.update(transform)

    fun clearApiKey() = configStore.clearApiKey()

    suspend fun getPersonaOrDefault(): PersonaEntity = personaDao.getPersona() ?: PersonaEntity()

    suspend fun savePersona(persona: PersonaEntity) {
        personaDao.upsert(persona.copy(id = 1, updatedAtMillis = System.currentTimeMillis()))
    }

    suspend fun saveContact(contact: ContactMemoryEntity) {
        contactDao.upsert(contact)
    }

    suspend fun deleteContact(contact: ContactMemoryEntity) {
        contactDao.delete(contact)
    }

    suspend fun clearUnannotatedContacts() {
        contactDao.clearUnannotatedContacts()
    }

    suspend fun clearAllMemories() {
        contactDao.clearAll()
        historyDao.clearAll()
    }

    /**
     * Updates an already-known contact silently, or records a new one only when explicitly
     * requested (verified header + stable interaction) to prevent junk scroll entries.
     */
    suspend fun recordObservedContact(
        snapshot: ConversationSnapshot,
        allowCreate: Boolean = false
    ): ContactMemoryEntity? {
        if (!snapshot.isHeaderVerified) return null
        val cleanName = snapshot.contactName.trim()
        if (cleanName.length !in 2..42 || cleanName == "گفتگوی فعال تلگرام") return null

        val existing = contactDao.getByKey(snapshot.contactKey)
        val snippet = snapshot.latestIncomingMessage?.text?.take(140).orEmpty()
        return if (existing == null) {
            if (!allowCreate) return null
            val created = ContactMemoryEntity(
                contactKey = snapshot.contactKey,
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
                messageCountSeen = existing.messageCountSeen + 1,
                lastSeenAtMillis = snapshot.capturedAtMillis
            )
            contactDao.upsert(updated)
            updated
        }
    }

    suspend fun isBlockedByKeywords(snapshot: ConversationSnapshot, extraText: String = ""): Boolean {
        val raw = configStore.getCurrent().excludedKeywords
        if (raw.isBlank()) return false
        val keywords = raw.split(',', '،', '\n')
            .map { it.trim().lowercase() }
            .filter { it.isNotBlank() }
        if (keywords.isEmpty()) return false
        val recentText = (snapshot.messages.takeLast(4).joinToString(" ") { it.text } + " " + extraText).lowercase()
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
        val contact = contactDao.getByKey(snapshot.contactKey)

        if (contact != null && !contact.assistantEnabled) {
            return GenerationResult.Error("دستیار برای مخاطب «${contact.displayName}» غیرفعال شده است.")
        }

        if (isBlockedByKeywords(snapshot)) {
            return GenerationResult.Error("پیام‌های اخیر حاوی کلمه کلیدی حساس هستند و برای حفظ حریم خصوصی به AI ارسال نشدند.")
        }

        // Only auto-create contact memory once the user actively generates for a verified chat
        recordObservedContact(snapshot, allowCreate = true)

        val messages = PromptBuilder.buildMessages(
            persona = persona,
            contact = contact,
            contactDisplayName = snapshot.contactName,
            isGroupChat = snapshot.isGroupChat,
            recentMessages = snapshot.messages.takeLast(config.contextWindowSize),
            previousDraft = previousDraft,
            refineInstruction = refineInstruction,
            overrideTone = overrideTone
        )

        val result = apiClient.generateReply(config, messages)
        if (result is GenerationResult.Success) {
            historyDao.insert(
                DraftHistoryEntity(
                    contactKey = snapshot.contactKey,
                    contactName = snapshot.contactName,
                    lastIncomingPreview = snapshot.latestIncomingMessage?.text?.take(120).orEmpty(),
                    generatedDraft = result.text,
                    refineInstruction = refineInstruction.orEmpty()
                )
            )
        }
        return result
    }

    /**
     * Reviews the user's own typed draft, warns if the tone/timing feels off,
     * and returns a polished, natural improved version.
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
        val contact = contactDao.getByKey(snapshot.contactKey)

        if (isBlockedByKeywords(snapshot, draft)) {
            return DraftReviewResult.Error("متن حاوی کلمه کلیدی حساس است و برای حفظ حریم خصوصی به AI ارسال نشد.")
        }

        recordObservedContact(snapshot, allowCreate = true)

        val messages = PromptBuilder.buildDraftReviewMessages(
            persona = persona,
            contact = contact,
            contactDisplayName = snapshot.contactName,
            isGroupChat = snapshot.isGroupChat,
            recentMessages = snapshot.messages.takeLast(config.contextWindowSize),
            userDraft = draft,
            customImprovePrompt = config.improvePrompt
        )

        return when (val rawResult = apiClient.generateReply(config, messages, temperature = 0.55, maxTokens = 480)) {
            is GenerationResult.Error -> DraftReviewResult.Error(rawResult.messageFa)
            is GenerationResult.Success -> {
                val parsed = parseDraftReviewJson(rawResult.text, fallbackDraft = draft)
                historyDao.insert(
                    DraftHistoryEntity(
                        contactKey = snapshot.contactKey,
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

        val map = runCatching { jsonMapAdapter.fromJson(jsonCandidate) }.getOrNull()
        if (map != null) {
            val verdict = DraftReviewVerdict.fromRaw(map["verdict"] as? String)
            val feedback = (map["feedback"] as? String)?.trim().orEmpty().ifBlank {
                when (verdict) {
                    DraftReviewVerdict.GOOD -> "متن شما خوب و آماده ارسال است."
                    DraftReviewVerdict.CAUTION -> "پیشنهاد می‌شود قبل از ارسال، لحن این پیام را کمی آرام‌تر کنید."
                    DraftReviewVerdict.IMPROVE -> "نسخه روان‌تر و طبیعی‌تر آماده شد."
                }
            }
            val improved = (map["improved"] as? String)?.trim().orEmpty().ifBlank { fallbackDraft }
            return ParsedReview(verdict, feedback, improved)
        }

        // Graceful fallback for smaller local models that ignore JSON formatting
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
}
