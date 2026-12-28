package com.example.data.remote

import com.example.data.model.AssistantConfig
import com.example.data.model.ConnectionTestResult
import com.example.data.model.GenerationResult
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

/**
 * Lightweight OkHttp + Moshi client for any OpenAI-compatible /chat/completions endpoint.
 * Never logs API keys or Authorization headers.
 */
class OpenAiCompatibleClient {

    private val moshi: Moshi = Moshi.Builder()
        .addLast(KotlinJsonAdapterFactory())
        .build()

    private val mapAdapter = moshi.adapter<Map<String, Any?>>(
        Types.newParameterizedType(Map::class.java, String::class.java, Any::class.java)
    )

    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .build()

    suspend fun generateReply(
        config: AssistantConfig,
        messages: List<Pair<String, String>>,
        temperature: Double = 0.72,
        maxTokens: Int = 360
    ): GenerationResult = withContext(Dispatchers.IO) {
        val endpoint = buildChatCompletionsUrl(config)
            ?: return@withContext GenerationResult.Error(
                if (config.baseUrl.startsWith("http://", ignoreCase = true) && !config.allowHttpLocal) {
                    "برای استفاده از آدرس HTTP (سرور محلی)، ابتدا گزینه «اجازه HTTP برای سرور محلی» را در تنظیمات فعال کنید."
                } else {
                    "آدرس API نامعتبر است. مثال: https://api.openai.com/v1"
                }
            )

        if (config.model.isBlank()) {
            return@withContext GenerationResult.Error("نام مدل هوش مصنوعی در تنظیمات وارد نشده است.")
        }

        if (config.apiKey.isBlank() && !config.allowHttpLocal) {
            return@withContext GenerationResult.Error("کلید API وارد نشده است. آن را در بخش تنظیمات ذخیره کنید.")
        }

        val payload = mapOf(
            "model" to config.model.trim(),
            "messages" to messages.map { (role, content) ->
                mapOf("role" to role, "content" to content)
            },
            "temperature" to temperature,
            "max_tokens" to maxTokens
        )

        val bodyJson = mapAdapter.toJson(payload)
        val requestBuilder = Request.Builder()
            .url(endpoint)
            .post(bodyJson.toRequestBody(JSON_MEDIA_TYPE))
            .header("Content-Type", "application/json")

        if (config.apiKey.isNotBlank()) {
            requestBuilder.header("Authorization", "Bearer ${config.apiKey.trim()}")
        }

        // OpenRouter friendly optional header
        if (endpoint.contains("openrouter.ai", ignoreCase = true)) {
            requestBuilder.header("X-Title", "Replio Telegram Assistant")
        }

        try {
            httpClient.newCall(requestBuilder.build()).execute().use { response ->
                val rawBody = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val serverMsg = extractErrorMessage(rawBody)
                    val friendly = when (response.code) {
                        401, 403 -> "کلید API نامعتبر یا فاقد دسترسی است (${response.code})."
                        404 -> "مدل یا آدرس API پیدا نشد (${response.code})."
                        429 -> "محدودیت تعداد درخواست یا اعتبار حساب (429)."
                        in 500..599 -> "خطای داخلی سرور هوش مصنوعی (${response.code})."
                        else -> "خطا در دریافت پاسخ (${response.code})${if (serverMsg.isNotBlank()) ": $serverMsg" else ""}"
                    }
                    return@withContext GenerationResult.Error(friendly)
                }

                val parsed = extractAssistantText(rawBody)
                if (parsed.isNullOrBlank()) {
                    return@withContext GenerationResult.Error("پاسخ سرور خالی بود یا قالب سازگار با OpenAI نداشت.")
                }

                GenerationResult.Success(
                    text = parsed.trim().removeSurrounding("\"").removeSurrounding("«", "»").trim(),
                    modelUsed = config.model.trim()
                )
            }
        } catch (_: SocketTimeoutException) {
            GenerationResult.Error("زمان انتظار برای پاسخ سرور تمام شد. اتصال اینترنت یا مدل را بررسی کنید.")
        } catch (_: UnknownHostException) {
            GenerationResult.Error("دسترسی به سرور API برقرار نشد. آدرس API و اینترنت را بررسی کنید.")
        } catch (e: IOException) {
            GenerationResult.Error("خطای شبکه: ${e.message ?: "نامشخص"}")
        } catch (_: Exception) {
            GenerationResult.Error("خطای غیرمنتظره در پردازش پاسخ هوش مصنوعی.")
        }
    }

    suspend fun testConnection(config: AssistantConfig): ConnectionTestResult {
        val start = System.currentTimeMillis()
        val result = generateReply(
            config = config,
            messages = listOf(
                "system" to "فقط کلمه «متصل» را برگردان.",
                "user" to "تست اتصال"
            ),
            temperature = 0.0,
            maxTokens = 16
        )
        val elapsed = (System.currentTimeMillis() - start).coerceAtLeast(1L)
        return when (result) {
            is GenerationResult.Success -> ConnectionTestResult(
                success = true,
                messageFa = "اتصال موفق به مدل ${result.modelUsed} (${elapsed} میلی‌ثانیه)",
                latencyMs = elapsed
            )
            is GenerationResult.Error -> ConnectionTestResult(
                success = false,
                messageFa = result.messageFa,
                latencyMs = elapsed
            )
        }
    }

    internal fun buildChatCompletionsUrl(config: AssistantConfig): String? {
        val raw = config.baseUrl.trim().trimEnd('/')
        if (raw.isBlank()) return null

        val parsed = raw.toHttpUrlOrNull() ?: return null
        val scheme = parsed.scheme.lowercase()
        if (scheme != "https" && !(scheme == "http" && config.allowHttpLocal)) {
            return null
        }

        return if (raw.endsWith("/chat/completions", ignoreCase = true)) {
            raw
        } else {
            "$raw/chat/completions"
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun extractAssistantText(rawJson: String): String? {
        return runCatching {
            val map = mapAdapter.fromJson(rawJson) ?: return null
            val choices = map["choices"] as? List<Map<String, Any?>> ?: return null
            val first = choices.firstOrNull() ?: return null
            val message = first["message"] as? Map<String, Any?> ?: return null
            message["content"] as? String
        }.getOrNull()
    }

    @Suppress("UNCHECKED_CAST")
    private fun extractErrorMessage(rawJson: String): String {
        return runCatching {
            val map = mapAdapter.fromJson(rawJson) ?: return ""
            val errorObj = map["error"] as? Map<String, Any?>
            (errorObj?.get("message") as? String)?.take(120).orEmpty()
        }.getOrDefault("")
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
