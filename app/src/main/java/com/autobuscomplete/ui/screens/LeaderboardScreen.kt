package com.autobuscomplete.ui.screens

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autobuscomplete.model.GamePhase
import com.autobuscomplete.model.PlayerInfo
import com.autobuscomplete.model.RoomSnapshot
import com.autobuscomplete.ui.theme.*
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

private data class ConfettiPiece(
    val xFraction: Float,
    val yOffset: Float,
    val speed: Float,
    val swayAmp: Float,
    val swayFreq: Float,
    val phase: Float,
    val widthDp: Float,
    val heightDp: Float,
    val spinSpeed: Float,
    val color: Color
)

@Composable
fun LeaderboardScreen(
    room: RoomSnapshot,
    myPlayerId: String,
    isHost: Boolean,
    onNextRound: () -> Unit,
    onResetToLobby: () -> Unit
) {
    val isGameOver = room.phase == GamePhase.GAME_OVER
    val sorted = remember(room.players) { room.players.sortedByDescending { it.totalScore } }
    var showCelebration by remember(room.phase, room.currentRound) { mutableStateOf(isGameOver) }

    if (isGameOver && showCelebration) {
        val topScore = sorted.firstOrNull()?.totalScore ?: 0
        val winners = sorted.filter { it.totalScore == topScore }
        WinnerCelebrationView(
            winners = winners,
            topScore = topScore,
            totalRounds = room.settings.totalRounds,
            onContinueToScores = { showCelebration = false }
        )
        return
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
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
            }
            if (isGameOver) {
                TextButton(onClick = { showCelebration = true }) {
                    Text("الاحتفال 🎉", color = CafeAmber, fontWeight = FontWeight.Bold)
                }
            }
        }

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

@Composable
private fun WinnerCelebrationView(
    winners: List<PlayerInfo>,
    topScore: Int,
    totalRounds: Int,
    onContinueToScores: () -> Unit
) {
    val confettiPalette = remember {
        listOf(
            CafeAmber,
            CafeTeal,
            Color(0xFFEF4444),
            Color(0xFFFDE68A),
            Color(0xFF38BDF8),
            Color(0xFFF472B6),
            CafeTextPrimary
        )
    }

    val pieces = remember {
        val rng = Random(42)
        List(64) {
            ConfettiPiece(
                xFraction = rng.nextFloat(),
                yOffset = rng.nextFloat(),
                speed = 0.45f + rng.nextFloat() * 0.75f,
                swayAmp = 14f + rng.nextFloat() * 24f,
                swayFreq = 1.5f + rng.nextFloat() * 2.5f,
                phase = rng.nextFloat() * (2f * PI.toFloat()),
                widthDp = 6f + rng.nextFloat() * 7f,
                heightDp = 10f + rng.nextFloat() * 10f,
                spinSpeed = 120f + rng.nextFloat() * 260f,
                color = confettiPalette[rng.nextInt(confettiPalette.size)]
            )
        }
    }

    val infiniteTransition = rememberInfiniteTransition(label = "winner_party")
    val confettiClock by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 4200, easing = androidx.compose.animation.core.LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "confetti_clock"
    )
    val trophyScale by infiniteTransition.animateFloat(
        initialValue = 0.94f,
        targetValue = 1.10f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 850, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "trophy_pulse"
    )

    val isTie = winners.size > 1
    val winnerNames = winners.joinToString(" و ") { it.name }.ifBlank { "البطل" }

    Box(modifier = Modifier.fillMaxSize()) {
        // Party confetti canvas
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            pieces.forEach { p ->
                val progress = (p.yOffset + confettiClock * p.speed) % 1.15f
                val py = (progress - 0.1f) * (h + 60f)
                val px = (p.xFraction * w) + sin(progress * p.swayFreq * 2f * PI + p.phase).toFloat() * p.swayAmp
                val deg = confettiClock * p.spinSpeed + p.phase * 40f
                val pw = p.widthDp.dp.toPx()
                val ph = p.heightDp.dp.toPx()

                rotate(degrees = deg, pivot = Offset(px, py)) {
                    drawRect(
                        color = p.color.copy(alpha = 0.92f),
                        topLeft = Offset(px - pw / 2f, py - ph / 2f),
                        size = Size(pw, ph)
                    )
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 24.dp, vertical = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Spacer(modifier = Modifier.height(12.dp))

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Text(
                    text = "🏆",
                    fontSize = 84.sp,
                    modifier = Modifier.scale(trophyScale)
                )

                Text(
                    text = if (isTie) "🎉 تعادل في الصدارة! 🎉" else "🎉 مبروك للفائز! 🎉",
                    style = MaterialTheme.typography.titleLarge,
                    color = CafeTeal,
                    fontWeight = FontWeight.ExtraBold,
                    textAlign = TextAlign.Center
                )

                Card(
                    colors = CardDefaults.cardColors(containerColor = CafeSurface.copy(alpha = 0.94f)),
                    border = BorderStroke(2.dp, CafeAmber),
                    shape = RoundedCornerShape(24.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp, vertical = 28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = if (isTie) "أبطال أتوبيس كومبليت" else "الفائز هو",
                            style = MaterialTheme.typography.titleMedium,
                            color = CafeTextMuted
                        )
                        Text(
                            text = winnerNames,
                            fontSize = 36.sp,
                            fontWeight = FontWeight.Black,
                            color = CafeAmber,
                            textAlign = TextAlign.Center
                        )
                        HorizontalDivider(color = CafeBorder)
                        Text(
                            text = "$topScore نقطة",
                            fontSize = 32.sp,
                            fontWeight = FontWeight.Black,
                            color = CafeTextPrimary
                        )
                        Text(
                            text = "بعد $totalRounds جولات حماسية",
                            style = MaterialTheme.typography.bodyMedium,
                            color = CafeTeal
                        )
                    }
                }
            }

            Button(
                onClick = onContinueToScores,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(58.dp),
                shape = RoundedCornerShape(16.dp)
            ) {
                Text(
                    text = "عرض نقاط كل اللاعبين",
                    style = MaterialTheme.typography.titleLarge
                )
            }
        }
    }
}
