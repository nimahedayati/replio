package com.example.messenger

import android.graphics.Rect
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import com.example.data.model.ChatMessage
import com.example.data.model.ConversationSnapshot
import java.security.MessageDigest

/**
 * Phase 1 adapter for official Telegram and popular Telegram forks (Plus, Nekogram, Telegram X).
 *
 * Uses resilient multi-strategy heuristics because Telegram renders chat rows with custom views
 * and varies accessibility metadata across versions. Never locates or clicks send buttons.
 */
class TelegramAdapter : MessengerAdapter {

    override val messengerId: String = "telegram"
    override val displayNameFa: String = "تلگرام"
    override val supportedPackages: Set<String> = setOf(
        "org.telegram.messenger",
        "org.telegram.messenger.web",
        "org.telegram.plus",
        "org.thunderdog.challegram",
        "nekox.messenger",
        "tw.nekomimi.nekogram"
    )

    override fun extractSnapshot(
        rootNode: AccessibilityNodeInfo,
        packageName: String,
        screenWidthPx: Int,
        maxMessages: Int
    ): ConversationSnapshot? {
        val composer = findComposerNode(rootNode)
        // If there is no message composer input on screen, user is likely on chat list or settings.
        if (composer == null) return null

        val composerBounds = Rect().also { composer.getBoundsInScreen(it) }
        val topHeaderCutoff = (composerBounds.top * 0.20f).toInt().coerceAtLeast(160)

        val headerCandidates = mutableListOf<Pair<Rect, String>>()
        val messageCandidates = mutableListOf<IndexedNode>()

        traverseTree(rootNode, depth = 0) { node ->
            val bounds = Rect().also { node.getBoundsInScreen(it) }
            if (bounds.isEmpty || bounds.width() < 20 || bounds.height() < 16) return@traverseTree

            val className = node.className?.toString().orEmpty()
            if (node.isEditable || className.contains("EditText", ignoreCase = true)) {
                return@traverseTree
            }

            val rawText = node.text?.toString()?.trim().orEmpty()
            val rawDesc = node.contentDescription?.toString()?.trim().orEmpty()
            val bestText = pickBestContent(rawText, rawDesc, className)
            if (bestText.isBlank() || isSystemNoise(bestText)) return@traverseTree

            // Top action bar region holds contact title and status/member subtitle
            if (bounds.bottom <= topHeaderCutoff + 140 && bounds.top >= 0) {
                headerCandidates.add(bounds to bestText)
            } else if (bounds.top >= topHeaderCutoff && bounds.bottom <= composerBounds.top + 8) {
                // Main chat list region
                if (bestText.length >= 2 && bounds.height() < (composerBounds.top * 0.65f)) {
                    messageCandidates.add(
                        IndexedNode(
                            text = cleanTelegramAccessibilityText(bestText),
                            rawDesc = rawDesc,
                            bounds = bounds,
                            isOutHint = detectOutgoingHint(rawDesc, rawText)
                        )
                    )
                }
            }
        }

        val (contactName, subtitle, isGroup) = extractContactHeader(headerCandidates, screenWidthPx)
        if (contactName.isBlank()) return null

        val normalizedMessages = messageCandidates
            .sortedBy { it.bounds.top }
            .distinctBy { "${it.bounds.top / 24}:${it.text.take(48)}" }
            .mapNotNull { item ->
                val text = item.text.trim()
                if (text.isBlank() || isSystemNoise(text) || isPureTimestamp(text)) return@mapNotNull null

                val isOutgoing = item.isOutHint ?: inferOutgoingFromBounds(item.bounds, screenWidthPx)
                val senderName = if (isGroup && !isOutgoing) extractGroupSenderPrefix(text) else null
                ChatMessage(
                    text = text,
                    isOutgoing = isOutgoing,
                    senderName = senderName
                )
            }
            .takeLast(maxMessages.coerceIn(4, 30))

        if (normalizedMessages.isEmpty()) return null

        val signature = buildSignature(contactName, normalizedMessages)
        return ConversationSnapshot(
            messengerId = messengerId,
            packageName = packageName,
            contactName = contactName,
            contactSubtitle = subtitle,
            isGroupChat = isGroup,
            messages = normalizedMessages,
            signature = signature
        )
    }

