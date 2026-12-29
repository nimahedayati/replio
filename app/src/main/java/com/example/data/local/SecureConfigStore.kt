package com.example.data.local

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.example.data.model.AssistantConfig
import com.example.data.model.ImprovePromptPresets
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Stores user-entered API credentials encrypted with an Android Keystore AES-256-GCM key,
 * alongside non-secret runtime preferences. Excluded from cloud backup via backup_rules.xml.
 */
class SecureConfigStore(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _config = MutableStateFlow(loadConfig())
    val config: StateFlow<AssistantConfig> = _config.asStateFlow()

    fun getCurrent(): AssistantConfig = _config.value

    fun update(transform: (AssistantConfig) -> AssistantConfig) {
        val next = transform(_config.value)
        saveConfig(next)
        _config.value = next
    }

    fun clearApiKey() {
        prefs.edit()
            .remove(KEY_API_KEY_ENC)
            .remove(KEY_API_KEY_IV)
            .apply()
        _config.value = _config.value.copy(apiKey = "")
    }

    private fun loadConfig(): AssistantConfig {
        val baseUrl = prefs.getString(KEY_BASE_URL, "https://api.openai.com/v1").orEmpty()
        val model = prefs.getString(KEY_MODEL, "gpt-4o-mini").orEmpty()
        val allowHttp = prefs.getBoolean(KEY_ALLOW_HTTP, false)
        val debounce = prefs.getLong(KEY_DEBOUNCE_MS, 1400L).coerceIn(500L, 5000L)
        val windowSize = prefs.getInt(KEY_CONTEXT_WINDOW, 12).coerceIn(4, 30)
        val autoGen = prefs.getBoolean(KEY_AUTO_GENERATE, false)
        val excluded = prefs.getString(
            KEY_EXCLUDED_KEYWORDS,
            "رمز,کد تایید,OTP,password,تراکنش,کارت بانکی"
        ).orEmpty()
        val darkTheme = prefs.getBoolean(KEY_DARK_THEME, true)
        val improvePrompt = prefs.getString(KEY_IMPROVE_PROMPT, ImprovePromptPresets.defaultPrompt)
            .orEmpty()
            .ifBlank { ImprovePromptPresets.defaultPrompt }
        val apiKey = readDecryptedApiKey()

        return AssistantConfig(
            baseUrl = baseUrl,
            apiKey = apiKey,
            model = model,
            allowHttpLocal = allowHttp,
            debounceMs = debounce,
            contextWindowSize = windowSize,
            autoGenerateOnNewMessage = autoGen,
            excludedKeywords = excluded,
            darkThemeEnabled = darkTheme,
            improvePrompt = improvePrompt
        )
    }

    private fun saveConfig(cfg: AssistantConfig) {
        val editor = prefs.edit()
            .putString(KEY_BASE_URL, cfg.baseUrl.trim())
            .putString(KEY_MODEL, cfg.model.trim())
            .putBoolean(KEY_ALLOW_HTTP, cfg.allowHttpLocal)
            .putLong(KEY_DEBOUNCE_MS, cfg.debounceMs.coerceIn(500L, 5000L))
            .putInt(KEY_CONTEXT_WINDOW, cfg.contextWindowSize.coerceIn(4, 30))
            .putBoolean(KEY_AUTO_GENERATE, cfg.autoGenerateOnNewMessage)
            .putString(KEY_EXCLUDED_KEYWORDS, cfg.excludedKeywords)
            .putBoolean(KEY_DARK_THEME, cfg.darkThemeEnabled)
            .putString(KEY_IMPROVE_PROMPT, cfg.improvePrompt.trim().ifBlank { ImprovePromptPresets.defaultPrompt })

        if (cfg.apiKey.isBlank()) {
            editor.remove(KEY_API_KEY_ENC).remove(KEY_API_KEY_IV)
        } else {
            val encrypted = encrypt(cfg.apiKey.trim())
            if (encrypted != null) {
                editor.putString(KEY_API_KEY_ENC, encrypted.first)
                editor.putString(KEY_API_KEY_IV, encrypted.second)
            }
        }
        editor.apply()
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getEntry(KEYSTORE_ALIAS, null) as? KeyStore.SecretKeyEntry
        if (existing != null) return existing.secretKey

        val keyGenerator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES,
            ANDROID_KEYSTORE
        )
        val spec = KeyGenParameterSpec.Builder(
            KEYSTORE_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    private fun encrypt(plainText: String): Pair<String, String>? {
        return runCatching {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
            val cipherBytes = cipher.doFinal(plainText.toByteArray(StandardCharsets.UTF_8))
            val encB64 = Base64.encodeToString(cipherBytes, Base64.NO_WRAP)
            val ivB64 = Base64.encodeToString(cipher.iv, Base64.NO_WRAP)
            encB64 to ivB64
        }.getOrNull()
    }

    private fun readDecryptedApiKey(): String {
        val encB64 = prefs.getString(KEY_API_KEY_ENC, null) ?: return ""
        val ivB64 = prefs.getString(KEY_API_KEY_IV, null) ?: return ""
        return runCatching {
            val cipherBytes = Base64.decode(encB64, Base64.NO_WRAP)
            val ivBytes = Base64.decode(ivB64, Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            val spec = GCMParameterSpec(128, ivBytes)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), spec)
            String(cipher.doFinal(cipherBytes), StandardCharsets.UTF_8)
        }.getOrDefault("")
    }

    companion object {
        private const val PREFS_NAME = "negar_secure_config"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEYSTORE_ALIAS = "negar_api_key_aes_gcm"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"

        private const val KEY_BASE_URL = "base_url"
        private const val KEY_MODEL = "model"
        private const val KEY_ALLOW_HTTP = "allow_http"
        private const val KEY_DEBOUNCE_MS = "debounce_ms"
        private const val KEY_CONTEXT_WINDOW = "context_window"
        private const val KEY_AUTO_GENERATE = "auto_generate"
        private const val KEY_EXCLUDED_KEYWORDS = "excluded_keywords"
        private const val KEY_DARK_THEME = "dark_theme"
        private const val KEY_IMPROVE_PROMPT = "improve_prompt"
        private const val KEY_API_KEY_ENC = "api_key_enc"
        private const val KEY_API_KEY_IV = "api_key_iv"
    }
}
