package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bluetooth
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.domain.model.AiRoutingTier
import com.example.domain.model.HybridAiSubsystem
import com.example.domain.model.MemoryCategory
import com.example.domain.model.OperationalState
import com.example.domain.model.VoiceSessionPhase
import com.example.ui.theme.AbyssAmber
import com.example.ui.theme.AbyssBlue
import com.example.ui.theme.AbyssCrimson
import com.example.ui.theme.AbyssCyan
import com.example.ui.theme.AbyssIndigo
import com.example.ui.theme.AbyssMidnight
import com.example.ui.theme.AbyssTeal
import com.example.ui.theme.AbyssViolet
import com.example.ui.theme.AbyssVoid
import com.example.ui.theme.BlueAccent
import com.example.ui.theme.BlueAccentSoft
import com.example.ui.theme.CoralAccent
import com.example.ui.theme.CoralAccentSoft
import com.example.ui.theme.CyanAccent
import com.example.ui.theme.CyanAccentSoft
import com.example.ui.theme.IvoryBg
import com.example.ui.theme.IvoryBorder
import com.example.ui.theme.MintAccent
import com.example.ui.theme.MintAccentSoft
import com.example.ui.theme.OrbBlue
import com.example.ui.theme.OrbCoral
import com.example.ui.theme.OrbCyan
import com.example.ui.theme.OrbMint
import com.example.ui.theme.OrbPeach
import com.example.ui.theme.OrbViolet
import com.example.ui.theme.PeachAccent
import com.example.ui.theme.PeachAccentSoft
import com.example.ui.theme.VioletAccent
import com.example.ui.theme.VioletAccentSoft
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Calm warm-ivory background with very soft, low-saturation pastel washes.
 * No dark surfaces, no neon, no heavy blur shaders.
 */
@Composable
fun AmbientIvoryBackdrop(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val transition = rememberInfiniteTransition(label = "ambient_wash")
    val drift by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 18000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "wash_drift",
    )

    Box(modifier = modifier.fillMaxSize().background(IvoryBg)) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(BlueAccentSoft.copy(alpha = 0.85f), Color.Transparent),
                    center = Offset(w * (0.18f + 0.05f * cos(drift)), h * 0.12f),
                    radius = w * 0.72f,
                ),
                radius = w * 0.72f,
                center = Offset(w * (0.18f + 0.05f * cos(drift)), h * 0.12f),
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(VioletAccentSoft.copy(alpha = 0.78f), Color.Transparent),
                    center = Offset(w * (0.86f - 0.04f * sin(drift)), h * 0.24f),
                    radius = w * 0.64f,
                ),
                radius = w * 0.64f,
                center = Offset(w * (0.86f - 0.04f * sin(drift)), h * 0.24f),
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(PeachAccentSoft.copy(alpha = 0.65f), Color.Transparent),
                    center = Offset(w * 0.25f, h * 0.84f),
                    radius = w * 0.65f,
                ),
                radius = w * 0.65f,
                center = Offset(w * 0.25f, h * 0.84f),
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(MintAccentSoft.copy(alpha = 0.55f), Color.Transparent),
                    center = Offset(w * 0.82f, h * 0.76f),
                    radius = w * 0.58f,
                ),
                radius = w * 0.58f,
                center = Offset(w * 0.82f, h * 0.76f),
            )
        }
        content()
    }
}

/**
 * Deep Abyss event-horizon voice visualization.
 * Driven directly by real [VoiceSessionPhase], live mic [rmsLevel], and real TTS [speechEnergy]:
 * - IDLE: slow hypnotic tilted accretion orbits, subtle tide ripple, drifting stardust motes
 * - WAKE_WORD_DETECTED: rapid violet-cyan gravitational pulses & luminous sweeping ribbons
 * - LISTENING: live audio-reactive harmonic horizon filaments & expanding cyan waves
 * - PROCESSING: fast counter-rotating bloomed accretion streams around the void sphere
 * - SPEAKING: smooth teal-cyan resonance waves and radiant front/back orbital shimmer
 * - ERROR / UNAVAILABLE: calm muted crimson-amber eclipse ring
 */
