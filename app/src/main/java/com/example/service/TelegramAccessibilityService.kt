package com.example.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.example.NegarApplication
import com.example.data.model.ConversationSnapshot
import com.example.data.model.GenerationResult
import com.example.messenger.MessengerRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.lang.ref.WeakReference

/**
 * Optimized Accessibility Service that observes only supported messengers (Phase 1: Telegram),
 * debounces UI churn, deduplicates conversation signatures, strictly validates toolbar headers
 * (never creating junk contacts on scroll), and supports draft reading/insertion ONLY.
 *
 * Zero auto-send capability exists in this service by design.
 */
class TelegramAccessibilityService : AccessibilityService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var debounceJob: Job? = null
    private var autoGenJob: Job? = null
    private var lastSignature: String = ""
    private var lastPackageName: String = ""

    private val app get() = applicationContext as NegarApplication
    private val registry: MessengerRegistry get() = app.container.messengerRegistry
    private val repository get() = app.container.repository

    override fun onServiceConnected() {
        super.onServiceConnected()
        instanceRef = WeakReference(this)
        ConversationStateHolder.setAccessibilityConnected(true)

        serviceInfo = serviceInfo?.apply {
            packageNames = registry.allSupportedPackages().toTypedArray()
            eventTypes = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or
                AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED or
                AccessibilityEvent.TYPE_VIEW_SCROLLED or
                AccessibilityEvent.TYPE_VIEW_FOCUSED
            feedbackType = AccessibilityServiceInfo.FEEDBACK_GENERIC
            notificationTimeout = 150L
            flags = flags or
                AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or
                AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or
                AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        if (!ConversationStateHolder.isAssistantActive.value) return

        val pkg = event.packageName?.toString() ?: return
        val adapter = registry.findAdapter(pkg) ?: return
        lastPackageName = pkg

        val eventType = event.eventType
        if (eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            lastSignature = ""
        }

        val userDebounce = repository.getCurrentConfig().debounceMs.coerceIn(500L, 5000L)
        // Capture locally quickly on entering a chat or scrolling so intermediate messages are saved
        val captureDelayMs = when (eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> 280L
            AccessibilityEvent.TYPE_VIEW_SCROLLED -> 360L
            else -> minOf(userDebounce, 750L)
        }

        debounceJob?.cancel()
        debounceJob = serviceScope.launch {
            delay(captureDelayMs)
            processActiveWindow(pkg, adapter, forceRefresh = false)
        }
    }

    private suspend fun processActiveWindow(
        packageName: String,
        adapter: com.example.messenger.MessengerAdapter,
        forceRefresh: Boolean
    ): ConversationSnapshot? {
        val root = findTargetMessengerRoot() ?: return null
        val config = repository.getCurrentConfig()
        val widthPx = resources.displayMetrics.widthPixels
        val heightPx = resources.displayMetrics.heightPixels

        val snapshot = runCatching {
            adapter.extractSnapshot(
                rootNode = root,
                packageName = packageName,
                screenWidthPx = widthPx,
                screenHeightPx = heightPx,
                maxMessages = maxOf(config.contextWindowSize, 24)
            )
        }.getOrNull() ?: return null

        val isChanged = snapshot.signature != lastSignature
        if (!isChanged && !forceRefresh) {
            return snapshot
        }
        lastSignature = snapshot.signature

        ConversationStateHolder.publishSnapshot(snapshot)

        // Strictly save messages locally ONLY when header + composer are verified inside a real chat.
        // Duplicate messages are rejected deterministically by SHA-256 unique index in Room.
        if (snapshot.isHeaderVerified && snapshot.messages.isNotEmpty()) {
            repository.persistObservedMessages(snapshot)
        }

        if (!forceRefresh && isChanged && config.autoGenerateOnNewMessage &&
            snapshot.latestIncomingMessage != null && config.isReadyForRequests
        ) {
            autoGenJob?.cancel()
            autoGenJob = serviceScope.launch {
                delay(config.debounceMs.coerceIn(600L, 5000L))
                if (ConversationStateHolder.isGenerating.value) return@launch
                ConversationStateHolder.setGenerating(true)
                when (val result = repository.generateReplyForSnapshot(snapshot)) {
                    is GenerationResult.Success -> ConversationStateHolder.setDraft(result.text)
                    is GenerationResult.Error -> ConversationStateHolder.setError(result.messageFa)
                }
                ConversationStateHolder.setGenerating(false)
            }
        }
        return snapshot
    }

    /**
     * Performs an immediate lightweight window read right before generating or reviewing text.
     */
    suspend fun refreshSnapshotNow(): ConversationSnapshot? {
        val root = findTargetMessengerRoot() ?: return ConversationStateHolder.activeSnapshot.value
        val pkg = root.packageName?.toString() ?: lastPackageName
        val adapter = registry.findAdapter(pkg) ?: return ConversationStateHolder.activeSnapshot.value
        return processActiveWindow(pkg, adapter, forceRefresh = true)
    }

    /**
     * Reads the live draft text currently sitting in Telegram's composer box.
     */
    fun captureCurrentComposerText(): String {
        val root = findTargetMessengerRoot() ?: return ""
        val pkg = root.packageName?.toString() ?: lastPackageName
        val adapter = registry.findAdapter(pkg) ?: return ""
        return runCatching { adapter.readComposerDraft(root) }.getOrDefault("")
    }

    /**
     * Inserts the generated draft into Telegram's composer EditText WITHOUT sending.
     * Falls back to copying to clipboard if Telegram rejects ACTION_SET_TEXT.
     */
    fun insertDraftIntoActiveChat(draftText: String): Boolean {
        val text = draftText.trim()
        if (text.isBlank()) return false

        val activeRoot = findTargetMessengerRoot()
        if (activeRoot != null) {
            val pkg = activeRoot.packageName?.toString() ?: lastPackageName
            val adapter = registry.findAdapter(pkg)
            if (adapter != null) {
                val ok = runCatching { adapter.insertDraftOnly(activeRoot, text) }.getOrDefault(false)
                if (ok) {
                    ConversationStateHolder.setStatusMessage("پیش‌نویس در کادر تایپ تلگرام قرار گرفت.")
                    return true
                }
            }
        }

        copyToClipboard(this, text)
        ConversationStateHolder.setStatusMessage("کادر تایپ در دسترس نبود؛ متن در حافظه کپی شد.")
        return false
    }

    private fun findTargetMessengerRoot(): AccessibilityNodeInfo? {
        val primary = rootInActiveWindow
        if (primary != null && registry.findAdapter(primary.packageName?.toString()) != null) {
            return primary
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            for (window in windows) {
                val root = window.root ?: continue
                if (registry.findAdapter(root.packageName?.toString()) != null) {
                    return root
                }
            }
        }
        return null
    }

    override fun onInterrupt() {
        debounceJob?.cancel()
        autoGenJob?.cancel()
    }

    override fun onDestroy() {
        instanceRef = null
        ConversationStateHolder.setAccessibilityConnected(false)
        debounceJob?.cancel()
        autoGenJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        @Volatile
        private var instanceRef: WeakReference<TelegramAccessibilityService>? = null

        fun getInstance(): TelegramAccessibilityService? = instanceRef?.get()

        fun copyToClipboard(context: Context, text: String) {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
            cm.setPrimaryClip(ClipData.newPlainText("Replio Reply", text))
        }
    }
}
