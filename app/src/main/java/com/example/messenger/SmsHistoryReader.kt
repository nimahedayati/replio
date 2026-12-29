package com.example.messenger

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import android.provider.Telephony
import androidx.core.content.ContextCompat
import com.example.data.model.ChatMessage

/**
 * Reads SMS conversations directly from Android's `content://sms` provider
 * (WITHOUT becoming the default SMS app and WITHOUT scraping SMS bubbles via Accessibility).
 *
 * Requires runtime `READ_SMS` permission (and optionally `READ_CONTACTS` to unify
 * phone numbers with the same contact display name used in Telegram).
 */
object SmsHistoryReader {

    data class SmsThreadData(
        val displayName: String,
        val phoneAddress: String,
        val messages: List<ChatMessage>
    )

    fun hasReadSmsPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_SMS) ==
            PackageManager.PERMISSION_GRANTED

    fun hasReadContactsPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) ==
            PackageManager.PERMISSION_GRANTED

    /**
     * Normalizes phone numbers (including Iranian `+98` / `0098` / `09xx` variants)
     * into a stable comparable key so `+98 912 345 6789` matches `09123456789`.
     * Shortcodes/alphanumeric senders keep their stripped form.
     */
    fun normalizePhoneKey(raw: String): String {
        val cleaned = TelegramDateParser.toLatinDigits(raw)
            .replace(Regex("[\\u200E\\u200F\\u202A-\\u202E\\s\\-()]+"), "")
            .trim()
        if (cleaned.isBlank()) return ""

        val hasLetters = cleaned.any { it.isLetter() }
        if (hasLetters) return cleaned.lowercase()

        var digits = cleaned.filter { it.isDigit() }
        if (digits.startsWith("00")) digits = digits.removePrefix("00")
        return when {
            digits.length >= 12 && digits.startsWith("98") -> digits.removePrefix("98").takeLast(10)
            digits.length == 11 && digits.startsWith("0") -> digits.removePrefix("0")
            digits.length > 10 -> digits.takeLast(10)
            else -> digits
        }
    }

    fun looksLikePhoneNumber(text: String): Boolean {
        val stripped = TelegramDateParser.toLatinDigits(text)
            .replace(Regex("[\\s\\-()+\\u200E\\u200F\\u202A-\\u202E]"), "")
        return stripped.length in 3..16 && stripped.all { it.isDigit() }
    }

    /**
     * Resolves a phone number to the device contact's display name when `READ_CONTACTS` is granted.
     */
    fun resolveContactName(context: Context, phoneOrName: String): String {
        val trimmed = phoneOrName.trim()
        if (trimmed.isBlank()) return ""
        if (!hasReadContactsPermission(context) || !looksLikePhoneNumber(trimmed)) {
            return trimmed
        }
        val uri = Uri.withAppendedPath(
            ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
            Uri.encode(trimmed)
        )
        return runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    cursor.getString(0)?.trim().takeIf { !it.isNullOrBlank() }
                } else null
            }
        }.getOrNull() ?: trimmed
    }

    /**
     * Finds all phone numbers saved under a contact display name when `READ_CONTACTS` is granted.
     */
    fun resolvePhoneKeysForName(context: Context, displayName: String): Set<String> {
        val target = displayName.trim().lowercase()
        if (target.isBlank()) return emptySet()

        val result = LinkedHashSet<String>()
        if (looksLikePhoneNumber(displayName)) {
            val key = normalizePhoneKey(displayName)
            if (key.isNotBlank()) result.add(key)
        }
        if (!hasReadContactsPermission(context)) return result

        runCatching {
            context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                    ContactsContract.CommonDataKinds.Phone.NUMBER
                ),
                null,
                null,
                null
            )?.use { cursor ->
                val nameIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                val numIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                while (cursor.moveToNext()) {
                    val name = cursor.getString(nameIdx)?.trim()?.lowercase().orEmpty()
                    val number = cursor.getString(numIdx)?.trim().orEmpty()
                    if (number.isBlank()) continue
                    if (name == target || (target.length >= 3 && name.contains(target))) {
                        val norm = normalizePhoneKey(number)
                        if (norm.isNotBlank()) result.add(norm)
                    }
                }
            }
        }
        return result
    }

    /**
     * Reads real SMS history for a contact (by phone number OR display name) directly from `content://sms`.
     * Every returned message has exact `dateIsKnown = true`, real `dateLabel`, real `timestampHint`,
     * and real `messageTimestampMillis` — zero Accessibility scraping and zero guesswork!
     */
    fun readMessagesForContact(
        context: Context,
        contactNameOrNumber: String,
        maxMessages: Int = 80
    ): List<ChatMessage> {
        if (!hasReadSmsPermission(context)) return emptyList()
        val queryName = contactNameOrNumber.trim()
        if (queryName.isBlank()) return emptyList()

        val targetKeys = resolvePhoneKeysForName(context, queryName)
        val fallbackAddrKey = normalizePhoneKey(queryName)
        val allKeys = buildSet {
            addAll(targetKeys)
            if (fallbackAddrKey.isNotBlank()) add(fallbackAddrKey)
        }
        if (allKeys.isEmpty()) return emptyList()

        val collected = mutableListOf<ChatMessage>()
        runCatching {
            val projection = arrayOf(
                Telephony.Sms.ADDRESS,
                Telephony.Sms.BODY,
                Telephony.Sms.DATE,
                Telephony.Sms.TYPE
            )
            // Read newest first up to a safe cap so very large inboxes stay instant
            context.contentResolver.query(
                Telephony.Sms.CONTENT_URI,
                projection,
                "${Telephony.Sms.TYPE} IN (?, ?)",
                arrayOf(
                    Telephony.Sms.MESSAGE_TYPE_INBOX.toString(),
                    Telephony.Sms.MESSAGE_TYPE_SENT.toString()
                ),
                "${Telephony.Sms.DATE} DESC"
            )?.use { cursor ->
                val addrIdx = cursor.getColumnIndex(Telephony.Sms.ADDRESS)
                val bodyIdx = cursor.getColumnIndex(Telephony.Sms.BODY)
                val dateIdx = cursor.getColumnIndex(Telephony.Sms.DATE)
                val typeIdx = cursor.getColumnIndex(Telephony.Sms.TYPE)

                var scanned = 0
                while (cursor.moveToNext() && collected.size < maxMessages && scanned < 2500) {
                    scanned++
                    val address = cursor.getString(addrIdx)?.trim().orEmpty()
                    if (address.isBlank()) continue
                    val addrKey = normalizePhoneKey(address)
                    if (addrKey.isBlank() || addrKey !in allKeys) continue

                    val body = cursor.getString(bodyIdx)?.trim().orEmpty()
                    if (body.isBlank()) continue
                    val dateMillis = cursor.getLong(dateIdx)
                    if (dateMillis <= 0L) continue
                    val type = cursor.getInt(typeIdx)
                    val isOutgoing = type == Telephony.Sms.MESSAGE_TYPE_SENT

                    collected.add(
                        ChatMessage(
                            text = body,
                            isOutgoing = isOutgoing,
                            senderName = if (isOutgoing) null else queryName,
                            timestampHint = TelegramDateParser.formatClockTime(dateMillis),
                            dateLabel = TelegramDateParser.formatDayLabel(dateMillis),
                            messageTimestampMillis = dateMillis,
                            dateIsKnown = true
                        )
                    )
                }
            }
        }

        // Return in true chronological order (oldest -> newest)
        return collected.sortedBy { it.messageTimestampMillis }
    }

    /**
     * Reads recent SMS threads directly from `content://sms` grouped by resolved contact name
     * (matching device Contacts when `READ_CONTACTS` is granted).
     */
    fun readRecentThreads(
        context: Context,
        maxThreads: Int = 50,
        maxMessagesPerThread: Int = 40
    ): List<SmsThreadData> {
        if (!hasReadSmsPermission(context)) return emptyList()

        val nameCache = HashMap<String, String>()
        val grouped = LinkedHashMap<String, MutableList<ChatMessage>>()
        val primaryAddress = HashMap<String, String>()

        runCatching {
            val projection = arrayOf(
                Telephony.Sms.ADDRESS,
                Telephony.Sms.BODY,
                Telephony.Sms.DATE,
                Telephony.Sms.TYPE
            )
            context.contentResolver.query(
                Telephony.Sms.CONTENT_URI,
                projection,
                "${Telephony.Sms.TYPE} IN (?, ?)",
                arrayOf(
                    Telephony.Sms.MESSAGE_TYPE_INBOX.toString(),
                    Telephony.Sms.MESSAGE_TYPE_SENT.toString()
                ),
                "${Telephony.Sms.DATE} DESC"
            )?.use { cursor ->
                val addrIdx = cursor.getColumnIndex(Telephony.Sms.ADDRESS)
                val bodyIdx = cursor.getColumnIndex(Telephony.Sms.BODY)
                val dateIdx = cursor.getColumnIndex(Telephony.Sms.DATE)
                val typeIdx = cursor.getColumnIndex(Telephony.Sms.TYPE)

                var scanned = 0
                while (cursor.moveToNext() && scanned < 2000) {
                    scanned++
                    val address = cursor.getString(addrIdx)?.trim().orEmpty()
                    if (address.isBlank()) continue
                    val normAddr = normalizePhoneKey(address)
                    if (normAddr.isBlank()) continue

                    val displayName = nameCache.getOrPut(normAddr) {
                        resolveContactName(context, address)
                    }
                    if (!grouped.containsKey(displayName) && grouped.size >= maxThreads) continue

                    val bucket = grouped.getOrPut(displayName) { mutableListOf() }
                    if (bucket.size >= maxMessagesPerThread) continue

                    val body = cursor.getString(bodyIdx)?.trim().orEmpty()
                    if (body.isBlank()) continue
                    val dateMillis = cursor.getLong(dateIdx)
                    if (dateMillis <= 0L) continue
                    val isOutgoing = cursor.getInt(typeIdx) == Telephony.Sms.MESSAGE_TYPE_SENT

                    primaryAddress.putIfAbsent(displayName, address)
                    bucket.add(
                        ChatMessage(
                            text = body,
                            isOutgoing = isOutgoing,
                            senderName = if (isOutgoing) null else displayName,
                            timestampHint = TelegramDateParser.formatClockTime(dateMillis),
                            dateLabel = TelegramDateParser.formatDayLabel(dateMillis),
                            messageTimestampMillis = dateMillis,
                            dateIsKnown = true
                        )
                    )
                }
            }
        }

        return grouped.entries.map { (name, msgs) ->
            SmsThreadData(
                displayName = name,
                phoneAddress = primaryAddress[name].orEmpty(),
                messages = msgs.sortedBy { it.messageTimestampMillis }
            )
        }
    }
}
