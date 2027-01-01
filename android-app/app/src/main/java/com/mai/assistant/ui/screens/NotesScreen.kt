package com.mai.assistant.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mai.assistant.data.NoteItem
import com.mai.assistant.ui.components.MaiCard
import com.mai.assistant.ui.components.SectionLabel
import com.mai.assistant.ui.theme.MaiColors

@Composable
fun NotesScreen(
    notes: List<NoteItem>,
    onSearch: (String) -> Unit,
    onSave: (id: String?, title: String, content: String, category: String, pinned: Boolean) -> Unit,
    onDelete: (String) -> Unit,
    onSyncPc: () -> Unit,
) {
    var search by remember { mutableStateOf("") }
    var editingId by remember { mutableStateOf<String?>(null) }
    var title by remember { mutableStateOf("") }
    var content by remember { mutableStateOf("") }
    var pinned by remember { mutableStateOf(false) }

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = MaiColors.Cyan,
        unfocusedBorderColor = MaiColors.Border,
        focusedTextColor = MaiColors.TextPrimary,
        unfocusedTextColor = MaiColors.TextPrimary,
        focusedLabelColor = MaiColors.Cyan,
        unfocusedLabelColor = MaiColors.TextMuted,
        cursorColor = MaiColors.Cyan,
    )

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaiColors.Background),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            MaiCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        if (editingId == null) "New SQLite Memory Note" else "Edit Note",
                        color = MaiColors.TextPrimary,
                        fontWeight = FontWeight.SemiBold,
                    )
                    OutlinedButton(onClick = onSyncPc) {
                        Text("Sync PC", color = MaiColors.Cyan, fontSize = 12.sp)
                    }
                }
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Title") },
                    singleLine = true,
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = content,
                    onValueChange = { content = it },
                    label = { Text("Private content (stored locally)") },
                    minLines = 2,
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = pinned, onCheckedChange = { pinned = it })
                        Text("Pin memory", color = MaiColors.TextMuted, fontSize = 12.5.sp)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (editingId != null) {
                            TextButton(onClick = {
                                editingId = null
                                title = ""
                                content = ""
                                pinned = false
                            }) {
                                Text("Cancel", color = MaiColors.TextMuted)
                            }
                        }
                        Button(
                            onClick = {
                                onSave(editingId, title, content, "note", pinned)
                                editingId = null
                                title = ""
                                content = ""
                                pinned = false
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = MaiColors.CyanDeep),
                        ) {
                            Text(if (editingId == null) "Save" else "Update", color = MaiColors.Bar)
                        }
                    }
                }
            }
        }

        item {
            OutlinedTextField(
                value = search,
                onValueChange = {
                    search = it
                    onSearch(it)
                },
                label = { Text("Search local notes…") },
                singleLine = true,
                colors = fieldColors,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        item { SectionLabel("Saved Memory (${notes.size})") }

        if (notes.isEmpty()) {
            item {
                MaiCard {
                    Text(
                        "No notes saved yet. Add reminders or personal preferences so MAi recalls them when Memory is ON.",
                        color = MaiColors.TextMuted,
                        fontSize = 13.sp,
                    )
                }
            }
        } else {
            items(notes, key = { it.id }) { note ->
                MaiCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = (if (note.pinned) "★ " else "") + (note.title.ifBlank { "Untitled" }),
                            color = MaiColors.TextPrimary,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp,
                        )
                        Row {
                            TextButton(onClick = {
                                editingId = note.id
                                title = note.title
                                content = note.content
                                pinned = note.pinned
                            }) {
                                Text("Edit", color = MaiColors.Cyan, fontSize = 12.sp)
                            }
                            TextButton(onClick = { onDelete(note.id) }) {
                                Text("Delete", color = MaiColors.Danger, fontSize = 12.sp)
                            }
                        }
                    }
                    if (note.content.isNotBlank()) {
                        Text(
                            text = note.content,
                            color = MaiColors.TextMuted,
                            fontSize = 13.sp,
                        )
                    }
                }
            }
        }
    }
}
