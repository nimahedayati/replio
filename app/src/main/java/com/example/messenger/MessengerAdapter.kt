package com.example.messenger

import android.view.accessibility.AccessibilityNodeInfo
import com.example.data.model.ConversationSnapshot

/**
 * Modular contract allowing future messengers (WhatsApp, Eitaa, Bale, etc.)
 * to plug into the same Accessibility + Floating Overlay + AI pipeline.
 */
interface MessengerAdapter {
    val messengerId: String
    val displayNameFa: String
    val supportedPackages: Set<String>

    /** Returns true if the package belongs to this messenger. */
    fun supportsPackage(packageName: String): Boolean = packageName in supportedPackages

    /**
     * Parses the currently visible accessibility window tree into a normalized snapshot.
     * Returns null when the user is not inside a readable conversation screen
     * (e.g., chat list, settings, lock screen).
     */
    fun extractSnapshot(
        rootNode: AccessibilityNodeInfo,
        packageName: String,
        screenWidthPx: Int,
        screenHeightPx: Int,
        maxMessages: Int
    ): ConversationSnapshot?

    /**
     * Finds the chat message composer EditText node on screen, if visible.
     * Never returns a send button.
     */
    fun findComposerNode(rootNode: AccessibilityNodeInfo): AccessibilityNodeInfo?

    /**
     * Reads whatever draft text the user has currently typed inside the composer box.
     * Returns empty string when empty or only showing a placeholder hint.
     */
    fun readComposerDraft(rootNode: AccessibilityNodeInfo): String

    /**
     * Inserts a draft directly into the composer input WITHOUT ever sending it.
     * Returns true if ACTION_SET_TEXT succeeded.
     */
    fun insertDraftOnly(rootNode: AccessibilityNodeInfo, draftText: String): Boolean
}
