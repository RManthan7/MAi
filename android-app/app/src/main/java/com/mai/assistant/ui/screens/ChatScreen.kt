package com.mai.assistant.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mai.assistant.data.ChatEntry
import com.mai.assistant.data.OrbState
import com.mai.assistant.data.PcHealth
import com.mai.assistant.ui.components.MaiOrb
import com.mai.assistant.ui.components.bounceClick
import com.mai.assistant.ui.theme.MaiColors

private val QUICK_CHIPS = listOf(
    "Hii",
    "open YouTube and search Techno Gamers",
    "Torch on",
    "Battery status",
    "PC screenshot",
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ChatScreen(
    messages: List<ChatEntry>,
    orbState: OrbState,
    pcHealth: PcHealth,
    hasGgufModel: Boolean,
    onSend: (String) -> Unit,
    onOrbClick: () -> Unit,
    onClearChat: () -> Unit,
) {
    var input by remember { mutableStateOf("") }
    val listState = rememberLazyListState()

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.size - 1)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaiColors.Background)
            .imePadding(),
    ) {
        if (messages.isEmpty()) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 22.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                MaiOrb(
                    state = orbState,
                    size = 112.dp,
                    label = "TAP",
                    onClick = onOrbClick,
                )
                Spacer(Modifier.height(14.dp))
                Text(
                    text = if (orbState == OrbState.LISTENING) "Listening… speak now" else "Tap Orb to Speak",
                    color = MaiColors.TextPrimary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    softWrap = false,
                    maxLines = 1,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = when {
                        pcHealth.reachable && pcHealth.ollamaOnline ->
                            "PC Link active (${pcHealth.activeModel}). Ready for chat & tasks."
                        hasGgufModel ->
                            "External .gguf selected. Quick phone actions work 100% offline."
                        else ->
                            "Quick mobile actions work right away. Pick a .gguf model or link your PC in Brain."
                    },
                    color = MaiColors.TextMuted,
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(16.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    QUICK_CHIPS.forEach { chip ->
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(MaiColors.Card)
                                .border(1.dp, MaiColors.Border, CircleShape)
                                .bounceClick { onSend(chip) }
                                .padding(horizontal = 12.dp, vertical = 7.dp),
                        ) {
                            Text(
                                text = chip,
                                color = MaiColors.TextPrimary,
                                fontSize = 12.sp,
                                softWrap = false,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(messages, key = { it.id }) { entry ->
                    val isUser = entry.role == "user"
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = if (isUser) Alignment.End else Alignment.Start,
                    ) {
                        Box(
                            modifier = Modifier
                                .widthIn(max = 310.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (isUser) MaiColors.CyanSoft else MaiColors.Card)
                                .border(
                                    1.dp,
                                    if (isUser) MaiColors.Cyan.copy(alpha = 0.35f) else MaiColors.Border,
                                    RoundedCornerShape(14.dp),
                                )
                                .padding(horizontal = 13.dp, vertical = 10.dp),
                        ) {
                            Text(
                                text = entry.content,
                                color = MaiColors.TextPrimary,
                                fontSize = 14.sp,
                                lineHeight = 20.sp,
                            )
                        }
                        Text(
                            text = if (isUser) "You" else "MAi • ${entry.source}",
                            color = MaiColors.TextMuted,
                            fontSize = 10.sp,
                            softWrap = false,
                            maxLines = 1,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                        )
                    }
                }
            }
        }

        // Sticky bottom composer bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaiColors.Bar)
                .border(1.dp, MaiColors.Border)
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MaiOrb(
                state = orbState,
                size = 40.dp,
                label = "MIC",
                onClick = onOrbClick,
            )
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaiColors.Card)
                    .border(1.dp, MaiColors.Border, RoundedCornerShape(12.dp))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                if (input.isEmpty()) {
                    Text(
                        text = "Ask MAi or give a command…",
                        color = MaiColors.TextMuted,
                        fontSize = 13.5.sp,
                        softWrap = false,
                        maxLines = 1,
                    )
                }
                BasicTextField(
                    value = input,
                    onValueChange = { input = it },
                    textStyle = TextStyle(color = MaiColors.TextPrimary, fontSize = 14.sp),
                    cursorBrush = SolidColor(MaiColors.Cyan),
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (messages.isNotEmpty() && input.isEmpty()) {
                IconButton(onClick = onClearChat, modifier = Modifier.size(38.dp)) {
                    Icon(Icons.Default.Delete, contentDescription = "Clear chat", tint = MaiColors.TextMuted)
                }
            } else {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(if (input.isNotBlank()) MaiColors.CyanDeep else MaiColors.Card)
                        .bounceClick(enabled = input.isNotBlank()) {
                            onSend(input)
                            input = ""
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Send,
                        contentDescription = "Send",
                        tint = if (input.isNotBlank()) MaiColors.Bar else MaiColors.TextMuted,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}