@Composable
fun CentralIntelligenceOrb(
    phase: VoiceSessionPhase = VoiceSessionPhase.IDLE,
    rmsLevel: Float = 0f,
    speechEnergy: Float = 0f,
    size: Dp = 186.dp,
    modifier: Modifier = Modifier,
    centerContent: (@Composable () -> Unit)? = null,
) {
    val speedMs = when (phase) {
        VoiceSessionPhase.WAKE_WORD_DETECTED -> 1150
        VoiceSessionPhase.LISTENING -> 2100
        VoiceSessionPhase.PROCESSING -> 1250
        VoiceSessionPhase.SPEAKING -> 1750
        VoiceSessionPhase.ERROR,
        VoiceSessionPhase.UNAVAILABLE,
        -> 9500
        VoiceSessionPhase.IDLE -> 6400
    }
    val transition = rememberInfiniteTransition(label = "central_orb")
    val angle by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = speedMs, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "orb_angle",
    )
    val slowAngle by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = (speedMs * 2.1f).toInt(), easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "orb_slow_angle",
    )
    val rippleProgress by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (phase == VoiceSessionPhase.IDLE) 2600 else 1350, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "orb_ripple",
    )
    val breathe by transition.animateFloat(
        initialValue = 0.96f,
        targetValue = 1.04f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = speedMs / 2, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "orb_breathe",
    )

    val audioBoost by animateFloatAsState(
        targetValue = when (phase) {
            VoiceSessionPhase.LISTENING -> (rmsLevel.coerceIn(0f, 10f) / 10f) * 0.24f
            VoiceSessionPhase.SPEAKING -> speechEnergy.coerceIn(0f, 1f) * 0.20f
            VoiceSessionPhase.WAKE_WORD_DETECTED -> 0.14f
            VoiceSessionPhase.PROCESSING -> 0.08f
            else -> 0f
        },
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "orb_audio_boost",
    )

    val muted = phase == VoiceSessionPhase.UNAVAILABLE || phase == VoiceSessionPhase.ERROR
    val primaryGlow = when {
        muted -> AbyssCrimson
        phase == VoiceSessionPhase.SPEAKING -> AbyssTeal
        phase == VoiceSessionPhase.WAKE_WORD_DETECTED || phase == VoiceSessionPhase.PROCESSING -> AbyssViolet
        else -> AbyssCyan
    }
    val secondaryGlow = when {
        muted -> AbyssAmber
        phase == VoiceSessionPhase.SPEAKING -> AbyssCyan
        phase == VoiceSessionPhase.PROCESSING -> AbyssCyan
        else -> AbyssBlue
    }
    val isActivePhase = !muted && phase != VoiceSessionPhase.IDLE

    Box(
        modifier = modifier.size(size),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val c = Offset(this.size.width / 2f, this.size.height / 2f)
            val minDim = this.size.minDimension
            val baseR = minDim * 0.28f * (breathe + audioBoost * 0.85f)
            val coreR = baseR * 0.78f
            val deg = angle * 180f / PI.toFloat()
            val tilt1 = -24f + sin(slowAngle) * 7f
            val tilt2 = 34f + cos(slowAngle) * 6f
            val ellipse1W = minDim * (0.45f + audioBoost * 0.06f)
            val ellipse1H = ellipse1W * 0.36f
            val ellipse2W = minDim * (0.42f + audioBoost * 0.05f)
            val ellipse2H = ellipse2W * 0.44f

            // 1. Deep ambient outer shadow halo (grounds the void orb on both light and dark surfaces)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = when {
                        muted -> listOf(
                            AbyssCrimson.copy(alpha = 0.44f),
                            AbyssMidnight.copy(alpha = 0.22f),
                            Color.Transparent,
                        )
                        phase == VoiceSessionPhase.SPEAKING -> listOf(
                            AbyssTeal.copy(alpha = 0.52f),
                            AbyssIndigo.copy(alpha = 0.28f),
                            Color.Transparent,
                        )
                        phase == VoiceSessionPhase.WAKE_WORD_DETECTED -> listOf(
                            AbyssViolet.copy(alpha = 0.60f),
                            AbyssCyan.copy(alpha = 0.32f),
                            Color.Transparent,
                        )
                        else -> listOf(
                            AbyssIndigo.copy(alpha = 0.52f),
                            AbyssBlue.copy(alpha = 0.24f),
                            Color.Transparent,
                        )
                    },
                    center = c,
                    radius = minDim * 0.50f,
                ),
                radius = minDim * 0.50f,
                center = c,
            )

            // 2. Staggered soft-bloom gravitational tide ripples (gentle in IDLE, vivid when active)
            val waveCount = when (phase) {
                VoiceSessionPhase.WAKE_WORD_DETECTED -> 3
                VoiceSessionPhase.LISTENING, VoiceSessionPhase.SPEAKING -> 3
                VoiceSessionPhase.PROCESSING -> 2
                else -> 1
            }
            val waveAlphaScale = when {
                muted -> 0.14f
                phase == VoiceSessionPhase.WAKE_WORD_DETECTED -> 0.58f
                phase == VoiceSessionPhase.LISTENING -> 0.46f + audioBoost * 0.6f
                phase == VoiceSessionPhase.SPEAKING -> 0.38f + audioBoost * 0.65f
                phase == VoiceSessionPhase.PROCESSING -> 0.28f
                else -> 0.20f
            }
            for (w in 0 until waveCount) {
                val p = (rippleProgress + w.toFloat() / waveCount) % 1f
                val boostScale = 1f + audioBoost * 0.42f
                val radius = (minDim * (0.25f + p * 0.22f) * boostScale).coerceAtMost(minDim * 0.49f)
                val alpha = (1f - p) * (1f - p * 0.2f) * waveAlphaScale
                // Soft outer bloom ring
                drawCircle(
                    color = primaryGlow.copy(alpha = alpha * 0.35f),
                    radius = radius,
                    center = c,
                    style = Stroke(width = 4.2.dp.toPx()),
                )
                // Crisp inner pulse edge
                drawCircle(
                    color = (if (w % 2 == 0) primaryGlow else secondaryGlow).copy(alpha = alpha.coerceIn(0f, 0.85f)),
                    radius = radius,
                    center = c,
                    style = Stroke(width = 1.3.dp.toPx()),
                )
            }

            // 3. Swirling bioluminescent plasma currents around the event horizon
            val currentAlpha = when {
                muted -> 0.32f
                phase == VoiceSessionPhase.IDLE -> 0.58f
                else -> 0.82f
            }
            val currents = listOf(
                Triple(AbyssIndigo, 0.0f, 0.98f),
                Triple(if (muted) AbyssCrimson else AbyssBlue, 1.25f, 0.92f),
                Triple(primaryGlow, 2.50f, 0.86f),
                Triple(if (muted) AbyssAmber else AbyssViolet, 3.75f, 0.88f),
                Triple(secondaryGlow, 5.00f, 0.82f),
            )
            val orbitDist = baseR * when (phase) {
                VoiceSessionPhase.WAKE_WORD_DETECTED,
                VoiceSessionPhase.LISTENING,
                -> 0.38f
                VoiceSessionPhase.SPEAKING -> 0.34f
                VoiceSessionPhase.PROCESSING -> 0.32f
                else -> 0.24f
            }
            currents.forEachIndexed { idx, (color, offsetAngle, radiusFactor) ->
                val theta = angle * (if (idx % 2 == 0) 1f else -1f) + offsetAngle
                val center = Offset(
                    x = c.x + cos(theta) * orbitDist,
                    y = c.y + sin(theta * 1.12f) * orbitDist * 0.88f,
                )
                val r = baseR * radiusFactor
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            color.copy(alpha = currentAlpha),
                            color.copy(alpha = currentAlpha * 0.16f),
                            Color.Transparent,
                        ),
                        center = center,
                        radius = r,
                    ),
                    radius = r,
                    center = center,
                )
            }

            // 4. Delicate 24-filament liquid radial halo reacting organically to voice/speech energy
            if (!muted) {
                val spokeCount = 24
                val spokeInner = coreR * 1.09f
                val maxSpokeLen = minDim * (when (phase) {
                    VoiceSessionPhase.LISTENING -> 0.055f + audioBoost * 0.28f
                    VoiceSessionPhase.SPEAKING -> 0.050f + audioBoost * 0.26f
                    VoiceSessionPhase.WAKE_WORD_DETECTED -> 0.075f
                    VoiceSessionPhase.PROCESSING -> 0.048f
                    else -> 0.022f
                })
                for (i in 0 until spokeCount) {
                    val theta = (i.toFloat() / spokeCount) * (2f * PI.toFloat()) + slowAngle * 0.5f
                    val wave = 0.45f + 0.55f * abs(sin(theta * 3f - angle * 2f))
                    val len = maxSpokeLen * wave
                    val start = Offset(c.x + cos(theta) * spokeInner, c.y + sin(theta) * spokeInner)
                    val end = Offset(c.x + cos(theta) * (spokeInner + len), c.y + sin(theta) * (spokeInner + len))
                    val spokeAlpha = (if (isActivePhase) 0.52f else 0.22f) * (0.5f + 0.5f * wave)
                    drawLine(
                        color = (if (i % 2 == 0) primaryGlow else secondaryGlow).copy(alpha = spokeAlpha),
                        start = start,
                        end = end,
                        strokeWidth = (if (isActivePhase) 1.7.dp else 1.2.dp).toPx(),
                        cap = StrokeCap.Round,
                    )
                }
            }

            // 5. Tilted 3D elliptical accretion orbits — BACK half (passes behind the dark sphere)
            val e1TopLeft = Offset(c.x - ellipse1W, c.y - ellipse1H)
            val e1Size = Size(ellipse1W * 2f, ellipse1H * 2f)
            val e2TopLeft = Offset(c.x - ellipse2W, c.y - ellipse2H)
            val e2Size = Size(ellipse2W * 2f, ellipse2H * 2f)

            rotate(degrees = tilt1, pivot = c) {
                drawArc(
                    brush = Brush.horizontalGradient(
                        colors = listOf(Color.Transparent, secondaryGlow.copy(alpha = 0.45f), primaryGlow.copy(alpha = 0.55f), Color.Transparent),
                        startX = c.x - ellipse1W,
                        endX = c.x + ellipse1W,
                    ),
                    startAngle = 180f,
                    sweepAngle = 180f,
                    useCenter = false,
                    topLeft = e1TopLeft,
                    size = e1Size,
                    style = Stroke(width = (if (isActivePhase) 2.2.dp else 1.5.dp).toPx(), cap = StrokeCap.Round),
                )
            }
            rotate(degrees = tilt2, pivot = c) {
                drawArc(
                    color = (if (muted) AbyssAmber else AbyssViolet).copy(alpha = if (isActivePhase) 0.34f else 0.18f),
                    startAngle = 180f,
                    sweepAngle = 180f,
                    useCenter = false,
                    topLeft = e2TopLeft,
                    size = e2Size,
                    style = Stroke(
                        width = 1.2.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 12f), phase = -angle * 22f),
                    ),
                )
            }

            // 6. Rotating bloomed accretion ribbons hugging the event horizon (Canvas-rotated so gradient orbits!)
            val rimRadius = coreR * 1.07f
            val rimTopLeft = Offset(c.x - rimRadius, c.y - rimRadius)
            val rimSize = Size(rimRadius * 2f, rimRadius * 2f)
            val ribbonSweep = (if (phase == VoiceSessionPhase.PROCESSING) 210f else 160f) + sin(angle * 2f) * 24f
            val ribbonCoreWidth = when (phase) {
                VoiceSessionPhase.PROCESSING -> 3.0.dp.toPx()
                VoiceSessionPhase.WAKE_WORD_DETECTED -> 2.8.dp.toPx()
                VoiceSessionPhase.LISTENING, VoiceSessionPhase.SPEAKING -> (2.2f + audioBoost * 6f).dp.toPx()
                else -> 1.8.dp.toPx()
            }
            val sweepColors = if (muted) {
                listOf(Color.Transparent, AbyssCrimson, AbyssAmber, AbyssCrimson, Color.Transparent)
            } else {
                listOf(Color.Transparent, AbyssBlue, primaryGlow, Color.White.copy(alpha = 0.85f), secondaryGlow, AbyssViolet, Color.Transparent)
            }

            rotate(degrees = deg, pivot = c) {
                // Soft outer bloom glow behind ribbon
                drawArc(
                    brush = Brush.sweepGradient(colors = sweepColors, center = c),
                    startAngle = 0f,
                    sweepAngle = ribbonSweep,
                    useCenter = false,
                    topLeft = rimTopLeft,
                    size = rimSize,
                    alpha = if (isActivePhase) 0.42f else 0.25f,
                    style = Stroke(width = ribbonCoreWidth * 2.5f, cap = StrokeCap.Round),
                )
                // Crisp luminous ribbon core
                drawArc(
                    brush = Brush.sweepGradient(colors = sweepColors, center = c),
                    startAngle = 0f,
                    sweepAngle = ribbonSweep,
                    useCenter = false,
                    topLeft = rimTopLeft,
                    size = rimSize,
                    style = Stroke(width = ribbonCoreWidth, cap = StrokeCap.Round),
                )
            }

            // Counter-rotating secondary filament hugging slightly wider
            val outerArcR = coreR * 1.19f
            rotate(degrees = -deg * 1.2f + 140f, pivot = c) {
                drawArc(
                    brush = Brush.sweepGradient(
                        colors = listOf(Color.Transparent, secondaryGlow.copy(alpha = 0.2f), primaryGlow, Color.Transparent),
                        center = c,
                    ),
                    startAngle = 0f,
                    sweepAngle = (if (phase == VoiceSessionPhase.PROCESSING) 135f else 95f) + cos(angle * 2f) * 18f,
                    useCenter = false,
                    topLeft = Offset(c.x - outerArcR, c.y - outerArcR),
                    size = Size(outerArcR * 2f, outerArcR * 2f),
                    alpha = if (isActivePhase) 0.85f else 0.48f,
                    style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round),
                )
            }

            // 7. Deep obsidian void event-horizon core with subtle internal lensing sheen
            drawCircle(
                brush = Brush.radialGradient(
                    0.0f to AbyssVoid,
                    0.56f to AbyssVoid,
                    0.83f to AbyssMidnight,
                    1.0f to primaryGlow.copy(alpha = if (muted) 0.48f else 0.62f),
                    center = c,
                    radius = coreR,
                ),
                radius = coreR,
                center = c,
            )

            // Subtle upper-left specular depth crescent so the void reads as a 3D sphere
            val sheenCenter = Offset(c.x - coreR * 0.30f, c.y - coreR * 0.32f)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.16f),
                        primaryGlow.copy(alpha = 0.10f),
                        Color.Transparent,
                    ),
                    center = sheenCenter,
                    radius = coreR * 0.62f,
                ),
                radius = coreR * 0.62f,
                center = sheenCenter,
            )

            // Crisp razor-thin event-horizon inner border
            drawCircle(
                brush = Brush.linearGradient(
                    colors = listOf(
                        primaryGlow.copy(alpha = 0.86f),
                        secondaryGlow.copy(alpha = 0.45f),
                        Color.White.copy(alpha = 0.22f),
                    ),
                ),
                radius = coreR,
                center = c,
                style = Stroke(width = 1.4.dp.toPx()),
            )

            // 8. Tilted 3D elliptical accretion orbits — FRONT crossing arc (creates real 3D wrap!)
            rotate(degrees = tilt1, pivot = c) {
                // Soft glow under front arc
                drawArc(
                    brush = Brush.horizontalGradient(
                        colors = listOf(Color.Transparent, primaryGlow.copy(alpha = 0.32f), secondaryGlow.copy(alpha = 0.36f), Color.Transparent),
                        startX = c.x - ellipse1W,
                        endX = c.x + ellipse1W,
                    ),
                    startAngle = 0f,
                    sweepAngle = 180f,
                    useCenter = false,
                    topLeft = e1TopLeft,
                    size = e1Size,
                    style = Stroke(width = (if (isActivePhase) 5.0.dp else 3.6.dp).toPx(), cap = StrokeCap.Round),
                )
                // Crisp luminous front highlight crossing the sphere edge
                drawArc(
                    brush = Brush.horizontalGradient(
                        colors = listOf(
                            Color.Transparent,
                            primaryGlow.copy(alpha = if (isActivePhase) 0.88f else 0.56f),
                            Color.White.copy(alpha = if (isActivePhase) 0.65f else 0.30f),
                            secondaryGlow.copy(alpha = if (isActivePhase) 0.82f else 0.48f),
                            Color.Transparent,
                        ),
                        startX = c.x - ellipse1W,
                        endX = c.x + ellipse1W,
                    ),
                    startAngle = 0f,
                    sweepAngle = 180f,
                    useCenter = false,
                    topLeft = e1TopLeft,
                    size = e1Size,
                    style = Stroke(width = (if (isActivePhase) 2.0.dp else 1.4.dp).toPx(), cap = StrokeCap.Round),
                )
            }
            rotate(degrees = tilt2, pivot = c) {
                drawArc(
                    brush = Brush.horizontalGradient(
                        colors = listOf(
                            Color.Transparent,
                            (if (muted) AbyssAmber else AbyssViolet).copy(alpha = if (isActivePhase) 0.58f else 0.30f),
                            Color.Transparent,
                        ),
                        startX = c.x - ellipse2W,
                        endX = c.x + ellipse2W,
                    ),
                    startAngle = 12f,
                    sweepAngle = 156f,
                    useCenter = false,
                    topLeft = e2TopLeft,
                    size = e2Size,
                    style = Stroke(width = 1.1.dp.toPx(), cap = StrokeCap.Round),
                )
            }

            // 9. Multi-depth twinkling abyssal motes drifting on varied elliptical paths
            val moteCount = 10
            val motePalette = listOf(AbyssCyan, AbyssViolet, AbyssBlue, AbyssTeal)
            for (i in 0 until moteCount) {
                val speedFactor = if (i % 2 == 0) 1f else -0.78f
                val orbitFrac = 0.36f + (i % 4) * 0.032f
                val theta = angle * speedFactor + i * (2f * PI.toFloat() / moteCount)
                val rx = minDim * orbitFrac
                val ry = rx * (0.72f + (i % 3) * 0.12f)
                val px = c.x + cos(theta) * rx
                val py = c.y + sin(theta) * ry
                val twinkle = 0.38f + 0.62f * abs(sin(angle * 2f + i * 1.1f))
                val moteAlpha = twinkle * (if (isActivePhase) 0.92f else 0.45f)
                val moteRadius = ((1.2f + (i % 3) * 0.7f) + (if (isActivePhase) audioBoost * 5.5f else 0f)).dp.toPx()
                val mColor = if (muted) {
                    if (i % 2 == 0) AbyssCrimson else AbyssAmber
                } else {
                    motePalette[i % motePalette.size]
                }
                // Faint soft glow halo around each mote
                drawCircle(
                    color = mColor.copy(alpha = moteAlpha * 0.32f),
                    radius = moteRadius * 2.4f,
                    center = Offset(px, py),
                )
                drawCircle(
                    color = mColor.copy(alpha = moteAlpha),
                    radius = moteRadius,
                    center = Offset(px, py),
                )
            }
        }
        if (centerContent != null) {
            centerContent()
        }
    }
}

