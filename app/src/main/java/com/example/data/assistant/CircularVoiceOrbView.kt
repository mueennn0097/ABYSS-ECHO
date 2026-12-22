package com.example.data.assistant

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.os.SystemClock
import android.view.View
import com.example.domain.model.VoiceSessionPhase
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Pure circular animated Abyss event-horizon voice orb rendered directly on Canvas
 * inside the floating bottom assistant overlay. Features a deep obsidian void core,
 * 3D tilted front/back accretion ellipses, bloomed orbiting energy ribbons, a 24-filament
 * voice-reactive liquid halo, staggered tide ripples, and twinkling drifting motes —
 * with NO microphone icon or symbol.
 */
class CircularVoiceOrbView(context: Context) : View(context) {

    private var phase: VoiceSessionPhase = VoiceSessionPhase.IDLE
    private var targetAudioBoost: Float = 0f
    private var smoothedAudioBoost: Float = 0f
    private var isAnimating: Boolean = false
    private var lastFrameMs: Long = SystemClock.uptimeMillis()
    private var angleRad: Float = 0f
    private var slowAngleRad: Float = 0f
    private var rippleProgress: Float = 0f
    private var breathePhase: Float = 0f

    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val dashedRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val spokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val currentPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val motePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val corePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val coreRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val arcRect = RectF()
    private val e1Rect = RectF()
    private val e2Rect = RectF()
    private val dashIntervals = FloatArray(2)

    private val currentSpecs = arrayOf(
        CurrentSpec(ABYSS_INDIGO, 0.0f, 0.98f),
        CurrentSpec(ABYSS_BLUE, 1.25f, 0.92f),
        CurrentSpec(ABYSS_CYAN, 2.50f, 0.86f),
        CurrentSpec(ABYSS_VIOLET, 3.75f, 0.88f),
        CurrentSpec(ABYSS_TEAL, 5.00f, 0.82f),
    )

    private val moteColors = intArrayOf(
        ABYSS_CYAN,
        ABYSS_VIOLET,
        ABYSS_BLUE,
        ABYSS_TEAL,
    )

    init {
        setLayerType(LAYER_TYPE_HARDWARE, null)
        contentDescription = "Abyss voice assistant orb"
        isClickable = true
        isFocusable = true
    }

    fun applyState(
        newPhase: VoiceSessionPhase,
        rmsLevel: Float,
        speechEnergy: Float,
    ) {
        phase = newPhase
        targetAudioBoost = when (newPhase) {
            VoiceSessionPhase.LISTENING -> (rmsLevel.coerceIn(0f, 10f) / 10f) * 0.24f
            VoiceSessionPhase.SPEAKING -> speechEnergy.coerceIn(0f, 1f) * 0.20f
            VoiceSessionPhase.WAKE_WORD_DETECTED -> 0.14f
            VoiceSessionPhase.PROCESSING -> 0.08f
            else -> 0f
        }
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        isAnimating = true
        lastFrameMs = SystemClock.uptimeMillis()
        postInvalidateOnAnimation()
    }

