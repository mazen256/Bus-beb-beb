package com.autobuscomplete.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.autobuscomplete.model.AnswerStatus
import com.autobuscomplete.model.RoomSnapshot
import com.autobuscomplete.ui.theme.*

@Composable
fun ReviewVotingScreen(
    room: RoomSnapshot,
    isHost: Boolean,
    onToggleDispute: (category: String, targetPlayerId: String) -> Unit,
    onFinalizeReview: () -> Unit
) {
    val review = room.review ?: return
    val categories = room.settings.categories
    var selectedFilter by remember { mutableStateOf<String?>(null) }
    val visibleCategories = if (selectedFilter == null) categories else listOf(selectedFilter!!)

    Column(modifier = Modifier.fillMaxSize()) {
        // Header + Live Round Totals + Category Filter Row
        Surface(color = CafeSurface, border = BorderStroke(1.dp, CafeBorder), modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "مراجعة وتصويت الجولة ${review.roundNumber} — حرف (${review.letter})",
                    style = MaterialTheme.typography.titleLarge,
                    color = CafeAmber
                )
                Text(
                    "أوقف الجولة: ${review.stoppedByPlayerName} · اضغط «رفض» لإلغاء أي إجابة غير مقبولة",
                    style = MaterialTheme.typography.bodyMedium,
                    color = CafeTextMuted
                )

                Text(
                    text = room.players.joinToString(" · ") {
                        "${it.name}: +${review.roundPointsByPlayer[it.id] ?: 0}"
                    },
                    style = MaterialTheme.typography.titleMedium,
                    color = CafeTeal
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = selectedFilter == null,
                        onClick = { selectedFilter = null },
                        label = { Text("الكل (${categories.size})") }
                    )
                    categories.forEach { cat ->
                        FilterChip(
                            selected = selectedFilter == cat,
                            onClick = { selectedFilter = cat },
                            label = { Text(cat) }
                        )
                    }
                }
            }
        }

        // Side-by-side Player Answers per Category
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 16.dp),
            contentPadding = PaddingValues(vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            items(visibleCategories) { category ->
                val answers = review.byCategory[category].orEmpty()
                Card(
                    colors = CardDefaults.cardColors(containerColor = CafeSurface),
                    border = BorderStroke(1.dp, CafeBorder),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(category, style = MaterialTheme.typography.titleLarge, color = CafeTeal)

                        answers.forEach { detail ->
                            Surface(
                                color = if (detail.isRejected) CafeCrimson.copy(alpha = 0.12f) else CafeSurfaceElevated,
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            detail.playerName,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = CafeTextMuted
                                        )
                                        Text(
                                            text = detail.rawAnswer.ifBlank { "— بدون إجابة —" },
                                            style = MaterialTheme.typography.titleMedium,
                                            color = if (detail.isRejected || detail.points == 0) CafeTextMuted else CafeTextPrimary,
                                            textDecoration = if (detail.isRejected) TextDecoration.LineThrough else TextDecoration.None
                                        )
                                        val statusLabel = when (detail.status) {
                                            AnswerStatus.UNIQUE -> "إجابة فريدة · +10"
                                            AnswerStatus.DUPLICATE -> "مكررة · +5"
                                            AnswerStatus.WRONG_LETTER -> "حرف خاطئ · 0"
                                            AnswerStatus.REJECTED -> "مرفوضة بالتصويت · 0"
                                            AnswerStatus.EMPTY -> "فارغة · 0"
                                        }
                                        Text(
                                            text = statusLabel,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = when (detail.status) {
                                                AnswerStatus.UNIQUE -> CafeTeal
                                                AnswerStatus.DUPLICATE -> CafeAmber
                                                else -> CafeCrimson
                                            }
                                        )
                                    }

                                    if (detail.rawAnswer.isNotBlank() && detail.status != AnswerStatus.WRONG_LETTER) {
                                        OutlinedButton(
                                            onClick = { onToggleDispute(category, detail.playerId) },
                                            shape = RoundedCornerShape(10.dp),
                                            colors = ButtonDefaults.outlinedButtonColors(
                                                contentColor = if (detail.isRejected) CafeTeal else CafeCrimson
                                            )
                                        ) {
                                            Text(if (detail.isRejected) "قبول" else "رفض")
                                        }
                                    } else {
                                        Text(
                                            "${detail.points}",
                                            fontWeight = FontWeight.Black,
                                            color = CafeTextMuted,
                                            modifier = Modifier.padding(horizontal = 10.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        Surface(color = CafeSurface, border = BorderStroke(1.dp, CafeBorder), modifier = Modifier.fillMaxWidth()) {
            Box(modifier = Modifier.padding(16.dp)) {
                if (isHost) {
                    Button(
                        onClick = onFinalizeReview,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(56.dp),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Text("اعتماد النقاط والانتقال للترتيب", style = MaterialTheme.typography.titleMedium)
                    }
                } else {
                    Text(
                        "يمكنك التصويت الآن — بانتظار المضيف لاعتماد النقاط...",
                        color = CafeAmber,
                        modifier = Modifier.align(Alignment.Center)
                    )
                }
            }
        }
    }
}
