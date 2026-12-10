package com.example.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.memory.JaniLanguage
import com.example.ui.theme.HoloBorder
import com.example.ui.theme.HoloCyan
import com.example.ui.theme.HoloGlass
import com.example.ui.theme.HoloMint
import com.example.ui.theme.HoloObsidian
import com.example.ui.theme.HoloViolet
import com.example.ui.theme.HoloVoid
import kotlin.math.cos
import kotlin.math.sin

@Composable
fun HolographicBackground(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .drawWithCache {
                val bgBrush = Brush.verticalGradient(
                    colors = listOf(HoloVoid, HoloObsidian, HoloVoid)
                )
                val cyanCenter = Offset(size.width * 0.85f, size.height * 0.14f)
                val cyanRadius = size.maxDimension * 0.5f
                val cyanGlow = Brush.radialGradient(
                    colors = listOf(HoloCyan.copy(alpha = 0.11f), Color.Transparent),
                    center = cyanCenter,
                    radius = cyanRadius
                )
                val violetCenter = Offset(size.width * 0.15f, size.height * 0.82f)
                val violetRadius = size.maxDimension * 0.55f
                val violetGlow = Brush.radialGradient(
                    colors = listOf(HoloViolet.copy(alpha = 0.12f), Color.Transparent),
                    center = violetCenter,
                    radius = violetRadius
                )

                val stepPx = 44.dp.toPx()
                val gridColor = HoloCyan.copy(alpha = 0.045f)
                val gridPath = Path().apply {
                    var x = 0f
                    while (x <= size.width) {
                        moveTo(x, 0f)
                        lineTo(x, size.height)
                        x += stepPx
                    }
                    var y = 0f
                    while (y <= size.height) {
                        moveTo(0f, y)
                        lineTo(size.width, y)
                        y += stepPx
                    }
                }
                val gridStroke = Stroke(width = 1f)

                onDrawBehind {
                    drawRect(brush = bgBrush)
                    drawCircle(
                        brush = cyanGlow,
                        center = cyanCenter,
                        radius = cyanRadius
                    )
                    drawCircle(
                        brush = violetGlow,
                        center = violetCenter,
                        radius = violetRadius
                    )
                    drawPath(
                        path = gridPath,
                        color = gridColor,
                        style = gridStroke
                    )
                }
            }
    ) {
        content()
    }
}