/**
 * Multi-color pastel voice waveform responding directly to VoiceSessionPhase, real mic rmsLevel,
 * and real TTS speechEnergy. Stops harmonic motion cleanly when IDLE / ERROR / UNAVAILABLE.
 */
@Composable
fun AnimatedVoiceWaveform(
    phase: VoiceSessionPhase,
    rmsLevel: Float,
    speechEnergy: Float = 0f,
    modifier: Modifier = Modifier,
    barCount: Int = 21,
) {
    val activeMotion = phase == VoiceSessionPhase.WAKE_WORD_DETECTED ||
        phase == VoiceSessionPhase.LISTENING ||
        phase == VoiceSessionPhase.PROCESSING ||
        (phase == VoiceSessionPhase.SPEAKING && speechEnergy > 0.02f)

    val transition = rememberInfiniteTransition(label = "voice_wave")
    val wavePhase by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = when (phase) {
                    VoiceSessionPhase.WAKE_WORD_DETECTED -> 700
                    VoiceSessionPhase.LISTENING -> 850
                    VoiceSessionPhase.SPEAKING -> 950
                    VoiceSessionPhase.PROCESSING -> 1250
                    else -> 2800
                },
                easing = LinearEasing,
            ),
            repeatMode = RepeatMode.Restart,
        ),
        label = "wave_phase",
    )

    val smoothEnergy by animateFloatAsState(
        targetValue = when (phase) {
            VoiceSessionPhase.WAKE_WORD_DETECTED -> 0.78f
            VoiceSessionPhase.LISTENING -> (0.36f + (rmsLevel.coerceIn(0f, 10f) / 10f) * 0.64f)
            VoiceSessionPhase.SPEAKING -> speechEnergy.coerceIn(0f, 1f)
            VoiceSessionPhase.PROCESSING -> 0.42f
            VoiceSessionPhase.ERROR,
            VoiceSessionPhase.UNAVAILABLE,
            -> 0.10f
            VoiceSessionPhase.IDLE -> 0.18f
        },
        animationSpec = tween(120),
        label = "wave_energy",
    )

    val palette = listOf(OrbBlue, OrbCyan, OrbMint, OrbViolet, OrbPeach, OrbCoral)

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(68.dp),
    ) {
        val midY = size.height / 2f
        val barWidth = (size.width / (barCount * 2.0f)).coerceIn(4.dp.toPx(), 9.dp.toPx())
        val gap = (size.width - barWidth * barCount) / (barCount + 1).coerceAtLeast(1)

        for (i in 0 until barCount) {
            val norm = i.toFloat() / (barCount - 1).coerceAtLeast(1)
            val envelope = sin(norm * PI).toFloat()
            val harmonic = if (activeMotion) {
                0.50f + 0.50f * sin(wavePhase + i * 0.65f)
            } else {
                0.35f
            }
            val heightPx = (size.height * (0.12f + 0.80f * envelope * smoothEnergy * harmonic))
                .coerceIn(5.dp.toPx(), size.height * 0.92f)
            val x = gap + i * (barWidth + gap)
            val color = palette[i % palette.size].copy(
                alpha = when (phase) {
                    VoiceSessionPhase.UNAVAILABLE, VoiceSessionPhase.ERROR -> 0.34f
                    VoiceSessionPhase.IDLE -> 0.55f
                    else -> 0.94f
                },
            )
            drawRoundRect(
                color = color,
                topLeft = Offset(x, midY - heightPx / 2f),
                size = Size(barWidth, heightPx),
                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f),
            )
        }
    }
}