    override fun onDetachedFromWindow() {
        isAnimating = false
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val now = SystemClock.uptimeMillis()
        val dtSec = ((now - lastFrameMs).coerceIn(0L, 64L)) / 1000f
        lastFrameMs = now

        val cycleSec = when (phase) {
            VoiceSessionPhase.WAKE_WORD_DETECTED -> 1.15f
            VoiceSessionPhase.LISTENING -> 2.0f
            VoiceSessionPhase.PROCESSING -> 1.25f
            VoiceSessionPhase.SPEAKING -> 1.75f
            VoiceSessionPhase.ERROR,
            VoiceSessionPhase.UNAVAILABLE,
            -> 9.5f
            VoiceSessionPhase.IDLE -> 6.4f
        }
        val twoPi = (2.0 * PI).toFloat()
        angleRad = (angleRad + (twoPi / cycleSec) * dtSec) % twoPi
        slowAngleRad = (slowAngleRad + (twoPi / (cycleSec * 2.1f)) * dtSec) % twoPi
        val rippleSec = if (phase == VoiceSessionPhase.IDLE) 2.6f else 1.35f
        rippleProgress = (rippleProgress + dtSec / rippleSec) % 1f
        breathePhase = (breathePhase + (twoPi / (cycleSec * 0.9f)) * dtSec) % twoPi
        smoothedAudioBoost += (targetAudioBoost - smoothedAudioBoost) * (dtSec * 12f).coerceIn(0.08f, 1f)

        val density = resources.displayMetrics.density
        val cx = width / 2f
        val cy = height / 2f
        val minDim = min(width, height).toFloat()
        if (minDim <= 0f) return

        val breathe = 1f + sin(breathePhase) * 0.04f
        val baseR = minDim * 0.28f * (breathe + smoothedAudioBoost * 0.85f)
        val coreR = baseR * 0.78f
        val muted = phase == VoiceSessionPhase.ERROR || phase == VoiceSessionPhase.UNAVAILABLE
        val isActivePhase = !muted && phase != VoiceSessionPhase.IDLE
        val deg = angleRad * 180f / PI.toFloat()

        val primaryGlow = when {
            muted -> ABYSS_CRIMSON
            phase == VoiceSessionPhase.SPEAKING -> ABYSS_TEAL
            phase == VoiceSessionPhase.WAKE_WORD_DETECTED || phase == VoiceSessionPhase.PROCESSING -> ABYSS_VIOLET
            else -> ABYSS_CYAN
        }
        val secondaryGlow = when {
            muted -> ABYSS_AMBER
            phase == VoiceSessionPhase.SPEAKING -> ABYSS_CYAN
            phase == VoiceSessionPhase.PROCESSING -> ABYSS_CYAN
            else -> ABYSS_BLUE
        }

        val tilt1 = -24f + sin(slowAngleRad) * 7f
        val tilt2 = 34f + cos(slowAngleRad) * 6f
        val ellipse1W = minDim * (0.45f + smoothedAudioBoost * 0.06f)
        val ellipse1H = ellipse1W * 0.36f
        val ellipse2W = minDim * (0.42f + smoothedAudioBoost * 0.05f)
        val ellipse2H = ellipse2W * 0.44f
        e1Rect.set(cx - ellipse1W, cy - ellipse1H, cx + ellipse1W, cy + ellipse1H)
        e2Rect.set(cx - ellipse2W, cy - ellipse2H, cx + ellipse2W, cy + ellipse2H)

        // 1. Deep outer ambient shadow halo (grounds the void orb over any app wallpaper)
        val haloRadius = minDim * 0.495f
        val haloColors = when {
            muted -> intArrayOf(
                withAlpha(ABYSS_CRIMSON, 0.44f),
                withAlpha(ABYSS_MIDNIGHT, 0.22f),
                Color.TRANSPARENT,
            )
            phase == VoiceSessionPhase.SPEAKING -> intArrayOf(
                withAlpha(ABYSS_TEAL, 0.52f),
                withAlpha(ABYSS_INDIGO, 0.28f),
                Color.TRANSPARENT,
            )
            phase == VoiceSessionPhase.WAKE_WORD_DETECTED -> intArrayOf(
                withAlpha(ABYSS_VIOLET, 0.60f),
                withAlpha(ABYSS_CYAN, 0.32f),
                Color.TRANSPARENT,
            )
            else -> intArrayOf(
                withAlpha(ABYSS_INDIGO, 0.52f),
                withAlpha(ABYSS_BLUE, 0.24f),
                Color.TRANSPARENT,
            )
        }
        haloPaint.shader = RadialGradient(cx, cy, haloRadius, haloColors, null, Shader.TileMode.CLAMP)
        canvas.drawCircle(cx, cy, haloRadius, haloPaint)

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
            phase == VoiceSessionPhase.LISTENING -> 0.46f + smoothedAudioBoost * 0.6f
            phase == VoiceSessionPhase.SPEAKING -> 0.38f + smoothedAudioBoost * 0.65f
            phase == VoiceSessionPhase.PROCESSING -> 0.28f
            else -> 0.20f
        }
        for (w in 0 until waveCount) {
            val p = (rippleProgress + w.toFloat() / waveCount) % 1f
            val boostScale = 1f + smoothedAudioBoost * 0.42f
            val r = (minDim * (0.25f + p * 0.22f) * boostScale).coerceAtMost(minDim * 0.485f)
            val alpha = (1f - p) * (1f - p * 0.2f) * waveAlphaScale
            ringPaint.strokeWidth = 4.2f * density
            ringPaint.color = withAlpha(primaryGlow, alpha * 0.35f)
            canvas.drawCircle(cx, cy, r, ringPaint)

            ringPaint.strokeWidth = 1.3f * density
            ringPaint.color = withAlpha(if (w % 2 == 0) primaryGlow else secondaryGlow, alpha.coerceIn(0f, 0.85f))
            canvas.drawCircle(cx, cy, r, ringPaint)
        }

