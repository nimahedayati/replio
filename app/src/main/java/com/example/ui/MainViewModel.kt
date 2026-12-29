package com.example.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.NegarApplication
import com.example.data.local.ContactMemoryEntity
import com.example.data.local.DraftHistoryEntity
import com.example.data.local.PersonaEntity
import com.example.data.model.AssistantConfig
import com.example.data.model.ChatMessage
import com.example.data.model.ConnectionTestResult
import com.example.data.model.ConversationSnapshot
import com.example.data.model.DraftReviewFeedback
import com.example.data.model.DraftReviewResult
import com.example.data.model.GenerationResult
import com.example.service.ConversationStateHolder
import com.example.util.SystemPermissionsHelper
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import com.example.data.local.ChatMessageEntity

data class PermissionStatus(
    val overlayGranted: Boolean = false,
    val accessibilityEnabled: Boolean = false,
    val notificationGranted: Boolean = true,
    val readSmsGranted: Boolean = false,
    val readContactsGranted: Boolean = false,
    val telegramInstalled: Boolean = false,
    val googleMessagesInstalled: Boolean = false
)

data class SandboxUiState(
    val contactName: String = "علی رضایی",
    val sampleConversation: String = "سلام خوبی؟ فردا عصر وقت داری بریم درباره پروژه جدید صحبت کنیم؟",
    val userDraftToReview: String = "باشه اصلاً هر طور خودت می‌دونی، من وقت ندارم",
    val generatedDraft: String = "",
    val reviewFeedback: DraftReviewFeedback? = null,
    val isLoading: Boolean = false,
    val error: String? = null
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val container = (application as NegarApplication).container
    private val repository = container.repository
    val messengerRegistry = container.messengerRegistry

    val config: StateFlow<AssistantConfig> = repository.configFlow

    val persona: StateFlow<PersonaEntity> = repository.personaFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = PersonaEntity()
    )

    val contacts: StateFlow<List<ContactMemoryEntity>> = repository.contactsFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val messageCountsByContact: StateFlow<Map<String, Map<String, Int>>> =
        repository.messageCountsFlow
            .map { rows ->
                rows.groupBy { it.contactKey }
                    .mapValues { (_, list) -> list.associate { it.messengerId to it.count } }
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000),
                initialValue = emptyMap()
            )

    fun observeMessagesForContact(contactKey: String, messengerId: String): Flow<List<ChatMessageEntity>> {
        return repository.observeMessagesForContact(contactKey, messengerId)
    }

    val recentDrafts: StateFlow<List<DraftHistoryEntity>> = repository.recentDraftsFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val isAssistantActive: StateFlow<Boolean> = ConversationStateHolder.isAssistantActive
    val isOverlayRunning: StateFlow<Boolean> = ConversationStateHolder.isOverlayRunning
    val isAccessibilityConnected: StateFlow<Boolean> = ConversationStateHolder.isAccessibilityConnected
    val activeSnapshot: StateFlow<ConversationSnapshot?> = ConversationStateHolder.activeSnapshot
    val eventsCount: StateFlow<Int> = ConversationStateHolder.eventsCount

    private val _permissions = MutableStateFlow(PermissionStatus())
    val permissions: StateFlow<PermissionStatus> = _permissions.asStateFlow()

    private val _connectionTestResult = MutableStateFlow<ConnectionTestResult?>(null)
    val connectionTestResult: StateFlow<ConnectionTestResult?> = _connectionTestResult.asStateFlow()

    private val _isTestingConnection = MutableStateFlow(false)
    val isTestingConnection: StateFlow<Boolean> = _isTestingConnection.asStateFlow()

    private val _snackbarMessage = MutableStateFlow<String?>(null)
    val snackbarMessage: StateFlow<String?> = _snackbarMessage.asStateFlow()

    private val _sandboxState = MutableStateFlow(SandboxUiState())
    val sandboxState: StateFlow<SandboxUiState> = _sandboxState.asStateFlow()

    init {
        refreshPermissions()
    }

    fun refreshPermissions() {
        val ctx = getApplication<Application>()
        val telegramOnlyPackages = messengerRegistry.allSupportedPackages()
            .filterNot { it == "com.google.android.apps.messaging" }
            .toSet()
        _permissions.value = PermissionStatus(
            overlayGranted = SystemPermissionsHelper.hasOverlayPermission(ctx),
            accessibilityEnabled = SystemPermissionsHelper.isAccessibilityServiceEnabled(ctx),
            notificationGranted = SystemPermissionsHelper.hasNotificationPermission(ctx),
            readSmsGranted = SystemPermissionsHelper.hasReadSmsPermission(ctx),
            readContactsGranted = SystemPermissionsHelper.hasReadContactsPermission(ctx),
            telegramInstalled = SystemPermissionsHelper.findInstalledTelegramPackage(
                ctx,
                telegramOnlyPackages
            ) != null,
            googleMessagesInstalled = SystemPermissionsHelper.isGoogleMessagesInstalled(ctx)
        )
    }

    fun syncSmsForContact(displayName: String) {
        val ctx = getApplication<Application>()
        if (!SystemPermissionsHelper.hasReadSmsPermission(ctx)) return
        viewModelScope.launch {
            repository.syncSmsForContact(ctx, displayName)
        }
    }

    fun syncAllSmsConversations() {
        val ctx = getApplication<Application>()
        if (!SystemPermissionsHelper.hasReadSmsPermission(ctx)) {
            _snackbarMessage.value = "ابتدا مجوز خواندن پیامک را فعال کنید"
            return
        }
        viewModelScope.launch {
            val count = repository.syncAllSmsConversations(ctx)
            _snackbarMessage.value = if (count > 0) {
                "$count پیامک جدید همگام‌سازی شد"
            } else {
                "تاریخچه پیامک‌ها به‌روز است"
            }
        }
    }

    fun toggleAssistantActive() {
        ConversationStateHolder.toggleAssistantActive()
    }

    fun setAssistantActive(active: Boolean) {
        ConversationStateHolder.setAssistantActive(active)
    }

    fun savePersona(updated: PersonaEntity) {
        viewModelScope.launch {
            repository.savePersona(updated)
            _snackbarMessage.value = "شخصیت و سبک نوشتاری ذخیره شد"
        }
    }

    fun saveContact(contact: ContactMemoryEntity) {
        viewModelScope.launch {
            repository.saveContact(contact)
            _snackbarMessage.value = "حافظه مخاطب ذخیره شد"
        }
    }

    fun toggleContactEnabled(contact: ContactMemoryEntity) {
        viewModelScope.launch {
            repository.saveContact(contact.copy(assistantEnabled = !contact.assistantEnabled))
        }
    }

    fun deleteContact(contact: ContactMemoryEntity) {
        viewModelScope.launch {
            repository.deleteContact(contact)
            _snackbarMessage.value = "مخاطب و تاریخچه‌اش حذف شد"
        }
    }

    fun clearHistoryForContactAndApp(contactKey: String, messengerId: String) {
        viewModelScope.launch {
            repository.clearHistoryForContactAndApp(contactKey, messengerId)
            _snackbarMessage.value = "تاریخچه این برنامه پاک شد"
        }
    }

    fun updateConfig(transform: (AssistantConfig) -> AssistantConfig) {
        repository.updateConfig(transform)
    }

    fun saveApiSettings(
        baseUrl: String,
        apiKey: String,
        model: String,
        allowHttpLocal: Boolean
    ) {
        repository.updateConfig {
            it.copy(
                baseUrl = baseUrl.trim(),
                apiKey = apiKey.trim(),
                model = model.trim(),
                allowHttpLocal = allowHttpLocal
            )
        }
        _connectionTestResult.value = null
        _snackbarMessage.value = "تنظیمات API به‌صورت امن ذخیره شد"
    }

    fun clearApiKey() {
        repository.clearApiKey()
        _connectionTestResult.value = null
        _snackbarMessage.value = "کلید API از حافظه امن پاک شد"
    }

    fun testConnection(override: AssistantConfig? = null) {
        if (_isTestingConnection.value) return
        viewModelScope.launch {
            _isTestingConnection.value = true
            _connectionTestResult.value = null
            _connectionTestResult.value = repository.testConnection(override)
            _isTestingConnection.value = false
        }
    }

    fun clearUnannotatedContacts() {
        viewModelScope.launch {
            repository.clearUnannotatedContacts()
            _snackbarMessage.value = "مخاطبان خودکار بدون یادداشت پاک شدند"
        }
    }

    fun clearAllMemories() {
        viewModelScope.launch {
            repository.clearAllMemories()
            ConversationStateHolder.clearConversation()
            _snackbarMessage.value = "تمام حافظه مخاطبان و پیش‌نویس‌ها پاک شد"
        }
    }

    fun updateSandboxInput(
        contactName: String? = null,
        sampleText: String? = null,
        userDraft: String? = null
    ) {
        _sandboxState.value = _sandboxState.value.copy(
            contactName = contactName ?: _sandboxState.value.contactName,
            sampleConversation = sampleText ?: _sandboxState.value.sampleConversation,
            userDraftToReview = userDraft ?: _sandboxState.value.userDraftToReview
        )
    }

    fun runSandboxReview() {
        val current = _sandboxState.value
        if (current.isLoading) return
        val draft = current.userDraftToReview.trim()
        if (draft.isEmpty()) {
            _sandboxState.value = current.copy(error = "ابتدا متن خودتان را برای بررسی بنویسید.")
            return
        }

        val parsedMessages = current.sampleConversation.lines()
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .map { line ->
                when {
                    line.startsWith("من:") -> ChatMessage(line.removePrefix("من:").trim(), isOutgoing = true)
                    line.startsWith("Me:", ignoreCase = true) -> ChatMessage(line.substring(3).trim(), isOutgoing = true)
                    else -> ChatMessage(line, isOutgoing = false, senderName = current.contactName)
                }
            }

        val fakeSnapshot = ConversationSnapshot(
            messengerId = "telegram",
            packageName = "org.telegram.messenger",
            contactName = current.contactName.ifBlank { "مخاطب نمونه" },
            isHeaderVerified = false,
            messages = parsedMessages,
            signature = "sandbox_review_${System.currentTimeMillis()}"
        )

        viewModelScope.launch {
            _sandboxState.value = current.copy(isLoading = true, error = null, reviewFeedback = null)
            when (val result = repository.reviewAndImproveDraft(fakeSnapshot, draft)) {
                is DraftReviewResult.Success -> _sandboxState.value = _sandboxState.value.copy(
                    generatedDraft = result.improvedText,
                    reviewFeedback = DraftReviewFeedback(result.verdict, result.feedbackFa),
                    isLoading = false,
                    error = null
                )
                is DraftReviewResult.Error -> _sandboxState.value = _sandboxState.value.copy(
                    isLoading = false,
                    error = result.messageFa
                )
            }
        }
    }

    fun runSandboxGeneration(refineInstruction: String? = null) {
        val current = _sandboxState.value
        if (current.isLoading) return
        val lines = current.sampleConversation.lines().map { it.trim() }.filter { it.isNotBlank() }
        if (lines.isEmpty()) {
            _sandboxState.value = current.copy(error = "حداقل یک پیام نمونه وارد کنید.")
            return
        }

        val parsedMessages = lines.map { line ->
            when {
                line.startsWith("من:") -> ChatMessage(line.removePrefix("من:").trim(), isOutgoing = true)
                line.startsWith("Me:", ignoreCase = true) -> ChatMessage(line.substring(3).trim(), isOutgoing = true)
                else -> ChatMessage(line, isOutgoing = false, senderName = current.contactName)
            }
        }

        val fakeSnapshot = ConversationSnapshot(
            messengerId = "telegram",
            packageName = "org.telegram.messenger",
            contactName = current.contactName.ifBlank { "مخاطب نمونه" },
            messages = parsedMessages,
            signature = "sandbox_${System.currentTimeMillis()}"
        )

        viewModelScope.launch {
            _sandboxState.value = current.copy(isLoading = true, error = null, reviewFeedback = null)
            val result = repository.generateReplyForSnapshot(
                snapshot = fakeSnapshot,
                previousDraft = if (!refineInstruction.isNullOrBlank()) current.generatedDraft.takeIf { it.isNotBlank() } else null,
                refineInstruction = refineInstruction
            )
            _sandboxState.value = when (result) {
                is GenerationResult.Success -> _sandboxState.value.copy(
                    generatedDraft = result.text,
                    reviewFeedback = null,
                    isLoading = false,
                    error = null
                )
                is GenerationResult.Error -> _sandboxState.value.copy(
                    isLoading = false,
                    error = result.messageFa
                )
            }
        }
    }

    fun consumeSnackbar() {
        _snackbarMessage.value = null
    }
}