/**
 * Connected knowledge-map illustration summarizing the user's REAL MemoryItem counts per category.
 */
@Composable
fun MemoryConstellationHeader(
    counts: Map<MemoryCategory, Int>,
    totalCount: Int,
    modifier: Modifier = Modifier,
) {
    val nodes = listOf(
        Triple(MemoryCategory.PREFERENCE, VioletAccent, Offset(0.18f, 0.30f)),
        Triple(MemoryCategory.ROUTINE, PeachAccent, Offset(0.82f, 0.28f)),
        Triple(MemoryCategory.CONTEXT, CyanAccent, Offset(0.22f, 0.76f)),
        Triple(MemoryCategory.CONTACT, MintAccent, Offset(0.80f, 0.74f)),
    )

    GlassSurfaceCard(
        modifier = modifier,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
        containerColor = Color.White,
        shape = RoundedCornerShape(26.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(148.dp),
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val center = Offset(size.width / 2f, size.height / 2f)
                nodes.forEach { (_, color, frac) ->
                    val pt = Offset(size.width * frac.x, size.height * frac.y)
                    drawLine(
                        color = color.copy(alpha = 0.26f),
                        start = center,
                        end = pt,
                        strokeWidth = 2.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                    drawCircle(
                        color = color.copy(alpha = 0.14f),
                        radius = 22.dp.toPx(),
                        center = pt,
                    )
                    drawCircle(
                        color = color,
                        radius = 6.dp.toPx(),
                        center = pt,
                    )
                }
                drawCircle(
                    color = BlueAccentSoft,
                    radius = 30.dp.toPx(),
                    center = center,
                )
                drawCircle(
                    color = BlueAccent.copy(alpha = 0.20f),
                    radius = 30.dp.toPx(),
                    center = center,
                    style = Stroke(width = 1.5.dp.toPx()),
                )
            }
            // Center total readout
            Column(
                modifier = Modifier.align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = "$totalCount",
                    style = MaterialTheme.typography.headlineSmall,
                    color = BlueAccent,
                )
                Text(
                    text = "ENTRIES",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            // Category labels positioned near outer nodes
            MemoryNodeChip(
                label = "Preference · ${counts[MemoryCategory.PREFERENCE] ?: 0}",
                color = VioletAccent,
                modifier = Modifier.align(Alignment.TopStart),
            )
            MemoryNodeChip(
                label = "Routine · ${counts[MemoryCategory.ROUTINE] ?: 0}",
                color = PeachAccent,
                modifier = Modifier.align(Alignment.TopEnd),
            )
            MemoryNodeChip(
                label = "Context · ${counts[MemoryCategory.CONTEXT] ?: 0}",
                color = CyanAccent,
                modifier = Modifier.align(Alignment.BottomStart),
            )
            MemoryNodeChip(
                label = "Contact · ${counts[MemoryCategory.CONTACT] ?: 0}",
                color = MintAccent,
                modifier = Modifier.align(Alignment.BottomEnd),
            )
        }
    }
}

@Composable
private fun MemoryNodeChip(
    label: String,
    color: Color,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        color = color.copy(alpha = 0.10f),
        shape = RoundedCornerShape(50),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = color,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
        )
    }
}

