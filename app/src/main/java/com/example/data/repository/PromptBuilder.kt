package com.example.data.repository

import com.example.data.local.ContactMemoryEntity
import com.example.data.local.PersonaEntity
import com.example.data.model.ChatMessage
import com.example.data.model.ContactRelation
import com.example.data.model.LanguagePreference
import com.example.data.model.ReplyLength
import com.example.data.model.ReplyTone

/**
 * Builds concise, structured prompts for OpenAI-compatible chat completion APIs
 * using the user's persona, writing samples, contact memory, and recent turns.
 */
object PromptBuilder {

    fun buildMessages(
        persona: PersonaEntity,
        contact: ContactMemoryEntity?,
        contactDisplayName: String,
        messengerNameFa: String = "تلگرام",
        isGroupChat: Boolean,
        recentMessages: List<ChatMessage>,
        previousDraft: String? = null,
        refineInstruction: String? = null,
        overrideTone: ReplyTone? = null
    ): List<Pair<String, String>> {
        val tone = overrideTone
            ?: contact?.customToneId?.takeIf { it.isNotBlank() }?.let { ReplyTone.fromId(it) }
            ?: ReplyTone.fromId(persona.defaultToneId)
        val length = ReplyLength.fromId(persona.defaultLengthId)
        val language = LanguagePreference.fromId(persona.languagePrefId)

        val emojiGuide = when (persona.emojiLevel.coerceIn(0, 2)) {
            0 -> "هیچ ایموجی‌ای استفاده نکن."
            1 -> "در صورت نیاز فقط ۰ تا ۱ ایموجی خیلی طبیعی و ظریف استفاده کن."
            else -> "می‌توانی از ۱ تا ۲ ایموجی صمیمی و مرتبط با حس پیام استفاده کنی."
        }

        val systemPrompt = buildString {
            appendLine("تو دستیار هوشمند نوشتن پاسخ پیام هستی که دقیقاً به جای کاربر و با سبک نوشتاری واقعی او پاسخ را پیش‌نویس می‌کنی.")
            appendLine("قوانین قطعی:")
            appendLine("1) فقط متن نهایی پیام آماده ارسال را برگردان — بدون نقل‌قول، بدون عنوان، بدون توضیح اضافه و بدون پیشوند.")
            appendLine("2) پیام باید طبیعی، انسانی و قابل ارسال مستقیم در $messengerNameFa باشد.")
            appendLine("2.5) حتماً کل تاریخچه مکالمه زیر را بخوان و دقیقاً متناسب با موضوع گفتگو و آخرین پیام پاسخ بده — هرگز پیام بی‌ربط، کلیشه‌ای یا حدسی ننویس.")
            appendLine("3) لحن: ${tone.labelFa} (${tone.promptHint}).")
            appendLine("4) طول پیام: ${length.labelFa} (${length.promptHint}).")
            appendLine("5) زبان: ${language.promptHint}.")
            appendLine("6) ایموجی: $emojiGuide")

            if (persona.displayName.isNotBlank()) {
                appendLine("نام کاربر: ${persona.displayName}")
            }
            if (persona.bio.isNotBlank()) {
                appendLine("معرفی/شخصیت کاربر: ${persona.bio}")
            }
            if (persona.customRules.isNotBlank()) {
                appendLine("قواعد سبک نوشتاری کاربر: ${persona.customRules}")
            }
            if (persona.styleSamples.isNotBlank()) {
                appendLine("نمونه جملات واقعی کاربر (برای تقلید لحن و واژگان):")
                persona.styleSamples.lines()
                    .map { it.trim() }
                    .filter { it.isNotBlank() }
                    .take(6)
                    .forEach { appendLine("- $it") }
            }

            appendLine("اطلاعات مخاطب فعلی:")
            appendLine("- نام: $contactDisplayName (${if (isGroupChat) "گروه" else "چت خصوصی"})")
            if (contact != null) {
                val rel = ContactRelation.fromId(contact.relationId)
                appendLine("- نسبت: ${rel.labelFa}")
                if (contact.preferredGreeting.isNotBlank()) {
                    appendLine("- سلام/خطاب ترجیحی: ${contact.preferredGreeting}")
                }
                if (contact.notes.isNotBlank()) {
                    appendLine("- حافظه/نکات مهم درباره این مخاطب: ${contact.notes}")
                }
                if (contact.lastConversationSummary.isNotBlank()) {
                    appendLine("- خلاصه مکالمات قبلی: ${contact.lastConversationSummary}")
                }
            }
        }

        val userPrompt = buildString {
            appendLine("تاریخچه اخیر مکالمه (به ترتیب زمانی):")
            recentMessages.forEach { msg ->
                val speaker = if (msg.isOutgoing) {
                    "من"
                } else {
                    msg.senderName?.takeIf { it.isNotBlank() } ?: contactDisplayName
                }
                appendLine("$speaker: ${msg.text}")
            }
            appendLine()
            if (!previousDraft.isNullOrBlank() && !refineInstruction.isNullOrBlank()) {
                appendLine("پیش‌نویس قبلی من:")
                appendLine(previousDraft)
                appendLine()
                appendLine("درخواست اصلاح من: $refineInstruction")
                appendLine("لطفاً فقط نسخه اصلاح‌شده پیش‌نویس را بنویس.")
            } else if (!refineInstruction.isNullOrBlank()) {
                appendLine("دستور ویژه برای نوشتن پاسخ: $refineInstruction")
                appendLine("لطفاً بهترین پاسخ کوتاه و طبیعی را بنویس.")
            } else {
                appendLine("بر اساس تاریخچه کامل بالا، موضوع واقعی گفتگو و آخرین پیام(های) مخاطب، یک پاسخ دقیق، مرتبط و طبیعی بنویس.")
            }
        }

        return listOf(
            "system" to systemPrompt.trim(),
            "user" to userPrompt.trim()
        )
    }

