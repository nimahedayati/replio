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
import com.example.data.model.MessengerApps
import com.example.messenger.MessengerRegistry
import com.example.messenger.SmsHistoryReader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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
    private var visibilityJob: Job? = null
    private var captureJob: Job? = null
    private var pendingTrailingCapture: Boolean = false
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
            // Keep packageNames null so we immediately know when the user leaves Telegram
            // and can hide the floating dock outside active chats. Non-messenger windows are
            // never inspected or read.
            packageNames = null
            eventTypes = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or
                AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED or
                AccessibilityEvent.TYPE_VIEW_SCROLLED or
                AccessibilityEvent.TYPE_VIEW_FOCUSED
            feedbackType = AccessibilityServiceInfo.FEEDBACK_GENERIC
            notificationTimeout = 60L
            flags = flags or
                AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or
                AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or
                AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        if (!ConversationStateHolder.isAssistantActive.value) {
            ConversationStateHolder.setInDirectChatScreen(false)
            return
        }

        val pkg = event.packageName?.toString().orEmpty()
        if (pkg.isBlank()) return

        // Ignore soft keyboards & transient system dialogs so typing inside Telegram never hides the dock
        if (isIgnoredTransientPackage(pkg)) return

        val eventType = event.eventType

        // If user switched to Replio or any non-messenger app, hide the floating dock immediately
        // without inspecting that window's content.
        val adapter = registry.findAdapter(pkg)
        if (adapter == null) {
            if (eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
                if (pkg == packageName) {
                    // Opening MainActivity hides the dock; overlay windows won't fire TYPE_WINDOW_STATE_CHANGED
                    val cls = event.className?.toString().orEmpty()
                    if (cls.contains("MainActivity", ignoreCase = true)) {
                        cancelPendingJobs()
                        ConversationStateHolder.setInDirectChatScreen(false)
                    }
                } else {
                    cancelPendingJobs()
                    ConversationStateHolder.setInDirectChatScreen(false)
                }
            }
            return
        }

        lastPackageName = pkg

        val currentlyInChat = ConversationStateHolder.isInDirectChatScreen.value

        // Fast-path visibility check: NEVER reset-debounce dock appearance when opening a chat!
        if (eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            lastSignature = ""
            visibilityJob?.cancel()
            visibilityJob = serviceScope.launch {
                // Immediate check (no delay) + quick follow-up once Telegram finishes slide animation (~140ms)
                processActiveWindow(pkg, adapter, forceRefresh = false)
                delay(140L)
                processActiveWindow(pkg, adapter, forceRefresh = false)
            }
            return
        }

        if (!currentlyInChat && visibilityJob?.isActive != true) {
            // While dock is hidden inside Telegram, probe promptly so opening a chat reveals it in <150ms
            visibilityJob = serviceScope.launch {
                delay(50L)
                processActiveWindow(pkg, adapter, forceRefresh = false)
            }
            return
        }

        // Throttled message capture with trailing flush so stopping scroll or sending a reply is NEVER missed!
        if (captureJob?.isActive == true) {
            pendingTrailingCapture = true
        } else {
            val captureDelayMs = when (eventType) {
                AccessibilityEvent.TYPE_VIEW_SCROLLED -> 220L
                else -> 300L
            }
            captureJob = serviceScope.launch {
                delay(captureDelayMs)
                processActiveWindow(pkg, adapter, forceRefresh = false)
                if (pendingTrailingCapture) {
                    pendingTrailingCapture = false
                    delay(200L)
                    processActiveWindow(pkg, adapter, forceRefresh = false)
                }
            }
        }
    }

    private fun cancelPendingJobs() {
        visibilityJob?.cancel()
        captureJob?.cancel()
        pendingTrailingCapture = false
    }

    private fun isIgnoredTransientPackage(pkg: String): Boolean {
        val lower = pkg.lowercase()
        return lower.contains("inputmethod") ||
            lower.contains("gboard") ||
            lower.contains("swiftkey") ||
            lower.contains("honeyboard") ||
            lower.contains("keyboard") ||
            lower.contains("touchpal") ||
            lower.contains("fleksy") ||
            lower == "com.android.systemui"
    }

    private suspend fun processActiveWindow(
        packageName: String,
        adapter: com.example.messenger.MessengerAdapter,
        forceRefresh: Boolean
    ): ConversationSnapshot? {
        val root = findTargetMessengerRoot()
        if (root == null) {
            ConversationStateHolder.setInDirectChatScreen(false)
            return null
        }

        val config = repository.getCurrentConfig()
        val widthPx = resources.displayMetrics.widthPixels
        val heightPx = resources.displayMetrics.heightPixels

        val rawSnapshot = runCatching {
            adapter.extractSnapshot(
                rootNode = root,
                packageName = packageName,
                screenWidthPx = widthPx,
                screenHeightPx = heightPx,
                maxMessages = maxOf(config.contextWindowSize, 28)
            )
        }.getOrNull()

        // Strictly allow floating dock ONLY inside verified non-channel chats
        val isRealDirectOrGroupChat = rawSnapshot != null &&
            !rawSnapshot.isChannel &&
            rawSnapshot.isHeaderVerified

        ConversationStateHolder.setInDirectChatScreen(isRealDirectOrGroupChat)

        if (rawSnapshot == null || rawSnapshot.isChannel) {
            return null
        }

        // For Google Messages (SMS): NEVER scrape SMS bubbles via Accessibility — read real history
        // directly from Android's `content://sms` provider on Dispatchers.IO!
        val snapshot = if (rawSnapshot.messengerId == MessengerApps.SMS) {
            withContext(Dispatchers.IO) {
                val resolvedName = SmsHistoryReader.resolveContactName(
                    this@TelegramAccessibilityService,
                    rawSnapshot.contactName
                ).ifBlank { rawSnapshot.contactName }
                val smsMessages = SmsHistoryReader.readMessagesForContact(
                    context = this@TelegramAccessibilityService,
                    contactNameOrNumber = rawSnapshot.contactName,
                    maxMessages = maxOf(config.contextWindowSize, 60)
                )
                val smsSig = "SMS:$resolvedName:${smsMessages.size}:${smsMessages.lastOrNull()?.messageTimestampMillis ?: 0L}"
                rawSnapshot.copy(
                    contactName = resolvedName,
                    messages = smsMessages,
                    signature = smsSig
                )
            }
        } else {
            rawSnapshot
        }

        val isChanged = snapshot.signature != lastSignature
        if (!isChanged && !forceRefresh) {
            return snapshot
        }
        lastSignature = snapshot.signature

        ConversationStateHolder.publishSnapshot(snapshot)

        // Strictly save messages locally ONLY when header + composer are verified inside a real non-channel chat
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
        val root = findTargetMessengerRoot() ?: return ConversationStateHolder.activeSnapshot.value?.takeIf { !it.isChannel }
        val pkg = root.packageName?.toString() ?: lastPackageName
        val adapter = registry.findAdapter(pkg) ?: return ConversationStateHolder.activeSnapshot.value?.takeIf { !it.isChannel }
        return processActiveWindow(pkg, adapter, forceRefresh = true)
    }

    /**
     * Reads the live draft text currently sitting in the active messenger's composer box.
     */
    fun captureCurrentComposerText(): String {
        val root = findTargetMessengerRoot() ?: return ""
        val pkg = root.packageName?.toString() ?: lastPackageName
        val adapter = registry.findAdapter(pkg) ?: return ""
        return runCatching { adapter.readComposerDraft(root) }.getOrDefault("")
    }

    /**
     * Inserts the generated draft into the active messenger's composer EditText WITHOUT sending.
     * Falls back to copying to clipboard if the app rejects ACTION_SET_TEXT.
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
                    ConversationStateHolder.setStatusMessage("پیش‌نویس در کادر تایپ قرار گرفت.")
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
            val candidateWindows = windows.orEmpty()
                .sortedByDescending { it.layer }
            for (window in candidateWindows) {
                val root = window.root ?: continue
                if (registry.findAdapter(root.packageName?.toString()) != null) {
                    return root
                }
            }
        }
        return null
    }

    override fun onInterrupt() {
        cancelPendingJobs()
        autoGenJob?.cancel()
    }

    override fun onDestroy() {
        instanceRef = null
        ConversationStateHolder.setAccessibilityConnected(false)
        cancelPendingJobs()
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
