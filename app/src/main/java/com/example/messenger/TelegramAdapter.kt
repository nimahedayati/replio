package com.example.messenger

import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import com.example.data.model.ChatMessage
import com.example.data.model.ConversationSnapshot
import java.security.MessageDigest

/**
 * Phase 1 adapter for official Telegram and popular Telegram forks (Plus, Nekogram, Telegram X).
 *
 * Uses strict toolbar-anchored contact header detection (via the Back button & message list bounds)
 * to prevent status bar clocks, pinned banners, channel posts, or scrolled bubbles from ever being
 * misidentified as contact names. Never locates or clicks send buttons.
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
        screenHeightPx: Int,
        maxMessages: Int
    ): ConversationSnapshot? {
        val rootPkg = rootNode.packageName?.toString().orEmpty()
        if (rootPkg.isNotBlank() && !supportsPackage(rootPkg)) return null

        val composer = findComposerNode(rootNode) ?: return null
        val composerBounds = Rect().also { composer.getBoundsInScreen(it) }
        val effectiveHeight = if (screenHeightPx > 0) screenHeightPx else (composerBounds.bottom + 120).coerceAtLeast(1200)

        // Status bar top region (never parse clocks, battery %, notification icons as chat title)
        val statusBarFloor = (effectiveHeight * 0.025f).toInt().coerceIn(36, 130)
        // Strict ceiling for the single ActionBar/Toolbar strip
        val toolbarMaxBottom = (effectiveHeight * 0.145f).toInt().coerceIn(190, 380)

        val backButtonBounds = findHeaderBackButtonBounds(rootNode, statusBarFloor, toolbarMaxBottom)
        val messageListTop = findMessageListTop(rootNode, statusBarFloor, composerBounds.top)

        // Header bottom is strictly bounded above the message list (or aligned to the Back button row)
        val strictHeaderBottom = when {
            backButtonBounds != null -> (backButtonBounds.bottom + 24).coerceAtMost(toolbarMaxBottom)
            messageListTop != null -> messageListTop.coerceAtMost(toolbarMaxBottom)
            else -> (statusBarFloor + (effectiveHeight * 0.075f).toInt()).coerceAtMost(toolbarMaxBottom)
        }
        val strictHeaderTop = (backButtonBounds?.top?.minus(24) ?: statusBarFloor)
            .coerceAtLeast(statusBarFloor - 8)

        val headerCandidates = mutableListOf<HeaderCandidate>()
        val messageCandidates = mutableListOf<IndexedNode>()

        traverseTree(rootNode, depth = 0) { node ->
            val nodePkg = node.packageName?.toString().orEmpty()
            if (nodePkg.isNotBlank() && !supportsPackage(nodePkg)) return@traverseTree

            val bounds = Rect().also { node.getBoundsInScreen(it) }
            if (bounds.isEmpty || bounds.width() < 20 || bounds.height() < 16) return@traverseTree
            if (!node.isVisibleToUser) return@traverseTree

            val className = node.className?.toString().orEmpty()
            if (node.isEditable || className.contains("EditText", ignoreCase = true)) {
                return@traverseTree
            }

            val rawText = node.text?.toString()?.trim().orEmpty()
            val rawDesc = node.contentDescription?.toString()?.trim().orEmpty()
            val bestText = pickBestContent(rawText, rawDesc, className)
            if (bestText.isBlank() || isSystemNoise(bestText)) return@traverseTree

            val inToolbarStrip = bounds.top >= strictHeaderTop &&
                bounds.bottom <= strictHeaderBottom &&
                bounds.centerY() <= strictHeaderBottom &&
                (messageListTop == null || bounds.bottom <= messageListTop + 10)

            if (inToolbarStrip) {
                headerCandidates.add(
                    HeaderCandidate(
                        bounds = bounds,
                        text = bestText,
                        viewId = node.viewIdResourceName.orEmpty().lowercase(),
                        isInsideBackRow = backButtonBounds != null &&
                            bounds.centerY() in (backButtonBounds.top - 16)..(backButtonBounds.bottom + 16)
                    )
                )
            } else if (bounds.top >= strictHeaderBottom && bounds.bottom <= composerBounds.top + 8) {
                // Main chat region only
                if (bestText.length >= 2 && bounds.height() < (composerBounds.top * 0.65f)) {
                    val cleaned = cleanTelegramAccessibilityText(bestText)
                    if (cleaned.isNotBlank() && !isSystemNoise(cleaned) && !isPureTimestamp(cleaned)) {
                        messageCandidates.add(
                            IndexedNode(
                                text = cleaned,
                                rawDesc = rawDesc,
                                bounds = bounds,
                                isOutHint = detectOutgoingHint(rawDesc, rawText)
                            )
                        )
                    }
                }
            }
        }

        val headerInfo = extractContactHeader(
            candidates = headerCandidates,
            screenWidthPx = screenWidthPx,
            hasBackAnchor = backButtonBounds != null
        )

        val normalizedMessages = messageCandidates
            .sortedBy { it.bounds.top }
            .distinctBy { "${it.bounds.top / 24}:${it.text.take(48)}" }
            .map { item ->
                val isOutgoing = item.isOutHint ?: inferOutgoingFromBounds(item.bounds, screenWidthPx)
                val senderName = if (headerInfo.isGroup && !isOutgoing) extractGroupSenderPrefix(item.text) else null
                ChatMessage(
                    text = item.text,
                    isOutgoing = isOutgoing,
                    senderName = senderName
                )
            }
            .takeLast(maxMessages.coerceIn(4, 30))

        val composerDraft = extractComposerText(composer)

        // If neither messages nor draft are readable, skip noisy empty states
        if (normalizedMessages.isEmpty() && composerDraft.isBlank()) return null

        val safeContactName = if (headerInfo.isVerified) headerInfo.name else "گفتگوی فعال تلگرام"
        val signature = buildSignature(safeContactName, normalizedMessages)

        return ConversationSnapshot(
            messengerId = messengerId,
            packageName = packageName,
            contactName = safeContactName,
            contactSubtitle = headerInfo.subtitle,
            isGroupChat = headerInfo.isGroup,
            isHeaderVerified = headerInfo.isVerified,
            composerDraft = composerDraft,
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
            if (bounds.top < 320 && (hint.contains("search") || hint.contains("جستجو") || viewId.contains("search"))) {
                return@traverseTree
            }

            var score = bounds.bottom
            if (hint.contains("message") || hint.contains("پیام") || hint.contains("broadcast")) score += 5000
            if (viewId.contains("message") || viewId.contains("chat_edit")) score += 5000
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

    private fun extractComposerText(composer: AccessibilityNodeInfo): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && composer.isShowingHintText) {
            return ""
        }
        val text = composer.text?.toString()?.trim().orEmpty()
        val hint = composer.hintText?.toString()?.trim().orEmpty()
        if (text.isBlank()) return ""
        if (hint.isNotBlank() && text.equals(hint, ignoreCase = true)) return ""
        if (text.equals("message", ignoreCase = true) || text == "پیام") return ""
        return text
    }

    private fun findHeaderBackButtonBounds(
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
            if (desc == "go back" || desc == "back" || desc == "بازگشت" ||
                desc == "navigate up" || viewId.contains("back")
            ) {
                found = bounds
            }
        }
        return found
    }

    private fun findMessageListTop(
        rootNode: AccessibilityNodeInfo,
        statusBarFloor: Int,
        composerTop: Int
    ): Int? {
        var bestTop: Int? = null
        traverseTree(rootNode, depth = 0) { node ->
            if (!node.isVisibleToUser) return@traverseTree
            val cls = node.className?.toString().orEmpty()
            if (!cls.contains("RecyclerView", ignoreCase = true) &&
                !cls.contains("ListView", ignoreCase = true)
            ) return@traverseTree

            val bounds = Rect().also { node.getBoundsInScreen(it) }
            if (bounds.height() > (composerTop - statusBarFloor) * 0.45f &&
                bounds.top >= statusBarFloor &&
                bounds.bottom >= composerTop - 120
            ) {
                if (bestTop == null || bounds.top < bestTop!!) {
                    bestTop = bounds.top
                }
            }
        }
        return bestTop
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
            "emoji, stickers and gifs", "navigate up", "close", "بستن",
            "profile photo", "عکس پروفایل", "avatar", "pin", "pinned message",
            "پیام سنجاق شده", "پیام سنجاق‌شده", "unpin", "cancel", "انصراف"
        )
        if (lower in exactControls) return true
        if (className.contains("ImageButton") && desc.length < 36) return true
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
            "send", "ارسال", "attach", "پیوست", "search", "جستجو",
            "reply", "پاسخ", "forward", "بازارسال", "edit", "ویرایش",
            "copied", "کپی شد", "telegram", "تلگرام", "new message",
            "scroll to bottom", "رفتن به پایین", "mute", "unmute", "بی‌صدا"
        )
        return lower in noise ||
            lower.startsWith("scroll to bottom") ||
            lower.startsWith("رفتن به پایین") ||
            lower.startsWith("pinned message") ||
            lower.startsWith("پیام سنجاق")
    }

    private fun isSubtitleOrStatusText(text: String): Boolean {
        val l = text.trim().lowercase()
        return l.contains("last seen") ||
            l.contains("آخرین بازدید") ||
            l == "online" || l == "آنلاین" ||
            l.contains("typing") || l.contains("در حال تایپ") ||
            l.contains("member") || l.contains("عضو") ||
            l.contains("subscriber") || l.contains("مشترک") ||
            l == "bot" || l == "ربات" ||
            l.contains("recording") || l.contains("در حال ضبط") ||
            l.contains("connecting") || l.contains("در حال اتصال") ||
            l.contains("updating") || l.contains("در حال به‌روزرسانی")
    }

    private fun isValidContactName(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.length !in 2..42) return false
        if (trimmed.contains('\n') || trimmed.contains('\r')) return false
        if (isControlDescription(trimmed, "") || isSystemNoise(trimmed) || isSubtitleOrStatusText(trimmed)) {
            return false
        }
        if (isPureTimestamp(trimmed)) return false
        if (trimmed.contains("http://", ignoreCase = true) || trimmed.contains("https://", ignoreCase = true)) {
            return false
        }
        if (trimmed.endsWith("%") || PURE_NUMBER_OR_SYMBOLS_REGEX.matches(trimmed)) return false
        // Must contain at least one Persian/Arabic/Latin letter
        return trimmed.any { it.isLetter() }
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
        candidates: List<HeaderCandidate>,
        screenWidthPx: Int,
        hasBackAnchor: Boolean
    ): HeaderInfo {
        val validForSubtitle = candidates.firstOrNull { isSubtitleOrStatusText(it.text) }?.text
        val isGroup = validForSubtitle?.let {
            val l = it.lowercase()
            l.contains("member") || l.contains("subscriber") || l.contains("عضو") || l.contains("مشترک")
        } ?: false

        // Score candidates strictly preferring explicit title IDs & nodes aligned with Back button
        val scored = candidates
            .filter { cand ->
                isValidContactName(cand.text) &&
                    cand.bounds.width() > 36 &&
                    (screenWidthPx <= 0 || cand.bounds.centerX() in (screenWidthPx * 0.08f).toInt()..(screenWidthPx * 0.88f).toInt())
            }
            .sortedByDescending { cand ->
                var score = 0
                if (cand.viewId.contains("title") || cand.viewId.contains("name")) score += 100
                if (cand.isInsideBackRow) score += 60
                if (validForSubtitle != null) score += 20
                // Prefer the upper line (contact name sits above "last seen")
                score -= (cand.bounds.top / 10)
                score
            }

        val best = scored.firstOrNull()
            ?: return HeaderInfo(name = "", subtitle = validForSubtitle, isGroup = isGroup, isVerified = false)

        // Require either a Back-button anchor, a real subtitle ("online"/"last seen"/"members"),
        // or an explicit title viewId to avoid ever treating random top text as a contact!
        val verified = hasBackAnchor ||
            validForSubtitle != null ||
            best.viewId.contains("title") ||
            best.isInsideBackRow

        // Clean trailing status text if Telegram concatenated "Ali, last seen recently" in one node
        val cleanedName = best.text
            .split(',', '،', '\n')
            .firstOrNull()
            ?.trim()
            .orEmpty()

        return if (verified && isValidContactName(cleanedName)) {
            HeaderInfo(
                name = cleanedName,
                subtitle = validForSubtitle,
                isGroup = isGroup,
                isVerified = true
            )
        } else {
            HeaderInfo(name = "", subtitle = validForSubtitle, isGroup = isGroup, isVerified = false)
        }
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

    private data class HeaderCandidate(
        val bounds: Rect,
        val text: String,
        val viewId: String,
        val isInsideBackRow: Boolean
    )

    private data class HeaderInfo(
        val name: String,
        val subtitle: String?,
        val isGroup: Boolean,
        val isVerified: Boolean
    )

    private data class IndexedNode(
        val text: String,
        val rawDesc: String,
        val bounds: Rect,
        val isOutHint: Boolean?
    )

    companion object {
        private const val MAX_TREE_DEPTH = 28
        private val PURE_TIME_REGEX = Regex("^\\d{1,2}:\\d{2}(\\s*(AM|PM|ق\\.ظ|ب\\.ظ))?$", RegexOption.IGNORE_CASE)
        private val PURE_NUMBER_OR_SYMBOLS_REGEX = Regex("^[\\d\\s:./,،%+\\-–—_@#()\\[\\]]+$")
    }
}
