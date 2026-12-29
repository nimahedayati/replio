package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.local.PersonaEntity
import com.example.data.model.ImprovePromptPresets
import com.example.data.model.LanguagePreference
import com.example.data.model.ReplyLength
import com.example.data.model.ReplyTone
import com.example.ui.components.MinimalToggleChip
import com.example.ui.components.SectionCard
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PersonaScreen(
    persona: PersonaEntity,
    improvePrompt: String,
    onSave: (PersonaEntity, String) -> Unit
) {
    var displayName by remember { mutableStateOf(persona.displayName) }
    var bio by remember { mutableStateOf(persona.bio) }
    var selectedToneId by remember { mutableStateOf(persona.defaultToneId) }
    var selectedLengthId by remember { mutableStateOf(persona.defaultLengthId) }
    var selectedLangId by remember { mutableStateOf(persona.languagePrefId) }
    var emojiLevel by remember { mutableIntStateOf(persona.emojiLevel) }
    var customRules by remember { mutableStateOf(persona.customRules) }
    var styleSamples by remember { mutableStateOf(persona.styleSamples) }
    var localImprovePrompt by remember { mutableStateOf(improvePrompt) }

    LaunchedEffect(persona.updatedAtMillis) {
        displayName = persona.displayName
        bio = persona.bio
        selectedToneId = persona.defaultToneId
        selectedLengthId = persona.defaultLengthId
        selectedLangId = persona.languagePrefId
        emojiLevel = persona.emojiLevel
        customRules = persona.customRules
        styleSamples = persona.styleSamples
    }

    LaunchedEffect(improvePrompt) {
        if (localImprovePrompt.isBlank() && improvePrompt.isNotBlank()) {
            localImprovePrompt = improvePrompt
        }
    }

    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 640.dp),
            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            item {
                Column(modifier = Modifier.padding(horizontal = 2.dp)) {
                    Text(
                        text = "شخصیت و پرامپت‌ها",
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Text(
                        text = "سبک نوشتاری و معیار دلخواهتان برای دکمه «بهبود متن».",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Custom Prompt for Improve Draft button
            item {
                SectionCard(
                    title = "پرامپت اختصاصی «بهبود متن»",
                    subtitle = "توضیح دهید منظورتان از بهبود متنی که خودتان نوشته‌اید چیست."
                ) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        ImprovePromptPresets.presets.forEach { (label, promptText) ->
                            MinimalToggleChip(
                                label = label,
                                selected = localImprovePrompt.trim() == promptText.trim(),
                                onClick = { localImprovePrompt = promptText }
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedTextField(
                        value = localImprovePrompt,
                        onValueChange = { localImprovePrompt = it },
                        placeholder = { Text("مثلاً: اگر لحنم طرف را ناراحت می‌کند بگو و نرم‌ترش کن...") },
                        minLines = 3,
                        maxLines = 6,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("improve_prompt_input"),
                        shape = RoundedCornerShape(10.dp)
                    )
                }
            }

            item {
                SectionCard(title = "لحن، طول و زبان") {
                    Text(
                        text = "لحن",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        ReplyTone.entries.forEach { tone ->
                            MinimalToggleChip(
                                label = tone.labelFa,
                                selected = selectedToneId == tone.id,
                                onClick = { selectedToneId = tone.id },
                                modifier = Modifier.testTag("tone_chip_${tone.id}")
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = "طول پاسخ",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        ReplyLength.entries.forEach { len ->
                            MinimalToggleChip(
                                label = len.labelFa,
                                selected = selectedLengthId == len.id,
                                onClick = { selectedLengthId = len.id }
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = "زبان",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        LanguagePreference.entries.forEach { lang ->
                            MinimalToggleChip(
                                label = lang.labelFa,
                                selected = selectedLangId == lang.id,
                                onClick = { selectedLangId = lang.id }
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = when (emojiLevel) {
                            0 -> "ایموجی: بدون ایموجی"
                            1 -> "ایموجی: ملایم"
                            else -> "ایموجی: پرانرژی"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Slider(
                        value = emojiLevel.toFloat(),
                        onValueChange = { emojiLevel = it.roundToInt().coerceIn(0, 2) },
                        valueRange = 0f..2f,
                        steps = 1,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            item {
                SectionCard(title = "معرفی و نمونه لحن") {
                    OutlinedTextField(
                        value = displayName,
                        onValueChange = { displayName = it },
                        label = { Text("نام شما") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("persona_name_input"),
                        shape = RoundedCornerShape(10.dp)
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedTextField(
                        value = bio,
                        onValueChange = { bio = it },
                        label = { Text("معرفی کوتاه") },
                        minLines = 2,
                        maxLines = 3,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp)
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedTextField(
                        value = styleSamples,
                        onValueChange = { styleSamples = it },
                        label = { Text("نمونه جملات واقعی شما") },
                        minLines = 2,
                        maxLines = 5,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp)
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedTextField(
                        value = customRules,
                        onValueChange = { customRules = it },
                        label = { Text("قواعد همیشگی") },
                        minLines = 2,
                        maxLines = 4,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp)
                    )
                }
            }

            if (persona.autoLearnedStyle.isNotBlank()) {
                item {
                    SectionCard(
                        title = "شناخت خودکار از سبک نوشتاری شما",
                        subtitle = "بر اساس پیام‌های واقعی خودتان به‌صورت خودکار به‌روزرسانی می‌شود."
                    ) {
                        Text(
                            text = persona.autoLearnedStyle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }

            item {
                Button(
                    onClick = {
                        onSave(
                            persona.copy(
                                displayName = displayName.trim(),
                                bio = bio.trim(),
                                defaultToneId = selectedToneId,
                                defaultLengthId = selectedLengthId,
                                languagePrefId = selectedLangId,
                                emojiLevel = emojiLevel,
                                customRules = customRules.trim(),
                                styleSamples = styleSamples.trim()
                            ),
                            localImprovePrompt.trim().ifBlank { ImprovePromptPresets.defaultPrompt }
                        )
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("save_persona_button"),
                    shape = RoundedCornerShape(10.dp),
                    elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp)
                ) {
                    Text("ذخیره تنظیمات", style = MaterialTheme.typography.labelLarge)
                }
                Spacer(modifier = Modifier.height(12.dp))
            }
        }
    }
}
