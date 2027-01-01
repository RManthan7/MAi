package com.mai.assistant.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mai.assistant.data.AppTab
import com.mai.assistant.data.ConversationItem
import com.mai.assistant.ui.components.SectionLabel
import com.mai.assistant.ui.components.TopBarPill
import com.mai.assistant.ui.components.bounceClick
import com.mai.assistant.ui.screens.ActionsScreen
import com.mai.assistant.ui.screens.BrainScreen
import com.mai.assistant.ui.screens.ChatScreen
import com.mai.assistant.ui.screens.NotesScreen
import com.mai.assistant.ui.theme.MaiColors
import com.mai.assistant.viewmodel.MaiViewModel
import kotlinx.coroutines.launch
import java.util.Calendar

private fun dateBucket(ts: Long): String {
    val cal = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }
    val startToday = cal.timeInMillis
    val startYesterday = startToday - 86_400_000L
    val startWeek = startToday - 7L * 86_400_000L
    return when {
        ts >= startToday -> "Today"
        ts >= startYesterday -> "Yesterday"
        ts >= startWeek -> "Previous 7 Days"
        else -> "Older"
    }
}

@Composable
fun MAiScaffold(vm: MaiViewModel) {
    val activeTab by vm.activeTab.collectAsState()
    val settings by vm.settings.collectAsState()
    val conversations by vm.conversations.collectAsState()
    val activeConvId by vm.activeConversationId.collectAsState()
    val messages by vm.messages.collectAsState()
    val memoryStats by vm.memoryStats.collectAsState()
    val memoryHits by vm.memoryHits.collectAsState()
    val notes by vm.notes.collectAsState()
    val pcHealth by vm.pcHealth.collectAsState()
    val orbState by vm.orbState.collectAsState()
    val isGenerating by vm.isGenerating.collectAsState()
    val streamingText by vm.streamingText.collectAsState()
    val banner by vm.statusBanner.collectAsState()
    val torchOn by vm.torchOn.collectAsState()
    val sharedFiles by vm.sharedFiles.collectAsState()
    val transferProgress by vm.transferProgress.collectAsState()
    val imageStatus by vm.imageStatus.collectAsState()
    val generatedImagePath by vm.generatedImagePath.collectAsState()
    val downloadState by vm.downloadState.collectAsState()

    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    var searchQuery by remember { mutableStateOf("") }
    var renameTarget by remember { mutableStateOf<ConversationItem?>(null) }
    var renameText by remember { mutableStateOf("") }

    // Strict BackHandler priority: 1) Close history drawer, 2) Return to MAi tab, 3) Exit app
    BackHandler(enabled = drawerState.isOpen) {
        scope.launch { drawerState.close() }
    }
    BackHandler(enabled = !drawerState.isOpen && activeTab != AppTab.CHAT) {
        vm.selectTab(AppTab.CHAT)
    }

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = MaiColors.Cyan,
        unfocusedBorderColor = MaiColors.Border,
        focusedTextColor = MaiColors.TextPrimary,
        unfocusedTextColor = MaiColors.TextPrimary,
        focusedLabelColor = MaiColors.Cyan,
        unfocusedLabelColor = MaiColors.TextMuted,
        cursorColor = MaiColors.Cyan,
    )

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet(
                drawerContainerColor = MaiColors.Bar,
                drawerContentColor = MaiColors.TextPrimary,
                modifier = Modifier.width(300.dp),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxHeight()
                        .statusBarsPadding()
                        .navigationBarsPadding()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Chat History", color = MaiColors.TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        Button(
                            onClick = {
                                vm.startNewChat()
                                scope.launch { drawerState.close() }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = MaiColors.CyanDeep),
                        ) {
                            Icon(Icons.Default.Add, contentDescription = null, tint = MaiColors.Bar)
                            Spacer(Modifier.width(4.dp))
                            Text("New", color = MaiColors.Bar, softWrap = false, maxLines = 1)
                        }
                    }

                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = {
                            searchQuery = it
                            vm.refreshConversations(it)
                        },
                        label = { Text("Search all past chats…") },
                        singleLine = true,
                        colors = fieldColors,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    val grouped = remember(conversations) {
                        val map = linkedMapOf<String, MutableList<ConversationItem>>()
                        listOf("Pinned", "Today", "Yesterday", "Previous 7 Days", "Older").forEach {
                            map[it] = mutableListOf()
                        }
                        conversations.forEach { c ->
                            val key = if (c.pinned) "Pinned" else dateBucket(c.updatedAt)
                            map.getOrPut(key) { mutableListOf() }.add(c)
                        }
                        map.filterValues { it.isNotEmpty() }
                    }

                    LazyColumn(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (grouped.isEmpty()) {
                            item {
                                Text(
                                    "Every conversation is saved privately in local SQLite (${memoryStats.ftsEngine}).",
                                    color = MaiColors.TextMuted,
                                    fontSize = 12.sp,
                                )
                            }
                        } else {
                            grouped.forEach { (bucket, list) ->
                                item(key = "hdr-$bucket") { SectionLabel(bucket) }
                                items(list, key = { it.id }) { conv ->
                                    val selected = conv.id == activeConvId
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(if (selected) MaiColors.CyanSoft else MaiColors.Card)
                                            .border(
                                                1.dp,
                                                if (selected) MaiColors.Cyan.copy(alpha = 0.45f) else MaiColors.Border,
                                                RoundedCornerShape(10.dp),
                                            )
                                            .bounceClick {
                                                vm.openConversation(conv.id)
                                                scope.launch { drawerState.close() }
                                            }
                                            .padding(start = 11.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Column(Modifier.weight(1f)) {
                                            Text(
                                                text = (if (conv.pinned) "★ " else "") + conv.title,
                                                color = if (selected) MaiColors.Cyan else MaiColors.TextPrimary,
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.Medium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            if (conv.lastPreview.isNotBlank()) {
                                                Text(
                                                    text = conv.lastPreview,
                                                    color = MaiColors.TextMuted,
                                                    fontSize = 11.sp,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                        }
                                        IconButton(onClick = { vm.pinConversation(conv.id, !conv.pinned) }) {
                                            Text(if (conv.pinned) "★" else "☆", color = if (conv.pinned) MaiColors.Cyan else MaiColors.TextMuted, fontSize = 15.sp)
                                        }
                                        IconButton(onClick = {
                                            renameTarget = conv
                                            renameText = conv.title
                                        }) {
                                            Icon(Icons.Default.Edit, contentDescription = "Rename", tint = MaiColors.TextMuted)
                                        }
                                        IconButton(onClick = { vm.deleteConversation(conv.id) }) {
                                            Icon(Icons.Default.Delete, contentDescription = "Delete", tint = MaiColors.TextMuted)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    Text(
                        "${memoryStats.ftsEngine} • ${memoryStats.messageCount} msgs • ${memoryStats.noteCount} notes",
                        color = MaiColors.TextMuted,
                        fontSize = 11.sp,
                    )
                }
            }
        },
    ) {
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
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = {
                            vm.refreshConversations(searchQuery)
                            scope.launch { drawerState.open() }
                        }) {
                            Icon(Icons.Default.Menu, contentDescription = "Chat history", tint = MaiColors.TextPrimary)
                        }
                        Text(
                            text = "MAi",
                            color = MaiColors.TextPrimary,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            softWrap = false,
                            maxLines = 1,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(end = 6.dp)) {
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
                        isNativeLlamaReady = vm.isNativeGgufReady,
                        isGenerating = isGenerating,
                        streamingText = streamingText,
                        ttsEnabled = settings.voiceReplyEnabled,
                        webSearchEnabled = settings.webSearchEnabled,
                        generatedImagePath = generatedImagePath,
                        onOpenImage = vm::openDownloadedFile,
                        onShareImage = vm::shareDownloadedFile,
                        onToggleSpkMute = vm::toggleSpkMute,
                        onToggleWebSearch = vm::toggleWebSearch,
                        onStopGenerating = vm::stopGenerating,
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
                        generatedImagePath = generatedImagePath,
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
                        memoryStats = memoryStats,
                        memoryHits = memoryHits,
                        onSearchMemory = vm::refreshMemories,
                        onClearChatMemories = vm::clearAllChatMemories,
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

    renameTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            containerColor = MaiColors.Card,
            title = { Text("Rename Chat", color = MaiColors.TextPrimary) },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    singleLine = true,
                    colors = fieldColors,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    if (renameText.isNotBlank()) vm.renameConversation(target.id, renameText.trim())
                    renameTarget = null
                }) {
                    Text("Save", color = MaiColors.Cyan)
                }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) {
                    Text("Cancel", color = MaiColors.TextMuted)
                }
            },
        )
    }
}
