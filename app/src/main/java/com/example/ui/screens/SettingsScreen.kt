package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.model.ApiPresets
import com.example.data.model.AssistantConfig
import com.example.data.model.ConnectionTestResult
import com.example.ui.components.MinimalToggleChip
import com.example.ui.components.SectionCard
import com.example.ui.theme.EmeraldReady
import com.example.ui.theme.JetBrainsMonoFontFamily
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    config: AssistantConfig,
    isTestingConnection: Boolean,
    connectionTestResult: ConnectionTestResult?,
    onSaveApiSettings: (baseUrl: String, apiKey: String, model: String, allowHttpLocal: Boolean) -> Unit,
    onClearApiKey: () -> Unit,
    onTestConnection: (AssistantConfig) -> Unit,
    onUpdateConfig: ((AssistantConfig) -> AssistantConfig) -> Unit,
    onClearAllMemories: () -> Unit
) {
    var baseUrl by remember { mutableStateOf(config.baseUrl) }
    var apiKey by remember { mutableStateOf(config.apiKey) }
    var model by remember { mutableStateOf(config.model) }
    var allowHttpLocal by remember { mutableStateOf(config.allowHttpLocal) }
    var keyVisible by remember { mutableStateOf(false) }
    var showClearMemoriesDialog by remember { mutableStateOf(false) }
    var excludedKeywords by remember { mutableStateOf(config.excludedKeywords) }

    LaunchedEffect(config.baseUrl, config.model, config.apiKey, config.allowHttpLocal) {
        if (baseUrl != config.baseUrl && config.baseUrl.isNotBlank()) baseUrl = config.baseUrl
        if (apiKey.isEmpty() && config.apiKey.isNotEmpty()) apiKey = config.apiKey
    }

    val matchedPreset = ApiPresets.all.firstOrNull {
        baseUrl.trim().trimEnd('/').equals(it.baseUrl.trimEnd('/'), ignoreCase = true)
    }

    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 680.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                Column(modifier = Modifier.padding(horizontal = 4.dp)) {
                    Text(
                        text = "تنظیمات و اتصال AI",
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Text(
                        text = "سازگار با تمام سرویس‌های OpenAI-Compatible (کلید API روی دستگاه رمزنگاری می‌شود).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Provider & API config
            item {
                SectionCard(
                    title = "ارائه‌دهنده هوش مصنوعی",
                    subtitle = "ذخیره‌سازی امن با رمزنگاری Android Keystore AES-256",
                    icon = Icons.Rounded.Key
                ) {
                    Text(
                        text = "پیش‌تنظیم‌های آماده",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        ApiPresets.all.forEach { preset ->
                            MinimalToggleChip(
                                label = preset.title,
                                selected = matchedPreset?.id == preset.id,
                                onClick = {
                                    baseUrl = preset.baseUrl
                                    model = preset.defaultModel
                                    allowHttpLocal = preset.isLocalDefault
                                },
                                modifier = Modifier.testTag("preset_chip_${preset.id}")
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    // LTR fields for URL, API Key, Model
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedTextField(
                                value = baseUrl,
                                onValueChange = { baseUrl = it },
                                label = { Text("API Base URL") },
                                placeholder = { Text("https://api.openai.com/v1") },
                                textStyle = TextStyle(fontFamily = JetBrainsMonoFontFamily, fontSize = 13.sp),
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("api_base_url_input"),
                                shape = RoundedCornerShape(14.dp)
                            )

                            OutlinedTextField(
                                value = apiKey,
                                onValueChange = { apiKey = it },
                                label = { Text("API Key") },
                                placeholder = { Text("sk-...") },
                                textStyle = TextStyle(fontFamily = JetBrainsMonoFontFamily, fontSize = 13.sp),
                                singleLine = true,
                                visualTransformation = if (keyVisible) VisualTransformation.None else PasswordVisualTransformation(),
                                trailingIcon = {
                                    IconButton(onClick = { keyVisible = !keyVisible }) {
                                        Icon(
                                            imageVector = if (keyVisible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                            contentDescription = stringResource(R.string.cd_toggle_key_visibility)
                                        )
                                    }
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("api_key_input"),
                                shape = RoundedCornerShape(14.dp)
                            )

                            OutlinedTextField(
                                value = model,
                                onValueChange = { model = it },
                                label = { Text("Model Name") },
                                placeholder = { Text("gpt-4o-mini") },
                                textStyle = TextStyle(fontFamily = JetBrainsMonoFontFamily, fontSize = 13.sp),
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("api_model_input"),
                                shape = RoundedCornerShape(14.dp)
                            )
                        }
                    }

                    if (matchedPreset != null && matchedPreset.suggestedModels.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(6.dp))
                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                matchedPreset.suggestedModels.forEach { suggested ->
                                    SuggestionChip(
                                        onClick = { model = suggested },
                                        label = {
                                            Text(
                                                text = suggested,
                                                fontFamily = JetBrainsMonoFontFamily,
                                                fontSize = 11.sp
                                            )
                                        }
                                    )
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "اجازه HTTP برای سرور محلی (Ollama/LAN)",
                                style = MaterialTheme.typography.titleSmall
                            )
                            Text(
                                text = "به‌صورت پیش‌فرض فقط HTTPS مجاز است.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = allowHttpLocal,
                            onCheckedChange = { allowHttpLocal = it }
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                onSaveApiSettings(baseUrl, apiKey, model, allowHttpLocal)
                            },
                            modifier = Modifier
                                .weight(1.2f)
                                .height(48.dp)
                                .testTag("save_api_button"),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Icon(Icons.Rounded.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("ذخیره امن")
                        }

                        OutlinedButton(
                            onClick = {
                                onTestConnection(
                                    config.copy(
                                        baseUrl = baseUrl.trim(),
                                        apiKey = apiKey.trim(),
                                        model = model.trim(),
                                        allowHttpLocal = allowHttpLocal
                                    )
                                )
                            },
                            enabled = !isTestingConnection,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("test_connection_button"),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            if (isTestingConnection) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp
                                )
                            } else {
                                Icon(Icons.Rounded.Bolt, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("تست اتصال")
                            }
                        }
                    }

                    if (config.hasApiKey) {
                        Spacer(modifier = Modifier.height(6.dp))
                        TextButton(
                            onClick = {
                                apiKey = ""
                                onClearApiKey()
                            }
                        ) {
                            Text(
                                text = "پاک کردن کلید API ذخیره‌شده",
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }

                    connectionTestResult?.let { res ->
                        Spacer(modifier = Modifier.height(8.dp))
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (res.success) EmeraldReady.copy(alpha = 0.14f) else MaterialTheme.colorScheme.errorContainer,
                            border = BorderStroke(
                                1.dp,
                                if (res.success) EmeraldReady.copy(alpha = 0.4f) else MaterialTheme.colorScheme.error.copy(alpha = 0.4f)
                            )
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = if (res.success) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
                                    contentDescription = null,
                                    tint = if (res.success) EmeraldReady else MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(20.dp)
                                )
                                Text(
                                    text = res.messageFa,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (res.success) EmeraldReady else MaterialTheme.colorScheme.onErrorContainer
                                )
                            }
                        }
                    }
                }
            }

            // Performance & Optimization
            item {
                SectionCard(
                    title = "بهینه‌سازی مصرف و سرعت",
                    subtitle = "جلوگیری از ارسال درخواست‌های اضافی در تغییرات کوچک صفحه",
                    icon = Icons.Rounded.Tune
                ) {
                    Text(
                        text = "تاخیر بررسی صفحه (Debounce): ${config.debounceMs} میلی‌ثانیه",
                        style = MaterialTheme.typography.labelMedium
                    )
                    Slider(
                        value = config.debounceMs.toFloat(),
                        onValueChange = { valMs ->
                            onUpdateConfig { it.copy(debounceMs = (valMs / 100).roundToInt() * 100L) }
                        },
                        valueRange = 600f..3500f
                    )

                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "تعداد پیام‌های ارسالی برای درک زمینه: ${config.contextWindowSize} پیام",
                        style = MaterialTheme.typography.labelMedium
                    )
                    Slider(
                        value = config.contextWindowSize.toFloat(),
                        onValueChange = { n ->
                            onUpdateConfig { it.copy(contextWindowSize = n.roundToInt()) }
                        },
                        valueRange = 4f..24f
                    )

                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "تولید خودکار پیش‌نویس با پیام جدید",
                                style = MaterialTheme.typography.titleSmall
                            )
                            Text(
                                text = "فقط پیش‌نویس می‌سازد؛ هرگز ارسال نمی‌کند (مصرف توکن بیشتر)",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = config.autoGenerateOnNewMessage,
                            onCheckedChange = { enabled ->
                                onUpdateConfig { it.copy(autoGenerateOnNewMessage = enabled) }
                            }
                        )
                    }
                }
            }

            // Privacy & Theme
            item {
                SectionCard(
                    title = "حریم خصوصی و ظاهر",
                    icon = Icons.Rounded.Security
                ) {
                    OutlinedTextField(
                        value = excludedKeywords,
                        onValueChange = {
                            excludedKeywords = it
                            onUpdateConfig { cfg -> cfg.copy(excludedKeywords = it) }
                        },
                        label = { Text("کلمات حساس (ارسال به AI مسدود می‌شود)") },
                        placeholder = { Text("رمز,کد تایید,OTP,password") },
                        minLines = 2,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp)
                    )

                    Spacer(modifier = Modifier.height(14.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Palette,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Text("حالت تاریک (Dark Theme)", style = MaterialTheme.typography.titleSmall)
                        }
                        Switch(
                            checked = config.darkThemeEnabled,
                            onCheckedChange = { dark ->
                                onUpdateConfig { it.copy(darkThemeEnabled = dark) }
                            }
                        )
                    }

                    Spacer(modifier = Modifier.height(14.dp))
                    OutlinedButton(
                        onClick = { showClearMemoriesDialog = true },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = MaterialTheme.colorScheme.error
                        ),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.4f))
                    ) {
                        Icon(Icons.Rounded.DeleteSweep, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("پاک کردن تمام حافظه مخاطبان و تاریخچه")
                    }
                }
            }

            item { Spacer(modifier = Modifier.height(16.dp)) }
        }
    }

    if (showClearMemoriesDialog) {
        AlertDialog(
            onDismissRequest = { showClearMemoriesDialog = false },
            title = { Text("پاک کردن حافظه؟") },
            text = { Text("تمام یادداشت‌های مخاطبان و تاریخچه پیش‌نویس‌های محلی حذف خواهند شد. تنظیمات شخصیت و API باقی می‌مانند.") },
            confirmButton = {
                Button(
                    onClick = {
                        onClearAllMemories()
                        showClearMemoriesDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) {
                    Text("پاک کردن")
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearMemoriesDialog = false }) {
                    Text("انصراف")
                }
            }
        )
    }
}
