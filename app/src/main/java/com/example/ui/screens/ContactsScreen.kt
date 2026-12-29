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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.local.ContactMemoryEntity
import com.example.data.model.ContactRelation
import com.example.data.model.ReplyTone
import com.example.ui.components.EmptyStateBox
import com.example.ui.components.InitialAvatar
import com.example.ui.components.MinimalToggleChip

import androidx.compose.foundation.clickable
import com.example.data.model.MessengerApps
import androidx.compose.material.icons.rounded.History

@Composable
fun ContactsScreen(
    contacts: List<ContactMemoryEntity>,
    messageCountsByContact: Map<String, Map<String, Int>>,
    onOpenHistory: (ContactMemoryEntity) -> Unit,
    onSaveContact: (ContactMemoryEntity) -> Unit,
    onToggleEnabled: (ContactMemoryEntity) -> Unit,
    onDeleteContact: (ContactMemoryEntity) -> Unit,
    onClearUnannotated: () -> Unit
) {
    var searchQuery by remember { mutableStateOf("") }
    var editingContact by remember { mutableStateOf<ContactMemoryEntity?>(null) }
    var showAddDialog by remember { mutableStateOf(false) }
    var showCleanupConfirm by remember { mutableStateOf(false) }

    val unannotatedCount = remember(contacts) {
        contacts.count { it.notes.isBlank() && it.customToneId == null && it.preferredGreeting.isBlank() }
    }

    val filtered = remember(contacts, searchQuery) {
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) contacts
        else contacts.filter {
            it.displayName.lowercase().contains(q) || it.notes.lowercase().contains(q)
        }
    }

    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 680.dp),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 88.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "حافظه مخاطبان",
                            style = MaterialTheme.typography.headlineSmall,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Text(
                            text = "هر مخاطب یک‌بار ذخیره می‌شود، ولی تاریخچه پیام‌ها برای هر برنامه جداست. برای دیدن پیام‌ها روی مخاطب بزنید.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (unannotatedCount > 0) {
                        TextButton(onClick = { showCleanupConfirm = true }) {
                            Icon(
                                imageVector = Icons.Rounded.CleaningServices,
                                contentDescription = "پاکسازی",
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("پاکسازی ($unannotatedCount)")
                        }
                    }
                }
            }

            if (contacts.isNotEmpty()) {
                item {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                        placeholder = { Text("جستجو در مخاطبان یا یادداشت‌ها...") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("contacts_search_input"),
                        shape = RoundedCornerShape(16.dp)
                    )
                }
            }

            if (filtered.isEmpty()) {
                item {
                    EmptyStateBox(
                        icon = Icons.Rounded.Groups,
                        title = if (contacts.isEmpty()) "هنوز مخاطبی ثبت نشده" else "نتیجه‌ای پیدا نشد",
                        message = if (contacts.isEmpty()) {
                            "با باز کردن هر چت در تلگرام، مخاطب به‌صورت خودکار اینجا اضافه می‌شود یا می‌توانید دستی اضافه کنید."
                        } else {
                            "عبارت جستجو را تغییر دهید."
                        },
                        action = {
                            if (contacts.isEmpty()) {
                                Button(onClick = { showAddDialog = true }) {
                                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("افزودن مخاطب")
                                }
                            }
                        }
                    )
                }
            } else {
                items(filtered, key = { it.contactKey }) { contact ->
                    ContactMemoryCard(
                        contact = contact,
                        appCounts = messageCountsByContact[contact.contactKey].orEmpty(),
                        onOpenHistory = { onOpenHistory(contact) },
                        onToggleEnabled = { onToggleEnabled(contact) },
                        onEdit = { editingContact = contact },
                        onDelete = { onDeleteContact(contact) }
                    )
                }
            }
        }

        FloatingActionButton(
            onClick = { showAddDialog = true },
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(18.dp)
                .testTag("add_contact_fab"),
            shape = RoundedCornerShape(14.dp),
            elevation = androidx.compose.material3.FloatingActionButtonDefaults.elevation(0.dp, 0.dp),
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary
        ) {
            Icon(
                imageVector = Icons.Rounded.Add,
                contentDescription = stringResource(R.string.cd_add_contact)
            )
        }
    }

    if (showAddDialog) {
        ContactEditorDialog(
            initial = null,
            onDismiss = { showAddDialog = false },
            onSave = {
                onSaveContact(it)
                showAddDialog = false
            }
        )
    }

    editingContact?.let { target ->
        ContactEditorDialog(
            initial = target,
            onDismiss = { editingContact = null },
            onSave = {
                onSaveContact(it)
                editingContact = null
            }
        )
    }

    if (showCleanupConfirm) {
        AlertDialog(
            onDismissRequest = { showCleanupConfirm = false },
            title = { Text("پاکسازی مخاطبان بدون یادداشت؟") },
            text = {
                Text("$unannotatedCount مخاطب بدون یادداشت و بدون تنظیم لحن اختصاصی حذف می‌شوند. مخاطبانی که ویرایش کرده‌اید دست‌نخورده باقی می‌مانند.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        onClearUnannotated()
                        showCleanupConfirm = false
                    }
                ) { Text("پاکسازی") }
            },
            dismissButton = {
                TextButton(onClick = { showCleanupConfirm = false }) { Text("انصراف") }
            }
        )
    }
}

