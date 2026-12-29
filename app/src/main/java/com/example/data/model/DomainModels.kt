package com.example.data.model

/**
 * Represents a single chat message extracted from a messenger screen.
 */
data class ChatMessage(
    val text: String,
    val isOutgoing: Boolean,
    val senderName: String? = null,
    val timestampHint: String? = null,
    val dateLabel: String? = null,
    val messageTimestampMillis: Long = 0L,
    val dateIsKnown: Boolean = false
)

/**
 * Represents a normalized conversation snapshot produced by any MessengerAdapter.
 * Contacts are unified across apps by normalized display name while message history
 * is partitioned separately per messengerId (e.g., telegram, sms).
 */
data class ConversationSnapshot(
    val messengerId: String,
    val packageName: String,
    val contactName: String,
    val contactSubtitle: String? = null,
    val isGroupChat: Boolean = false,
    val isChannel: Boolean = false,
    val isHeaderVerified: Boolean = false,
    val composerDraft: String = "",
    val messages: List<ChatMessage> = emptyList(),
    val capturedAtMillis: Long = System.currentTimeMillis(),
    val signature: String = ""
) {
    val latestIncomingMessage: ChatMessage?
        get() = messages.lastOrNull { !it.isOutgoing }

    val contactKey: String
        get() = MessengerApps.normalizeContactKey(contactName)
}

object MessengerApps {
    const val TELEGRAM = "telegram"
    const val SMS = "sms"
    const val WHATSAPP = "whatsapp"