        // 3. Swirling bioluminescent plasma currents behind the event horizon
        val currentAlpha = when {
            muted -> 0.32f
            phase == VoiceSessionPhase.IDLE -> 0.58f
            else -> 0.82f
        }
        val orbitDist = baseR * when (phase) {
            VoiceSessionPhase.WAKE_WORD_DETECTED,
            VoiceSessionPhase.LISTENING,
            -> 0.38f
            VoiceSessionPhase.SPEAKING -> 0.34f
            VoiceSessionPhase.PROCESSING -> 0.32f
            else -> 0.24f
        }
        currentSpecs.forEachIndexed { idx, spec ->
            val color = when (idx) {
                1 -> if (muted) ABYSS_CRIMSON else spec.color
                2 -> primaryGlow
                3 -> if (muted) ABYSS_AMBER else spec.color
                4 -> secondaryGlow
                else -> spec.color
            }
            val theta = angleRad * (if (idx % 2 == 0) 1f else -1f) + spec.offsetAngle
            val lx = cx + cos(theta) * orbitDist
            val ly = cy + sin(theta * 1.12f) * orbitDist * 0.88f
            val r = baseR * spec.radiusFactor
            currentPaint.shader = RadialGradient(
                lx,
                ly,
                r,
                intArrayOf(
                    withAlpha(color, currentAlpha),
                    withAlpha(color, currentAlpha * 0.16f),
                    Color.TRANSPARENT,
                ),
                null,
                Shader.TileMode.CLAMP,
            )
            canvas.drawCircle(lx, ly, r, currentPaint)
        }

        // 4. Delicate 24-filament liquid radial halo reacting organically to voice/speech energy
        if (!muted) {
            val spokeCount = 24
            val spokeInner = coreR * 1.09f
            val maxSpokeLen = minDim * when (phase) {
                VoiceSessionPhase.LISTENING -> 0.055f + smoothedAudioBoost * 0.28f
                VoiceSessionPhase.SPEAKING -> 0.050f + smoothedAudioBoost * 0.26f
                VoiceSessionPhase.WAKE_WORD_DETECTED -> 0.075f
                VoiceSessionPhase.PROCESSING -> 0.048f
                else -> 0.022f
            }
            spokePaint.strokeWidth = (if (isActivePhase) 1.7f else 1.2f) * density
            for (i in 0 until spokeCount) {
                val theta = (i.toFloat() / spokeCount) * twoPi + slowAngleRad * 0.5f
                val wave = 0.45f + 0.55f * abs(sin(theta * 3f - angleRad * 2f))
                val len = maxSpokeLen * wave
                val cosT = cos(theta)
                val sinT = sin(theta)
                val spokeAlpha = (if (isActivePhase) 0.52f else 0.22f) * (0.5f + 0.5f * wave)
                spokePaint.color = withAlpha(if (i % 2 == 0) primaryGlow else secondaryGlow, spokeAlpha)
                canvas.drawLine(
                    cx + cosT * spokeInner,
                    cy + sinT * spokeInner,
                    cx + cosT * (spokeInner + len),
                    cy + sinT * (spokeInner + len),
                    spokePaint,
                )
            }
        }

        // 5. Tilted 3D elliptical accretion orbits — BACK half (behind void core)
        canvas.save()
        canvas.rotate(tilt1, cx, cy)
        arcPaint.strokeWidth = (if (isActivePhase) 2.2f else 1.5f) * density
        arcPaint.shader = LinearGradient(
            cx - ellipse1W,
            cy,
            cx + ellipse1W,
            cy,
            intArrayOf(Color.TRANSPARENT, withAlpha(secondaryGlow, 0.45f), withAlpha(primaryGlow, 0.55f), Color.TRANSPARENT),
            null,
            Shader.TileMode.CLAMP,
        )
        canvas.drawArc(e1Rect, 180f, 180f, false, arcPaint)
        arcPaint.shader = null
        canvas.restore()

        canvas.save()
        canvas.rotate(tilt2, cx, cy)
        dashIntervals[0] = 10f * density
        dashIntervals[1] = 12f * density
        dashedRingPaint.strokeWidth = 1.2f * density
        dashedRingPaint.color = withAlpha(if (muted) ABYSS_AMBER else ABYSS_VIOLET, if (isActivePhase) 0.34f else 0.18f)
        dashedRingPaint.pathEffect = DashPathEffect(dashIntervals, -angleRad * 22f)
        canvas.drawArc(e2Rect, 180f, 180f, false, dashedRingPaint)
        canvas.restore()

