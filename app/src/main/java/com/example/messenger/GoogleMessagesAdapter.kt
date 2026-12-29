package com.example.messenger

import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import com.example.data.model.ConversationSnapshot
import com.example.data.model.MessengerApps

/**
 * Adapter for Google Messages (`com.google.android.apps.messaging`).
 *
 * Crucial design difference vs Telegram:
 * - Does NOT scrape SMS message bubbles via Accessibility!
 * - Uses Accessibility strictly ONLY to:
 *   1) Detect whether an active SMS conversation thread is currently open (showing/hiding the floating dock cleanly).
 *   2) Read the active contact header (name or phone number) so real SMS history is pulled from `content://sms` via `SmsHistoryReader`.
 *   3) Read the user's live draft for Improve Draft and insert replies via `ACTION_SET_TEXT` WITHOUT auto-sending.
 */
class GoogleMessagesAdapter : MessengerAdapter {

    override val messengerId: String = MessengerApps.SMS
    override val displayNameFa: String = "پیامک"
    override val supportedPackages: Set<String> = setOf(
        "com.google.android.apps.messaging"
    )

    override fun extractSnapshot(
        rootNode: AccessibilityNodeInfo,
        packageName: String,
        screenWidthPx: Int,
        screenHeightPx: Int,
        maxMessages: Int
    ): ConversationSnapshot? {
        val rootPkg = rootNode.packageName?.toString().orEmpty()
        if (rootPkg.isNotBlank() && !supportsPackage(rootPkg)) return null

        val effectiveHeight = if (screenHeightPx > 0) screenHeightPx else 2200
        val effectiveWidth = if (screenWidthPx > 0) screenWidthPx else 1080
        val statusBarFloor = (effectiveHeight * 0.025f).toInt().coerceIn(36, 130)
        val toolbarMaxBottom = (effectiveHeight * 0.145f).toInt().coerceIn(190, 380)

        // Active conversation screen in Google Messages ALWAYS has a bottom message composer EditText
        val composer = findComposerNode(rootNode) ?: return null
        val composerBounds = Rect().also { composer.getBoundsInScreen(it) }
        if (composerBounds.top < effectiveHeight * 0.35f) {
            // Avoid matching search boxes on conversation list / settings
            return null
        }

        // Skip read-only shortcode / broadcast conversations where replying isn't allowed
        val composerHint = composer.hintText?.toString().orEmpty().lowercase()
        if (composerHint.contains("can't reply") ||
            composerHint.contains("cannot reply") ||
            composerHint.contains("پاسخ") && composerHint.contains("امکان")
        ) {
            return null
        }

        val backBounds = findBackButtonBounds(rootNode, statusBarFloor, toolbarMaxBottom)
        val headerTitle = extractConversationTitle(
            rootNode = rootNode,
            statusBarFloor = statusBarFloor,
            toolbarMaxBottom = toolbarMaxBottom,
            screenWidthPx = effectiveWidth,
            backBounds = backBounds
        )

        // Require verified conversation header (back button + real title/number) so chat list never shows the dock
        if (headerTitle.isBlank()) return null

        val draft = extractComposerText(composer)
        return ConversationSnapshot(
            messengerId = messengerId,
            packageName = packageName,
            contactName = headerTitle,
            isGroupChat = false,
            isChannel = false,
            isHeaderVerified = true,
            composerDraft = draft,
            // Messages are intentionally NOT scraped from Accessibility — fetched directly from content://sms!
            messages = emptyList(),
            signature = "SMS:$headerTitle"
        )
    }

    override fun findComposerNode(rootNode: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val candidates = mutableListOf<Pair<Int, AccessibilityNodeInfo>>()
        traverseTree(rootNode, depth = 0) { node ->
            val cls = node.className?.toString().orEmpty()
            val isEditable = node.isEditable || cls.contains("EditText", ignoreCase = true)
            if (!isEditable || !node.isVisibleToUser) return@traverseTree

            val viewId = node.viewIdResourceName.orEmpty().lowercase()
            val hint = node.hintText?.toString().orEmpty().lowercase()
            val desc = node.contentDescription?.toString().orEmpty().lowercase()
            val bounds = Rect().also { node.getBoundsInScreen(it) }

            // Strictly ignore search bars
            if (viewId.contains("search") || hint.contains("search") || hint.contains("جستجو") ||
                desc.contains("search") || desc.contains("جستجو")
            ) {
                return@traverseTree
            }

            var score = bounds.bottom
            if (viewId.contains("compose_message_text") || viewId.contains("compose_text")) score += 10_000
            if (hint.contains("text message") || hint.contains("rcs") || hint.contains("sms") ||
                hint.contains("پیام") || hint.contains("message")
            ) {
                score += 5_000
            }
            candidates.add(score to node)
        }
        return candidates.maxByOrNull { it.first }?.second
    }

    override fun readComposerDraft(rootNode: AccessibilityNodeInfo): String {
        val composer = findComposerNode(rootNode) ?: return ""
        return extractComposerText(composer)
    }