/**
 * Product-style 2D smartwatch illustration with real battery arc (empty dashed ring when null).
 */
@Composable
fun WatchProductVisual(
    batteryPercent: Int?,
    state: OperationalState,
    isScanning: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val (stateFg, _) = operationalColors(state)
    val transition = rememberInfiniteTransition(label = "watch_radar")
    val radar by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(1700, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "radar_pulse",
    )

    Box(
        modifier = modifier.size(112.dp),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val c = Offset(size.width / 2f, size.height / 2f)
            if (isScanning) {
                drawCircle(
                    color = BlueAccent.copy(alpha = (1f - radar) * 0.32f),
                    radius = size.minDimension * (0.32f + radar * 0.22f),
                    center = c,
                    style = Stroke(width = 2.dp.toPx()),
                )
            }
            // Soft strap silhouettes
            val strapW = size.width * 0.34f
            val strapH = size.height * 0.22f
            drawRoundRect(
                color = Color(0xFFE7E3DC),
                topLeft = Offset(c.x - strapW / 2f, c.y - size.height * 0.46f),
                size = Size(strapW, strapH),
                cornerRadius = CornerRadius(10.dp.toPx(), 10.dp.toPx()),
            )
            drawRoundRect(
                color = Color(0xFFE7E3DC),
                topLeft = Offset(c.x - strapW / 2f, c.y + size.height * 0.24f),
                size = Size(strapW, strapH),
                cornerRadius = CornerRadius(10.dp.toPx(), 10.dp.toPx()),
            )
            // Watch body (brushed ivory-silver bezel)
            val caseR = size.minDimension * 0.32f
            drawCircle(
                color = Color(0xFFD9D5CE),
                radius = caseR + 3.dp.toPx(),
                center = c,
            )
            drawCircle(
                color = Color.White,
                radius = caseR,
                center = c,
            )
            // Crown
            drawRoundRect(
                color = Color(0xFFCBC6BE),
                topLeft = Offset(c.x + caseR + 1.dp.toPx(), c.y - 6.dp.toPx()),
                size = Size(5.dp.toPx(), 12.dp.toPx()),
                cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx()),
            )
            // Battery arc
            val arcR = caseR * 0.78f
            val topLeft = Offset(c.x - arcR, c.y - arcR)
            val arcSize = Size(arcR * 2f, arcR * 2f)
            drawArc(
                color = IvoryBorder,
                startAngle = -90f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(
                    width = 4.dp.toPx(),
                    cap = StrokeCap.Round,
                    pathEffect = if (batteryPercent == null) PathEffect.dashPathEffect(floatArrayOf(6f, 6f)) else null,
                ),
            )
            if (batteryPercent != null) {
                drawArc(
                    color = stateFg,
                    startAngle = -90f,
                    sweepAngle = 360f * (batteryPercent.coerceIn(0, 100) / 100f),
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round),
                )
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = batteryPercent?.let { "$it%" } ?: "—",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Box(
                modifier = Modifier
                    .padding(top = 2.dp)
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(stateFg),
            )
        }
    }
}

