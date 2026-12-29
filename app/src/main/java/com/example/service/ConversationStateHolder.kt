package com.example.service

import com.example.data.model.ConversationSnapshot
import com.example.data.model.DraftReviewFeedback
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * In-memory reactive bridge shared by TelegramAccessibilityService,
 * FloatingOverlayService, and the main Compose UI.
 */
object ConversationStateHolder {

    private val _isAssistantActive = MutableStateFlow(true)
    val isAssistantActive: StateFlow<Boolean> = _isAssistantActive.asStateFlow()

    private val _isAccessibilityConnected = MutableStateFlow(false)
    val isAccessibilityConnected: StateFlow<Boolean> = _isAccessibilityConnected.asStateFlow()

    private val _isOverlayRunning = MutableStateFlow(false)
    val isOverlayRunning: StateFlow<Boolean> = _isOverlayRunning.asStateFlow()

    private val _isInDirectChatScreen = MutableStateFlow(false)
    val isInDirectChatScreen: StateFlow<Boolean> = _isInDirectChatScreen.asStateFlow()

    private val _activeSnapshot = MutableStateFlow<ConversationSnapshot?>(null)
    val activeSnapshot: StateFlow<ConversationSnapshot?> = _activeSnapshot.asStateFlow()

    private val _currentDraft = MutableStateFlow("")
    val currentDraft: StateFlow<String> = _currentDraft.asStateFlow()

    private val _reviewFeedback = MutableStateFlow<DraftReviewFeedback?>(null)
    val reviewFeedback: StateFlow<DraftReviewFeedback?> = _reviewFeedback.asStateFlow()

    private val _isGenerating = MutableStateFlow(false)
    val isGenerating: StateFlow<Boolean> = _isGenerating.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    private val _eventsCount = MutableStateFlow(0)
    val eventsCount: StateFlow<Int> = _eventsCount.asStateFlow()

    private val _lastUpdatedSignature = MutableStateFlow("")
    val lastUpdatedSignature: StateFlow<String> = _lastUpdatedSignature.asStateFlow()

    fun setAssistantActive(active: Boolean) {
        _isAssistantActive.value = active
        _errorMessage.value = null
    }

    fun toggleAssistantActive(): Boolean {
        val next = !_isAssistantActive.value
        _isAssistantActive.value = next
        return next
    }

    fun setAccessibilityConnected(connected: Boolean) {
        _isAccessibilityConnected.value = connected
        if (!connected) {
            _isInDirectChatScreen.value = false
        }
    }

    fun setOverlayRunning(running: Boolean) {
        _isOverlayRunning.value = running
    }

    fun setInDirectChatScreen(inChat: Boolean) {
        if (_isInDirectChatScreen.value != inChat) {
            _isInDirectChatScreen.value = inChat
        }
    }

    fun publishSnapshot(snapshot: ConversationSnapshot) {
        _activeSnapshot.value = snapshot
        _lastUpdatedSignature.value = snapshot.signature
        _eventsCount.value += 1
        _errorMessage.value = null
    }

    fun setDraft(draft: String, feedback: DraftReviewFeedback? = null) {
        _currentDraft.value = draft
        _reviewFeedback.value = feedback
        _errorMessage.value = null
    }

    fun clearReviewFeedback() {
        _reviewFeedback.value = null
    }

    fun setGenerating(generating: Boolean) {
        _isGenerating.value = generating
    }

    fun setError(message: String?) {
        _errorMessage.value = message
    }

    fun setStatusMessage(message: String?) {
        _statusMessage.value = message
    }

    fun clearConversation() {
        _activeSnapshot.value = null
        _currentDraft.value = ""
        _reviewFeedback.value = null
        _errorMessage.value = null
        _lastUpdatedSignature.value = ""
    }
}
