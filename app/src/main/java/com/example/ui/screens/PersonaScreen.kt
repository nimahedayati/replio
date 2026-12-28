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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Mood
import androidx.compose.material.icons.rounded.PersonOutline
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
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
import com.example.data.model.LanguagePreference
import com.example.data.model.ReplyLength
import com.example.data.model.ReplyTone
import com.example.ui.components.SectionCard
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PersonaScreen(
    persona: PersonaEntity,
    onSave: (PersonaEntity) -> Unit
) {
    var displayName by remember { mutableStateOf(persona.displayName) }
    var bio by remember { mutableStateOf(persona.bio) }
    var selectedToneId by remember { mutableStateOf(persona.defaultToneId) }
    var selectedLengthId by remember { mutableStateOf(persona.defaultLengthId) }
    var selectedLangId by remember { mutableStateOf(persona.languagePrefId) }
    var emojiLevel by remember { mutableIntStateOf(persona.emojiLevel) }
    var customRules by remember { mutableStateOf(persona.customRules) }
    var styleSamples by remember { mutableStateOf(persona.styleSamples) }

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
                        text = "شخصیت و سبک نوشتاری",
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Text(
                        text = "Replio بر اساس این تنظیمات دقیقاً با لحن خودتان پیش‌نویس می‌سازد.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            item {
                SectionCard(
                    title = "معرفی کوتاه شما",
                    icon = Icons.Rounded.PersonOutline
                ) {
                    OutlinedTextField(
                        value = displayName,
                        onValueChange = { displayName = it },
                        label = { Text("نام یا لقب شما") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("persona_name_input"),
                        shape = RoundedCornerShape(14.dp)
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedTextField(
                        value = bio,
                        onValueChange = { bio = it },
                        label = { Text("درباره شما (شغل، روحیه، ترجیح ارتباط)") },
                        placeholder = { Text("مثلاً: برنامه‌نویس اندروید، معمولاً کوتاه و بی‌تکلف جواب می‌دهم") },
                        minLines = 2,
                        maxLines = 4,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp)
                    )
                }
            }

            item {
                SectionCard(
                    title = "لحن، طول و زبان پیش‌فرض",
                    icon = Icons.Rounded.Translate
                ) {
                    Text(
                        text = "لحن نوشتاری",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        ReplyTone.entries.forEach { tone ->
                            FilterChip(
                                selected = selectedToneId == tone.id,
                                onClick = { selectedToneId = tone.id },
                                label = { Text(tone.labelFa) },
                                modifier = Modifier.testTag("tone_chip_${tone.id}")
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = "طول پاسخ‌ها",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ReplyLength.entries.forEach { len ->
                            FilterChip(
                                selected = selectedLengthId == len.id,
                                onClick = { selectedLengthId = len.id },
                                label = { Text(len.labelFa) }
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = "زبان پاسخ",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        LanguagePreference.entries.forEach { lang ->
                            FilterChip(
                                selected = selectedLangId == lang.id,
                                onClick = { selectedLangId = lang.id },
                                label = { Text(lang.labelFa) }
                            )
                        }
                    }
                }
            }

            item {
                SectionCard(
                    title = "میزان استفاده از ایموجی",
                    subtitle = when (emojiLevel) {
                        0 -> "بدون ایموجی — متن کاملاً ساده"
                        1 -> "ملایم — حداکثر یک ایموجی طبیعی"
                        else -> "پرانرژی — ۱ تا ۲ ایموجی صمیمی"
                    },
                    icon = Icons.Rounded.Mood
                ) {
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
                SectionCard(
                    title = "نمونه جملات و قواعد شخصی",
                    subtitle = "هر خط یک نمونه از طرز حرف زدن واقعی شما در تلگرام",
                    icon = Icons.Rounded.EditNote
                ) {
                    OutlinedTextField(
                        value = styleSamples,
                        onValueChange = { styleSamples = it },
                        label = { Text("نمونه پیام‌های خودتان") },
                        placeholder = { Text("سلام چطوری؟ الان سرم شلوغه یکم دیگه خبرت می‌کنم") },
                        minLines = 3,
                        maxLines = 6,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp)
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedTextField(
                        value = customRules,
                        onValueChange = { customRules = it },
                        label = { Text("قواعد همیشگی سبک نوشتاری") },
                        placeholder = { Text("مثلاً: از گفتن «با کمال میل» یا لحن رباتی خودداری کن") },
                        minLines = 2,
                        maxLines = 5,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp)
                    )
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
                            )
                        )
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .testTag("save_persona_button"),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Icon(Icons.Rounded.Save, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("ذخیره شخصیت و سبک نوشتاری", style = MaterialTheme.typography.labelLarge)
                }
            }

            item { Spacer(modifier = Modifier.height(16.dp)) }
        }
    }
}
