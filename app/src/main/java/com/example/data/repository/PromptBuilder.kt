package com.example.data.repository

import com.example.data.local.ContactMemoryEntity
import com.example.data.local.PersonaEntity
import com.example.data.model.ChatMessage
import com.example.data.model.ContactRelation
import com.example.data.model.LanguagePreference
import com.example.data.model.ReplyLength
import com.example.data.model.ReplyTone

/**
 * Builds human-like, context-grounded prompts for OpenAI-compatible chat completion APIs
 * using the user's real per-contact and global texting DNA, auto-learned memory, and actual samples.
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
        overrideTone: ReplyTone? = null,
        contactStyleReport: UserStyleAnalyzer.StyleReport? = null,
        globalStyleReport: UserStyleAnalyzer.StyleReport? = null,
        realContactSamples: List<String> = emptyList()
    ): List<Pair<String, String>> {
        val tone = overrideTone
            ?: contact?.customToneId?.takeIf { it.isNotBlank() }?.let { ReplyTone.fromId(it) }
            ?: ReplyTone.fromId(persona.defaultToneId)
        val length = ReplyLength.fromId(persona.defaultLengthId)
        val language = LanguagePreference.fromId(persona.languagePrefId)

        val emojiGuide = when (persona.emojiLevel.coerceIn(0, 2)) {
            0 -> "هیچ ایموجی‌ای استفاده نکن."
            1 -> "فقط اگر سبک واقعی کاربر با این مخاطب شامل ایموجی است، خیلی کم (۰ تا ۱ ایموجی) استفاده کن."
            else -> "می‌توانی متناسب با حس گفتگو و ایموجی‌های واقعی کاربر، ۱ تا ۲ ایموجی طبیعی بگذاری."
        }

        val systemPrompt = buildString {
            appendLine("تو قرار است جای یک انسان واقعی (خودِ کاربر) توی $messengerNameFa پیام بنویسی — نه مثل یک ربات، نه مثل یک هوش مصنوعی کتابی و خشک!")
            appendLine("هدف اصلی: طوری بنویس که انگار دقیقاً خودِ کاربر با همان اخلاق، سرعت تایپ، عادت‌های نگارشی و لحن خاصِ خودش با این مخاطب تایپ کرده است.")
            appendLine()
            appendLine("اصول قطعی انسانی‌بودن:")
            appendLine("1) فقط متن نهایی پیام را برگردان — بدون عنوان، بدون توضیح اضافه، بدون نقل‌قول، بدون پیشوند.")
            appendLine("2) اول موضوع واقعی گفتگو و حس‌وحال الان چت را دقیق بفهم (شوخی است؟ جدی است؟ دلخوری است؟ هماهنگی است؟ دردودل است؟). دقیقاً متناسب با موضوع و فضای فعلی جواب بده، نه یک پیام کلیشه‌ای!")
            appendLine("3) از نوشتن خشک و کتابی پرهیز کن: در چت واقعی آدم‌ها اغلب نقطه آخر جمله، ویرگول و علامت سؤال اضافی نمی‌گذارند، نیم‌فاصله نمی‌زنند (مثلاً می‌نویسند: «میشه»، «نمیدونم»، «میخوام»، «باشه»، «میکنم») و اگر لحن صمیمی باشد بعضی کلمات یا حروف را گاهی طبیعی می‌کشند (مثلاً «سلاااام»، «آرههه»، «مرسییی» — البته فقط اگر در نمونه‌های خود کاربر هست یا حس پیام می‌طلبد).")
            appendLine("4) اگر جواب در زندگی واقعی بهتر است در ۲ یا ۳ پیام کوتاه پشت‌سرهم ارسال شود (به‌جای یک پاراگراف طولانی)، آن‌ها را دقیقاً با جداکننده ||| از هم جدا کن؛ مثلاً:")
            appendLine("   آره حتما ||| یه ربع دیگه میرسم")
            appendLine("   اگر جواب کوتاه است، همان یک پیام ساده را بدون ||| برگردان.")
            appendLine("5) لحن پایه (مگر اینکه حافظه واقعی با این مخاطب لحن دیگری نشان دهد): ${tone.labelFa} (${tone.promptHint}).")
            appendLine("6) طول پیام: ${length.labelFa} (${length.promptHint}).")
            appendLine("7) زبان: ${language.promptHint}.")
            appendLine("8) ایموجی: $emojiGuide")

            if (persona.displayName.isNotBlank()) {
                appendLine("نام کاربر: ${persona.displayName}")
            }
            if (persona.bio.isNotBlank()) {
                appendLine("شخصیت کاربر: ${persona.bio}")
            }
            if (persona.customRules.isNotBlank()) {
                appendLine("قواعد کاربر: ${persona.customRules}")
            }
            if (persona.autoLearnedStyle.isNotBlank()) {
                appendLine("شناخت خودکار از سبک کلی نوشتن کاربر:")
                appendLine(persona.autoLearnedStyle)
            } else if (globalStyleReport != null) {
                appendLine("تحلیل سبک کلی نوشتاری کاربر:")
                appendLine(globalStyleReport.promptInstructions)
            }

            appendLine()
            appendLine("اطلاعات و حافظه اختصاصی این مخاطب:")
            appendLine("- نام: $contactDisplayName (${if (isGroupChat) "گروه" else "چت خصوصی"})")
            if (contact != null) {
                val rel = ContactRelation.fromId(contact.relationId)
                appendLine("- نسبت: ${rel.labelFa}")
                if (contact.preferredGreeting.isNotBlank()) {
                    appendLine("- سلام/خطاب همیشگی: ${contact.preferredGreeting}")
                }
                if (contact.notes.isNotBlank()) {
                    appendLine("- یادداشت دستی کاربر: ${contact.notes}")
                }
                if (contact.autoStyleNotes.isNotBlank()) {
                    appendLine("- شناخت خودکار از لحن و رابطه کاربر با همین مخاطب:")
                    appendLine(contact.autoStyleNotes)
                }
            }
            if (contactStyleReport != null) {
                appendLine("الگوهای واقعی مشاهده‌شده در پیام‌های قبلی کاربر به این مخاطب:")
                appendLine(contactStyleReport.promptInstructions)
            }

            val samplesToUse = realContactSamples.ifEmpty {
                globalStyleReport?.realSamples.orEmpty()
            }.ifEmpty {
                persona.styleSamples.lines().map { it.trim() }.filter { it.isNotBlank() }.take(6)
            }
            if (samplesToUse.isNotEmpty()) {
                appendLine("نمونه پیام‌های واقعی خودِ کاربر (دقیقاً همین سبک، املای محاوره‌ای، نیم‌فاصله/بی‌نیم‌فاصله‌بودن و ریتم را تقلید کن):")
                samplesToUse.take(8).forEach { appendLine("- $it") }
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
                val datePrefix = if (msg.dateIsKnown && !msg.dateLabel.isNullOrBlank()) "[${msg.dateLabel}] " else ""
                appendLine("$datePrefix$speaker: ${msg.text}")
            }
            appendLine()
            if (!previousDraft.isNullOrBlank() && !refineInstruction.isNullOrBlank()) {
                appendLine("پیش‌نویس قبلی من:")
                appendLine(previousDraft)
                appendLine()
                appendLine("درخواست اصلاح من: $refineInstruction")
                appendLine("فقط نسخه اصلاح‌شده، طبیعی و انسانی را برگردان.")
            } else if (!refineInstruction.isNullOrBlank()) {
                appendLine("دستور ویژه برای نوشتن پاسخ: $refineInstruction")
                appendLine("فقط پاسخ واقعی و طبیعی من را برگردان.")
            } else {
                appendLine("با توجه به موضوع دقیق گفتگو و سبک واقعی خودم با «$contactDisplayName»، الان خودم دقیقاً چی جواب می‌دادم؟ فقط خودِ پیام (یا ۲ تا ۳ پیام کوتاه با جداکننده |||) را بنویس.")
            }
        }

        return listOf(
            "system" to systemPrompt.trim(),
            "user" to userPrompt.trim()
        )
    }

    /**
     * Builds a compact prompt asking the LLM to synthesize how the user naturally talks
     * with a specific contact (called lazily only when enough new outgoing messages accumulate).
     */
    fun buildStyleLearningPrompt(
        contactDisplayName: String,
        relationLabelFa: String,
        outgoingSamples: List<String>,
        localStatsSummary: String
    ): List<Pair<String, String>> {
        val system = """
            تو تحلیلگر سبک نوشتاری چت هستی. پیام‌های واقعی خودِ کاربر به یک مخاطب خاص را بررسی کن و یک یادداشت خیلی کوتاه فارسی (حداکثر ۲ تا ۳ جمله) بنویس که توضیح دهد کاربر دقیقاً چطور با این مخاطب حرف می‌زند:
            - رسمیت یا صمیمیت و نوع رابطه (با «تو» یا «شما»، شوخ یا جدی)
            - عادت‌های نگارشی (علائم نگارشی، نیم‌فاصله، کشیدن حروف مثل سلااام، غلط‌های تایپی/محاوره‌ای معمول، کوتاه یا چندپیامه بودن)
            - واژه‌ها، تکیه‌کلام‌ها و ایموجی‌های خاص
            فقط همان یادداشت کوتاه فارسی را بدون عنوان و توضیح اضافه برگردان.
        """.trimIndent()

        val user = buildString {
            appendLine("مخاطب: $contactDisplayName (نسبت: $relationLabelFa)")
            if (localStatsSummary.isNotBlank()) {
                appendLine("مشاهدات آماری: $localStatsSummary")
            }
            appendLine("پیام‌های واقعی ارسالی کاربر:")
            outgoingSamples.take(22).forEach { appendLine("- $it") }
        }

        return listOf(
            "system" to system,
            "user" to user.trim()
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
        customImprovePrompt: String = "",
        contactStyleReport: UserStyleAnalyzer.StyleReport? = null,
        realContactSamples: List<String> = emptyList()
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
            appendLine("1) لحن، ادب، شفافیت، و تأثیر احساسی این متن را نسبت به مکالمه اخیر و نسبت کاربر با مخاطب بسنج.")
            appendLine("2) نسخه improved باید مثل خودِ کاربر، طبیعی و انسانی باشد — خشک و کتابی و پر از نقطه و نیم‌فاصله مصنوعی نشود.")
            appendLine("3) اگر متن سرد، تند، طعنه‌آمیز، پرخاشگرانه، مبهم، عجولانه یا نامناسب برای ارسال در این لحظه است، verdict را \"caution\" بگذار.")
            appendLine("4) اگر متن قابل قبول است اما می‌تواند روان‌تر یا مناسب‌تر شود، verdict را \"improve\" بگذار.")
            appendLine("5) اگر متن خیلی خوب و آماده ارسال است، verdict را \"good\" بگذار.")
            appendLine("سبک مطلوب: ${tone.labelFa} (${tone.promptHint})")
            appendLine("زبان: ${language.promptHint}")
            if (persona.customRules.isNotBlank()) {
                appendLine("قواعد کاربر: ${persona.customRules}")
            }
            if (contact?.autoStyleNotes?.isNotBlank() == true) {
                appendLine("شناخت خودکار از سبک کاربر با این مخاطب: ${contact.autoStyleNotes}")
            }
            if (contactStyleReport != null) {
                appendLine("الگوهای تایپ واقعی کاربر: ${contactStyleReport.summaryFa}")
            }
            val samples = realContactSamples.ifEmpty {
                persona.styleSamples.lines().map { it.trim() }.filter { it.isNotBlank() }.take(4)
            }
            if (samples.isNotEmpty()) {
                appendLine("نمونه لحن واقعی کاربر:")
                samples.take(5).forEach { appendLine("- $it") }
            }
            appendLine("مخاطب: $contactDisplayName (${if (isGroupChat) "گروه" else "چت خصوصی"})")
            if (contact != null) {
                appendLine("نسبت: ${ContactRelation.fromId(contact.relationId).labelFa}")
                if (contact.notes.isNotBlank()) appendLine("یادداشت مخاطب: ${contact.notes}")
            }
            appendLine()
            appendLine("خروجی باید دقیقاً و فقط یک شیء JSON معتبر بدون هیچ متن اضافه باشد با این کلیدها:")
            appendLine("{\"verdict\":\"caution|improve|good\",\"feedback\":\"توضیح کوتاه فارسی در ۱ جمله\",\"improved\":\"متن نهایی بهترشده آماده ارسال\"}")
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