    override fun insertDraftOnly(rootNode: AccessibilityNodeInfo, draftText: String): Boolean {
        val composer = findComposerNode(rootNode) ?: return false
        if (draftText.isBlank()) return false

        composer.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle().apply {
            putCharSequence(
                AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                draftText
            )
        }
        return composer.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    private fun extractComposerText(composer: AccessibilityNodeInfo): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && composer.isShowingHintText) {
            return ""
        }
        val text = composer.text?.toString()?.trim().orEmpty()
        val hint = composer.hintText?.toString()?.trim().orEmpty()
        if (text.isBlank()) return ""
        if (hint.isNotBlank() && text.equals(hint, ignoreCase = true)) return ""
        val lower = text.lowercase()
        if (lower == "text message" || lower == "rcs message" || lower == "sms" || text == "پیام متنی") {
            return ""
        }
        return text
    }

    private fun findBackButtonBounds(
        rootNode: AccessibilityNodeInfo,
        statusBarFloor: Int,
        toolbarMaxBottom: Int
    ): Rect? {
        var found: Rect? = null
        traverseTree(rootNode, depth = 0) { node ->
            if (found != null || !node.isVisibleToUser) return@traverseTree
            val bounds = Rect().also { node.getBoundsInScreen(it) }
            if (bounds.isEmpty || bounds.top < statusBarFloor - 12 || bounds.bottom > toolbarMaxBottom) {
                return@traverseTree
            }
            val desc = node.contentDescription?.toString()?.trim()?.lowercase().orEmpty()
            val viewId = node.viewIdResourceName.orEmpty().lowercase()
            if (desc == "back" || desc == "go back" || desc == "navigate up" || desc == "بازگشت" ||
                viewId.contains("back") || viewId.contains("up_button")
            ) {
                found = bounds
            }
        }
        return found
    }

    private fun extractConversationTitle(
        rootNode: AccessibilityNodeInfo,
        statusBarFloor: Int,
        toolbarMaxBottom: Int,
        screenWidthPx: Int,
        backBounds: Rect?
    ): String {
        val strictTop = (backBounds?.top?.minus(24) ?: statusBarFloor).coerceAtLeast(statusBarFloor - 8)
        val strictBottom = (backBounds?.bottom?.plus(24) ?: toolbarMaxBottom).coerceAtMost(toolbarMaxBottom)

        val candidates = mutableListOf<Pair<Int, String>>()
        traverseTree(rootNode, depth = 0) { node ->
            if (!node.isVisibleToUser || node.isEditable) return@traverseTree
            val cls = node.className?.toString().orEmpty()
            if (cls.contains("EditText", ignoreCase = true)) return@traverseTree

            val bounds = Rect().also { node.getBoundsInScreen(it) }
            if (bounds.isEmpty || bounds.top < strictTop || bounds.bottom > strictBottom) return@traverseTree
            if (bounds.width() < 24 || bounds.height() < 16) return@traverseTree

            val raw = node.text?.toString()?.trim()
                ?.takeIf { it.isNotBlank() }
                ?: node.contentDescription?.toString()?.trim().orEmpty()
            if (raw.isBlank() || isToolbarNoise(raw)) return@traverseTree

            val viewId = node.viewIdResourceName.orEmpty().lowercase()
            var score = 0
            if (viewId.contains("conversation_title") || viewId.contains("toolbar_title") ||
                viewId.contains("contact_name") || viewId.contains("action_bar_title")
            ) {
                score += 120
            }
            if (backBounds != null && bounds.centerY() in (backBounds.top - 20)..(backBounds.bottom + 20)) {
                score += 60
            }
            if (screenWidthPx > 0 && bounds.centerX() in (screenWidthPx * 0.1f).toInt()..(screenWidthPx * 0.85f).toInt()) {
                score += 20
            }
            if (score > 0 || backBounds != null) {
                candidates.add(score to raw)
            }
        }

        // Only verify when we actually see a back arrow OR an explicit conversation_title viewId
        val best = candidates.maxByOrNull { it.first } ?: return ""
        return if (backBounds != null || best.first >= 120) {
            best.second.lines().firstOrNull()?.trim().orEmpty()
        } else {
            ""
        }
    }

    private fun isToolbarNoise(raw: String): Boolean {
        val l = raw.trim().lowercase()
        if (l.length < 2 || l.length > 48) return true
        val noise = setOf(
            "back", "go back", "navigate up", "bazgasht", "بازگشت",
            "more options", "گزینه‌های بیشتر", "call", "تماس",
            "video call", "تماس تصویری", "search", "جستجو",
            "messages", "google messages", "پیام‌ها", "settings", "تنظیمات",
            "start chat", "شروع گفتگو", "sms", "rcs", "details", "جزئیات",
            "add to contacts", "افزودن به مخاطبان", "end-to-end encrypted"
        )
        return l in noise ||
            l.contains("typing") || l.contains("در حال تایپ") ||
            l.contains("mobile") && l.length < 10
    }

    private fun traverseTree(
        node: AccessibilityNodeInfo?,
        depth: Int,
        visitor: (AccessibilityNodeInfo) -> Unit
    ) {
        if (node == null || depth > 24) return
        visitor(node)
        val count = node.childCount
        for (i in 0 until count) {
            val child = node.getChild(i) ?: continue
            traverseTree(child, depth + 1, visitor)
        }
    }
}