    fun normalizeContactKey(displayName: String): String {
        val normalized = displayName
            .replace(Regex("[\\u200E\\u200F\\u202A-\\u202E]"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
            .lowercase()
        return "contact:$normalized"
    }

    fun labelFa(messengerId: String): String = when (messengerId.trim().lowercase()) {
        TELEGRAM -> "تلگرام"
        SMS -> "پیامک"
        WHATSAPP -> "واتساپ"
        else -> messengerId
    }
}

enum class ReplyTone(val id: String, val labelFa: String, val promptHint: String) {
    FRIENDLY("friendly", "صمیمی", "گرم، دوستانه و صمیمی با لحن روزمره و طبیعی فارسی"),
    RESPECTFUL("respectful", "محترمانه", "مؤدبانه، بااحترام و روان (استفاده از ضمیر شما)"),
    PROFESSIONAL("professional", "حرفه‌ای", "کوتاه، دقیق، حرفه‌ای و مناسب محیط کاری"),
    CASUAL("casual", "راحت و کوتاه", "خیلی طبیعی، کوتاه، محاوره‌ای و بی‌تکلف"),
    WITTY("witty", "شوخ‌طبع", "دوستانه با چاشنی طنز ظریف و بدون زیاده‌روی"),
    FORMAL("formal", "رسمی", "کاملاً رسمی، کتابی و دقیق")
    ;

    companion object {
        fun fromId(id: String): ReplyTone = entries.firstOrNull { it.id == id } ?: FRIENDLY
    }
}

enum class ReplyLength(val id: String, val labelFa: String, val promptHint: String) {
    SHORT("short", "کوتاه", "حداکثر ۱ تا ۲ جمله کوتاه و مستقیم"),
    MEDIUM("medium", "متعادل", "۲ تا ۴ جمله طبیعی و کافی"),
    DETAILED("detailed", "کامل", "پاسخ کامل و توضیحی در چند جمله منظم")
    ;

    companion object {
        fun fromId(id: String): ReplyLength = entries.firstOrNull { it.id == id } ?: SHORT
    }
}

enum class LanguagePreference(val id: String, val labelFa: String, val promptHint: String) {
    AUTO("auto", "مطابق زبان مخاطب", "پاسخ را دقیقاً به همان زبانی بنویس که آخرین پیام مخاطب به آن است (فارسی محاوره/کتابی یا انگلیسی یا فینگلیش)"),
    PERSIAN("fa", "همیشه فارسی", "پاسخ را به زبان فارسی طبیعی بنویس"),
    ENGLISH("en", "همیشه انگلیسی", "Write the reply in natural English")
    ;

    companion object {
        fun fromId(id: String): LanguagePreference = entries.firstOrNull { it.id == id } ?: AUTO
    }
}

enum class ContactRelation(val id: String, val labelFa: String) {
    FRIEND("friend", "دوست"),
    FAMILY("family", "خانواده"),
    COLLEAGUE("colleague", "همکار"),
    MANAGER("manager", "مدیر"),
    CLIENT("client", "مشتری"),
    ACQUAINTANCE("acquaintance", "آشنا")
    ;

    companion object {
        fun fromId(id: String): ContactRelation = entries.firstOrNull { it.id == id } ?: ACQUAINTANCE
    }
}

data class ApiProviderPreset(
    val id: String,
    val title: String,
    val baseUrl: String,
    val defaultModel: String,
    val suggestedModels: List<String>,
    val requiresApiKey: Boolean = true,
    val isLocalDefault: Boolean = false
)

object ApiPresets {
    val all = listOf(
        ApiProviderPreset(
            id = "openai",
            title = "OpenAI",
            baseUrl = "https://api.openai.com/v1",
            defaultModel = "gpt-4o-mini",
            suggestedModels = listOf("gpt-4o-mini", "gpt-4o", "gpt-4.1-mini")
        ),
        ApiProviderPreset(
            id = "openrouter",
            title = "OpenRouter",
            baseUrl = "https://openrouter.ai/api/v1",
            defaultModel = "google/gemini-2.0-flash-001",
            suggestedModels = listOf(
                "google/gemini-2.0-flash-001",
                "openai/gpt-4o-mini",
                "anthropic/claude-3.5-haiku"
            )
        ),
        ApiProviderPreset(
            id = "groq",
            title = "Groq",
            baseUrl = "https://api.groq.com/openai/v1",
            defaultModel = "llama-3.3-70b-versatile",
            suggestedModels = listOf("llama-3.3-70b-versatile", "llama-3.1-8b-instant")
        ),
        ApiProviderPreset(
            id = "together",
            title = "Together / DeepSeek",
            baseUrl = "https://api.deepseek.com/v1",
            defaultModel = "deepseek-chat",
            suggestedModels = listOf("deepseek-chat", "deepseek-reasoner")
        ),
        ApiProviderPreset(
            id = "ollama",
            title = "Ollama / سرور سفارشی",
            baseUrl = "http://192.168.1.100:11434/v1",
            defaultModel = "qwen2.5:7b",
            suggestedModels = listOf("qwen2.5:7b", "llama3.2", "gemma3:4b"),
            requiresApiKey = false,
            isLocalDefault = true
        )
    )
}

data class QuickRefineOption(
    val id: String,
    val labelFa: String,
    val instruction: String
)

object QuickRefinements {
    val all = listOf(
        QuickRefineOption("shorter", "کوتاه‌تر", "پاسخ را خیلی کوتاه‌تر و خلاصه‌تر کن بدون اینکه معنا از بین برود."),
        QuickRefineOption("friendlier", "صمیمی‌تر", "لحن پاسخ را صمیمی‌تر، گرم‌تر و خودمانی‌تر کن."),
        QuickRefineOption("formal", "رسمی‌تر", "لحن پاسخ را محترمانه‌تر و رسمی‌تر کن (با ضمیر شما)."),
        QuickRefineOption("polite_no", "رد محترمانه", "پاسخ را طوری بازنویسی کن که با کمال ادب و احترام مخالفت یا عذرخواهی کند."),
        QuickRefineOption("enthusiastic", "پرانرژی‌تر", "لحن پاسخ را مشتاق‌تر و مثبت‌تر کن."),
        QuickRefineOption("simpler", "ساده‌تر", "جمله‌بندی را ساده‌تر، شفاف‌تر و روزمره‌تر کن.")
    )
}

object ImprovePromptPresets {
    val defaultPrompt = "منظورم از بهبود متن این است که اگر لحنم ممکن است طرف مقابل را ناراحت کند یا بد به نظر برسد، صادقانه بهم بگو و نرم‌ترش کن. غلط‌های نگارشی و جمله‌بندی‌های ضعیف را هم اصلاح کن ولی معنی اصلی حرفم حفظ شود."

    val presets = listOf(
        "ضد ناراحتی" to "مطمئن شو طرف مقابل از حرفم ناراحت نشود، اگر تند یا سرد است حتماً بهم هشدار بده و ملایم‌ترش کن.",
        "اصلاح نگارش" to "فقط غلط‌های املایی، نیم‌فاصله و جمله‌بندی بد را درست کن تا متن روان و طبیعی شود بدون تغییر لحن.",
        "احترام کاری" to "متن را برای محیط کاری و حرفه‌ای بررسی کن تا دقیق، محترمانه و بدون سوءتفاهم باشد.",
        "کوتاه و شفاف" to "اگر زیادی توضیح داده‌ام یا پیچیده نوشته‌ام، متن را کوتاه‌تر، شفاف‌تر و محترمانه‌تر بازنویسی کن."
    )
}

data class AssistantConfig(
    val baseUrl: String = "https://api.openai.com/v1",
    val apiKey: String = "",
    val model: String = "gpt-4o-mini",
    val allowHttpLocal: Boolean = false,
    val debounceMs: Long = 1400L,
    val contextWindowSize: Int = 12,
    val autoGenerateOnNewMessage: Boolean = false,
    val excludedKeywords: String = "رمز,کد تایید,OTP,password,تراکنش,کارت بانکی",
    val darkThemeEnabled: Boolean = true,
    val improvePrompt: String = ImprovePromptPresets.defaultPrompt
) {
    val hasApiKey: Boolean get() = apiKey.isNotBlank()
    val isLocalEndpoint: Boolean
        get() = baseUrl.startsWith("http://", ignoreCase = true)
    val isReadyForRequests: Boolean
        get() = baseUrl.isNotBlank() && model.isNotBlank() && (hasApiKey || allowHttpLocal)
}

sealed class GenerationResult {
    data class Success(val text: String, val modelUsed: String) : GenerationResult()
    data class Error(val messageFa: String) : GenerationResult()
}

enum class DraftReviewVerdict(val id: String, val labelFa: String) {
    GOOD("good", "آماده ارسال"),
    IMPROVE("improve", "پیشنهاد بهبود"),
    CAUTION("caution", "توصیه به تجدیدنظر")
    ;

    companion object {
        fun fromRaw(raw: String?): DraftReviewVerdict = when (raw?.trim()?.lowercase()) {
            "caution", "warning", "risky", "bad" -> CAUTION
            "good", "ok", "ready", "safe" -> GOOD
            else -> IMPROVE
        }
    }
}

data class DraftReviewFeedback(
    val verdict: DraftReviewVerdict,
    val messageFa: String
)

sealed class DraftReviewResult {
    data class Success(
        val verdict: DraftReviewVerdict,
        val feedbackFa: String,
        val improvedText: String,
        val modelUsed: String
    ) : DraftReviewResult()
    data class Error(val messageFa: String) : DraftReviewResult()
}

data class ConnectionTestResult(
    val success: Boolean,
    val messageFa: String,
    val latencyMs: Long = 0L
)
