package com.autobuscomplete.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.autobuscomplete.model.GamePhase
import com.autobuscomplete.model.RoomSnapshot
import com.autobuscomplete.ui.theme.*

@Composable
fun LeaderboardScreen(
    room: RoomSnapshot,
    myPlayerId: String,
    isHost: Boolean,
    onNextRound: () -> Unit,
    onResetToLobby: () -> Unit
) {
    val isGameOver = room.phase == GamePhase.GAME_OVER
    val sorted = room.players.sortedByDescending { it.totalScore }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            text = if (isGameOver) "النتائج النهائية" else "ترتيب الجولة ${room.currentRound}",
            style = MaterialTheme.typography.displayLarge,
            color = CafeAmber
        )
        Text(
            text = if (isGameOver) {
                "مبروك للفائز ${sorted.firstOrNull()?.name.orEmpty()}!"
            } else {
                "الجولة ${room.currentRound} من ${room.settings.totalRounds}"
            },
            style = MaterialTheme.typography.titleMedium,
            color = CafeTeal
        )

        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            itemsIndexed(sorted) { idx, player ->
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = if (idx == 0) CafeAmber.copy(alpha = 0.14f) else CafeSurface
                    ),
                    border = BorderStroke(1.dp, if (idx == 0) CafeAmber else CafeBorder),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp, vertical = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            Text(
                                text = "#${idx + 1}",
                                style = MaterialTheme.typography.headlineMedium,
                                color = if (idx == 0) CafeAmber else CafeTextMuted
                            )
                            Column {
                                Text(
                                    text = if (player.id == myPlayerId) "${player.name} (أنت)" else player.name,
                                    style = MaterialTheme.typography.titleLarge
                                )
                                Text(
                                    text = "نقاط الجولة: +${player.lastRoundScore}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = CafeTeal
                                )
                            }
                        }

                        Text(
                            text = "${player.totalScore}",
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Black,
                            color = CafeAmber
                        )
                    }
                }
            }
        }

        if (isHost) {
            Button(
                onClick = if (isGameOver) onResetToLobby else onNextRound,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(58.dp),
                shape = RoundedCornerShape(16.dp)
            ) {
                Text(
                    text = if (isGameOver) "لعبة جديدة" else "الجولة التالية",
                    style = MaterialTheme.typography.titleLarge
                )
            }
        } else {
            Text(
                text = if (isGameOver) {
                    "في انتظار المضيف لبدء لعبة جديدة..."
                } else {
                    "في انتظار المضيف لبدء الجولة التالية..."
                },
                color = CafeTextMuted,
                modifier = Modifier.align(Alignment.CenterHorizontally)
            )
        }
    }
}
