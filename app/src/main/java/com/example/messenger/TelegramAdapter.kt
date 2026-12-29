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
 * Key guarantees:
 * 1) Strict toolbar-anchored contact header detection (never treats status bar/pinned banners/scroll rows as contacts).
 * 2) Strict channel exclusion (`isChannel = true`) for read-only and broadcast/admin channels so floating buttons
 *    appear ONLY inside real private or group chats.
 * 3) Direct `RecyclerView` row-by-row message parsing to eliminate nested duplicate text captures,
 *    parse date separators + clock times accurately, and detect incoming/outgoing reliably.
 * 4) Zero auto-send capability — never locates or clicks send buttons.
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

        val effectiveHeight = if (screenHeightPx > 0) screenHeightPx else 2200
        val effectiveWidth = if (screenWidthPx > 0) screenWidthPx else 1080
        val statusBarFloor = (effectiveHeight * 0.025f).toInt().coerceIn(36, 130)
        val toolbarMaxBottom = (effectiveHeight * 0.145f).toInt().coerceIn(190, 380)

        val composer = findComposerNode(rootNode)
        val composerBounds = composer?.let { Rect().also { r -> it.getBoundsInScreen(r) } }

        // If there is NO message composer, check if this is a read-only channel or chat list/settings -> hide overlay
        if (composer == null || composerBounds == null) {
            return null
        }

        val backButtonBounds = findHeaderBackButtonBounds(rootNode, statusBarFloor, toolbarMaxBottom)
        val messageListNode = findMessageListNode(rootNode, statusBarFloor, composerBounds.top)
        val messageListTop = messageListNode?.let { Rect().also { r -> it.getBoundsInScreen(r) }.top }

        val strictHeaderBottom = when {
            backButtonBounds != null -> (backButtonBounds.bottom + 24).coerceAtMost(toolbarMaxBottom)
            messageListTop != null -> messageListTop.coerceAtMost(toolbarMaxBottom)
            else -> (statusBarFloor + (effectiveHeight * 0.075f).toInt()).coerceAtMost(toolbarMaxBottom)
        }
        val strictHeaderTop = (backButtonBounds?.top?.minus(24) ?: statusBarFloor)
            .coerceAtLeast(statusBarFloor - 8)

        // 1) Extract header candidates strictly inside the ActionBar/Toolbar strip
        val headerCandidates = mutableListOf<HeaderCandidate>()
        traverseTree(rootNode, depth = 0) { node ->
            if (!node.isVisibleToUser) return@traverseTree
            val bounds = Rect().also { node.getBoundsInScreen(it) }
            if (bounds.isEmpty || bounds.width() < 20 || bounds.height() < 16) return@traverseTree
            if (bounds.top < strictHeaderTop || bounds.bottom > strictHeaderBottom) return@traverseTree
            if (messageListTop != null && bounds.bottom > messageListTop + 10) return@traverseTree

            val className = node.className?.toString().orEmpty()
            if (node.isEditable || className.contains("EditText", ignoreCase = true)) return@traverseTree

            val rawText = node.text?.toString()?.trim().orEmpty()
            val rawDesc = node.contentDescription?.toString()?.trim().orEmpty()
            val bestText = pickBestContent(rawText, rawDesc, className)
            if (bestText.isBlank() || isSystemNoise(bestText)) return@traverseTree

            headerCandidates.add(
                HeaderCandidate(
                    bounds = bounds,
                    text = bestText,
                    viewId = node.viewIdResourceName.orEmpty().lowercase(),
                    isInsideBackRow = backButtonBounds != null &&
                        bounds.centerY() in (backButtonBounds.top - 18)..(backButtonBounds.bottom + 18)
                )
            )
        }

        val headerInfo = extractContactHeader(
            candidates = headerCandidates,
            screenWidthPx = effectiveWidth,
            hasBackAnchor = backButtonBounds != null
        )

        // 2) Parse messages cleanly row-by-row from RecyclerView (no nested duplicate grabs!)
        val extractionResult = if (messageListNode != null) {
            extractRowsFromMessageList(
                listNode = messageListNode,
                headerBottom = strictHeaderBottom,
                composerTop = composerBounds.top,
                screenWidthPx = effectiveWidth,
                isGroupChat = headerInfo.isGroup
            )
        } else {
            extractFallbackMessages(
                rootNode = rootNode,
                headerBottom = strictHeaderBottom,
                composerTop = composerBounds.top,
                screenWidthPx = effectiveWidth,
                isGroupChat = headerInfo.isGroup
            )
        }

        // 3) Strict Channel Detection: exclude both read-only & admin/broadcast channels
        val composerHint = composer.hintText?.toString().orEmpty().lowercase()
        val hasBroadcastHint = composerHint.contains("broadcast") ||
            composerHint.contains("پخش") ||
            composerHint.contains("کانال") ||
            composerHint.contains("channel")
        val hasBottomChannelButton = detectBottomChannelControls(rootNode, composerBounds.top, effectiveHeight)
        val isChannel = headerInfo.isChannel ||
            hasBroadcastHint ||
            hasBottomChannelButton ||
            (extractionResult.viewCountHits >= 2 && extractionResult.viewCountHits * 2 >= extractionResult.messages.size.coerceAtLeast(1))

        val composerDraft = extractComposerText(composer)
        val finalMessages = extractionResult.messages.takeLast(maxMessages.coerceIn(6, 40))

        // Require verified chat header (unless inside a channel where we explicitly return isChannel=true)
        if (!isChannel && !headerInfo.isVerified) {
            return null
        }

        val safeContactName = if (headerInfo.isVerified) headerInfo.name else "گفتگوی فعال تلگرام"
        val signature = buildSignature(safeContactName, finalMessages, isChannel)

        return ConversationSnapshot(
            messengerId = messengerId,
            packageName = packageName,
            contactName = safeContactName,
            contactSubtitle = headerInfo.subtitle,
            isGroupChat = headerInfo.isGroup,
            isChannel = isChannel,
            isHeaderVerified = headerInfo.isVerified,
            composerDraft = composerDraft,
            messages = finalMessages,
            signature = signature
        )
    }

    private data class MessageExtractionResult(
        val messages: List<ChatMessage>,
        val viewCountHits: Int
    )

    private fun extractRowsFromMessageList(
        listNode: AccessibilityNodeInfo,
        headerBottom: Int,
        composerTop: Int,
        screenWidthPx: Int,
        isGroupChat: Boolean
    ): MessageExtractionResult {
        data class RawRow(val top: Int, val node: AccessibilityNodeInfo)

        val rows = mutableListOf<RawRow>()
        val childCount = listNode.childCount
        for (i in 0 until childCount) {
            val child = listNode.getChild(i) ?: continue
            if (!child.isVisibleToUser) continue
            val r = Rect().also { child.getBoundsInScreen(it) }
            if (r.isEmpty || r.bottom <= headerBottom + 4 || r.top >= composerTop - 4) continue
            rows.add(RawRow(r.top, child))
        }
        rows.sortBy { it.top }

        var result = mutableListOf<ChatMessage>()
        var currentDateLabel: String? = null
        var currentDayStartMillis: Long? = null
        var viewCountHits = 0

        // Also scan for Telegram's sticky floating date header right near the top of the message list
        val stickyHeaderFloor = headerBottom + (screenWidthPx * 0.22f).toInt()
        for (rawRow in rows) {
            val r = Rect().also { rawRow.node.getBoundsInScreen(it) }
            if (r.top > stickyHeaderFloor) break
            val leaves = mutableListOf<LeafNode>()
            collectRowLeaves(rawRow.node, depth = 0, out = leaves)
            val txt = if (leaves.size == 1) leaves[0].text else rawRow.node.contentDescription?.toString().orEmpty()
            val d = TelegramDateParser.parseDateSeparator(txt)
            if (d != null) {
                currentDateLabel = d.label
                currentDayStartMillis = d.dayStartMillis
                break
            }
        }

        for (rawRow in rows) {
            val rowNode = rawRow.node
            val rowBounds = Rect().also { rowNode.getBoundsInScreen(it) }
            val rowDesc = rowNode.contentDescription?.toString()?.trim().orEmpty()

            // Gather lightweight leaf text/desc snippets strictly from this row
            val leafNodes = mutableListOf<LeafNode>()
            collectRowLeaves(rowNode, depth = 0, out = leafNodes)

            val combinedForViews = (rowDesc + " " + leafNodes.joinToString(" ") { it.text }).lowercase()
            if (VIEW_COUNT_REGEX.containsMatchIn(combinedForViews)) {
                viewCountHits++
            }

            // A) Check if this row is a Telegram date separator pill ("Today", "Yesterday", "7 دی", "December 28")
            val candidateDateText = when {
                leafNodes.size == 1 -> leafNodes[0].text
                rowDesc.isNotBlank() && rowDesc.length <= 36 -> rowDesc
                else -> ""
            }
            if (candidateDateText.isNotBlank()) {
                val parsedDate = TelegramDateParser.parseDateSeparator(candidateDateText)
                if (parsedDate != null) {
                    currentDateLabel = parsedDate.label
                    currentDayStartMillis = parsedDate.dayStartMillis
                    continue
                }
            }

            // Skip unread separator banner
            if (isUnreadOrDateNoise(rowDesc) ||
                (leafNodes.size == 1 && isUnreadOrDateNoise(leafNodes[0].text))
            ) {
                continue
            }

            // B) Parse message cleanly — inspect rowText, rowDesc, AND child leaves so reply previews never hide your real reply!
            val parsedMessage = parseSingleMessageRow(
                rowText = rowNode.text?.toString()?.trim().orEmpty(),
                rowDesc = rowDesc,
                rowBounds = rowBounds,
                leaves = leafNodes,
                screenWidthPx = screenWidthPx,
                isGroupChat = isGroupChat,
                currentDateLabel = currentDateLabel,
                currentDayStartMillis = currentDayStartMillis
            ) ?: continue

            result.add(parsedMessage)
        }

        // Deduplicate identical consecutive captures inside the same frame
        val deduped = mutableListOf<ChatMessage>()
        val seenKeys = HashSet<String>()
        for (msg in result) {
            val key = "${msg.isOutgoing}|${msg.dateLabel.orEmpty()}|${msg.timestampHint.orEmpty()}|${msg.text}"
            if (seenKeys.add(key)) {
                deduped.add(msg)
            }
        }
        return MessageExtractionResult(deduped, viewCountHits)
    }

    private fun parseSingleMessageRow(
        rowText: String,
        rowDesc: String,
        rowBounds: Rect,
        leaves: List<LeafNode>,
        screenWidthPx: Int,
        isGroupChat: Boolean,
        currentDateLabel: String?,
        currentDayStartMillis: Long?
    ): ChatMessage? {
        val useRowDesc = rowDesc.isNotBlank() &&
            !isControlDescription(rowDesc, "") &&
            !isSystemNoise(rowDesc)
        val useRowText = rowText.isNotBlank() &&
            !isControlDescription(rowText, "") &&
            !isSystemNoise(rowText)

        // Extract clock time from rowDesc, rowText, or any tiny leaf time node
        val parsedTime = (if (useRowDesc) TelegramDateParser.extractTime(rowDesc) else null)
            ?: (if (useRowText) TelegramDateParser.extractTime(rowText) else null)
            ?: leaves.firstNotNullOfOrNull { leaf ->
                if (TelegramDateParser.isPureTime(leaf.text)) TelegramDateParser.extractTime(leaf.text) else null
            }
            ?: leaves.firstNotNullOfOrNull { TelegramDateParser.extractTime(it.text) }

        // Extract explicit outgoing/incoming signal from the FULL row metadata before falling back to geometry
        val combinedSignal = buildString {
            append(rowDesc)
            append(' ')
            append(rowText)
            append(' ')
            leaves.forEach { append(it.desc).append(' ').append(it.text).append(' ') }
        }
        val explicitOut = detectOutgoingHint(combinedSignal)

        // Build clean body candidates from (1) child leaves, (2) row.text, and (3) row.contentDescription
        val contentLeaves = leaves.filter { leaf ->
            val t = leaf.text.trim()
            t.isNotBlank() &&
                !TelegramDateParser.isPureTime(t) &&
                !TelegramDateParser.isLikelyDateSeparator(t) &&
                !isSystemNoise(t) &&
                !isUnreadOrDateNoise(t) &&
                !isControlDescription(t, leaf.className) &&
                !isMetaOnlyNoise(t) &&
                !REPLY_HEADER_ONLY_REGEX.matches(t) &&
                !VIEW_COUNT_REGEX.matches(t.lowercase()) &&
                !PURE_NUMBER_OR_SYMBOLS_REGEX.matches(t)
        }

        val leafBodyRaw = pickBodyFromContentLeaves(contentLeaves)
        val leafBodyCleaned = if (leafBodyRaw.isNotBlank()) cleanTelegramAccessibilityText(leafBodyRaw) else ""
        val rowTextCleaned = if (useRowText) cleanTelegramAccessibilityText(rowText) else ""
        val rowDescCleaned = if (useRowDesc) cleanTelegramAccessibilityText(rowDesc) else ""
        val descHasReplyMarker = useRowDesc && REPLY_ANYWHERE_REGEX.containsMatchIn(rowDesc)

        // Choose the true message body:
        // - If rowDesc describes a reply header/quote AND rowText or leafBody has a distinct clean reply,
        //   NEVER let rowDesc overwrite the user's actual message!
        val rawBody = when {
            descHasReplyMarker && rowTextCleaned.isNotBlank() &&
                !REPLY_ANYWHERE_REGEX.containsMatchIn(rowText) &&
                !isLikelyQuoteOnly(rowTextCleaned, rowDesc) -> rowTextCleaned
            descHasReplyMarker && leafBodyCleaned.isNotBlank() &&
                !isLikelyQuoteOnly(leafBodyCleaned, rowDesc) -> leafBodyCleaned
            rowDescCleaned.isNotBlank() -> rowDescCleaned
            rowTextCleaned.isNotBlank() -> rowTextCleaned
            else -> leafBodyCleaned
        }

        if (rawBody.isBlank() || isSystemNoise(rawBody) || isUnreadOrDateNoise(rawBody)) return null
        if (TelegramDateParser.isPureTime(rawBody) || TelegramDateParser.isLikelyDateSeparator(rawBody)) return null
        if (isMetaOnlyNoise(rawBody)) return null

        // Pick smallest non-time body bounds for accurate left/right alignment fallback
        val bodyBoundsForAlignment = contentLeaves
            .maxByOrNull { it.bounds.width() * it.bounds.height() }
            ?.bounds ?: rowBounds

        val isOutgoing = explicitOut ?: inferOutgoingFromBounds(bodyBoundsForAlignment, screenWidthPx)

        val (senderName, finalText) = if (isGroupChat && !isOutgoing) {
            splitGroupSender(rawBody)
        } else {
            null to rawBody
        }
        if (finalText.isBlank() || isSystemNoise(finalText) || isMetaOnlyNoise(finalText)) return null
        if (PURE_PUNCTUATION_ONLY_REGEX.matches(finalText)) return null

        val dateIsKnown = currentDayStartMillis != null && !currentDateLabel.isNullOrBlank()
        val timestampMillis = if (dateIsKnown) {
            TelegramDateParser.combineDayAndTime(currentDayStartMillis, parsedTime)
        } else {
            0L
        }

        return ChatMessage(
            text = finalText,
            isOutgoing = isOutgoing,
            senderName = senderName,
            timestampHint = parsedTime?.displayTime,
            dateLabel = if (dateIsKnown) currentDateLabel else null,
            messageTimestampMillis = timestampMillis,
            dateIsKnown = dateIsKnown
        )
    }

    /**
     * When a Telegram reply bubble exposes multiple child text leaves (e.g., quoted header above,
     * user's real reply message below), drop the smaller/upper quoted reply lines and keep the real reply!
     */
    private fun pickBodyFromContentLeaves(contentLeaves: List<LeafNode>): String {
        if (contentLeaves.isEmpty()) return ""
        if (contentLeaves.size == 1) return contentLeaves[0].text

        val sorted = contentLeaves
            .sortedWith(compareBy<LeafNode> { it.bounds.top }.thenBy { it.bounds.left })
            .distinctBy { it.text.trim() }

        // If any leaf explicitly says "Reply to..." / "پاسخ به...", everything at or above it is quote chrome
        val replyMarkerIdx = sorted.indexOfFirst {
            REPLY_ANYWHERE_REGEX.containsMatchIn(it.text) || REPLY_ANYWHERE_REGEX.containsMatchIn(it.desc)
        }
        val afterReply = if (replyMarkerIdx >= 0 && replyMarkerIdx < sorted.lastIndex) {
            sorted.subList(replyMarkerIdx + 1, sorted.size)
        } else {
            sorted
        }

        // If still multiple distinct leaves and one is explicitly flagged as a quote/reply preview via viewId,
        // it was already filtered in collectRowLeaves; otherwise prefer the bottom-most substantial block
        return afterReply.joinToString("\n") { it.text.trim() }.trim()
    }

    private fun isLikelyQuoteOnly(candidate: String, rowDesc: String): Boolean {
        val cNorm = candidate.trim().lowercase()
        val dNorm = rowDesc.lowercase()
        if (cNorm.length < 2) return false
        val quoteMatch = QUOTED_EXTRACT_REGEX.find(dNorm) ?: return false
        val quotedText = quoteMatch.groupValues.drop(1).firstOrNull { it.isNotBlank() }?.trim().orEmpty()
        return quotedText.isNotBlank() && (cNorm == quotedText || quotedText.startsWith(cNorm))
    }

    private fun extractFallbackMessages(
        rootNode: AccessibilityNodeInfo,
        headerBottom: Int,
        composerTop: Int,
        screenWidthPx: Int,
        isGroupChat: Boolean
    ): MessageExtractionResult {
        val leaves = mutableListOf<LeafNode>()
        traverseTree(rootNode, depth = 0) { node ->
            if (!node.isVisibleToUser || node.isEditable) return@traverseTree
            val cls = node.className?.toString().orEmpty()
            if (cls.contains("EditText", ignoreCase = true)) return@traverseTree
            val bounds = Rect().also { node.getBoundsInScreen(it) }
            if (bounds.isEmpty || bounds.top < headerBottom || bounds.bottom > composerTop + 6) return@traverseTree
            if (node.childCount > 0) return@traverseTree
            val t = pickBestContent(node.text?.toString()?.trim().orEmpty(), node.contentDescription?.toString()?.trim().orEmpty(), cls)
            if (t.isNotBlank()) {
                leaves.add(LeafNode(t, node.contentDescription?.toString().orEmpty(), cls, bounds))
            }
        }
        leaves.sortBy { it.bounds.top }

        val messages = mutableListOf<ChatMessage>()
        var currentDateLabel: String? = null
        var currentDayStartMillis: Long? = null
        var viewCountHits = 0

        for (leaf in leaves) {
            if (VIEW_COUNT_REGEX.containsMatchIn(leaf.text.lowercase())) {
                viewCountHits++
                continue
            }
            val parsedDate = TelegramDateParser.parseDateSeparator(leaf.text)
            if (parsedDate != null) {
                currentDateLabel = parsedDate.label
                currentDayStartMillis = parsedDate.dayStartMillis
                continue
            }
            if (TelegramDateParser.isPureTime(leaf.text) || isSystemNoise(leaf.text) || isUnreadOrDateNoise(leaf.text)) continue
            val cleaned = cleanTelegramAccessibilityText(leaf.text)
            if (cleaned.length < 2) continue

            val parsedTime = TelegramDateParser.extractTime(leaf.desc.ifBlank { leaf.text })
            val isOutgoing = detectOutgoingHint("${leaf.desc} ${leaf.text}") ?: inferOutgoingFromBounds(leaf.bounds, screenWidthPx)
            val (sender, body) = if (isGroupChat && !isOutgoing) splitGroupSender(cleaned) else (null to cleaned)
            if (body.isBlank()) continue

            val hasDate = currentDayStartMillis != null && !currentDateLabel.isNullOrBlank()
            messages.add(
                ChatMessage(
                    text = body,
                    isOutgoing = isOutgoing,
                    senderName = sender,
                    timestampHint = parsedTime?.displayTime,
                    dateLabel = if (hasDate) currentDateLabel else null,
                    messageTimestampMillis = if (hasDate) TelegramDateParser.combineDayAndTime(currentDayStartMillis, parsedTime) else 0L,
                    dateIsKnown = hasDate
                )
            )
        }
        return MessageExtractionResult(messages, viewCountHits)
    }

    private fun collectRowLeaves(
        node: AccessibilityNodeInfo?,
        depth: Int,
        out: MutableList<LeafNode>
    ) {
        if (node == null || depth > 8 || out.size > 20) return
        if (!node.isVisibleToUser) return

        val viewId = node.viewIdResourceName.orEmpty().lowercase()
        // Skip quoted reply preview containers and reaction counters inside a message bubble
        if (viewId.contains("reply") || viewId.contains("quote") || viewId.contains("reaction") ||
            viewId.contains("forward")
        ) {
            return
        }

        val cls = node.className?.toString().orEmpty()
        val rawText = node.text?.toString()?.trim().orEmpty()
        val rawDesc = node.contentDescription?.toString()?.trim().orEmpty()
        val bounds = Rect().also { node.getBoundsInScreen(it) }

        if (node.childCount == 0 || (rawText.isNotBlank() && node.childCount <= 1)) {
            val best = pickBestContent(rawText, rawDesc, cls)
            if (best.isNotBlank() && !isMetaOnlyNoise(best)) {
                out.add(LeafNode(best, rawDesc, cls, bounds))
            }
            return
        }

        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            collectRowLeaves(child, depth + 1, out)
        }
    }

    private fun detectBottomChannelControls(
        rootNode: AccessibilityNodeInfo,
        composerTop: Int,
        screenHeight: Int
    ): Boolean {
        var foundChannelBtn = false
        val floor = (composerTop - 60).coerceAtLeast((screenHeight * 0.72f).toInt())
        traverseTree(rootNode, depth = 0) { node ->
            if (foundChannelBtn || !node.isVisibleToUser) return@traverseTree
            val r = Rect().also { node.getBoundsInScreen(it) }
            if (r.top < floor) return@traverseTree
            val t = node.text?.toString()?.trim()?.lowercase().orEmpty()
            val d = node.contentDescription?.toString()?.trim()?.lowercase().orEmpty()
            val combined = "$t $d"
            if (combined.contains("join channel") ||
                combined.contains("عضویت در کانال") ||
                combined.contains("mute notifications") ||
                combined.contains("unmute notifications") ||
                t == "mute" || t == "unmute" || t == "بی‌صدا" || t == "باصدا" ||
                t == "عضویت" || t == "join" ||
                t == "broadcast" || t == "کانال"
            ) {
                foundChannelBtn = true
            }
        }
        return foundChannelBtn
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

            // Avoid search bars positioned near the top of the screen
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

    private fun findMessageListNode(
        rootNode: AccessibilityNodeInfo,
        statusBarFloor: Int,
        composerTop: Int
    ): AccessibilityNodeInfo? {
        var bestNode: AccessibilityNodeInfo? = null
        var bestHeight = 0
        traverseTree(rootNode, depth = 0) { node ->
            if (!node.isVisibleToUser) return@traverseTree
            val cls = node.className?.toString().orEmpty()
            if (!cls.contains("RecyclerView", ignoreCase = true) &&
                !cls.contains("ListView", ignoreCase = true)
            ) return@traverseTree

            val bounds = Rect().also { node.getBoundsInScreen(it) }
            val h = bounds.height()
            if (h > (composerTop - statusBarFloor) * 0.42f &&
                bounds.top >= statusBarFloor &&
                bounds.bottom >= composerTop - 160 &&
                h > bestHeight
            ) {
                bestHeight = h
                bestNode = node
            }
        }
        return bestNode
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

    private fun isUnreadOrDateNoise(text: String): Boolean {
        val l = text.trim().lowercase()
        return l == "unread messages" || l == "پیام‌های خوانده نشده" ||
            l.startsWith("pinned message") || l.startsWith("پیام سنجاق")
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
            "scroll to bottom", "رفتن به پایین", "mute", "unmute", "بی‌صدا",
            "join", "عضویت", "باصدا"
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
            l.contains("دنبال‌کننده") ||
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
        if (TelegramDateParser.isPureTime(trimmed)) return false
        if (trimmed.contains("http://", ignoreCase = true) || trimmed.contains("https://", ignoreCase = true)) {
            return false
        }
        if (trimmed.endsWith("%") || PURE_NUMBER_OR_SYMBOLS_REGEX.matches(trimmed)) return false
        return trimmed.any { it.isLetter() }
    }

    private fun detectOutgoingHint(combined: String): Boolean? {
        val l = combined.lowercase().trim()
        val hasTrailingSentStatus = TRAILING_OUTGOING_HINT_REGEX.containsMatchIn(l)
        val hasLeadingSentStatus = LEADING_OUTGOING_HINT_REGEX.containsMatchIn(l)
        val hasLeadingRecvStatus = LEADING_INCOMING_HINT_REGEX.containsMatchIn(l)
        return when {
            hasLeadingSentStatus || hasTrailingSentStatus -> true
            hasLeadingRecvStatus -> false
            l.contains("sent by you") ||
                l.contains("sent at") ||
                l.contains("seen at") ||
                l.contains("delivered") ||
                l.contains("read at") ||
                l.contains("ارسال شد") ||
                l.contains("ارسال شده") ||
                l.contains("دیده شد") ||
                l.contains("دیده شده") ||
                l.contains("خوانده شد") ||
                l.contains("شما:") ||
                l.startsWith("you:") -> true
            l.contains("received at") || l.contains("دریافت شد") || l.contains("دریافت شده") -> false
            else -> null
        }
    }

    private fun inferOutgoingFromBounds(bounds: Rect, screenWidthPx: Int): Boolean {
        if (screenWidthPx <= 0) return false
        // Never trust geometry of full-width container rows
        if (bounds.width() > screenWidthPx * 0.85f) return false
        val rightGap = (screenWidthPx - bounds.right).coerceAtLeast(0)
        val leftGap = bounds.left.coerceAtLeast(0)
        return rightGap + 24 < leftGap
    }

    private fun isMetaOnlyNoise(text: String): Boolean {
        val l = text.trim().lowercase()
            .trim('.', ',', '،', ':', ';', '!', '?')
        return l in setOf(
            "sent", "seen", "read", "delivered", "received", "reply", "replay", "replies",
            "replying", "edited", "forwarded", "ارسال شد", "ارسال شده", "دیده شد", "دیده شده",
            "خوانده شد", "دریافت شد", "دریافت شده", "پاسخ", "بازارسال", "ویرایش", "ویرایش شده",
            "ویرایش‌شده", "pinned", "سنجاق شده", "comment", "نظرات"
        ) || l.startsWith("forwarded from") || l.startsWith("بازارسال از") ||
            l.startsWith("reply to ") || l.startsWith("replying to ") ||
            l.startsWith("in reply to ") || l.startsWith("پاسخ به ") ||
            l.startsWith("در پاسخ به ")
    }

    private fun cleanTelegramAccessibilityText(raw: String): String = cleanTelegramMessageText(raw)

    private fun splitGroupSender(text: String): Pair<String?, String> {
        val idx = text.indexOf(':')
        if (idx in 2..28 && !text.substring(0, idx).contains("http")) {
            val sender = text.substring(0, idx).trim()
            val body = text.substring(idx + 1).trim()
            if (sender.isNotBlank() && body.isNotBlank()) {
                return sender to body
            }
        }
        return null to text
    }

    private fun extractContactHeader(
        candidates: List<HeaderCandidate>,
        screenWidthPx: Int,
        hasBackAnchor: Boolean
    ): HeaderInfo {
        val subtitle = candidates.firstOrNull { isSubtitleOrStatusText(it.text) }?.text
        val subLower = subtitle?.lowercase().orEmpty()

        val isChannel = subLower.contains("subscriber") ||
            subLower.contains("مشترک") ||
            subLower.contains("دنبال‌کننده") ||
            subLower.contains("channel") ||
            subLower.contains("کانال")

        val isGroup = !isChannel && (
            subLower.contains("member") || subLower.contains("عضو")
            )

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
                if (subtitle != null) score += 20
                score -= (cand.bounds.top / 10)
                score
            }

        val best = scored.firstOrNull()
            ?: return HeaderInfo(
                name = "",
                subtitle = subtitle,
                isGroup = isGroup,
                isChannel = isChannel,
                isVerified = false
            )

        val verified = hasBackAnchor ||
            subtitle != null ||
            best.viewId.contains("title") ||
            best.isInsideBackRow

        val cleanedName = best.text
            .split(',', '،', '\n')
            .firstOrNull()
            ?.trim()
            .orEmpty()

        return if (verified && isValidContactName(cleanedName)) {
            HeaderInfo(
                name = cleanedName,
                subtitle = subtitle,
                isGroup = isGroup,
                isChannel = isChannel,
                isVerified = true
            )
        } else {
            HeaderInfo(
                name = "",
                subtitle = subtitle,
                isGroup = isGroup,
                isChannel = isChannel,
                isVerified = false
            )
        }
    }

    private fun buildSignature(contactName: String, messages: List<ChatMessage>, isChannel: Boolean): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val payload = buildString {
            append(if (isChannel) "CH:" else "CT:")
            append(contactName)
            append('|')
            messages.takeLast(10).forEach {
                append(if (it.isOutgoing) 'O' else 'I')
                append(':')
                append(it.dateLabel.orEmpty())
                append(':')
                append(it.timestampHint.orEmpty())
                append(':')
                append(it.text.take(64))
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
        val isChannel: Boolean,
        val isVerified: Boolean
    )

    private data class LeafNode(
        val text: String,
        val desc: String,
        val className: String,
        val bounds: Rect
    )

    companion object {
        private const val MAX_TREE_DEPTH = 28
        private val VIEW_COUNT_REGEX = Regex("\\b\\d+(?:[.,]\\d+)?[km]?\\s*views?\\b|بازدید", RegexOption.IGNORE_CASE)
        private val PURE_NUMBER_OR_SYMBOLS_REGEX = Regex("^[\\d۰-۹٠-٩\\s:./,،%+\\-–—_@#()\\[\\]]+$")
        private val REPLY_PREFIX_LINE_REGEX = Regex(
            "^(?:reply(?:ing)?\\s+to|in\\s+reply\\s+to|replied\\s+to|forwarded\\s+from|پاسخ\\s+به|در\\s+پاسخ\\s+به|بازارسال\\s+از)(?=\\s|[:،,]|$).*$",
            RegexOption.IGNORE_CASE
        )
        private val LEADING_REPLY_BLOCK_REGEX = Regex(
            "^(?:in\\s+reply\\s+to|reply(?:ing)?\\s+to|replied\\s+to|پاسخ\\s+به|در\\s+پاسخ\\s+به)\\s+[^,،:\\n]{1,60}(?:[,،:]\\s*|\\n+)",
            RegexOption.IGNORE_CASE
        )
        private val LEADING_STATUS_REGEX = Regex(
            "^(?:sent|seen|read|delivered|received|ارسال\\s*شد(?:ه)?|دیده\\s*شد(?:ه)?|خوانده\\s*شد(?:ه)?|دریافت\\s*شد(?:ه)?)(?:\\s+(?:at|در)\\s+[0-9۰-۹٠-٩]{1,2}:[0-9۰-۹٠-٩]{2}(?:\\s*(?:AM|PM|ق\\.ظ|ب\\.ظ|ق‌\\.ظ|ب‌\\.ظ))?)?\\s*[.,،:\\-]?\\s*",
            RegexOption.IGNORE_CASE
        )
        private val TRAILING_STATUS_AND_TIME_REGEX = Regex(
            "\\s*[,،.\\n]?\\s*(?:sent|seen|read|delivered|received|ارسال\\s*شد(?:ه)?|دیده\\s*شد(?:ه)?|خوانده\\s*شد(?:ه)?|دریافت\\s*شد(?:ه)?)(?:\\s+(?:at|در)\\s+[0-9۰-۹٠-٩]{1,2}:[0-9۰-۹٠-٩]{2}(?:\\s*(?:AM|PM|ق\\.ظ|ب\\.ظ|ق‌\\.ظ|ب‌\\.ظ))?)?\\s*[,.،]?\\s*$",
            RegexOption.IGNORE_CASE
        )
        private val TRAILING_TIME_REGEX = Regex(
            "\\s*[,،.\\n]?\\s*(?:at|در)?\\s*[0-9۰-۹٠-٩]{1,2}:[0-9۰-۹٠-٩]{2}\\s*(?:AM|PM|ق\\.ظ|ب\\.ظ|ق‌\\.ظ|ب‌\\.ظ)?\\s*$",
            RegexOption.IGNORE_CASE
        )
        private val TRAILING_BARE_STATUS_REGEX = Regex(
            "\\s*[,،.\\n]?\\s*(?:(?<=\\s|[,،.\\n])|^)(?:sent|seen|read|delivered|received|reply|replay)\\s*$",
            RegexOption.IGNORE_CASE
        )
        private val INLINE_META_TOKENS_REGEX = Regex(
            "(?:,\\s*|\\s+)(?:sent|seen|delivered|received|reply|replay|ارسال\\s*شده|دیده\\s*شده|خوانده\\s*شده|دریافت\\s*شده)(?=\\s*[,،.]|\\s*$)",
            RegexOption.IGNORE_CASE
        )
        private val EDITED_WORD_REGEX = Regex("(?:^|\\s|[,،.])(?:Edited|ویرایش\\s*شده|ویرایش‌شده)(?=\\s|[,،.]|$)", RegexOption.IGNORE_CASE)
        private val PURE_PUNCTUATION_ONLY_REGEX = Regex("^[.,،:;!؟?\\-–—·•\\s]+$")
        private val REPLY_ANYWHERE_REGEX = Regex(
            "(?:in\\s+reply\\s+to|reply(?:ing)?\\s+to|replied\\s+to|پاسخ\\s+به|در\\s+پاسخ\\s+به)",
            RegexOption.IGNORE_CASE
        )
        private val REPLY_HEADER_ONLY_REGEX = Regex(
            "^(?:in\\s+reply\\s+to|reply(?:ing)?\\s+to|replied\\s+to|پاسخ\\s+به|در\\s+پاسخ\\s+به)(?=\\s|[:،,]|$).*$",
            RegexOption.IGNORE_CASE
        )
        private val TRAILING_REPLY_CLAUSE_REGEX = Regex(
            "(?:\\.|,|،|\\n|\\s)+(?:in\\s+reply\\s+to|reply(?:ing)?\\s+to|replied\\s+to|پاسخ\\s+به|در\\s+پاسخ\\s+به)\\s+.*$",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )
        private val QUOTED_EXTRACT_REGEX = Regex("«([^»]{1,120})»|\"([^\"]{1,120})\"")
        private val LEADING_QUOTED_BLOCK_REGEX = Regex(
            "^(?:«[^»]{1,120}»|\"[^\"]{1,120}\")\\s*[,،:\\-.]?\\s*"
        )
        private val LEADING_OUTGOING_HINT_REGEX = Regex(
            "^(?:sent|seen|delivered|ارسال\\s*شد(?:ه)?|دیده\\s*شد(?:ه)?|خوانده\\s*شد(?:ه)?)(?=\\s|[,،.:;]|$)"
        )
        private val LEADING_INCOMING_HINT_REGEX = Regex(
            "^(?:received|دریافت\\s*شد(?:ه)?)(?=\\s|[,،.:;]|$)"
        )
        private val TRAILING_OUTGOING_HINT_REGEX = Regex(
            "(?:^|\\s|[,،.\\n])(?:sent|seen|delivered|read\\s+at|ارسال\\s*شد(?:ه)?|دیده\\s*شد(?:ه)?|خوانده\\s*شد(?:ه)?)(?:\\s+(?:at|در)\\s+[0-9۰-۹٠-٩]{1,2}:[0-9۰-۹٠-٩]{2}(?:\\s*(?:am|pm|ق\\.ظ|ب\\.ظ|ق‌\\.ظ|ب‌\\.ظ))?)?\\s*[.,،]?$"
        )

        /**
         * Pure, unit-testable cleaner for ALL Telegram Android accessibility reply/status formats.
         * Guarantees the user's ACTUAL reply text is preserved and quoted reply previews + status
         * noise (`Sent`, `Seen`, `Received`, `Reply`, timestamps, view counts) are stripped cleanly.
         */
        internal fun cleanTelegramMessageText(raw: String): String {
            var text = raw.replace("\r", "").trim()
            if (text.isBlank()) return ""

            // Strip leading status FIRST (e.g. "Sent. Reply to Ali: ...") so trailing reply-clause detection never wipes real replies!
            text = text.replace(LEADING_STATUS_REGEX, "")

            // Pre-strip trailing status/time/checkmarks so trailing reply-clause detection works cleanly
            text = text.replace(TRAILING_STATUS_AND_TIME_REGEX, "")
            text = text.replace(TRAILING_TIME_REGEX, "")
            text = text.replace(TRAILING_BARE_STATUS_REGEX, "")

            // Handle multiline Telegram accessibility strings
            if (text.contains('\n')) {
                val rawLines = text.lines()
                    .map { it.trim() }
                    .filter { it.isNotBlank() }
                    .filterNot { line ->
                        TelegramDateParser.isPureTime(line) ||
                            TelegramDateParser.isLikelyDateSeparator(line) ||
                            VIEW_COUNT_REGEX.matches(line.lowercase()) ||
                            isStandaloneMetaWord(line)
                    }

                if (rawLines.isNotEmpty()) {
                    val replyLineIdx = rawLines.indexOfFirst { REPLY_PREFIX_LINE_REGEX.matches(it) }
                    text = when {
                        // Case A: "Replying to Ali\n<quoted preview>\n<USER'S ACTUAL REPLY>"
                        replyLineIdx == 0 && rawLines.size >= 3 -> {
                            // Drop the reply header AND the immediately following quoted line — keep user's real reply!
                            rawLines.subList(2, rawLines.size).joinToString("\n")
                        }
                        // Case B: "Replying to Ali: <quoted>\n<USER'S ACTUAL REPLY>"
                        replyLineIdx == 0 && rawLines.size == 2 -> {
                            rawLines[1]
                        }
                        // Case C: "<USER'S ACTUAL REPLY>\nReplying to Ali: <quoted>"
                        replyLineIdx > 0 -> {
                            rawLines.subList(0, replyLineIdx).joinToString("\n")
                        }
                        else -> rawLines.joinToString("\n")
                    }
                }
            }

            // Single-line trailing reply clause: "آره میام. In reply to Ali: فردا میای؟" -> "آره میام"
            if (!REPLY_PREFIX_LINE_REGEX.matches(text)) {
                val strippedTrailing = text.replace(TRAILING_REPLY_CLAUSE_REGEX, "").trim()
                if (strippedTrailing.isNotBlank()) {
                    text = strippedTrailing
                }
            }

            // Strip leading status & reply headers in either order (e.g. "Sent. Reply to Ali: «quoted» آره")
            repeat(2) {
                text = text.replace(LEADING_STATUS_REGEX, "")
                text = text.replace(LEADING_REPLY_BLOCK_REGEX, "")
                text = text.replace(LEADING_QUOTED_BLOCK_REGEX, "")
            }

            // Strip trailing status/time again in case reply stripping exposed them
            text = text.replace(TRAILING_STATUS_AND_TIME_REGEX, "")
            text = text.replace(TRAILING_TIME_REGEX, "")
            text = text.replace(TRAILING_BARE_STATUS_REGEX, "")
            text = text.replace(TRAILING_STATUS_AND_TIME_REGEX, "")

            // Strip inline standalone Telegram accessibility tokens
            text = text.replace(INLINE_META_TOKENS_REGEX, " ")
            text = text.replace(EDITED_WORD_REGEX, " ")
            text = text.replace(VIEW_COUNT_REGEX, " ")

            // Final whitespace & dangling punctuation cleanup (preserve user's real wording/typos/elongation!)
            text = text
                .replace(Regex("\\s*,\\s*,+"), ", ")
                .replace(Regex("[ \\t]+"), " ")
                .trim()
                .trim(',', '،', ';', ':')
                .replace(Regex("^[.·•\\-–—]+\\s*"), "")
                .trim()

            return if (text.isBlank() || isStandaloneMetaWord(text) || TelegramDateParser.isPureTime(text)) {
                ""
            } else {
                text
            }
        }

        private fun isStandaloneMetaWord(text: String): Boolean {
            val l = text.trim().lowercase().trim('.', ',', '،', ':', ';', '!', '?')
            return l in setOf(
                "sent", "seen", "read", "delivered", "received", "reply", "replay", "replies",
                "replying", "edited", "forwarded", "ارسال شد", "ارسال شده", "دیده شد", "دیده شده",
                "خوانده شد", "دریافت شد", "دریافت شده", "پاسخ", "بازارسال", "ویرایش", "ویرایش شده",
                "ویرایش‌شده", "pinned", "سنجاق شده", "comment", "نظرات"
            )
        }
    }
}
