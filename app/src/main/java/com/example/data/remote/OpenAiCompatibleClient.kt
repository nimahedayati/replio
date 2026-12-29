package com.example.data.remote

import com.example.data.model.AssistantConfig
import com.example.data.model.ConnectionTestResult
import com.example.data.model.GenerationResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

/**
 * Rock-solid OkHttp + org.json client for any OpenAI-compatible /chat/completions endpoint.
 * Zero reflection (R8/release-safe), supports reasoning models (max_completion_tokens retry),
 * multipart content arrays, and surfaces clear actionable errors without logging secrets.
 */
class OpenAiCompatibleClient {

    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(25, TimeUnit.SECONDS)
        .build()

    suspend fun generateReply(
        config: AssistantConfig,
        messages: List<Pair<String, String>>,
        temperature: Double = 0.72,
        maxTokens: Int = 800
    ): GenerationResult = withContext(Dispatchers.IO) {
        val endpoint = buildChatCompletionsUrl(config)
            ?: return@withContext GenerationResult.Error(
                if (config.baseUrl.trim().startsWith("http://", ignoreCase = true) && !config.allowHttpLocal) {
                    "برای آدرس HTTP گزینه «اجازه HTTP برای سرور محلی» را در تنظیمات روشن کنید."
                } else {
                    "آدرس API نامعتبر است. مثال: https://api.openai.com/v1"
                }
            )

        val modelName = config.model.trim()
        if (modelName.isBlank()) {
            return@withContext GenerationResult.Error("نام مدل در تنظیمات خالی است.")
        }

        val apiKey = config.apiKey.trim()
        if (apiKey.isBlank() && !config.allowHttpLocal) {
            return@withContext GenerationResult.Error("کلید API در تنظیمات ذخیره نشده است.")
        }

        // First attempt: standard OpenAI-compatible payload
        val firstAttempt = executeCompletionCall(
            endpoint = endpoint,
            apiKey = apiKey,
            model = modelName,
            messages = messages,
            temperature = temperature,
            maxTokens = maxTokens,
            useMaxCompletionTokens = false,
            includeTemperature = true
        )

        // Auto-retry if newer models (o1/o3/o4/gpt-5) reject max_tokens or custom temperature
        if (firstAttempt is AttemptOutcome.HttpError && firstAttempt.code == 400) {
            val lowerErr = firstAttempt.rawError.lowercase()
            val needsCompletionTokens = lowerErr.contains("max_completion_tokens") ||
                (lowerErr.contains("max_tokens") && lowerErr.contains("unsupported"))
            val rejectsTemperature = lowerErr.contains("temperature")

            if (needsCompletionTokens || rejectsTemperature) {
                val retryAttempt = executeCompletionCall(
                    endpoint = endpoint,
                    apiKey = apiKey,
                    model = modelName,
                    messages = messages,
                    temperature = temperature,
                    maxTokens = maxTokens,
                    useMaxCompletionTokens = needsCompletionTokens,
                    includeTemperature = !rejectsTemperature
                )
                return@withContext retryAttempt.toGenerationResult(modelName)
            }
        }

        firstAttempt.toGenerationResult(modelName)
    }

