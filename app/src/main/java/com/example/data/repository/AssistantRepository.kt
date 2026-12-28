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
import com.example.data.model.GenerationResult
import com.example.data.model.ReplyTone
import com.example.data.remote.OpenAiCompatibleClient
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

    suspend fun clearAllMemories() {
        contactDao.clearAll()
        historyDao.clearAll()
    }

    /**
     * Records a newly observed conversation contact (without overwriting user-authored notes/tone).
     */
    suspend fun recordObservedContact(snapshot: ConversationSnapshot): ContactMemoryEntity {
        val existing = contactDao.getByKey(snapshot.contactKey)
        val snippet = snapshot.latestIncomingMessage?.text?.take(140).orEmpty()
        return if (existing == null) {
            val created = ContactMemoryEntity(
                contactKey = snapshot.contactKey,
                messengerId = snapshot.messengerId,
                displayName = snapshot.contactName,
                lastConversationSummary = snippet,
                messageCountSeen = snapshot.messages.size,
                lastSeenAtMillis = snapshot.capturedAtMillis
            )
            contactDao.upsert(created)
            created
        } else {
            val updated = existing.copy(
                displayName = snapshot.contactName,
                lastConversationSummary = if (snippet.isNotBlank()) snippet else existing.lastConversationSummary,
                messageCountSeen = existing.messageCountSeen + 1,
                lastSeenAtMillis = snapshot.capturedAtMillis
            )
            contactDao.upsert(updated)
            updated
        }
    }

    suspend fun isBlockedByKeywords(snapshot: ConversationSnapshot): Boolean {
        val raw = configStore.getCurrent().excludedKeywords
        if (raw.isBlank()) return false
        val keywords = raw.split(',', '،', '\n')
            .map { it.trim().lowercase() }
            .filter { it.isNotBlank() }
        if (keywords.isEmpty()) return false
        val recentText = snapshot.messages.takeLast(4).joinToString(" ") { it.text }.lowercase()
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

    suspend fun testConnection(overrideConfig: AssistantConfig? = null): ConnectionTestResult {
        return apiClient.testConnection(overrideConfig ?: configStore.getCurrent())
    }
}
