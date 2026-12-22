package com.example.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.example.domain.model.OperationalState
import com.example.ui.theme.StatusConnectedBgLight
import com.example.ui.theme.StatusConnectedLight
import com.example.ui.theme.StatusSimulatedBgLight
import com.example.ui.theme.StatusSimulatedLight
import com.example.ui.theme.StatusUnavailableBgLight
import com.example.ui.theme.StatusUnavailableLight

@Composable
fun operationalColors(state: OperationalState): Pair<Color, Color> = when (state) {
    OperationalState.CONNECTED -> StatusConnectedLight to StatusConnectedBgLight
    OperationalState.SIMULATED -> StatusSimulatedLight to StatusSimulatedBgLight
    OperationalState.UNAVAILABLE -> StatusUnavailableLight to StatusUnavailableBgLight
}

@Composable
fun StatusBadge(
    state: OperationalState,
    modifier: Modifier = Modifier,
    customLabel: String? = null,
) {
    val (fg, bg) = operationalColors(state)
    val shouldPulse = state == OperationalState.CONNECTED
    val pulseAlpha = if (shouldPulse) {
        val transition = rememberInfiniteTransition(label = "status_dot_pulse")
        val alpha by transition.animateFloat(
            initialValue = 1f,
            targetValue = 0.45f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1200, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "dot_alpha",
        )
        alpha
    } else {
        1f
    }

    Surface(
        modifier = modifier,
        color = bg,
        shape = RoundedCornerShape(50),
        border = BorderStroke(1.dp, fg.copy(alpha = 0.22f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .alpha(pulseAlpha)
                    .clip(CircleShape)
                    .background(fg),
            )
            Text(
                text = customLabel ?: state.label,
                style = MaterialTheme.typography.labelSmall,
                color = fg,
                maxLines = 1,
            )
        }
    }
}

@Composable
fun PastelPillTag(
    text: String,
    accent: Color,
    container: Color,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        color = container,
        shape = RoundedCornerShape(50),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = accent,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}