    private fun executeCompletionCall(
        endpoint: String,
        apiKey: String,
        model: String,
        messages: List<Pair<String, String>>,
        temperature: Double,
        maxTokens: Int,
        useMaxCompletionTokens: Boolean,
        includeTemperature: Boolean
    ): AttemptOutcome {
        val bodyJson = try {
            val messagesArray = JSONArray()
            messages.forEach { (role, content) ->
                messagesArray.put(
                    JSONObject()
                        .put("role", role)
                        .put("content", content)
                )
            }
            JSONObject().apply {
                put("model", model)
                put("messages", messagesArray)
                if (includeTemperature) {
                    put("temperature", temperature)
                }
                if (useMaxCompletionTokens) {
                    put("max_completion_tokens", maxTokens)
                } else {
                    put("max_tokens", maxTokens)
                }
            }.toString()
        } catch (e: Exception) {
            return AttemptOutcome.Failure("خطا در ساخت درخواست: ${e.message ?: "نامشخص"}")
        }

        val requestBuilder = Request.Builder()
            .url(endpoint)
            .post(bodyJson.toRequestBody(JSON_MEDIA_TYPE))
            .header("Content-Type", "application/json")
            .header("Accept", "application/json")

        if (apiKey.isNotBlank()) {
            requestBuilder.header("Authorization", "Bearer $apiKey")
        }
        if (endpoint.contains("openrouter.ai", ignoreCase = true)) {
            requestBuilder.header("X-Title", "Replio")
        }

        return try {
            httpClient.newCall(requestBuilder.build()).execute().use { response ->
                val rawBody = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val serverMsg = extractErrorMessage(rawBody)
                    return AttemptOutcome.HttpError(response.code, serverMsg)
                }

                val parsed = extractAssistantText(rawBody)
                if (parsed.isNullOrBlank()) {
                    return AttemptOutcome.Failure("پاسخ سرور خالی بود. مدل یا تنظیمات API را بررسی کنید.")
                }

                val cleaned = cleanModelOutput(parsed)
                if (cleaned.isBlank()) {
                    return AttemptOutcome.Failure("متن خروجی مدل خالی بود.")
                }

                AttemptOutcome.Success(cleaned)
            }
        } catch (_: SocketTimeoutException) {
            AttemptOutcome.Failure("زمان پاسخ سرور تمام شد. اینترنت یا VPN را بررسی کنید.")
        } catch (_: UnknownHostException) {
            AttemptOutcome.Failure("اتصال به سرور برقرار نشد. اینترنت یا آدرس API را بررسی کنید.")
        } catch (e: IOException) {
            AttemptOutcome.Failure("خطای شبکه: ${e.message?.take(80) ?: "نامشخص"}")
        } catch (e: Exception) {
            AttemptOutcome.Failure("خطا در پردازش پاسخ: ${e.javaClass.simpleName}")
        }
    }

    private sealed class AttemptOutcome {
        data class Success(val text: String) : AttemptOutcome()
        data class HttpError(val code: Int, val rawError: String) : AttemptOutcome()
        data class Failure(val messageFa: String) : AttemptOutcome()

        fun toGenerationResult(modelName: String): GenerationResult = when (this) {
            is Success -> GenerationResult.Success(text = text, modelUsed = modelName)
            is Failure -> GenerationResult.Error(messageFa)
            is HttpError -> {
                val friendly = when (code) {
                    401, 403 -> "کلید API نامعتبر یا فاقد دسترسی است ($code)."
                    404 -> "مدل یا آدرس API پیدا نشد ($code)."
                    429 -> "محدودیت درخواست یا تمام شدن اعتبار (429)."
                    in 500..599 -> "خطای سرور هوش مصنوعی ($code)."
                    else -> if (rawError.isNotBlank()) "خطای سرور ($code): $rawError" else "خطای سرور ($code)"
                }
                GenerationResult.Error(friendly)
            }
        }
    }

    suspend fun testConnection(config: AssistantConfig): ConnectionTestResult {
        val start = System.currentTimeMillis()
        val result = generateReply(
            config = config,
            messages = listOf(
                "system" to "فقط کلمه متصل را بنویس.",
                "user" to "تست"
            ),
            temperature = 0.0,
            maxTokens = 128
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
        val raw = config.baseUrl
            .replace("\n", "")
            .replace("\r", "")
            .trim()
            .trimEnd('/')
        if (raw.isBlank()) return null

        val withScheme = if (!raw.contains("://")) {
            if (config.allowHttpLocal) "http://$raw" else "https://$raw"
        } else {
            raw
        }

        val parsed = withScheme.toHttpUrlOrNull() ?: return null
        val scheme = parsed.scheme.lowercase()
        if (scheme != "https" && !(scheme == "http" && config.allowHttpLocal)) {
            return null
        }

        return when {
            withScheme.endsWith("/chat/completions", ignoreCase = true) -> withScheme
            parsed.encodedPath.isBlank() || parsed.encodedPath == "/" -> "$withScheme/v1/chat/completions"
            else -> "$withScheme/chat/completions"
        }
    }

    private fun extractAssistantText(rawJson: String): String? {
        return runCatching {
            val root = JSONObject(rawJson)

            // 1) Standard OpenAI Chat Completions: choices[0].message.content
            val choices = root.optJSONArray("choices")
            if (choices != null && choices.length() > 0) {
                val first = choices.optJSONObject(0)
                if (first != null) {
                    val message = first.optJSONObject("message")
                    if (message != null) {
                        val contentAny = message.opt("content")
                        when (contentAny) {
                            is String -> if (contentAny.isNotBlank()) return@runCatching contentAny
                            is JSONArray -> {
                                val sb = StringBuilder()
                                for (i in 0 until contentAny.length()) {
                                    val part = contentAny.optJSONObject(i)
                                    val text = part?.optString("text").orEmpty()
                                    if (text.isNotBlank()) {
                                        if (sb.isNotEmpty()) sb.append('\n')
                                        sb.append(text)
                                    }
                                }
                                if (sb.isNotBlank()) return@runCatching sb.toString()
                            }
                        }
                    }
                    // Fallback: choices[0].text (legacy completions format)
                    val textFallback = first.optString("text").orEmpty()
                    if (textFallback.isNotBlank()) return@runCatching textFallback
                }
            }

            // 2) Fallback: OpenAI Responses API output_text or output[0].content[0].text
            val outputText = root.optString("output_text").orEmpty()
            if (outputText.isNotBlank()) return@runCatching outputText

            val outputArr = root.optJSONArray("output")
            if (outputArr != null && outputArr.length() > 0) {
                for (i in 0 until outputArr.length()) {
                    val item = outputArr.optJSONObject(i) ?: continue
                    val contentArr = item.optJSONArray("content") ?: continue
                    for (j in 0 until contentArr.length()) {
                        val part = contentArr.optJSONObject(j) ?: continue
                        val txt = part.optString("text").orEmpty()
                        if (txt.isNotBlank()) return@runCatching txt
                    }
                }
            }

            // 3) Fallback: Gemini native-ish candidate shape just in case
            val candidates = root.optJSONArray("candidates")
            if (candidates != null && candidates.length() > 0) {
                val parts = candidates.optJSONObject(0)
                    ?.optJSONObject("content")
                    ?.optJSONArray("parts")
                if (parts != null && parts.length() > 0) {
                    val txt = parts.optJSONObject(0)?.optString("text").orEmpty()
                    if (txt.isNotBlank()) return@runCatching txt
                }
            }

            null
        }.getOrNull()
    }

    private fun cleanModelOutput(raw: String): String {
        return raw
            .replace(THINK_BLOCK_REGEX, "")
            .trim()
            .removeSurrounding("\"")
            .removeSurrounding("«", "»")
            .trim()
    }

    private fun extractErrorMessage(rawJson: String): String {
        return runCatching {
            val root = JSONObject(rawJson)
            val errObj = root.optJSONObject("error")
            val msg = errObj?.optString("message").orEmpty()
                .ifBlank { root.optString("message").orEmpty() }
                .ifBlank { root.optString("detail").orEmpty() }
            msg.replace("\n", " ").trim().take(120)
        }.getOrDefault("")
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val THINK_BLOCK_REGEX = Regex("<think>[\\s\\S]*?</think>", RegexOption.IGNORE_CASE)
    }
}