/**
 * Visual separation of On-Device Edge vs Cloud Reasoning vs Fallback tiers
 * driven strictly by actual HybridAiSubsystem state telemetry.
 */
@Composable
fun HybridRoutingVisual(
    subsystems: List<HybridAiSubsystem>,
    modifier: Modifier = Modifier,
) {
    val tierItems = listOf(
        Triple(AiRoutingTier.ON_DEVICE, MintAccent, MintAccentSoft),
        Triple(AiRoutingTier.CLOUD_REASONING, BlueAccent, BlueAccentSoft),
        Triple(AiRoutingTier.FALLBACK, PeachAccent, PeachAccentSoft),
    )

    GlassSurfaceCard(
        modifier = modifier,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
        shape = RoundedCornerShape(26.dp),
    ) {
        Text(
            text = "Intelligence Routing Layers",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(modifier = Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            tierItems.forEach { (tier, accent, soft) ->
                val matches = subsystems.filter { it.tier == tier }
                val activeState = when {
                    matches.any { it.state == OperationalState.CONNECTED } -> OperationalState.CONNECTED
                    matches.any { it.state == OperationalState.SIMULATED } -> OperationalState.SIMULATED
                    else -> OperationalState.UNAVAILABLE
                }
                val (fg, _) = operationalColors(activeState)
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(18.dp))
                        .background(soft)
                        .padding(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(fg),
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = when (tier) {
                            AiRoutingTier.ON_DEVICE -> "Edge"
                            AiRoutingTier.CLOUD_REASONING -> "Cloud"
                            AiRoutingTier.FALLBACK -> "Fallback"
                        },
                        style = MaterialTheme.typography.titleSmall,
                        color = accent,
                    )
                    Text(
                        text = "${matches.size} svc",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = activeState.label.take(5),
                        style = MaterialTheme.typography.labelSmall,
                        color = fg,
                    )
                }
            }
        }
    }
}

