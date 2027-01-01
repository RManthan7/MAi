package com.mai.assistant.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mai.assistant.data.AppTab
import com.mai.assistant.ui.components.TopBarPill
import com.mai.assistant.ui.screens.ActionsScreen
import com.mai.assistant.ui.screens.BrainScreen
import com.mai.assistant.ui.screens.ChatScreen
import com.mai.assistant.ui.screens.NotesScreen
import com.mai.assistant.ui.theme.MaiColors
import com.mai.assistant.viewmodel.MaiViewModel

@Composable
fun MAiScaffold(vm: MaiViewModel) {
    val activeTab by vm.activeTab.collectAsState()
    val settings by vm.settings.collectAsState()
    val messages by vm.messages.collectAsState()
    val notes by vm.notes.collectAsState()
    val pcHealth by vm.pcHealth.collectAsState()
    val orbState by vm.orbState.collectAsState()
    val banner by vm.statusBanner.collectAsState()
    val torchOn by vm.torchOn.collectAsState()
    val sharedFiles by vm.sharedFiles.collectAsState()
    val transferProgress by vm.transferProgress.collectAsState()
    val imageStatus by vm.imageStatus.collectAsState()
    val downloadState by vm.downloadState.collectAsState()

    // Proper BackHandler: sub-screens return to MAi tab before exiting
    BackHandler(enabled = activeTab != AppTab.CHAT) {
        vm.selectTab(AppTab.CHAT)
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaiColors.Background,
        topBar = {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaiColors.Bar)
                    .statusBarsPadding()
                    .border(1.dp, MaiColors.Border)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "MAi",
                    color = MaiColors.TextPrimary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    softWrap = false,
                    maxLines = 1,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TopBarPill(
                        label = if (pcHealth.reachable && pcHealth.ollamaOnline) "PC Linked"
                        else if (settings.ggufUri.isNotBlank()) "GGUF Ready"
                        else "Offline",
                        dotColor = if (pcHealth.reachable && pcHealth.ollamaOnline) MaiColors.Success
                        else if (settings.ggufUri.isNotBlank()) MaiColors.Cyan
                        else MaiColors.Warning,
                        accent = pcHealth.reachable && pcHealth.ollamaOnline,
                    )
                    TopBarPill(
                        label = settings.language.label,
                        dotColor = MaiColors.Cyan,
                    )
                }
            }
        },
        bottomBar = {
            NavigationBar(
                containerColor = MaiColors.Bar,
                tonalElevation = 0.dp,
                modifier = Modifier
                    .border(1.dp, MaiColors.Border)
                    .navigationBarsPadding(),
            ) {
                val navColors = NavigationBarItemDefaults.colors(
                    selectedIconColor = MaiColors.Cyan,
                    selectedTextColor = MaiColors.Cyan,
                    unselectedIconColor = MaiColors.TextMuted,
                    unselectedTextColor = MaiColors.TextMuted,
                    indicatorColor = MaiColors.CyanSoft,
                )
                AppTab.entries.forEach { tab ->
                    val icon = when (tab) {
                        AppTab.CHAT -> Icons.Default.Home
                        AppTab.ACTIONS -> Icons.Default.Build
                        AppTab.NOTES -> Icons.Default.Edit
                        AppTab.BRAIN -> Icons.Default.Settings
                    }
                    NavigationBarItem(
                        selected = activeTab == tab,
                        onClick = { vm.selectTab(tab) },
                        icon = { Icon(icon, contentDescription = tab.label) },
                        label = { Text(tab.label, softWrap = false, maxLines = 1, fontSize = 11.sp) },
                        colors = navColors,
                    )
                }
            }
        },
    ) { innerPadding ->
        Column(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            banner?.let { msg ->
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaiColors.CyanSoft)
                        .border(1.dp, MaiColors.Cyan.copy(alpha = 0.35f))
                        .clickable { vm.dismissBanner() }
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                ) {
                    Text(text = msg, color = MaiColors.TextPrimary, fontSize = 12.sp)
                }
            }

            when (activeTab) {
                AppTab.CHAT -> ChatScreen(
                    messages = messages,
                    orbState = orbState,
                    pcHealth = pcHealth,
                    hasGgufModel = settings.ggufUri.isNotBlank(),
                    webSearchEnabled = settings.webSearchEnabled,
                    onToggleWebSearch = vm::toggleWebSearch,
                    onSend = vm::sendMessage,
                    onOrbClick = vm::toggleVoicePushToTalk,
                    onClearChat = vm::clearChat,
                )
                AppTab.ACTIONS -> ActionsScreen(
                    torchOn = torchOn,
                    pcReachable = pcHealth.reachable,
                    sharedFiles = sharedFiles,
                    transferProgress = transferProgress,
                    imageStatus = imageStatus,
                    onMobileCommand = vm::runQuickAction,
                    onClipboardSummary = vm::summarizeClipboard,
                    onRemotePcAction = vm::runRemotePcAction,
                    onUploadAnyFile = vm::uploadFileToPc,
                    onRefreshShared = vm::refreshSharedFiles,
                    onDownloadShared = vm::downloadFileFromPc,
                    onCancelTransfer = vm::cancelTransfer,
                    onOpenDownloaded = vm::openDownloadedFile,
                    onShareDownloaded = vm::shareDownloadedFile,
                    onDetectImage = vm::detectImageEngine,
                    onGenerateImage = vm::generateLocalImage,
                )
                AppTab.NOTES -> NotesScreen(
                    notes = notes,
                    onSearch = vm::refreshNotes,
                    onSave = vm::saveNote,
                    onDelete = vm::deleteNote,
                    onSyncPc = vm::syncNotesWithPc,
                )
                AppTab.BRAIN -> BrainScreen(
                    settings = settings,
                    pcHealth = pcHealth,
                    isNativeGgufReady = vm.isNativeGgufReady,
                    downloadState = downloadState,
                    onSave = vm::updateSettings,
                    onPickGguf = vm::selectGgufModel,
                    onClearGguf = vm::clearGgufModel,
                    onDownloadModel = vm::startRecommendedDownload,
                    onCancelDownload = vm::cancelModelDownload,
                    onTestPc = vm::refreshPcHealth,
                )
            }
        }
    }
}
