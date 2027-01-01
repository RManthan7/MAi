package com.mai.assistant.ui.screens

import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Close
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mai.assistant.data.ChatEntry
import com.mai.assistant.data.OrbState
import com.mai.assistant.data.PcHealth
import com.mai.assistant.ui.components.MaiOrb
import com.mai.assistant.ui.components.bounceClick
import com.mai.assistant.ui.theme.MaiColors
import java.io.File

private val QUICK_CHIPS = listOf(
    "Hii",
    "Today's weather in Mumbai",
    "open YouTube and search Techno Gamers",
    "Find file apk",
    "PC screenshot",
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ChatScreen(
    messages: List<ChatEntry>,
    orbState: OrbState,
    pcHealth: PcHealth,
    hasGgufModel: Boolean,
    isNativeLlamaReady: Boolean,
    isGenerating: Boolean,
    streamingText: String,
    ttsEnabled: Boolean,
    webSearchEnabled: Boolean,
    generatedImagePath: String? = null,
    onOpenImage: (String) -> Unit = {},
    onShareImage: (String) -> Unit = {},
    onToggleSpkMute: () -> Unit,
    onToggleWebSearch: () -> Unit,
    onStopGenerating: () -> Unit,
    onSend: (String) -> Unit,
    onOrbClick: () -> Unit,
    onClearChat: () -> Unit,
) {
    val context = LocalContext.current
    var input by remember { mutableStateOf("") }
    val listState = rememberLazyListState()

    LaunchedEffect(messages.size, streamingText.length) {
        val total = messages.size + (if (isGenerating) 1 else 0)
        if (total > 0) listState.animateScrollToItem(total - 1)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaiColors.Background)
            .imePadding(),
    ) {
        if (messages.isEmpty() && !isGenerating) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 22.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                MaiOrb(state = orbState, size = 112.dp, label = "TAP", onClick = onOrbClick)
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
                            "PC Link active (${pcHealth.activeModel}). Web Search is ${if (webSearchEnabled) "ON" else "OFF"}."
                        hasGgufModel && isNativeLlamaReady ->
                            "On-device llama.cpp READY (arm64-v8a). 100% offline chat enabled."
                        hasGgufModel ->
                            "External .gguf ready. Live Web Search is ${if (webSearchEnabled) "ON" else "OFF"}."
                        else ->
                            "Quick actions, greetings & zero-API-key web lookups work right away."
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
            val latestImageMsgId = remember(messages, generatedImagePath) {
                if (generatedImagePath.isNullOrBlank()) null
                else messages.lastOrNull { it.source == "image-studio" && it.content.startsWith("Image generated") }?.id
            }
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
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
                                .widthIn(max = 320.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (isUser) MaiColors.CyanSoft else MaiColors.Card)
                                .border(
                                    1.dp,
                                    if (isUser) MaiColors.Cyan.copy(alpha = 0.35f) else MaiColors.Border,
                                    RoundedCornerShape(14.dp),
                                )
                                .padding(horizontal = 13.dp, vertical = 10.dp),
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    text = entry.content,
                                    color = MaiColors.TextPrimary,
                                    fontSize = 14.sp,
                                    lineHeight = 20.sp,
                                )
                                if (entry.id == latestImageMsgId && !generatedImagePath.isNullOrBlank()) {
                                    val bmp = remember(generatedImagePath) {
                                        runCatching {
                                            val f = File(generatedImagePath)
                                            if (f.exists()) BitmapFactory.decodeFile(f.absolutePath) else null
                                        }.getOrNull()
                                    }
                                    if (bmp != null) {
                                        Image(
                                            bitmap = bmp.asImageBitmap(),
                                            contentDescription = "Generated image",
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(220.dp)
                                                .clip(RoundedCornerShape(10.dp))
                                                .border(1.dp, MaiColors.Border, RoundedCornerShape(10.dp)),
                                        )
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Box(
                                                modifier = Modifier
                                                    .clip(CircleShape)
                                                    .background(MaiColors.CyanSoft)
                                                    .border(1.dp, MaiColors.Cyan.copy(alpha = 0.4f), CircleShape)
                                                    .bounceClick { onOpenImage(generatedImagePath) }
                                                    .padding(horizontal = 12.dp, vertical = 5.dp),
                                            ) {
                                                Text("Open", color = MaiColors.Cyan, fontSize = 11.sp, maxLines = 1, softWrap = false)
                                            }
                                            Box(
                                                modifier = Modifier
                                                    .clip(CircleShape)
                                                    .background(MaiColors.Bar)
                                                    .border(1.dp, MaiColors.Border, CircleShape)
                                                    .bounceClick { onShareImage(generatedImagePath) }
                                                    .padding(horizontal = 12.dp, vertical = 5.dp),
                                            ) {
                                                Text("Share", color = MaiColors.TextPrimary, fontSize = 11.sp, maxLines = 1, softWrap = false)
                                            }
                                        }
                                    }
                                }
                                if (entry.sources.isNotEmpty()) {
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        entry.sources.forEach { src ->
                                            Box(
                                                modifier = Modifier
                                                    .clip(CircleShape)
                                                    .background(MaiColors.CyanSoft)
                                                    .border(1.dp, MaiColors.Cyan.copy(alpha = 0.35f), CircleShape)
                                                    .bounceClick {
                                                        runCatching {
                                                            context.startActivity(
                                                                Intent(Intent.ACTION_VIEW, Uri.parse(src.url)).apply {
                                                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                                                }
                                                            )
                                                        }
                                                    }
                                                    .padding(horizontal = 10.dp, vertical = 4.dp),
                                            ) {
                                                Text(
                                                    text = "↗ ${src.title}",
                                                    color = MaiColors.Cyan,
                                                    fontSize = 11.sp,
                                                    maxLines = 1,
                                                    softWrap = false,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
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

                // Live streaming token bubble + inline Stop indicator
                if (isGenerating) {
                    item(key = "streaming-bubble") {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.Start,
                        ) {
                            Box(
                                modifier = Modifier
                                    .widthIn(max = 320.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(MaiColors.Card)
                                    .border(1.dp, MaiColors.Cyan.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                                    .padding(horizontal = 13.dp, vertical = 10.dp),
                            ) {
                                Text(
                                    text = streamingText.ifEmpty { "Thinking locally…" },
                                    color = if (streamingText.isEmpty()) MaiColors.TextMuted else MaiColors.TextPrimary,
                                    fontSize = 14.sp,
                                    lineHeight = 20.sp,
                                )
                            }
                            Text(
                                text = "MAi • streaming",
                                color = MaiColors.Cyan,
                                fontSize = 10.sp,
                                softWrap = false,
                                maxLines = 1,
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                            )
                        }
                    }
                }
            }
        }

        // Sticky bottom composer bar: 1-tap SPK Mute/Unmute + Input + Globe Toggle + Stop/Send
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaiColors.Bar)
                .border(1.dp, MaiColors.Border)
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            // 1-Tap SPK Mute / Unmute Toggle (cyan when ON, slashed muted gray when OFF)
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(if (ttsEnabled) MaiColors.CyanSoft else MaiColors.Card)
                    .border(1.dp, if (ttsEnabled) MaiColors.Cyan else MaiColors.Border, CircleShape)
                    .bounceClick(onClick = onToggleSpkMute),
                contentAlignment = Alignment.Center,
            ) {
                val tint = if (ttsEnabled) MaiColors.Cyan else MaiColors.TextMuted
                Canvas(modifier = Modifier.size(18.dp)) {
                    val w = size.width
                    val h = size.height
                    val speaker = Path().apply {
                        moveTo(w * 0.14f, h * 0.36f)
                        lineTo(w * 0.34f, h * 0.36f)
                        lineTo(w * 0.56f, h * 0.18f)
                        lineTo(w * 0.56f, h * 0.82f)
                        lineTo(w * 0.34f, h * 0.64f)
                        lineTo(w * 0.14f, h * 0.64f)
                        close()
                    }
                    drawPath(speaker, color = tint)
                    if (ttsEnabled) {
                        drawArc(
                            color = tint,
                            startAngle = -50f,
                            sweepAngle = 100f,
                            useCenter = false,
                            topLeft = Offset(w * 0.52f, h * 0.28f),
                            size = Size(w * 0.26f, h * 0.44f),
                            style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round),
                        )
                        drawArc(
                            color = tint,
                            startAngle = -50f,
                            sweepAngle = 100f,
                            useCenter = false,
                            topLeft = Offset(w * 0.54f, h * 0.14f),
                            size = Size(w * 0.40f, h * 0.72f),
                            style = Stroke(width = 1.4.dp.toPx(), cap = StrokeCap.Round),
                        )
                    } else {
                        // Slashed mute line
                        drawLine(
                            color = MaiColors.Danger,
                            start = Offset(w * 0.12f, h * 0.12f),
                            end = Offset(w * 0.88f, h * 0.88f),
                            strokeWidth = 1.8.dp.toPx(),
                            cap = StrokeCap.Round,
                        )
                    }
                }
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaiColors.Card)
                    .border(1.dp, MaiColors.Border, RoundedCornerShape(12.dp))
                    .padding(horizontal = 11.dp, vertical = 10.dp),
            ) {
                if (input.isEmpty()) {
                    Text(
                        text = if (webSearchEnabled) "Ask online or run command…" else "Ask offline or run command…",
                        color = MaiColors.TextMuted,
                        fontSize = 13.sp,
                        softWrap = false,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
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

            // Quick Globe Toggle (Web Search ON/OFF)
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(if (webSearchEnabled) MaiColors.CyanSoft else MaiColors.Card)
                    .border(1.dp, if (webSearchEnabled) MaiColors.Cyan else MaiColors.Border, CircleShape)
                    .bounceClick(onClick = onToggleWebSearch),
                contentAlignment = Alignment.Center,
            ) {
                val tint = if (webSearchEnabled) MaiColors.Cyan else MaiColors.TextMuted
                Canvas(modifier = Modifier.size(18.dp)) {
                    val r = size.minDimension / 2f - 1.dp.toPx()
                    val stroke = Stroke(width = 1.4.dp.toPx())
                    drawCircle(color = tint, radius = r, style = stroke)
                    drawLine(
                        color = tint,
                        start = Offset(center.x - r, center.y),
                        end = Offset(center.x + r, center.y),
                        strokeWidth = 1.2.dp.toPx(),
                    )
                    drawOval(
                        color = tint,
                        topLeft = Offset(center.x - r * 0.48f, center.y - r),
                        size = Size(r * 0.96f, r * 2f),
                        style = stroke,
                    )
                }
            }

            // Stop Generating button when streaming, Clear when idle+empty, Send otherwise
            if (isGenerating) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(MaiColors.Danger.copy(alpha = 0.2f))
                        .border(1.dp, MaiColors.Danger, CircleShape)
                        .bounceClick(onClick = onStopGenerating),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Stop generating",
                        tint = MaiColors.Danger,
                        modifier = Modifier.size(18.dp),
                    )
                }
            } else if (messages.isNotEmpty() && input.isEmpty()) {
                IconButton(onClick = onClearChat, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Default.Delete, contentDescription = "Clear chat", tint = MaiColors.TextMuted)
                }
            } else {
                Box(
                    modifier = Modifier
                        .size(38.dp)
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