@Composable
fun HolographicOrb(
    isListening: Boolean,
    isThinking: Boolean,
    isSpeaking: Boolean,
    audioLevel: Float,
    modifier: Modifier = Modifier,
    size: Dp = 84.dp
) {
    val infiniteTransition = rememberInfiniteTransition(label = "orb_transition")
    val rotationAngleState = infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (isThinking) 2200 else 7500, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "orb_rotation"
    )
    val idlePulseState = infiniteTransition.animateFloat(
        initialValue = 0.88f,
        targetValue = 1.06f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1800),
            repeatMode = RepeatMode.Reverse
        ),
        label = "orb_pulse"
    )

    val smoothedAudioState = animateFloatAsState(
        targetValue = if (isListening) audioLevel.coerceIn(0f, 1f) else if (isSpeaking) 0.55f else 0f,
        animationSpec = spring(),
        label = "orb_audio"
    )

    val activeColor = when {
        isListening -> HoloMint
        isThinking -> HoloViolet
        isSpeaking -> HoloCyan
        else -> HoloCyan
    }

    Box(
        modifier = modifier
            .size(size)
            .drawWithCache {
                val center = Offset(this.size.width / 2f, this.size.height / 2f)
                val baseRadius = this.size.minDimension * 0.42f
                val haloRadius = baseRadius * 1.25f
                val haloBrush = Brush.radialGradient(
                    colors = listOf(activeColor.copy(alpha = 0.34f), Color.Transparent),
                    center = center,
                    radius = haloRadius
                )
                val dashStroke = Stroke(
                    width = 1.6.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f), phase = 0f)
                )
                val outerArcTopLeft = Offset(center.x - baseRadius * 0.8f, center.y - baseRadius * 0.8f)
                val outerArcSize = Size(baseRadius * 1.6f, baseRadius * 1.6f)
                val outerArcStroke = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round)

                val innerArcTopLeft = Offset(center.x - baseRadius * 0.66f, center.y - baseRadius * 0.66f)
                val innerArcSize = Size(baseRadius * 1.32f, baseRadius * 1.32f)
                val innerArcStroke = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)

                val baseCoreRadius = baseRadius * 0.52f
                val coreBrush = Brush.radialGradient(
                    colors = listOf(Color.White, activeColor, HoloViolet.copy(alpha = 0.8f)),
                    center = center,
                    radius = baseCoreRadius
                )
                val nodeRadius = 2.8.dp.toPx()
                val ringRadius = baseRadius * 0.96f
                val outerArcColor = HoloViolet.copy(alpha = 0.85f)
                val ringColor = activeColor.copy(alpha = 0.55f)

                onDrawBehind {
                    val rotationAngle = rotationAngleState.value
                    val idlePulse = idlePulseState.value
                    val smoothedAudio = smoothedAudioState.value
                    val coreScale = idlePulse * (1f + smoothedAudio * 0.22f)

                    drawCircle(
                        brush = haloBrush,
                        center = center,
                        radius = haloRadius
                    )

                    rotate(degrees = rotationAngle * 0.35f, pivot = center) {
                        drawCircle(
                            color = ringColor,
                            radius = ringRadius,
                            center = center,
                            style = dashStroke
                        )
                    }

                    drawArc(
                        color = outerArcColor,
                        startAngle = rotationAngle,
                        sweepAngle = 110f,
                        useCenter = false,
                        topLeft = outerArcTopLeft,
                        size = outerArcSize,
                        style = outerArcStroke
                    )

                    drawArc(
                        color = activeColor,
                        startAngle = -rotationAngle * 1.3f,
                        sweepAngle = 85f,
                        useCenter = false,
                        topLeft = innerArcTopLeft,
                        size = innerArcSize,
                        style = innerArcStroke
                    )

                    scale(scale = coreScale, pivot = center) {
                        drawCircle(
                            brush = coreBrush,
                            radius = baseCoreRadius,
                            center = center
                        )
                    }

                    val rad = Math.toRadians(rotationAngle.toDouble())
                    val nodeOffset = Offset(
                        x = center.x + (ringRadius * cos(rad)).toFloat(),
                        y = center.y + (ringRadius * sin(rad)).toFloat()
                    )
                    drawCircle(
                        color = Color.White,
                        radius = nodeRadius,
                        center = nodeOffset
                    )
                }
            }
    )
}

@Composable
fun HoloGlassCard(
    modifier: Modifier = Modifier,
    borderColor: Color = HoloBorder,
    containerColor: Color = HoloGlass.copy(alpha = 0.78f),
    content: @Composable () -> Unit
) {
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.medium,
        color = containerColor,
        border = BorderStroke(1.dp, borderColor),
        tonalElevation = 2.dp
    ) {
        content()
    }
}

@Composable
fun LanguageSelectorRow(
    selectedLanguage: JaniLanguage,
    onSelectLanguage: (JaniLanguage) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        JaniLanguage.entries.forEach { lang ->
            val selected = lang == selectedLanguage
            FilterChip(
                selected = selected,
                onClick = { onSelectLanguage(lang) },
                label = {
                    Text(
                        text = lang.label,
                        style = MaterialTheme.typography.labelMedium
                    )
                },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                    selectedLabelColor = MaterialTheme.colorScheme.primary,
                    containerColor = HoloGlass.copy(alpha = 0.6f),
                    labelColor = MaterialTheme.colorScheme.onSurfaceVariant
                ),
                border = FilterChipDefaults.filterChipBorder(
                    enabled = true,
                    selected = selected,
                    borderColor = HoloBorder,
                    selectedBorderColor = HoloCyan
                ),
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("lang_chip_${lang.code.lowercase()}")
            )
        }
    }
}