    /**
     * Builds a prompt that evaluates the user's own typed draft for tone, emotional impact,
     * clarity, and potential misunderstandings, then returns a polished version as strict JSON.
     */
    fun buildDraftReviewMessages(
        persona: PersonaEntity,
        contact: ContactMemoryEntity?,
        contactDisplayName: String,
        messengerNameFa: String = "تلگرام",
        isGroupChat: Boolean,
        recentMessages: List<ChatMessage>,
        userDraft: String,
        customImprovePrompt: String = ""
    ): List<Pair<String, String>> {
        val tone = contact?.customToneId?.takeIf { it.isNotBlank() }?.let { ReplyTone.fromId(it) }
            ?: ReplyTone.fromId(persona.defaultToneId)
        val language = LanguagePreference.fromId(persona.languagePrefId)

        val systemPrompt = buildString {
            appendLine("تو یک مشاور هوشمند، دلسوز و صادق برای بررسی و بهبود متن پیام‌ها قبل از ارسال در $messengerNameFa هستی.")
            if (customImprovePrompt.isNotBlank()) {
                appendLine("هدف و دستور اختصاصی کاربر از «بهبود متن» (اولویت اول):")
                appendLine(customImprovePrompt.trim())
                appendLine()
            }
            appendLine("وظایف تو:")
            appendLine("1) لحن، ادب، شفافیت، غلط‌های نگارشی و تأثیر احساسی این متن را نسبت به مکالمه اخیر و نسبت کاربر با مخاطب بسنج.")
            appendLine("2) اگر متن سرد، تند، طعنه‌آمیز، پرخاشگرانه، مبهم، عجولانه یا نامناسب برای ارسال در این لحظه است، verdict را دقیقاً \"caution\" بگذار و خیلی محترمانه و صادقانه بگو چرا الان خوب نیست این را بفرستد.")
            appendLine("3) اگر متن قابل قبول است اما می‌تواند روان‌تر، محترمانه‌تر یا طبیعی‌تر شود، verdict را \"improve\" بگذار.")
            appendLine("4) اگر متن خیلی خوب و آماده ارسال است، verdict را \"good\" بگذار و فقط یک نکته مثبت کوتاه بنویس.")
            appendLine("5) در بخش improved، یک نسخه بازنویسی‌شده و آماده ارسال مطابق سبک نوشتاری کاربر بنویس.")
            appendLine("سبک مطلوب کاربر: ${tone.labelFa} (${tone.promptHint})")
            appendLine("زبان: ${language.promptHint}")
            if (persona.customRules.isNotBlank()) {
                appendLine("قواعد کاربر: ${persona.customRules}")
            }
            if (persona.styleSamples.isNotBlank()) {
                appendLine("نمونه لحن کاربر:")
                persona.styleSamples.lines().map { it.trim() }.filter { it.isNotBlank() }.take(4)
                    .forEach { appendLine("- $it") }
            }
            appendLine("مخاطب: $contactDisplayName (${if (isGroupChat) "گروه" else "چت خصوصی"})")
            if (contact != null) {
                appendLine("نسبت: ${ContactRelation.fromId(contact.relationId).labelFa}")
                if (contact.notes.isNotBlank()) appendLine("یادداشت مخاطب: ${contact.notes}")
            }
            appendLine()
            appendLine("خروجی باید دقیقاً و فقط یک شیء JSON معتبر بدون هیچ متن اضافه باشد با این کلیدها:")
            appendLine("{\"verdict\":\"caution|improve|good\",\"feedback\":\"توضیح کوتاه، صادقانه و دوستانه فارسی در ۱ تا ۲ جمله\",\"improved\":\"متن نهایی بهترشده آماده ارسال\"}")
        }

        val userPrompt = buildString {
            if (recentMessages.isNotEmpty()) {
                appendLine("پیام‌های اخیر مکالمه:")
                recentMessages.forEach { msg ->
                    val speaker = if (msg.isOutgoing) "من" else (msg.senderName?.takeIf { it.isNotBlank() } ?: contactDisplayName)
                    appendLine("$speaker: ${msg.text}")
                }
                appendLine()
            }
            appendLine("متنی که الان نوشته‌ام و می‌خواهم بررسی و بهتر شود:")
            appendLine(userDraft.trim())
        }

        return listOf(
            "system" to systemPrompt.trim(),
            "user" to userPrompt.trim()
        )
    }
}