        // 6. Rotating bloomed accretion ribbons hugging the event horizon (Canvas-rotated gradient!)
        val rimR = coreR * 1.07f
        arcRect.set(cx - rimR, cy - rimR, cx + rimR, cy + rimR)
        val ribbonSweep = (if (phase == VoiceSessionPhase.PROCESSING) 210f else 160f) + sin(angleRad * 2f) * 24f
        val ribbonCoreWidth = when (phase) {
            VoiceSessionPhase.PROCESSING -> 3.0f * density
            VoiceSessionPhase.WAKE_WORD_DETECTED -> 2.8f * density
            VoiceSessionPhase.LISTENING, VoiceSessionPhase.SPEAKING -> (2.2f + smoothedAudioBoost * 6f) * density
            else -> 1.8f * density
        }
        val sweepColors = if (muted) {
            intArrayOf(Color.TRANSPARENT, ABYSS_CRIMSON, ABYSS_AMBER, ABYSS_CRIMSON, Color.TRANSPARENT)
        } else {
            intArrayOf(Color.TRANSPARENT, ABYSS_BLUE, primaryGlow, withAlpha(Color.WHITE, 0.85f), secondaryGlow, ABYSS_VIOLET, Color.TRANSPARENT)
        }

        canvas.save()
        canvas.rotate(deg, cx, cy)
        val sweepShader = SweepGradient(cx, cy, sweepColors, null)
        // Soft outer bloom stroke
        arcPaint.shader = sweepShader
        arcPaint.alpha = ((if (isActivePhase) 0.42f else 0.25f) * 255f).toInt()
        arcPaint.strokeWidth = ribbonCoreWidth * 2.5f
        canvas.drawArc(arcRect, 0f, ribbonSweep, false, arcPaint)
        // Crisp luminous ribbon core
        arcPaint.alpha = 255
        arcPaint.strokeWidth = ribbonCoreWidth
        canvas.drawArc(arcRect, 0f, ribbonSweep, false, arcPaint)
        canvas.restore()

        // Counter-rotating secondary filament
        val outerArcR = coreR * 1.19f
        arcRect.set(cx - outerArcR, cy - outerArcR, cx + outerArcR, cy + outerArcR)
        canvas.save()
        canvas.rotate(-deg * 1.2f + 140f, cx, cy)
        arcPaint.shader = SweepGradient(
            cx,
            cy,
            intArrayOf(Color.TRANSPARENT, withAlpha(secondaryGlow, 0.2f), primaryGlow, Color.TRANSPARENT),
            null,
        )
        arcPaint.alpha = ((if (isActivePhase) 0.85f else 0.48f) * 255f).toInt()
        arcPaint.strokeWidth = 1.6f * density
        val secondarySweep = (if (phase == VoiceSessionPhase.PROCESSING) 135f else 95f) + cos(angleRad * 2f) * 18f
        canvas.drawArc(arcRect, 0f, secondarySweep, false, arcPaint)
        arcPaint.alpha = 255
        arcPaint.shader = null
        canvas.restore()