    override fun findComposerNode(rootNode: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val candidates = mutableListOf<Pair<Int, AccessibilityNodeInfo>>()
        traverseTree(rootNode, depth = 0) { node ->
            val cls = node.className?.toString().orEmpty()
            val isEditable = node.isEditable || cls.contains("EditText", ignoreCase = true)
            if (!isEditable || !node.isVisibleToUser) return@traverseTree

            val hint = node.hintText?.toString().orEmpty().lowercase()
            val viewId = node.viewIdResourceName.orEmpty().lowercase()
            val bounds = Rect().also { node.getBoundsInScreen(it) }

            // Avoid search bars positioned at the very top of the screen
            if (bounds.top < 260 && (hint.contains("search") || hint.contains("جستجو") || viewId.contains("search"))) {
                return@traverseTree
            }

            var score = bounds.bottom
            if (hint.contains("message") || hint.contains("پیام") || hint.contains("broadcast")) score += 5000
            if (viewId.contains("message") || viewId.contains("chat_edit")) score += 5000
            candidates.add(score to node)
        }
        return candidates.maxByOrNull { it.first }?.second
    }

    override fun insertDraftOnly(rootNode: AccessibilityNodeInfo, draftText: String): Boolean {
        val composer = findComposerNode(rootNode) ?: return false
        if (draftText.isBlank()) return false

        // Strictly ONLY sets text in the composer field. Never searches for or invokes send actions.
        composer.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle().apply {
            putCharSequence(
                AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                draftText
            )
        }
        return composer.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    private fun traverseTree(
        node: AccessibilityNodeInfo?,
        depth: Int,
        visitor: (AccessibilityNodeInfo) -> Unit
    ) {
        if (node == null || depth > MAX_TREE_DEPTH) return
        visitor(node)
        val count = node.childCount
        for (i in 0 until count) {
            val child = node.getChild(i) ?: continue
            traverseTree(child, depth + 1, visitor)
        }
    }

    private fun pickBestContent(rawText: String, rawDesc: String, className: String): String {
        return when {
            rawText.isNotBlank() -> rawText
            // Telegram often puts full message body inside contentDescription on custom cells
            rawDesc.isNotBlank() && !isControlDescription(rawDesc, className) -> rawDesc
            else -> ""
        }
    }

    private fun isControlDescription(desc: String, className: String): Boolean {
        val lower = desc.lowercase()
        val exactControls = setOf(
            "back", "go back", "more options", "emoji", "stickers", "gifs",
            "attach media", "record voice message", "record video message",
            "send", "ارسال", "بازگشت", "گزینه‌های بیشتر", "جستجو", "search",
            "call", "video call", "تماس", "تماس تصویری", "mute", "unmute",
            "profile", "attach", "پیوست", "میکروفون", "صدا", "دوربین",
            "emoji, stickers and gifs"
        )
        if (lower in exactControls) return true
        if (className.contains("ImageButton") && desc.length < 28) return true
        return false
    }

    private fun isSystemNoise(text: String): Boolean {
        val lower = text.trim().lowercase()
        if (lower.length <= 1) return true
        val noise = setOf(
            "message", "پیام", "type a message", "پیامی بنویسید",
            "unread messages", "پیام‌های خوانده نشده", "today", "امروز",
            "yesterday", "دیروز", "typing...", "در حال تایپ...",
            "recording voice...", "در حال ضبط صدا...",
            "connecting...", "updating...", "در حال اتصال...", "در حال به‌روزرسانی...",
            "waiting for network...", "go back", "بازگشت", "more options",
            "send", "ارسال", "attach", "پیوست", "search", "جستجو"
        )
        return lower in noise || lower.startsWith("scroll to bottom") || lower.startsWith("رفتن به پایین")
    }

    private fun isPureTimestamp(text: String): Boolean {
        val trimmed = text.trim()
        return PURE_TIME_REGEX.matches(trimmed)
    }

    private fun detectOutgoingHint(desc: String, text: String): Boolean? {
        val combined = "$desc $text".lowercase()
        return when {
            combined.contains("seen") ||
                combined.contains("sent by you") ||
                combined.contains("delivered") ||
                combined.contains("ارسال شد") ||
                combined.contains("دیده شد") ||
                combined.contains("خوانده شد") ||
                combined.contains("شما:") -> true
            combined.contains("received") ||
                combined.contains("دریافت شده") -> false
            else -> null
        }
    }

    private fun inferOutgoingFromBounds(bounds: Rect, screenWidthPx: Int): Boolean {
        if (screenWidthPx <= 0) return false
        val center = bounds.exactCenterX()
        val rightGap = (screenWidthPx - bounds.right).coerceAtLeast(0)
        val leftGap = bounds.left.coerceAtLeast(0)
        // Outgoing messages in Telegram align to the right edge regardless of device locale
        return center > screenWidthPx * 0.56f && rightGap < leftGap
    }

    private fun cleanTelegramAccessibilityText(raw: String): String {
        return raw
            .replace(Regex("\\s*(Sent|Seen|Delivered|ارسال شده|دیده شده|خوانده شد)\\s*[,،.]?\\s*", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("\\b(at\\s+)?\\d{1,2}:\\d{2}\\s*(AM|PM|ق\\.ظ|ب\\.ظ)?\\b", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun extractGroupSenderPrefix(text: String): String? {
        val idx = text.indexOf(':')
        if (idx in 2..28 && !text.substring(0, idx).contains("http")) {
            return text.substring(0, idx).trim()
        }
        return null
    }

    private fun extractContactHeader(
        candidates: List<Pair<Rect, String>>,
        screenWidthPx: Int
    ): Triple<String, String?, Boolean> {
        val filtered = candidates
            .filter { (bounds, text) ->
                !isControlDescription(text, "") &&
                    !isSystemNoise(text) &&
                    text.length in 2..60 &&
                    bounds.width() > 36 &&
                    (screenWidthPx <= 0 || bounds.centerX() in (screenWidthPx * 0.1f).toInt()..(screenWidthPx * 0.9f).toInt())
            }
            .sortedBy { it.first.top }

        if (filtered.isEmpty()) return Triple("", null, false)

        val primary = filtered.first().second
        val secondary = filtered.drop(1)
            .firstOrNull { it.second != primary }
            ?.second

        val isGroup = secondary?.let {
            val l = it.lowercase()
            l.contains("member") || l.contains("subscriber") || l.contains("عضو") || l.contains("مشترک")
        } ?: false

        return Triple(primary, secondary, isGroup)
    }

    private fun buildSignature(contactName: String, messages: List<ChatMessage>): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val payload = buildString {
            append(contactName)
            append('|')
            messages.takeLast(8).forEach {
                append(if (it.isOutgoing) 'O' else 'I')
                append(':')
                append(it.text.take(80))
                append('|')
            }
        }
        val hash = digest.digest(payload.toByteArray(Charsets.UTF_8))
        return hash.take(8).joinToString("") { "%02x".format(it) }
    }

    private data class IndexedNode(
        val text: String,
        val rawDesc: String,
        val bounds: Rect,
        val isOutHint: Boolean?
    )

    companion object {
        private const val MAX_TREE_DEPTH = 28
        private val PURE_TIME_REGEX = Regex("^\\d{1,2}:\\d{2}(\\s*(AM|PM|ق\\.ظ|ب\\.ظ))?$", RegexOption.IGNORE_CASE)
    }
}