@Composable
private fun ContactMemoryCard(
    contact: ContactMemoryEntity,
    appCounts: Map<String, Int>,
    onOpenHistory: () -> Unit,
    onToggleEnabled: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val relation = ContactRelation.fromId(contact.relationId)
    val toneLabel = contact.customToneId?.let { ReplyTone.fromId(it).labelFa }
    val totalHistory = appCounts.values.sum()

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpenHistory)
            .testTag("contact_card_${contact.contactKey}"),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                InitialAvatar(
                    name = contact.displayName,
                    accentColor = if (contact.assistantEnabled) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = contact.displayName,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(3.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh
                        ) {
                            Text(
                                text = relation.labelFa,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                        }
                        if (!toneLabel.isNullOrBlank()) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.primaryContainer
                            ) {
                                Text(
                                    text = "لحن: $toneLabel",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                }
                Switch(
                    checked = contact.assistantEnabled,
                    onCheckedChange = { onToggleEnabled() }
                )
            }

            if (contact.notes.isNotBlank() || contact.lastConversationSummary.isNotBlank()) {
                Spacer(modifier = Modifier.height(10.dp))
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow
                ) {
                    Text(
                        text = contact.notes.ifBlank { "آخرین پیام: ${contact.lastConversationSummary}" },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 8.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (appCounts.isNotEmpty()) {
                        appCounts.entries.sortedBy { it.key }.forEach { (appId, count) ->
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh
                            ) {
                                Text(
                                    text = "${MessengerApps.labelFa(appId)} · $count",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                        }
                    } else {
                        Text(
                            text = if (totalHistory == 0) "تاریخچه خالی" else "$totalHistory پیام",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onOpenHistory) {
                        Icon(
                            imageVector = Icons.Rounded.History,
                            contentDescription = "مشاهده تاریخچه پیام‌ها",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    IconButton(onClick = onEdit) {
                        Icon(
                            imageVector = Icons.Rounded.Edit,
                            contentDescription = stringResource(R.string.cd_edit_contact),
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    IconButton(onClick = onDelete) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = stringResource(R.string.cd_delete_contact),
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ContactEditorDialog(
    initial: ContactMemoryEntity?,
    onDismiss: () -> Unit,
    onSave: (ContactMemoryEntity) -> Unit
) {
    var name by remember { mutableStateOf(initial?.displayName.orEmpty()) }
    var relationId by remember { mutableStateOf(initial?.relationId ?: ContactRelation.FRIEND.id) }
    var customToneId by remember { mutableStateOf(initial?.customToneId) }
    var preferredGreeting by remember { mutableStateOf(initial?.preferredGreeting.orEmpty()) }
    var notes by remember { mutableStateOf(initial?.notes.orEmpty()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = if (initial == null) "افزودن مخاطب" else "ویرایش حافظه مخاطب",
                style = MaterialTheme.typography.titleLarge
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("نام مخاطب در تلگرام") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Text("نسبت با مخاطب", style = MaterialTheme.typography.labelMedium)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ContactRelation.entries.forEach { rel ->
                        MinimalToggleChip(
                            label = rel.labelFa,
                            selected = relationId == rel.id,
                            onClick = { relationId = rel.id }
                        )
                    }
                }

                Text("لحن اختصاصی (اختیاری)", style = MaterialTheme.typography.labelMedium)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    MinimalToggleChip(
                        label = "پیش‌فرض",
                        selected = customToneId == null,
                        onClick = { customToneId = null }
                    )
                    ReplyTone.entries.forEach { tone ->
                        MinimalToggleChip(
                            label = tone.labelFa,
                            selected = customToneId == tone.id,
                            onClick = { customToneId = tone.id }
                        )
                    }
                }

                OutlinedTextField(
                    value = preferredGreeting,
                    onValueChange = { preferredGreeting = it },
                    label = { Text("نحوه خطاب / سلام ترجیحی") },
                    placeholder = { Text("مثلاً: سلام مهندس، چطوری داش") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    label = { Text("نکات حافظه درباره این مخاطب") },
                    placeholder = { Text("مثلاً: مدیر پروژه، معمولاً خیلی رسمی پاسخ بده") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth()
                )

                val learnedStyle = initial?.autoStyleNotes?.trim().orEmpty()
                if (learnedStyle.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Text(
                                text = "سبک شناسایی‌شده با این مخاطب",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = learnedStyle,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val trimmed = name.trim()
                    if (trimmed.isNotBlank()) {
                        val key = com.example.data.model.MessengerApps.normalizeContactKey(trimmed)
                        onSave(
                            (initial ?: ContactMemoryEntity(contactKey = key, displayName = trimmed)).copy(
                                contactKey = key,
                                displayName = trimmed,
                                relationId = relationId,
                                customToneId = customToneId,
                                preferredGreeting = preferredGreeting.trim(),
                                notes = notes.trim(),
                                lastSeenAtMillis = System.currentTimeMillis()
                            )
                        )
                    }
                }
            ) {
                Text("ذخیره")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("انصراف")
            }
        }
    )
}
