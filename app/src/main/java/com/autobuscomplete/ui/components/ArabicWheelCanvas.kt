package com.autobuscomplete.ui.components

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autobuscomplete.engine.ScoringEngine
import com.autobuscomplete.ui.theme.*
import kotlin.math.cos
import kotlin.math.sin

@Composable
fun ArabicWheelCanvas(
    usedLetters: List<String>,
    currentLetter: String?,
    targetIndex: Int?,
    spinToken: Int,
    modifier: Modifier = Modifier,
    wheelSize: Dp = 310.dp
) {
    val letters = ScoringEngine.ARABIC_ALPHABET
    val sliceAngle = 360f / letters.size
    val rotation = remember { Animatable(0f) }
    var revealedLetter by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(spinToken, targetIndex, currentLetter) {
        if (currentLetter == null || targetIndex == null || spinToken == 0) {
            revealedLetter = null
        } else {
            revealedLetter = null
            val currentMod = ((rotation.value % 360f) + 360f) % 360f
            val targetSliceCenter = targetIndex * sliceAngle + sliceAngle / 2f
            // Align target slice center with top pointer (270 degrees in Canvas coordinates)
            val desiredMod = (270f - targetSliceCenter + 360f) % 360f
            val delta = (desiredMod - currentMod + 360f) % 360f
            val finalAngle = rotation.value + (360f * 5f) + delta

            rotation.animateTo(
                targetValue = finalAngle,
                animationSpec = tween(durationMillis = 3000, easing = FastOutSlowInEasing)
            )
            revealedLetter = currentLetter
        }
    }

    val usedSet = remember(usedLetters) { usedLetters.toSet() }
    val hubHighlight = revealedLetter != null

    Box(modifier = modifier.size(wheelSize), contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.size(wheelSize)) {
            val radius = size.minDimension / 2f - 14.dp.toPx()
            val center = Offset(size.width / 2f, size.height / 2f)

            rotate(degrees = rotation.value, pivot = center) {
                letters.forEachIndexed { index, letter ->
                    val startAngle = index * sliceAngle
                    val isUsed = letter in usedSet
                    val sliceColor = when {
                        isUsed -> Color(0xFF161311)
                        index % 2 == 0 -> Color(0xFF28211C)
                        else -> Color(0xFF1E1916)
                    }

                    drawArc(
                        color = sliceColor,
                        startAngle = startAngle,
                        sweepAngle = sliceAngle,
                        useCenter = true,
                        topLeft = Offset(center.x - radius, center.y - radius),
                        size = Size(radius * 2f, radius * 2f)
                    )

                    drawArc(
                        color = CafeBorder,
                        startAngle = startAngle,
                        sweepAngle = sliceAngle,
                        useCenter = true,
                        topLeft = Offset(center.x - radius, center.y - radius),
                        size = Size(radius * 2f, radius * 2f),
                        style = Stroke(width = 1.5f)
                    )
                }
            }

            // Draw letters outside rotate() using the rotated orbital angle so every letter stays 100% upright
            letters.forEachIndexed { index, letter ->
                val isUsed = letter in usedSet
                val worldAngleDeg = index * sliceAngle + sliceAngle / 2f + rotation.value
                val midRad = Math.toRadians(worldAngleDeg.toDouble())
                val textRadius = radius * 0.80f
                val tx = center.x + (cos(midRad) * textRadius).toFloat()
                val ty = center.y + (sin(midRad) * textRadius).toFloat()

                val paint = Paint().apply {
                    isAntiAlias = true
                    textAlign = Paint.Align.CENTER
                    textSize = 13.5.sp.toPx()
                    typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                    color = when {
                        isUsed -> Color(0xFF534A42).toArgb()
                        index % 2 == 0 -> CafeAmber.toArgb()
                        else -> CafeTextPrimary.toArgb()
                    }
                }

                drawContext.canvas.nativeCanvas.drawText(
                    letter,
                    tx,
                    ty - (paint.descent() + paint.ascent()) / 2f,
                    paint
                )
            }

            // Outer brass ring
            drawCircle(
                color = CafeAmber,
                radius = radius,
                center = center,
                style = Stroke(width = 4.dp.toPx())
            )

            // Center hub (only reveals the chosen letter after the wheel stops)
            drawCircle(
                color = if (hubHighlight) Color(0xFF261E14) else CafeCanvas,
                radius = 36.dp.toPx(),
                center = center
            )
            drawCircle(
                color = if (hubHighlight) CafeTeal else CafeAmber,
                radius = 36.dp.toPx(),
                center = center,
                style = Stroke(width = if (hubHighlight) 4.dp.toPx() else 3.dp.toPx())
            )

            val hubPaint = Paint().apply {
                isAntiAlias = true
                textAlign = Paint.Align.CENTER
                textSize = (if (hubHighlight) 30.sp else 26.sp).toPx()
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                color = (if (hubHighlight) CafeAmber else CafeTextMuted).toArgb()
            }
            drawContext.canvas.nativeCanvas.drawText(
                revealedLetter ?: "؟",
                center.x,
                center.y - (hubPaint.descent() + hubPaint.ascent()) / 2f,
                hubPaint
            )

            // Top pointer triangle
            val pointerPath = Path().apply {
                moveTo(center.x, center.y - radius + 16.dp.toPx())
                lineTo(center.x - 13.dp.toPx(), center.y - radius - 10.dp.toPx())
                lineTo(center.x + 13.dp.toPx(), center.y - radius - 10.dp.toPx())
                close()
            }
            drawPath(path = pointerPath, color = CafeTeal)
        }
    }
}
