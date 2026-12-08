package com.autobuscomplete.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.GroupAdd
import androidx.compose.material.icons.rounded.MeetingRoom
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.autobuscomplete.model.DiscoveredRoom
import com.autobuscomplete.ui.theme.*

@Composable
fun HomeScreen(
    playerName: String,
    onPlayerNameChanged: (String) -> Unit,
    localIp: String,
    discoveredRooms: List<DiscoveredRoom>,
    isMuted: Boolean,
    errorMessage: String?,
    onCreateRoom: (playerName: String, roomName: String) -> Unit,
    onJoinRoom: (playerName: String, hostIp: String, roomCode: String, port: Int) -> Unit,
    onRefreshDiscovery: () -> Unit,
    onToggleMute: () -> Unit,
    onDismissError: () -> Unit
) {
    var selectedTab by remember { mutableIntStateOf(0) } // 0 = Host, 1 = Join
    var roomName by remember { mutableStateOf("") }
    var manualIp by remember { mutableStateOf("") }
    var manualCode by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .imePadding()
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        // Header + Sound Toggle
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "أتوبيس كومبليت",
                    style = MaterialTheme.typography.displayLarge,
                    color = CafeAmber
                )
                Text(
                    text = "لعب جماعي محلي عبر الواي فاي أو نقطة الاتصال بدون إنترنت",
                    style = MaterialTheme.typography.bodyMedium,
                    color = CafeTextMuted
                )
            }

            IconButton(onClick = onToggleMute) {
                Icon(
                    imageVector = if (isMuted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                    contentDescription = if (isMuted) "تشغيل الصوت" else "كتم الصوت",
                    tint = if (isMuted) CafeCrimson else CafeTextPrimary
                )
            }
        }

        errorMessage?.let { msg ->
            Card(
                colors = CardDefaults.cardColors(containerColor = CafeCrimson.copy(alpha = 0.16f)),
                border = BorderStroke(1.dp, CafeCrimson.copy(alpha = 0.5f)),
                shape = RoundedCornerShape(14.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(msg, color = CafeTextPrimary, modifier = Modifier.weight(1f))
                    TextButton(onClick = onDismissError) { Text("حسناً", color = CafeAmber) }
                }
            }
        }

        // Player Nickname Card
        Card(
            colors = CardDefaults.cardColors(containerColor = CafeSurface),
            border = BorderStroke(1.dp, CafeBorder),
            shape = RoundedCornerShape(18.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("اسمك في اللعبة", style = MaterialTheme.typography.titleMedium, color = CafeTextPrimary)
                OutlinedTextField(
                    value = playerName,
                    onValueChange = onPlayerNameChanged,
                    placeholder = { Text("مثلاً: أحمد، سارة، كريم...") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp)
                )
            }
        }

        // Mode Switcher: Host vs Join
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Button(
                onClick = { selectedTab = 0 },
                modifier = Modifier
                    .weight(1f)
                    .height(52.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (selectedTab == 0) CafeAmber else CafeSurfaceElevated,
                    contentColor = if (selectedTab == 0) CafeCanvas else CafeTextPrimary
                )
            ) {
                Icon(Icons.Rounded.MeetingRoom, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("إنشاء غرفة")
            }

            Button(
                onClick = {
                    selectedTab = 1
                    onRefreshDiscovery()
                },
                modifier = Modifier
                    .weight(1f)
                    .height(52.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (selectedTab == 1) CafeTeal else CafeSurfaceElevated,
                    contentColor = if (selectedTab == 1) CafeCanvas else CafeTextPrimary
                )
            ) {
                Icon(Icons.Rounded.GroupAdd, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("انضمام لغرفة")
            }
        }

        if (selectedTab == 0) {
            // Host Room Creation
            Card(
                colors = CardDefaults.cardColors(containerColor = CafeSurface),
                border = BorderStroke(1.dp, CafeBorder),
                shape = RoundedCornerShape(18.dp)
            ) {
                Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text("إعداد غرفة المضيف", style = MaterialTheme.typography.titleLarge)
                    Text(
                        text = "عنوان جهازك على الشبكة المحلية: $localIp",
                        style = MaterialTheme.typography.bodyMedium,
                        color = CafeTeal
                    )
                    OutlinedTextField(
                        value = roomName,
                        onValueChange = { roomName = it },
                        label = { Text("اسم الغرفة (اختياري)") },
                        placeholder = { Text("مثلاً: طاولة القهوة") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp)
                    )
                    Button(
                        onClick = { onCreateRoom(playerName, roomName) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(54.dp),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Text("إنشاء غرفة الآن", style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
        } else {
            // Client Auto-Discovery + Manual IP & Room Code Fallback
            Card(
                colors = CardDefaults.cardColors(containerColor = CafeSurface),
                border = BorderStroke(1.dp, CafeBorder),
                shape = RoundedCornerShape(18.dp)
            ) {
                Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Rounded.Wifi, contentDescription = null, tint = CafeTeal)
                            Text("الغرف القريبة", style = MaterialTheme.typography.titleLarge)
                        }
                        IconButton(onClick = onRefreshDiscovery) {
                            Icon(Icons.Rounded.Refresh, contentDescription = "تحديث الغرف", tint = CafeTeal)
                        }
                    }

                    if (discoveredRooms.isEmpty()) {
                        Text(
                            text = "جاري البحث تلقائياً عبر الواي فاي أو نقطة الاتصال عن غرف مفتوحة...",
                            style = MaterialTheme.typography.bodyMedium,
                            color = CafeTextMuted
                        )
                    } else {
                        discoveredRooms.forEach { room ->
                            Surface(
                                color = CafeSurfaceElevated,
                                shape = RoundedCornerShape(14.dp),
                                border = BorderStroke(1.dp, CafeBorder)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(room.roomName, fontWeight = FontWeight.Bold, color = CafeTextPrimary)
                                        Text(
                                            "المضيف: ${room.hostName} · ${room.playerCount} لاعب · كود ${room.roomCode}",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = CafeTextMuted
                                        )
                                    }
                                    Button(
                                        onClick = { onJoinRoom(playerName, room.hostIp, room.roomCode, room.port) },
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = CafeTeal,
                                            contentColor = CafeCanvas
                                        ),
                                        shape = RoundedCornerShape(12.dp)
                                    ) {
                                        Text("دخول")
                                    }
                                }
                            }
                        }
                    }

                    HorizontalDivider(color = CafeBorder, modifier = Modifier.padding(vertical = 4.dp))
                    Text("أو انضم يدوياً عبر عنوان IP وكود الغرفة", style = MaterialTheme.typography.titleMedium)

                    OutlinedTextField(
                        value = manualIp,
                        onValueChange = { manualIp = it },
                        label = { Text("عنوان IP للمضيف") },
                        placeholder = { Text("192.168.43.1") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp)
                    )
                    OutlinedTextField(
                        value = manualCode,
                        onValueChange = { manualCode = it },
                        label = { Text("كود الغرفة (اختياري)") },
                        placeholder = { Text("4 أرقام") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp)
                    )
                    Button(
                        onClick = { onJoinRoom(playerName, manualIp, manualCode, 45678) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = CafeTeal,
                            contentColor = CafeCanvas
                        ),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Text("انضمام يدوي", style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
        }
    }
}
