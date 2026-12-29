package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.local.ChatMessageEntity
import com.example.data.local.ContactMemoryEntity
import com.example.data.model.MessengerApps
import com.example.ui.components.EmptyStateBox
import com.example.ui.components.InitialAvatar
import com.example.ui.components.MinimalToggleChip
import kotlinx.coroutines.flow.Flow

@Composable
fun ContactHistoryScreen(
    contact: ContactMemoryEntity,
    appCounts: Map<String, Int>,
    observeMessages: (String, String) -> Flow<List<ChatMessageEntity>>,
    onClearAppHistory: (String, String) -> Unit,
    onBack: () -> Unit
) {
    BackHandler(onBack = onBack)

    val availableApps = remember(appCounts) {
        val base = linkedSetOf(MessengerApps.TELEGRAM, MessengerApps.SMS)
        base.addAll(appCounts.keys.sorted())
        base.toList()
    }

    var selectedApp by remember(contact.contactKey) {
        mutableStateOf(
            availableApps.firstOrNull { (appCounts[it] ?: 0) > 0 } ?: MessengerApps.TELEGRAM
        )
    }
    var searchQuery by remember(contact.contactKey, selectedApp) { mutableStateOf("") }
    var showClearConfirm by remember { mutableStateOf(false) }

    val messagesFlow = remember(contact.contactKey, selectedApp) {
        observeMessages(contact.contactKey, selectedApp)
    }
    val messages by messagesFlow.collectAsStateWithLifecycle(initialValue = emptyList())

    val filteredMessages = remember(messages, searchQuery) {
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) messages
        else messages.filter { it.text.lowercase().contains(q) }
    }

    val listState = rememberLazyListState()
    LaunchedEffect(selectedApp, filteredMessages.size) {
        if (filteredMessages.isNotEmpty() && searchQuery.isBlank()) {
            listState.scrollToItem(filteredMessages.lastIndex)
        }
    }

    val selectedAppLabel = MessengerApps.labelFa(selectedApp)
    val totalMessagesAllApps = appCounts.values.sum()

    Column(modifier = Modifier.fillMaxSize()) {
        // Minimal top header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier.testTag("history_back_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "بازگشت",
                    tint = MaterialTheme.colorScheme.onBackground
                )
            }
            InitialAvatar(
                name = contact.displayName,
                accentColor = MaterialTheme.colorScheme.primary
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = contact.displayName,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "$totalMessagesAllApps پیام ذخیره‌شده",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (messages.isNotEmpty()) {
                IconButton(
                    onClick = { showClearConfirm = true },
                    modifier = Modifier.testTag("history_clear_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = "پاک کردن تاریخچه $selectedAppLabel",
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }

        // Per-app separated history switcher
        LazyRow(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(availableApps, key = { it }) { appId ->
                val count = appCounts[appId] ?: 0
                val label = if (count > 0) "${MessengerApps.labelFa(appId)} · $count" else MessengerApps.labelFa(appId)
                MinimalToggleChip(
                    label = label,
                    selected = selectedApp == appId,
                    onClick = { selectedApp = appId }
                )
            }
        }

        Spacer(modifier = Modifier.height(6.dp))
        HorizontalDivider(
            thickness = 0.75.dp,
            color = MaterialTheme.colorScheme.outlineVariant
        )

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 680.dp)
            ) {
                if (messages.size >= 5) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.Search,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                        },
                        placeholder = { Text("جستجو در پیام‌های $selectedAppLabel...") },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp)
                            .testTag("history_search_input")
                    )
                }

                if (filteredMessages.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        EmptyStateBox(
                            icon = Icons.Rounded.ChatBubbleOutline,
                            title = if (messages.isEmpty()) {
                                "تاریخچه $selectedAppLabel خالی است"
                            } else {
                                "پیامی با این عبارت پیدا نشد"
                            },
                            message = if (messages.isEmpty()) {
                                "با باز کردن یا اسکرول کردن چت این مخاطب در $selectedAppLabel، پیام‌ها به‌صورت خودکار و بدون تکرار اینجا ذخیره می‌شوند."
                            } else {
                                "عبارت جستجو را تغییر دهید."
                            }
                        )
                    }
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        filteredMessages.forEachIndexed { index, msg ->
                            val currentDay = msg.dateLabel?.takeIf { it.isNotBlank() }
                                ?: if (msg.messageTimestampMillis > 0L) {
                                    com.example.messenger.TelegramDateParser.formatDayLabel(msg.messageTimestampMillis)
                                } else {
                                    ""
                                }
                            val prevDay = if (index > 0) {
                                val prev = filteredMessages[index - 1]
                                prev.dateLabel?.takeIf { it.isNotBlank() }
                                    ?: if (prev.messageTimestampMillis > 0L) {
                                        com.example.messenger.TelegramDateParser.formatDayLabel(prev.messageTimestampMillis)
                                    } else {
                                        ""
                                    }
                            } else {
                                ""
                            }
                            if (currentDay.isNotBlank() && currentDay != prevDay) {
                                item(key = "day_${msg.id}_$currentDay") {
                                    DateSeparatorPill(label = currentDay)
                                }
                            }
                            item(key = msg.id) {
                                HistoryMessageBubble(message = msg)
                            }
                        }
                    }
                }
            }
        }
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            title = { Text("پاک کردن تاریخچه $selectedAppLabel؟") },
            text = {
                Text("فقط پیام‌های ذخیره‌شده از $selectedAppLabel برای «${contact.displayName}» حذف می‌شوند. حافظه مخاطب و پیام‌های سایر برنامه‌ها دست‌نخورده می‌مانند.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        onClearAppHistory(contact.contactKey, selectedApp)
                        showClearConfirm = false
                    }
                ) { Text("پاک کردن") }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) { Text("انصراف") }
            }
        )
    }
}

@Composable
private fun DateSeparatorPill(label: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp)
            )
        }
    }
}

@Composable
private fun HistoryMessageBubble(message: ChatMessageEntity) {
    val isOutgoing = message.isOutgoing
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isOutgoing) Arrangement.Start else Arrangement.End
    ) {
        Surface(
            modifier = Modifier.widthIn(max = 290.dp),
            shape = RoundedCornerShape(
                topStart = 16.dp,
                topEnd = 16.dp,
                bottomStart = if (isOutgoing) 4.dp else 16.dp,
                bottomEnd = if (isOutgoing) 16.dp else 4.dp
            ),
            color = if (isOutgoing) {
                MaterialTheme.colorScheme.surfaceContainerHigh
            } else {
                MaterialTheme.colorScheme.surfaceContainerLow
            },
            border = BorderStroke(
                width = 0.75.dp,
                color = if (isOutgoing) {
                    MaterialTheme.colorScheme.outline
                } else {
                    MaterialTheme.colorScheme.outlineVariant
                }
            )
        ) {
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                val label = when {
                    isOutgoing -> "من"
                    !message.senderName.isNullOrBlank() -> message.senderName
                    else -> null
                }
                if (label != null) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                }
                Text(
                    text = message.text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (!message.timestampHint.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = message.timestampHint,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                        modifier = Modifier.align(Alignment.End)
                    )
                }
            }
        }
    }
}
