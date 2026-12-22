package com.example.ui.screens.hybrid

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.domain.model.HybridAiSubsystem
import com.example.ui.components.CompanionTopHeader
import com.example.ui.components.GlassSurfaceCard
import com.example.ui.components.HeaderCircleIconButton
import com.example.ui.components.HybridRoutingVisual
import com.example.ui.components.PastelPillTag
import com.example.ui.components.SectionLabel
import com.example.ui.components.StatusBadge
import com.example.ui.components.tierAccentPair
import com.example.ui.theme.BlueAccent
import com.example.ui.theme.BlueAccentSoft

@Composable
fun HybridAiStatusScreen(
    onBack: () -> Unit,
    viewModel: HybridAiViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 720.dp),
        ) {
            CompanionTopHeader(
                title = "AI & System Status",
                subtitle = "Abyss, Wake Word, Audio & Role",
                state = state.aiServiceState,
                onBack = onBack,
                trailing = {
                    HeaderCircleIconButton(
                        icon = Icons.Rounded.Refresh,
                        contentDescription = stringResource(R.string.cd_refresh_status),
                        onClick = viewModel::refreshStatus,
                        modifier = Modifier.testTag("hybrid_refresh_button"),
                    )
                },
            )

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 18.dp, end = 18.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                item {
                    HybridRoutingVisual(subsystems = state.subsystems)
                }

                item {
                    SectionLabel("Active Subsystems & Routing Tiers")
                }

                if (state.subsystems.isEmpty()) {
                    item {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 44.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(64.dp)
                                    .clip(CircleShape)
                                    .background(BlueAccentSoft),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Hub,
                                    contentDescription = null,
                                    tint = BlueAccent,
                                    modifier = Modifier.size(30.dp),
                                )
                            }
                            Spacer(modifier = Modifier.height(12.dp))
                            Text(
                                text = "No Subsystem Telemetry Available",
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.onBackground,
                            )
                        }
                    }
                } else {
                    items(state.subsystems) { subsystem ->
                        SubsystemCard(subsystem = subsystem)
                    }
                }
            }
        }
    }
}

@Composable
private fun SubsystemCard(subsystem: HybridAiSubsystem) {
    val (accent, soft) = tierAccentPair(subsystem.tier)
    GlassSurfaceCard(
        borderColor = accent.copy(alpha = 0.22f),
        shape = RoundedCornerShape(24.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            PastelPillTag(
                text = subsystem.tier.displayName.uppercase(),
                accent = accent,
                container = soft,
            )
            StatusBadge(state = subsystem.state)
        }
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = subsystem.name,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(modifier = Modifier.height(3.dp))
        Text(
            text = subsystem.detail,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        subsystem.latencyMs?.let { latency ->
            Spacer(modifier = Modifier.height(10.dp))
            PastelPillTag(
                text = "LATENCY · ${latency} ms",
                accent = accent,
                container = soft,
            )
        }
    }
}
