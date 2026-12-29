package com.example.ui.screens

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Sms
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.local.DraftHistoryEntity
import com.example.data.model.AssistantConfig
import com.example.data.model.ConversationSnapshot
import com.example.service.FloatingOverlayService
import com.example.ui.PermissionStatus
import com.example.ui.components.PermissionStepCard
import com.example.ui.components.SafetyGuaranteeBanner
import com.example.ui.components.SectionCard
import com.example.ui.components.StatusPill
import com.example.util.SystemPermissionsHelper

@Composable
fun DashboardScreen(
    config: AssistantConfig,
    permissions: PermissionStatus,
    isAssistantActive: Boolean,
    isOverlayRunning: Boolean,
    isAccessibilityConnected: Boolean,
    activeSnapshot: ConversationSnapshot?,
    eventsCount: Int,
    recentDrafts: List<DraftHistoryEntity>,
    telegramPackages: Set<String>,
    onToggleActive: () -> Unit,
    onRefreshPermissions: () -> Unit,
    onSyncAllSms: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenSandbox: () -> Unit,
    onShowMessage: (String) -> Unit
) {
    val context = LocalContext.current
    val notifLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { onRefreshPermissions() }
    val smsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        onRefreshPermissions()
        if (results[Manifest.permission.READ_SMS] == true) {
            onSyncAllSms()
        }
    }

    val allCoreReady = permissions.overlayGranted && permissions.accessibilityEnabled && config.isReadyForRequests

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
            // Minimal Editorial Header
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column {
                        Text(
                            text = "Replio",
                            style = MaterialTheme.typography.displaySmall,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        StatusPill(
                            label = when {
                                isOverlayRunning && isAssistantActive -> "فعال روی تلگرام و پیامک"
                                isOverlayRunning -> "دکمه‌ها باز است"
                                allCoreReady -> "آماده اجرا"
                                else -> "نیاز به تنظیم"
                            },
                            isPositive = allCoreReady && isAssistantActive
                        )
                    }

                    TextButton(
                        onClick = onOpenSandbox,
                        modifier = Modifier.testTag("open_sandbox_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Science,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text("تست سریع")
                    }
                }
            }

            // Primary minimal controls
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = {
                            if (!permissions.overlayGranted) {
                                SystemPermissionsHelper.openOverlaySettings(context)
                                onShowMessage("مجوز نمایش روی سایر برنامه‌ها را فعال کنید")
                            } else if (isOverlayRunning) {
                                FloatingOverlayService.stop(context)
                            } else {
                                FloatingOverlayService.start(context)
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("toggle_overlay_button"),
                        shape = RoundedCornerShape(10.dp),
                        elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp),
                        colors = if (isOverlayRunning) {
                            ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.errorContainer,
                                contentColor = MaterialTheme.colorScheme.onErrorContainer
                            )
                        } else {
                            ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary
                            )
                        }
                    ) {
                        Icon(
                            imageVector = if (isOverlayRunning) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (isOverlayRunning) "بستن دکمه‌های شناور" else "اجرای دکمه‌های شناور",
                            style = MaterialTheme.typography.labelLarge
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                if (!SystemPermissionsHelper.launchTelegram(context, telegramPackages)) {
                                    onShowMessage("تلگرام روی این دستگاه پیدا نشد")
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("open_telegram_button"),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outline)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Send,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("تلگرام", style = MaterialTheme.typography.labelLarge)
                        }

                        OutlinedButton(
                            onClick = {
                                if (!SystemPermissionsHelper.launchGoogleMessages(context)) {
                                    onShowMessage("برنامه Google Messages روی این دستگاه پیدا نشد")
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("open_sms_button"),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outline)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Sms,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("پیامک", style = MaterialTheme.typography.labelLarge)
                        }
                    }

                    // Active analysis switch row
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outline)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "خواندن چت و پیامک",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = if (isAssistantActive) "فعال — آماده با یک لمس" else "متوقف",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = isAssistantActive,
                                onCheckedChange = { onToggleActive() },
                                modifier = Modifier.testTag("master_assistant_switch")
                            )
                        }
                    }
                }
            }

            // Ultra-compact guide for the dual floating buttons
            item {
                SectionCard(title = "نحوه استفاده روی تلگرام و پیامک") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AutoAwesome,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "دکمه بالایی: تولید فوری پاسخ و نمایش زیر نام مخاطب",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 8.dp),
                        thickness = 0.75.dp,
                        color = MaterialTheme.colorScheme.outlineVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Edit,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "دکمه پایینی: بررسی و بهبود متنی که خودتان تایپ کرده‌اید",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 8.dp),
                        thickness = 0.75.dp,
                        color = MaterialTheme.colorScheme.outlineVariant
                    )
                    Text(
                        text = "با لمس کادر شناور، متن در کادر تایپ قرار می‌گیرد. برای بستن دکمه‌ها، آن‌ها را به پایین صفحه (سطل آشغال) بکشید.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Grouped minimal permission list
            item {
                SectionCard(title = "راه‌اندازی") {
                    PermissionStepCard(
                        title = "دسترسی‌پذیری (Accessibility)",
                        description = if (isAccessibilityConnected) "متصل به تلگرام و پیامک" else "تشخیص چت و قرار دادن متن",
                        isGranted = permissions.accessibilityEnabled,
                        icon = Icons.Rounded.AccessibilityNew,
                        testTag = "permission_accessibility_card",
                        showDivider = true,
                        onClick = { SystemPermissionsHelper.openAccessibilitySettings(context) }
                    )

                    PermissionStepCard(
                        title = "خواندن پیامک (Google Messages)",
                        description = when {
                            permissions.readSmsGranted && permissions.readContactsGranted ->
                                "فعال بدون تغییر پیامک پیش‌فرض · برای همگام‌سازی بزنید"
                            permissions.readSmsGranted ->
                                "پیامک فعال — برای نام مخاطبین مجوز را کامل کنید"
                            else ->
                                "خواندن مستقیم پیامک بدون تغییر برنامه پیش‌فرض"
                        },
                        isGranted = permissions.readSmsGranted,
                        icon = Icons.Rounded.Sms,
                        testTag = "permission_sms_card",
                        showDivider = true,
                        onClick = {
                            if (permissions.readSmsGranted && permissions.readContactsGranted) {
                                onSyncAllSms()
                            } else {
                                smsLauncher.launch(
                                    arrayOf(
                                        Manifest.permission.READ_SMS,
                                        Manifest.permission.READ_CONTACTS
                                    )
                                )
                            }
                        }
                    )

                    PermissionStepCard(
                        title = "نمایش روی سایر برنامه‌ها",
                        description = "برای دو دکمه شناور متصل",
                        isGranted = permissions.overlayGranted,
                        icon = Icons.Rounded.Layers,
                        testTag = "permission_overlay_card",
                        showDivider = true,
                        onClick = { SystemPermissionsHelper.openOverlaySettings(context) }
                    )

                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        PermissionStepCard(
                            title = "مجوز اعلان",
                            description = "برای پایداری سرویس در اندروید ۱۳ به بالا",
                            isGranted = permissions.notificationGranted,
                            icon = Icons.Rounded.NotificationsActive,
                            testTag = "permission_notifications_card",
                            showDivider = true,
                            onClick = { notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }
                        )
                    }

                    PermissionStepCard(
                        title = "اتصال API هوش مصنوعی",
                        description = if (config.isReadyForRequests) config.model else "کلید API یا سرور را وارد کنید",
                        isGranted = config.isReadyForRequests,
                        icon = Icons.Rounded.Settings,
                        testTag = "permission_api_card",
                        showDivider = false,
                        onClick = onOpenSettings
                    )
                }
            }

            // Minimal recent activity
            if (activeSnapshot != null || recentDrafts.isNotEmpty()) {
                item {
                    SectionCard(
                        title = "فعالیت اخیر",
                        subtitle = "$eventsCount رویداد خوانده‌شده"
                    ) {
                        activeSnapshot?.let { snap ->
                            Text(
                                text = "چت فعال: ${snap.contactName}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.secondary
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                        }
                        recentDrafts.take(3).forEachIndexed { idx, entry ->
                            if (idx > 0) {
                                HorizontalDivider(
                                    modifier = Modifier.padding(vertical = 8.dp),
                                    thickness = 0.75.dp,
                                    color = MaterialTheme.colorScheme.outlineVariant
                                )
                            }
                            Text(
                                text = entry.contactName,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = entry.generatedDraft,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            item {
                SafetyGuaranteeBanner()
                Spacer(modifier = Modifier.height(10.dp))
            }
        }
    }
}