        // 7. Deep obsidian void event-horizon core with subtle internal lensing sheen
        corePaint.shader = RadialGradient(
            cx,
            cy,
            coreR,
            intArrayOf(
                ABYSS_VOID,
                ABYSS_VOID,
                ABYSS_MIDNIGHT,
                withAlpha(primaryGlow, if (muted) 0.48f else 0.62f),
            ),
            floatArrayOf(0f, 0.56f, 0.83f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(cx, cy, coreR, corePaint)

        // Subtle upper-left specular depth crescent
        val sheenX = cx - coreR * 0.30f
        val sheenY = cy - coreR * 0.32f
        val sheenR = coreR * 0.62f
        sheenPaint.shader = RadialGradient(
            sheenX,
            sheenY,
            sheenR,
            intArrayOf(
                withAlpha(Color.WHITE, 0.16f),
                withAlpha(primaryGlow, 0.10f),
                Color.TRANSPARENT,
            ),
            null,
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(sheenX, sheenY, sheenR, sheenPaint)

        // Crisp razor-thin event-horizon inner border
        coreRimPaint.strokeWidth = 1.4f * density
        coreRimPaint.shader = LinearGradient(
            cx - coreR,
            cy - coreR,
            cx + coreR,
            cy + coreR,
            intArrayOf(
                withAlpha(primaryGlow, 0.86f),
                withAlpha(secondaryGlow, 0.45f),
                withAlpha(Color.WHITE, 0.22f),
            ),
            null,
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(cx, cy, coreR, coreRimPaint)

        // 8. Tilted 3D elliptical accretion orbits — FRONT crossing arc (real 3D wrap!)
        canvas.save()
        canvas.rotate(tilt1, cx, cy)
        arcPaint.strokeWidth = (if (isActivePhase) 5.0f else 3.6f) * density
        arcPaint.shader = LinearGradient(
            cx - ellipse1W,
            cy,
            cx + ellipse1W,
            cy,
            intArrayOf(Color.TRANSPARENT, withAlpha(primaryGlow, 0.32f), withAlpha(secondaryGlow, 0.36f), Color.TRANSPARENT),
            null,
            Shader.TileMode.CLAMP,
        )
        canvas.drawArc(e1Rect, 0f, 180f, false, arcPaint)

        arcPaint.strokeWidth = (if (isActivePhase) 2.0f else 1.4f) * density
        arcPaint.shader = LinearGradient(
            cx - ellipse1W,
            cy,
            cx + ellipse1W,
            cy,
            intArrayOf(
                Color.TRANSPARENT,
                withAlpha(primaryGlow, if (isActivePhase) 0.88f else 0.56f),
                withAlpha(Color.WHITE, if (isActivePhase) 0.65f else 0.30f),
                withAlpha(secondaryGlow, if (isActivePhase) 0.82f else 0.48f),
                Color.TRANSPARENT,
            ),
            null,
            Shader.TileMode.CLAMP,
        )
        canvas.drawArc(e1Rect, 0f, 180f, false, arcPaint)
        arcPaint.shader = null
        canvas.restore()

        canvas.save()
        canvas.rotate(tilt2, cx, cy)
        arcPaint.strokeWidth = 1.1f * density
        arcPaint.shader = LinearGradient(
            cx - ellipse2W,
            cy,
            cx + ellipse2W,
            cy,
            intArrayOf(
                Color.TRANSPARENT,
                withAlpha(if (muted) ABYSS_AMBER else ABYSS_VIOLET, if (isActivePhase) 0.58f else 0.30f),
                Color.TRANSPARENT,
            ),
            null,
            Shader.TileMode.CLAMP,
        )
        canvas.drawArc(e2Rect, 12f, 156f, false, arcPaint)
        arcPaint.shader = null
        canvas.restore()

        // 9. Multi-depth twinkling abyssal motes drifting on varied elliptical paths
        val moteCount = 10
        for (i in 0 until moteCount) {
            val speedFactor = if (i % 2 == 0) 1f else -0.78f
            val orbitFrac = 0.36f + (i % 4) * 0.032f
            val theta = angleRad * speedFactor + i * (twoPi / moteCount)
            val rx = minDim * orbitFrac
            val ry = rx * (0.72f + (i % 3) * 0.12f)
            val px = cx + cos(theta) * rx
            val py = cy + sin(theta) * ry
            val twinkle = 0.38f + 0.62f * abs(sin(angleRad * 2f + i * 1.1f))
            val moteAlpha = twinkle * (if (isActivePhase) 0.92f else 0.45f)
            val moteR = ((1.2f + (i % 3) * 0.7f) + (if (isActivePhase) smoothedAudioBoost * 5.5f else 0f)) * density
            val mColor = if (muted) {
                if (i % 2 == 0) ABYSS_CRIMSON else ABYSS_AMBER
            } else {
                moteColors[i % moteColors.size]
            }
            motePaint.color = withAlpha(mColor, moteAlpha * 0.32f)
            canvas.drawCircle(px, py, moteR * 2.4f, motePaint)
            motePaint.color = withAlpha(mColor, moteAlpha)
            canvas.drawCircle(px, py, moteR, motePaint)
        }

        if (isAnimating) {
            postInvalidateOnAnimation()
        }
    }

    private fun withAlpha(color: Int, alphaFraction: Float): Int {
        val a = (alphaFraction.coerceIn(0f, 1f) * 255f).toInt()
        return (a shl 24) or (color and 0x00FFFFFF)
    }

    private data class CurrentSpec(
        val color: Int,
        val offsetAngle: Float,
        val radiusFactor: Float,
    )

    companion object {
        private const val ABYSS_VOID = 0xFF02040A.toInt()
        private const val ABYSS_MIDNIGHT = 0xFF060C1D.toInt()
        private const val ABYSS_INDIGO = 0xFF1A2258.toInt()
        private const val ABYSS_BLUE = 0xFF1F6FEB.toInt()
        private const val ABYSS_CYAN = 0xFF22D3EE.toInt()
        private const val ABYSS_TEAL = 0xFF14B8A6.toInt()
        private const val ABYSS_VIOLET = 0xFF7C3AED.toInt()
        private const val ABYSS_CRIMSON = 0xFFB91C4A.toInt()
        private const val ABYSS_AMBER = 0xFFD97706.toInt()
    }
}