enum class BottomNavTab(
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String,
) {
    HOME("Home", Icons.Rounded.Home, Icons.Outlined.Home, "nav_home"),
    ASSISTANT("AI", AbyssLogo.Filled, AbyssLogo.Outlined, "nav_assistant"),
    VOICE("Voice", Icons.Rounded.GraphicEq, Icons.Rounded.GraphicEq, "nav_voice"),
    DEVICES("Devices", Icons.Rounded.Bluetooth, Icons.Outlined.Bluetooth, "nav_devices"),
    SETTINGS("Settings", Icons.Rounded.Settings, Icons.Outlined.Settings, "nav_settings"),
}

@Composable
fun CompanionBottomNav(
    selectedTab: BottomNavTab,
    onSelect: (BottomNavTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 520.dp),
            shape = RoundedCornerShape(32.dp),
            color = Color.White.copy(alpha = 0.96f),
            shadowElevation = 6.dp,
            border = BorderStroke(1.dp, IvoryBorder.copy(alpha = 0.85f)),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                BottomNavTab.entries.forEach { tab ->
                    val selected = tab == selectedTab
                    if (tab == BottomNavTab.VOICE) {
                        Box(
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .size(50.dp)
                                .clip(CircleShape)
                                .background(
                                    Brush.linearGradient(
                                        colors = listOf(BlueAccent, VioletAccent, CyanAccent),
                                    ),
                                )
                                .clickable { onSelect(tab) }
                                .testTag(tab.testTag),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = tab.selectedIcon,
                                contentDescription = tab.label,
                                tint = Color.White,
                                modifier = Modifier.size(24.dp),
                            )
                        }
                    } else {
                        val bgColor by animateColorAsState(
                            targetValue = if (selected) BlueAccentSoft else Color.Transparent,
                            animationSpec = tween(220),
                            label = "tab_bg",
                        )
                        val tint by animateColorAsState(
                            targetValue = if (selected) BlueAccent else MaterialTheme.colorScheme.onSurfaceVariant,
                            animationSpec = tween(220),
                            label = "tab_tint",
                        )
                        val pillPad by animateDpAsState(
                            targetValue = if (selected) 14.dp else 10.dp,
                            animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                            label = "tab_pad",
                        )
                        val interactionSource = remember { MutableInteractionSource() }
                        Column(
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .clip(RoundedCornerShape(22.dp))
                                .background(bgColor)
                                .clickable(
                                    interactionSource = interactionSource,
                                    indication = null,
                                ) { onSelect(tab) }
                                .padding(horizontal = pillPad, vertical = 7.dp)
                                .testTag(tab.testTag),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Icon(
                                imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                contentDescription = tab.label,
                                tint = tint,
                                modifier = Modifier.size(21.dp),
                            )
                            Text(
                                text = tab.label,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                ),
                                color = tint,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
    }
}

fun categoryAccentPair(category: MemoryCategory): Pair<Color, Color> = when (category) {
    MemoryCategory.PREFERENCE -> VioletAccent to VioletAccentSoft
    MemoryCategory.ROUTINE -> PeachAccent to PeachAccentSoft
    MemoryCategory.CONTEXT -> CyanAccent to CyanAccentSoft
    MemoryCategory.CONTACT -> MintAccent to MintAccentSoft
}

fun tierAccentPair(tier: AiRoutingTier): Pair<Color, Color> = when (tier) {
    AiRoutingTier.ON_DEVICE -> MintAccent to MintAccentSoft
    AiRoutingTier.CLOUD_REASONING -> BlueAccent to BlueAccentSoft
    AiRoutingTier.FALLBACK -> PeachAccent to PeachAccentSoft
}
