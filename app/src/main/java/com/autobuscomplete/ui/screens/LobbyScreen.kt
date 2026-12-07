package com.autobuscomplete.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.autobuscomplete.model.RoomSettings
import com.autobuscomplete.model.RoomSnapshot
import com.autobuscomplete.ui.theme.*

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LobbyScreen(
    room: RoomSnapshot,
    myPlayerId: String,
    isHost: Boolean,
    onUpdateSettings: ((RoomSettings) -> RoomSettings) -> Unit,
    onStartGame: () -> Unit,
    onLeaveRoom: () -> Unit
) {
    val clipboard = LocalClipboardManager.current
    var newCategory by remember { mutableStateOf("") }
    var copiedNotice by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .imePadding()
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Room Header & IP/Code Info
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(room.roomName, style = MaterialTheme.typography.headlineMedium, color = CafeAmber)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "IP: ${room.hostIp} · كود: ${room.roomCode}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = CafeTeal
                    )
                    IconButton(
                        onClick = {
                            clipboard.setText(AnnotatedString("${room.hostIp} (${room.roomCode})"))
                            copiedNotice = true
                        },
                        modifier = Modifier.size(30.dp)
                    ) {
                        Icon(
                            Icons.Rounded.ContentCopy,
                            contentDescription = "نسخ عنوان الغرفة",
                            tint = CafeAmber,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
                if (copiedNotice) {
                    Text("تم نسخ IP وكود الغرفة", style = MaterialTheme.typography.bodyMedium, color = CafeAmber)
                }
            }
            OutlinedButton(onClick = onLeaveRoom, shape = RoundedCornerShape(12.dp)) {
                Text("خروج")
            }
        }

        // Live Connected Players List
        Card(
            colors = CardDefaults.cardColors(containerColor = CafeSurface),
            border = BorderStroke(1.dp, CafeBorder),
            shape = RoundedCornerShape(18.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "اللاعبون المتصلون (${room.players.count { it.connected }})",
                    style = MaterialTheme.typography.titleLarge
                )
                room.players.forEach { player ->
                    Surface(
                        color = CafeSurfaceElevated,
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = if (player.id == myPlayerId) "${player.name} (أنت)" else player.name,
                                fontWeight = FontWeight.Bold,
                                color = CafeTextPrimary
                            )
                            Text(
                                text = if (player.isHost) "المضيف" else "لاعب",
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (player.isHost) CafeAmber else CafeTeal
                            )
                        }
                    }
                }
            }
        }

        // Game Settings & Editable Categories
        Card(
            colors = CardDefaults.cardColors(containerColor = CafeSurface),
            border = BorderStroke(1.dp, CafeBorder),
            shape = RoundedCornerShape(18.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text("إعدادات الجولة والتصنيفات", style = MaterialTheme.typography.titleLarge)

                // Number of rounds
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("عدد الجولات: ${room.settings.totalRounds}", style = MaterialTheme.typography.bodyLarge)
                    if (isHost) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = {
                                    onUpdateSettings { it.copy(totalRounds = (it.totalRounds - 1).coerceAtLeast(1)) }
                                }
                            ) { Text("-") }
                            OutlinedButton(
                                onClick = {
                                    onUpdateSettings { it.copy(totalRounds = (it.totalRounds + 1).coerceAtMost(20)) }
                                }
                            ) { Text("+") }
                        }
                    }
                }

                // Optional round timer
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val timerLabel = if (room.settings.roundTimerSeconds == 0) {
                        "بدون مؤقت"
                    } else {
                        "${room.settings.roundTimerSeconds} ثانية"
                    }
                    Text("مؤقت الجولة: $timerLabel", style = MaterialTheme.typography.bodyLarge)
                    if (isHost) {
                        val presets = listOf(0, 45, 60, 90, 120)
                        TextButton(onClick = {
                            val nextIdx = (presets.indexOf(room.settings.roundTimerSeconds) + 1) % presets.size
                            onUpdateSettings { it.copy(roundTimerSeconds = presets[nextIdx]) }
                        }) {
                            Text("تغيير", color = CafeAmber)
                        }
                    }
                }

                // STOP after 10 seconds option
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "السماح بزر ستوب بعد 10 ثوانٍ",
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.weight(1f)
                    )
                    Switch(
                        checked = room.settings.allowStopAfterTenSeconds,
                        enabled = isHost,
                        onCheckedChange = { enabled ->
                            onUpdateSettings { it.copy(allowStopAfterTenSeconds = enabled) }
                        }
                    )
                }

                HorizontalDivider(color = CafeBorder)

                // Active categories
                Text("التصنيفات (${room.settings.categories.size})", style = MaterialTheme.typography.titleMedium)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    room.settings.categories.forEach { category ->
                        InputChip(
                            selected = true,
                            onClick = {
                                if (isHost && room.settings.categories.size > 2) {
                                    onUpdateSettings { it.copy(categories = it.categories - category) }
                                }
                            },
                            label = { Text(category) },
                            trailingIcon = if (isHost && room.settings.categories.size > 2) {
                                {
                                    Icon(
                                        Icons.Rounded.Close,
                                        contentDescription = "حذف $category",
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            } else null
                        )
                    }
                }

                if (isHost) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = newCategory,
                            onValueChange = { newCategory = it },
                            placeholder = { Text("إضافة تصنيف (أكل، مهنة...)") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp)
                        )
                        FilledIconButton(
                            onClick = {
                                val clean = newCategory.trim()
                                if (clean.isNotEmpty() && clean !in room.settings.categories) {
                                    onUpdateSettings { it.copy(categories = it.categories + clean) }
                                    newCategory = ""
                                }
                            },
                            modifier = Modifier.size(52.dp)
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = "إضافة تصنيف")
                        }
                    }

                    val suggestions = RoomSettings.SUGGESTED_CATEGORIES.filterNot {
                        it in room.settings.categories
                    }
                    if (suggestions.isNotEmpty()) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            suggestions.forEach { suggestion ->
                                SuggestionChip(
                                    onClick = {
                                        onUpdateSettings { it.copy(categories = it.categories + suggestion) }
                                    },
                                    label = { Text("+ $suggestion") }
                                )
                            }
                        }
                    }
                }
            }
        }

        if (isHost) {
            Button(
                onClick = onStartGame,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp),
                shape = RoundedCornerShape(16.dp)
            ) {
                Icon(Icons.Rounded.PlayArrow, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("ابدأ اللعبة", style = MaterialTheme.typography.titleMedium)
            }
        } else {
            Card(
                colors = CardDefaults.cardColors(containerColor = CafeSurfaceElevated),
                shape = RoundedCornerShape(16.dp)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "في انتظار المضيف لبدء اللعبة...",
                        color = CafeAmber,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}
