package com.autobuscomplete.ui.screens

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autobuscomplete.model.GamePhase
import com.autobuscomplete.model.RoomSnapshot
import com.autobuscomplete.ui.components.ArabicWheelCanvas
import com.autobuscomplete.ui.theme.*

@Composable
fun WheelAndCountdownScreen(
    room: RoomSnapshot,
    isHost: Boolean,
    onSpinWheel: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        if (room.phase == GamePhase.COUNTDOWN) {
            val scale by animateFloatAsState(
                targetValue = if (room.countdownSeconds > 0) 1.12f else 1f,
                label = "countdown_scale"
            )
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(20.dp)
            ) {
                Text(
                    text = "حرف الجولة ${room.currentRound}",
                    style = MaterialTheme.typography.titleLarge,
                    color = CafeTextMuted
                )
                Text(
                    text = room.currentLetter ?: "أ",
                    fontSize = 84.sp,
                    fontWeight = FontWeight.Black,
                    color = CafeAmber
                )
                Text(
                    text = room.countdownSeconds.toString(),
                    fontSize = 96.sp,
                    fontWeight = FontWeight.Black,
                    color = CafeTeal,
                    modifier = Modifier.scale(scale)
                )
                Text(
                    text = "استعد للكتابة...",
                    style = MaterialTheme.typography.titleMedium,
                    color = CafeTextPrimary
                )
            }
        } else {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(20.dp)
            ) {
                Text(
                    text = "الجولة ${room.currentRound} من ${room.settings.totalRounds}",
                    style = MaterialTheme.typography.headlineMedium,
                    color = CafeAmber
                )
                Text(
                    text = "الحروف المتبقية: ${28 - room.usedLetters.size} حرف",
                    style = MaterialTheme.typography.bodyMedium,
                    color = CafeTextMuted
                )

                ArabicWheelCanvas(
                    usedLetters = room.usedLetters,
                    currentLetter = room.currentLetter,
                    targetIndex = room.wheelTargetIndex,
                    spinToken = room.wheelSpinToken
                )

                if (room.usedLetters.isNotEmpty()) {
                    Text(
                        text = "الحروف السابقة: ${room.usedLetters.joinToString(" · ")}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = CafeTextMuted
                    )
                }

                if (room.currentLetter != null) {
                    Text(
                        text = "جاري اختيار الحرف للجميع...",
                        style = MaterialTheme.typography.titleLarge,
                        color = CafeTeal
                    )
                } else if (isHost) {
                    Button(
                        onClick = onSpinWheel,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(58.dp),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Text("لف العجلة", style = MaterialTheme.typography.titleLarge)
                    }
                } else {
                    Text(
                        text = "في انتظار المضيف للف عجلة الحروف...",
                        style = MaterialTheme.typography.titleMedium,
                        color = CafeTextMuted
                    )
                }
            }
        }
    }
}
