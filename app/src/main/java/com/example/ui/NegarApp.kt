package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.ui.screens.ContactHistoryScreen
import com.example.ui.screens.ContactsScreen
import com.example.ui.screens.DashboardScreen
import com.example.ui.screens.PersonaScreen
import com.example.ui.screens.SandboxDialog
import com.example.ui.screens.SettingsScreen
import kotlinx.coroutines.launch

private enum class NegarTab(
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
) {
    HOME(R.string.nav_home, Icons.Rounded.Home, Icons.Outlined.Home, "nav_home"),
    PERSONA(R.string.nav_persona, Icons.Rounded.AutoAwesome, Icons.Outlined.AutoAwesome, "nav_persona"),
    CONTACTS(R.string.nav_contacts, Icons.Rounded.Groups, Icons.Outlined.Groups, "nav_contacts"),
    SETTINGS(R.string.nav_settings, Icons.Rounded.Settings, Icons.Outlined.Settings, "nav_settings")
}

@Composable
fun NegarApp(viewModel: MainViewModel) {
    var currentTab by rememberSaveable { mutableStateOf(NegarTab.HOME) }
    var showSandbox by remember { mutableStateOf(false) }
    var selectedHistoryContactKey by rememberSaveable { mutableStateOf<String?>(null) }

    val config by viewModel.config.collectAsStateWithLifecycle()
    val persona by viewModel.persona.collectAsStateWithLifecycle()
    val contacts by viewModel.contacts.collectAsStateWithLifecycle()
    val messageCountsByContact by viewModel.messageCountsByContact.collectAsStateWithLifecycle()
    val recentDrafts by viewModel.recentDrafts.collectAsStateWithLifecycle()
    val permissions by viewModel.permissions.collectAsStateWithLifecycle()
    val isAssistantActive by viewModel.isAssistantActive.collectAsStateWithLifecycle()
    val isOverlayRunning by viewModel.isOverlayRunning.collectAsStateWithLifecycle()
    val isAccessibilityConnected by viewModel.isAccessibilityConnected.collectAsStateWithLifecycle()
    val activeSnapshot by viewModel.activeSnapshot.collectAsStateWithLifecycle()
    val eventsCount by viewModel.eventsCount.collectAsStateWithLifecycle()
    val isTestingConnection by viewModel.isTestingConnection.collectAsStateWithLifecycle()
    val connectionTestResult by viewModel.connectionTestResult.collectAsStateWithLifecycle()
    val snackbarMessage by viewModel.snackbarMessage.collectAsStateWithLifecycle()
    val sandboxState by viewModel.sandboxState.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshPermissions()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(snackbarMessage) {
        snackbarMessage?.let {
            snackbarHostState.showSnackbar(it)
            viewModel.consumeSnackbar()
        }
    }

    BackHandler(enabled = currentTab != NegarTab.HOME) {
        currentTab = NegarTab.HOME
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavRail = maxWidth >= 700.dp

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            bottomBar = {
                if (!useNavRail) {
                    MinimalBottomBar(
                        currentTab = currentTab,
                        onSelectTab = { currentTab = it }
                    )
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useNavRail) {
                    NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.windowInsetsPadding(WindowInsets.navigationBars)
                    ) {
                        NegarTab.entries.forEach { tab ->
                            val selected = currentTab == tab
                            NavigationRailItem(
                                selected = selected,
                                onClick = { currentTab = tab },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = stringResource(tab.labelRes)
                                    )
                                },
                                label = { Text(stringResource(tab.labelRes)) },
                                modifier = Modifier.testTag(tab.testTag)
                            )
                        }
                    }
                }

                Box(modifier = Modifier.weight(1f)) {
                    when (currentTab) {
                        NegarTab.HOME -> DashboardScreen(
                            config = config,
                            permissions = permissions,
                            isAssistantActive = isAssistantActive,
                            isOverlayRunning = isOverlayRunning,
                            isAccessibilityConnected = isAccessibilityConnected,
                            activeSnapshot = activeSnapshot,
                            eventsCount = eventsCount,
                            recentDrafts = recentDrafts,
                            telegramPackages = viewModel.messengerRegistry.allSupportedPackages(),
                            onToggleActive = viewModel::toggleAssistantActive,
                            onRefreshPermissions = viewModel::refreshPermissions,
                            onSyncAllSms = viewModel::syncAllSmsConversations,
                            onOpenSettings = { currentTab = NegarTab.SETTINGS },
                            onOpenSandbox = { showSandbox = true },
                            onShowMessage = { msg -> scope.launch { snackbarHostState.showSnackbar(msg) } }
                        )

                        NegarTab.PERSONA -> PersonaScreen(
                            persona = persona,
                            improvePrompt = config.improvePrompt,
                            onSave = { updatedPersona, updatedImprovePrompt ->
                                viewModel.savePersona(updatedPersona)
                                viewModel.updateConfig { it.copy(improvePrompt = updatedImprovePrompt.trim()) }
                            }
                        )

                        NegarTab.CONTACTS -> {
                            val selectedContact = selectedHistoryContactKey?.let { key ->
                                contacts.firstOrNull { it.contactKey == key }
                            }
                            if (selectedContact != null) {
                                ContactHistoryScreen(
                                    contact = selectedContact,
                                    appCounts = messageCountsByContact[selectedContact.contactKey].orEmpty(),
                                    observeMessages = viewModel::observeMessagesForContact,
                                    onClearAppHistory = viewModel::clearHistoryForContactAndApp,
                                    readSmsGranted = permissions.readSmsGranted,
                                    onSyncSmsForContact = viewModel::syncSmsForContact,
                                    onBack = { selectedHistoryContactKey = null }
                                )
                            } else {
                                ContactsScreen(
                                    contacts = contacts,
                                    messageCountsByContact = messageCountsByContact,
                                    onOpenHistory = { selectedHistoryContactKey = it.contactKey },
                                    onSaveContact = viewModel::saveContact,
                                    onToggleEnabled = viewModel::toggleContactEnabled,
                                    onDeleteContact = viewModel::deleteContact,
                                    onClearUnannotated = viewModel::clearUnannotatedContacts
                                )
                            }
                        }

                        NegarTab.SETTINGS -> SettingsScreen(
                            config = config,
                            isTestingConnection = isTestingConnection,
                            connectionTestResult = connectionTestResult,
                            onSaveApiSettings = viewModel::saveApiSettings,
                            onClearApiKey = viewModel::clearApiKey,
                            onTestConnection = viewModel::testConnection,
                            onUpdateConfig = viewModel::updateConfig,
                            onClearAllMemories = viewModel::clearAllMemories
                        )
                    }
                }
            }
        }
    }

    if (showSandbox) {
        SandboxDialog(
            state = sandboxState,
            onUpdateInput = viewModel::updateSandboxInput,
            onGenerate = viewModel::runSandboxGeneration,
            onReviewMyDraft = viewModel::runSandboxReview,
            onDismiss = { showSandbox = false },
            onCopied = { msg -> scope.launch { snackbarHostState.showSnackbar(msg) } }
        )
    }
}

@Composable
private fun MinimalBottomBar(
    currentTab: NegarTab,
    onSelectTab: (NegarTab) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .windowInsetsPadding(WindowInsets.navigationBars)
    ) {
        HorizontalDivider(
            thickness = 0.75.dp,
            color = MaterialTheme.colorScheme.outlineVariant
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(62.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            NegarTab.entries.forEach { tab ->
                val selected = currentTab == tab
                val contentColor = if (selected) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .height(54.dp)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = { onSelectTab(tab) }
                        )
                        .testTag(tab.testTag),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Icon(
                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                        contentDescription = stringResource(tab.labelRes),
                        tint = contentColor,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = stringResource(tab.labelRes),
                        style = MaterialTheme.typography.labelSmall,
                        color = contentColor
                    )
                    Spacer(modifier = Modifier.height(3.dp))
                    if (selected) {
                        Surface(
                            modifier = Modifier.size(3.5.dp),
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.secondary
                        ) {}
                    } else {
                        Spacer(modifier = Modifier.height(3.5.dp))
                    }
                }
            }
        }
    }
}
