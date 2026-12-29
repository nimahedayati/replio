package com.example.data.repository

import com.example.data.local.ChatMessageEntity

/**
 * Local zero-API-cost statistical analyzer that captures the user's real texting DNA
 * (both globally and uniquely per contact): punctuation habits, half-space usage,
 * word elongation ("سلاااام"), multi-bubble burst patterns, emoji habits, and tone.
 */
object UserStyleAnalyzer {

    data class StyleReport(
        val summaryFa: String,
        val promptInstructions: String,
        val realSamples: List<String>
    )

    fun analyzeOutgoing(
        outgoingMessages: List<ChatMessageEntity>,
        allMessagesInChat: List<ChatMessageEntity> = emptyList()
    ): StyleReport? {
        val clean = outgoingMessages
            .map { it.text.trim() }
            .filter { it.length >= 2 }
        if (clean.size < 2) return null

        val avgWords = clean.map { it.split(Regex("\\s+")).size }.average()
        val withPunctuation = clean.count { it.contains('.') || it.contains('،') || it.contains('؟') || it.contains(',') || it.contains('?') }
        val skipsPunctuation = (withPunctuation.toDouble() / clean.size) < 0.35

        val withHalfSpace = clean.count { it.contains('\u200C') }
        val usesBrokenPrefix = clean.count { NO_HALF_SPACE_REGEX.containsMatchIn(it) }
        val skipsHalfSpace = withHalfSpace == 0 || usesBrokenPrefix > withHalfSpace

        val elongatedCount = clean.count { ELONGATED_REGEX.containsMatchIn(it) }
        val stretchesWords = elongatedCount >= 1 && (elongatedCount.toDouble() / clean.size) >= 0.08

        val formalCount = clean.count { FORMAL_REGEX.containsMatchIn(it) }
        val casualCount = clean.count { CASUAL_REGEX.containsMatchIn(it) }
        val toneLabel = when {
            formalCount > casualCount + 1 -> "رسمی و محترمانه (با «شما»)"
            casualCount >= formalCount && casualCount > 0 -> "صمیمی، خودمانی و روزمره"
            else -> "متعادل و طبیعی"
        }

        // Detect multi-bubble bursts (2+ consecutive outgoing messages in the same chat)
        var burstCount = 0
        var consecutiveOut = 0
        allMessagesInChat.forEach { msg ->
            if (msg.isOutgoing) {
                consecutiveOut++
                if (consecutiveOut == 2) burstCount++
            } else {
                consecutiveOut = 0
            }
        }
        val sendsMultiBubbles = burstCount >= 1

        // Extract top favorite emojis actually used by the user
        val emojiCounts = LinkedHashMap<String, Int>()
        clean.forEach { text ->
            EMOJI_REGEX.findAll(text).forEach { m ->
                val e = m.value
                emojiCounts[e] = (emojiCounts[e] ?: 0) + 1
            }
        }
        val totalEmojis = emojiCounts.values.sum()
        val topEmojis = emojiCounts.entries
            .sortedByDescending { it.value }
            .take(4)
            .map { it.key }

        val traits = mutableListOf<String>()
        val rules = mutableListOf<String>()

        traits.add(toneLabel)
        rules.add("لحن واقعی کاربر با این مخاطب: $toneLabel")

        when {
            avgWords <= 4.5 -> {
                traits.add("پیام‌های خیلی کوتاه")
                rules.add("پیام‌ها خیلی کوتاه و خودمونی باشند (معمولاً ۲ تا ۶ کلمه).")
            }
            avgWords <= 9.0 -> {
                traits.add("پیام‌های کوتاه تا متوسط")
                rules.add("پیام‌ها کوتاه و مستقیم باشند (حدود ۴ تا ۱۰ کلمه).")
            }
            else -> {
                traits.add("پیام‌های نسبتاً توضیحی")
                rules.add("اگر موضوع نیاز دارد می‌توانی کمی کامل‌تر بنویسی ولی خشک نباش.")
            }
        }

        if (skipsPunctuation) {
            traits.add("بدون علائم نگارشی")
            rules.add("مثل یک انسان واقعی در چت، نقطه و ویرگول و علامت سؤال اضافه نگذار.")
        }
        if (skipsHalfSpace) {
            traits.add("بدون نیم‌فاصله")
            rules.add("از نیم‌فاصله کتابی استفاده نکن؛ مثل چت واقعی بنویس (مثلاً «میشه»، «نمیدونم»، «میخوام»، «دارم»).")
        }
        if (stretchesWords) {
            traits.add("کشیدن بعضی کلمات (مثل سلااام)")
            rules.add("گاهی وقتی حس پیام صمیمی یا هیجان‌انگیز است، طبیعی است که یکی از حروف را بکشی (مثل «سلاااام»، «آرههه»، «مرسییی»، «باشههه»)، نه همه‌جا و مصنوعی.")
        }
        if (sendsMultiBubbles) {
            traits.add("ارسال در چند پیام کوتاه")
            rules.add("وقتی جواب بیش از یک تکه است، به جای یک پاراگراف طولانی، آن را در ۲ یا ۳ پیام کوتاه پشت‌سرهم با جداکننده ||| بنویس (مثلاً: آره حتما ||| یه ربع دیگه میرسم).")
        }
        if (totalEmojis == 0) {
            traits.add("کم‌ایموجی/بدون ایموجی")
            rules.add("تقریباً ایموجی استفاده نکن.")
        } else if (topEmojis.isNotEmpty()) {
            traits.add("ایموجی‌های پرتکرار: ${topEmojis.joinToString(" ")}")
            rules.add("اگر لازم بود، فقط از ایموجی‌های واقعی خود کاربر استفاده کن: ${topEmojis.joinToString(" ")}")
        }

        // Most representative recent outgoing examples (deduped, compact)
        val samples = clean
            .asReversed()
            .distinct()
            .take(8)

        return StyleReport(
            summaryFa = traits.joinToString(" · "),
            promptInstructions = rules.joinToString("\n- ", prefix = "- "),
            realSamples = samples
        )
    }

    private val NO_HALF_SPACE_REGEX = Regex(
        "\\b(?:میشه|میشود|نمیشه|نمیشود|میخوام|نمیخوام|نمیدونم|میدونم|میام|نمیام|میرم|نمیرم|میکنم|نمیکنم|میکنی|میده|میدم|میاد|میبینی|بگو|بزار|یه)\\b"
    )
    private val ELONGATED_REGEX = Regex("([آابپتثجچحخدذرزژسشصضطظعغفقکگلمنوهیa-zA-Z])\\1{2,}")
    private val FORMAL_REGEX = Regex("شما|لطفاً|لطفا|ممنونم|سپاس|احترام|عرض|جناب|سرکار|بفرمایید|می‌فرمایید|میفرمایید")
    private val CASUAL_REGEX = Regex("تو|داش|داداش|رفیق|دمت|حله|اوکی|باشه|مرسی|فدا|چطوری|خوبی|جون|عشقی|کجایی|میای|میری|بیا|آره|اره|نه بابا|ولش")
    private val EMOJI_REGEX = Regex("[\\x{1F300}-\\x{1FAFF}\\x{2600}-\\x{27BF}]")
}
