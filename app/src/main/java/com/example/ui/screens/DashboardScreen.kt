package com.example.ui.screens

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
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
    onOpenSettings: () -> Unit,
    onOpenSandbox: () -> Unit,
    onShowMessage: (String) -> Unit
) {
    val context = LocalContext.current

    val notifLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        onRefreshPermissions()
    }

    val allCoreReady = permissions.overlayGranted && permissions.accessibilityEnabled && config.isReadyForRequests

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
            // Hero Control Card with luminous radial gradient mesh
            item {
                val primaryGlow = MaterialTheme.colorScheme.primary
                val secondaryGlow = MaterialTheme.colorScheme.secondary
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(26.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(
                        1.dp,
                        if (isAssistantActive && isOverlayRunning) primaryGlow.copy(alpha = 0.45f)
                        else MaterialTheme.colorScheme.outlineVariant
                    )
                ) {
                    Box {
                        Canvas(
                            modifier = Modifier
                                .matchParentSize()
                        ) {
                            drawCircle(
                                brush = Brush.radialGradient(
                                    colors = listOf(
                                        primaryGlow.copy(alpha = if (isAssistantActive) 0.22f else 0.08f),
                                        Color.Transparent
                                    ),
                                    center = Offset(size.width * 0.16f, size.height * 0.18f),
                                    radius = size.width * 0.65f
                                )
                            )
                            drawCircle(
                                brush = Brush.radialGradient(
                                    colors = listOf(
                                        secondaryGlow.copy(alpha = if (isOverlayRunning) 0.16f else 0.05f),
                                        Color.Transparent
                                    ),
                                    center = Offset(size.width * 0.9f, size.height * 0.85f),
                                    radius = size.width * 0.5f
                                )
                            )
                        }

                        Column(modifier = Modifier.padding(20.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Surface(
                                        modifier = Modifier.size(48.dp),
                                        shape = RoundedCornerShape(14.dp),
                                        color = MaterialTheme.colorScheme.primaryContainer
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = Icons.Rounded.AutoAwesome,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(26.dp)
                                            )
                                        }
                                    }
                                    Column {
                                        Text(
                                            text = "Replio",
                                            style = MaterialTheme.typography.headlineMedium,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Text(
                                            text = "دستیار هوشمند شناور تلگرام",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                StatusPill(
                                    label = when {
                                        allCoreReady && isOverlayRunning && isAssistantActive -> "فعال روی صفحه"
                                        isOverlayRunning -> "دکمه شناور روشن"
                                        allCoreReady -> "آماده اجرا"
                                        else -> "نیاز به تنظیم"
                                    },
                                    isPositive = allCoreReady && isAssistantActive
                                )
                            }

                            Spacer(modifier = Modifier.height(18.dp))

                            // Master active/paused row
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.65f),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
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
                                            text = if (isAssistantActive) "تحلیل مکالمه فعال است" else "تحلیل مکالمه متوقف است",
                                            style = MaterialTheme.typography.titleSmall,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Text(
                                            text = if (isAssistantActive) "دریافت هوشمند پیام‌های قابل‌مشاهده تلگرام" else "هیچ پیامی در حال حاضر خوانده نمی‌شود",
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

                            Spacer(modifier = Modifier.height(14.dp))

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Button(
                                    onClick = {
                                        if (!permissions.overlayGranted) {
                                            SystemPermissionsHelper.openOverlaySettings(context)
                                            onShowMessage("لطفاً مجوز نمایش روی سایر برنامه‌ها را فعال کنید")
                                        } else if (isOverlayRunning) {
                                            FloatingOverlayService.stop(context)
                                        } else {
                                            FloatingOverlayService.start(context)
                                        }
                                    },
                                    modifier = Modifier
                                        .weight(1.25f)
                                        .height(50.dp)
                                        .testTag("toggle_overlay_button"),
                                    shape = RoundedCornerShape(14.dp),
                                    colors = if (isOverlayRunning) {
                                        ButtonDefaults.buttonColors(
                                            containerColor = MaterialTheme.colorScheme.errorContainer,
                                            contentColor = MaterialTheme.colorScheme.onErrorContainer
                                        )
                                    } else {
                                        ButtonDefaults.buttonColors()
                                    }
                                ) {
                                    Icon(
                                        imageVector = if (isOverlayRunning) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                                        contentDescription = null,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = if (isOverlayRunning) "بستن دکمه شناور" else "اجرای دکمه شناور",
                                        style = MaterialTheme.typography.labelLarge
                                    )
                                }

                                FilledTonalButton(
                                    onClick = {
                                        val ok = SystemPermissionsHelper.launchTelegram(context, telegramPackages)
                                        if (!ok) {
                                            onShowMessage("تلگرام روی این دستگاه پیدا نشد")
                                        }
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(50.dp)
                                        .testTag("open_telegram_button"),
                                    shape = RoundedCornerShape(14.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Send,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "تلگرام",
                                        style = MaterialTheme.typography.labelLarge
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Quick stats & Sandbox row
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Surface(
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Text(
                                text = "مکالمات شناسایی‌شده",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "$eventsCount",
                                style = MaterialTheme.typography.headlineSmall,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                    Surface(
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Text(
                                text = "پیش‌نویس‌های ساخته‌شده",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "${recentDrafts.size}",
                                style = MaterialTheme.typography.headlineSmall,
                                color = MaterialTheme.colorScheme.secondary,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }

            // Safety Guarantee Banner
            item { SafetyGuaranteeBanner() }

            // Permission Setup Checklist
            item {
                SectionCard(
                    title = "مجوزها و آماده‌سازی",
                    subtitle = "فقط برای عملکرد روی تلگرام استفاده می‌شوند",
                    icon = Icons.Rounded.Layers
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        PermissionStepCard(
                            title = "سرویس دسترسی‌پذیری (Accessibility)",
                            description = if (isAccessibilityConnected) {
                                "متصل و آماده خواندن پیام‌های تلگرام"
                            } else {
                                "برای خواندن پیام‌های قابل‌مشاهده و درج پیش‌نویس در کادر تایپ"
                            },
                            isGranted = permissions.accessibilityEnabled,
                            icon = Icons.Rounded.AccessibilityNew,
                            testTag = "permission_accessibility_card",
                            onClick = { SystemPermissionsHelper.openAccessibilitySettings(context) }
                        )

                        PermissionStepCard(
                            title = "دکمه شناور روی سایر برنامه‌ها",
                            description = "نمایش دکمه و پنل دستیار هنگام استفاده از تلگرام",
                            isGranted = permissions.overlayGranted,
                            icon = Icons.Rounded.Layers,
                            testTag = "permission_overlay_card",
                            onClick = { SystemPermissionsHelper.openOverlaySettings(context) }
                        )

                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            PermissionStepCard(
                                title = "اعلان سرویس پس‌زمینه",
                                description = "برای پایداری دکمه شناور در اندروید ۱۳ به بالا",
                                isGranted = permissions.notificationGranted,
                                icon = Icons.Rounded.NotificationsActive,
                                testTag = "permission_notifications_card",
                                onClick = {
                                    notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                }
                            )
                        }

                        PermissionStepCard(
                            title = "اتصال API هوش مصنوعی",
                            description = if (config.isReadyForRequests) {
                                "مدل فعال: ${config.model}"
                            } else {
                                "کلید API یا سرور محلی را در تنظیمات وارد کنید"
                            },
                            isGranted = config.isReadyForRequests,
                            icon = Icons.Rounded.Settings,
                            testTag = "permission_api_card",
                            onClick = onOpenSettings
                        )
                    }
                }
            }

            // Test Sandbox CTA
            item {
                OutlinedButton(
                    onClick = onOpenSandbox,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .testTag("open_sandbox_button"),
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f))
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Science,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "تست سریع شخصیت و تولید پاسخ (Sandbox)",
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }

            // Live context preview
            item {
                AnimatedVisibility(visible = activeSnapshot != null) {
                    activeSnapshot?.let { snapshot ->
                        SectionCard(
                            title = "آخرین مکالمه شناسایی‌شده",
                            subtitle = "${snapshot.contactName} • ${snapshot.messages.size} پیام در حافظه",
                            icon = Icons.Rounded.ChatBubbleOutline
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                snapshot.messages.takeLast(4).forEach { msg ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = if (msg.isOutgoing) Arrangement.Start else Arrangement.End
                                    ) {
                                        Surface(
                                            shape = RoundedCornerShape(14.dp),
                                            color = if (msg.isOutgoing) {
                                                MaterialTheme.colorScheme.primaryContainer
                                            } else {
                                                MaterialTheme.colorScheme.surfaceContainerHigh
                                            }
                                        ) {
                                            Text(
                                                text = msg.text,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = if (msg.isOutgoing) {
                                                    MaterialTheme.colorScheme.onPrimaryContainer
                                                } else {
                                                    MaterialTheme.colorScheme.onSurface
                                                },
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier
                                                    .widthIn(max = 260.dp)
                                                    .padding(horizontal = 12.dp, vertical = 8.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Recent Draft History
            if (recentDrafts.isNotEmpty()) {
                item {
                    SectionCard(
                        title = "پیش‌نویس‌های اخیر",
                        subtitle = "ذخیره‌شده فقط روی دستگاه شما",
                        icon = Icons.Rounded.AutoAwesome
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            recentDrafts.take(4).forEach { entry ->
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(12.dp)
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Text(
                                                text = entry.contactName,
                                                style = MaterialTheme.typography.labelMedium,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                            if (entry.refineInstruction.isNotBlank()) {
                                                Surface(
                                                    shape = CircleShape,
                                                    color = MaterialTheme.colorScheme.secondaryContainer
                                                ) {
                                                    Text(
                                                        text = "اصلاح‌شده",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                                    )
                                                }
                                            }
                                        }
                                        Spacer(modifier = Modifier.height(4.dp))
                                        Text(
                                            text = entry.generatedDraft,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            item { Spacer(modifier = Modifier.height(12.dp)) }
        }
    }
}
