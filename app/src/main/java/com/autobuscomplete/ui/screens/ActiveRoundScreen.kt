package com.autobuscomplete.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autobuscomplete.engine.ScoringEngine
import com.autobuscomplete.model.RoomSnapshot
import com.autobuscomplete.ui.theme.*

@Composable
fun ActiveRoundScreen(
    room: RoomSnapshot,
    myPlayerId: String,
    localAnswers: Map<String, String>,
    inputsLocked: Boolean,
    elapsedSeconds: Int,
    onAnswerChanged: (category: String, value: String) -> Unit,
    onTriggerStop: () -> Unit
) {
    val focusManager = LocalFocusManager.current
    val haptic = LocalHapticFeedback.current
    val letter = room.currentLetter ?: "أ"
    val categories = room.settings.categories
    val filledCount = categories.count { !localAnswers[it].isNullOrBlank() }

    val canStop = !inputsLocked && ScoringEngine.canTriggerStop(
        categories = categories,
        answers = localAnswers,
        elapsedSeconds = elapsedSeconds,
        allowStopAfterTenSeconds = room.settings.allowStopAfterTenSeconds
    )

    val otherPlayers = room.players.filter { it.id != myPlayerId && it.connected }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .imePadding()
    ) {
        // Prominent Selected Arabic Letter Header
        Surface(
            color = CafeSurface,
            border = BorderStroke(1.dp, CafeBorder),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Surface(
                            color = CafeAmber,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.size(60.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    text = letter,
                                    fontSize = 34.sp,
                                    fontWeight = FontWeight.Black,
                                    color = CafeCanvas
                                )
                            }
                        }
                        Column {
                            Text(
                                text = "الجولة ${room.currentRound} / ${room.settings.totalRounds}",
                                style = MaterialTheme.typography.titleMedium,
                                color = CafeTextPrimary
                            )
                            Text(
                                text = "المكتمل: $filledCount من ${categories.size}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = CafeTeal
                            )
                        }
                    }

                    val timeText = if (room.settings.roundTimerSeconds > 0) {
                        val left = (room.settings.roundTimerSeconds - elapsedSeconds).coerceAtLeast(0)
                        "${left}ث"
                    } else {
                        "${elapsedSeconds}ث"
                    }
                    Text(
                        text = timeText,
                        style = MaterialTheme.typography.headlineMedium,
                        color = CafeAmber
                    )
                }

                if (otherPlayers.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = otherPlayers.joinToString(" · ") { "${it.name} (${it.filledCount}/${categories.size})" },
                        style = MaterialTheme.typography.bodyMedium,
                        color = CafeTextMuted
                    )
                }
            }
        }

        // Keyboard-friendly scrollable inputs
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            categories.forEachIndexed { index, category ->
                val value = localAnswers[category].orEmpty()
                val isValidPrefix = value.isNotBlank() && ScoringEngine.startsWithLetter(value, letter)
                val isLast = index == categories.lastIndex

                OutlinedTextField(
                    value = value,
                    onValueChange = { onAnswerChanged(category, it) },
                    enabled = !inputsLocked,
                    singleLine = true,
                    label = { Text(category) },
                    placeholder = { Text("كلمة تبدأ بحرف $letter") },
                    supportingText = if (value.isNotBlank() && !isValidPrefix) {
                        { Text("يجب أن تبدأ بحرف $letter", color = CafeCrimson) }
                    } else null,
                    isError = value.isNotBlank() && !isValidPrefix,
                    keyboardOptions = KeyboardOptions(
                        imeAction = if (isLast) ImeAction.Done else ImeAction.Next
                    ),
                    keyboardActions = KeyboardActions(
                        onNext = { focusManager.moveFocus(FocusDirection.Down) },
                        onDone = { focusManager.clearFocus() }
                    ),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        // Sticky Bottom STOP! Button
        Surface(
            color = CafeSurface,
            border = BorderStroke(1.dp, CafeBorder),
            modifier = Modifier.fillMaxWidth()
        ) {
            Box(modifier = Modifier.padding(16.dp)) {
                Button(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onTriggerStop()
                    },
                    enabled = canStop,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(58.dp),
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = CafeCrimson,
                        contentColor = CafeTextPrimary,
                        disabledContainerColor = CafeSurfaceElevated,
                        disabledContentColor = CafeTextMuted
                    )
                ) {
                    val label = when {
                        inputsLocked -> "تم إيقاف الجولة — جاري التجميع..."
                        canStop -> "ستوب! (STOP)"
                        room.settings.allowStopAfterTenSeconds -> "املأ الخانات أو انتظر ${(10 - elapsedSeconds).coerceAtLeast(1)}ث"
                        else -> "املأ جميع الخانات لتفعيل ستوب!"
                    }
                    Text(label, style = MaterialTheme.typography.titleLarge)
                }
            }
        }
    }
}
