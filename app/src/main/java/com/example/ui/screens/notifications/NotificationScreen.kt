package com.example.ui.screens.notifications

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DoneAll
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.service.CompanionNotificationListenerService
import com.example.domain.model.OperationalState
import com.example.domain.model.WatchNotificationItem
import com.example.ui.components.CompanionTopHeader
import com.example.ui.components.GlassSurfaceCard
import com.example.ui.components.HeaderCircleIconButton
import com.example.ui.components.SectionLabel
import com.example.ui.components.StatusBadge
import com.example.ui.components.formatTimestamp
import com.example.ui.theme.BlueAccent
import com.example.ui.theme.BlueAccentSoft
import com.example.ui.theme.CoralAccent
import com.example.ui.theme.CoralAccentSoft
import com.example.ui.theme.CyanAccent
import com.example.ui.theme.CyanAccentSoft
import com.example.ui.theme.IvoryBorder
import com.example.ui.theme.MintAccent
import com.example.ui.theme.MintAccentSoft
import com.example.ui.theme.PeachAccent
import com.example.ui.theme.PeachAccentSoft
import com.example.ui.theme.VioletAccent
import com.example.ui.theme.VioletAccentSoft

@Composable
fun NotificationScreen(
    onBack: () -> Unit,
    viewModel: NotificationViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshListenerStatus()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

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
                title = "Notifications",
                subtitle = "Phone & Mirrored Watch Alerts",
                state = state.aiServiceState,
                onBack = onBack,
                trailing = {
                    HeaderCircleIconButton(
                        icon = Icons.Rounded.Refresh,
                        contentDescription = stringResource(R.string.cd_refresh_status),
                        onClick = viewModel::syncNotifications,
                        modifier = Modifier.testTag("notification_sync_button"),
                    )
                },
            )

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 18.dp, end = 18.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // Notification Listener Access Card
                item {
                    GlassSurfaceCard(
                        shape = RoundedCornerShape(24.dp),
                        borderColor = (if (state.isListenerGranted) MintAccent else PeachAccent).copy(alpha = 0.25f),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    modifier = Modifier
                                        .size(38.dp)
                                        .clip(RoundedCornerShape(13.dp))
                                        .background(if (state.isListenerGranted) MintAccentSoft else PeachAccentSoft),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Security,
                                        contentDescription = null,
                                        tint = if (state.isListenerGranted) MintAccent else PeachAccent,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    text = "Android Notification Access",
                                    style = MaterialTheme.typography.titleSmall,
                                )
                            }
                            StatusBadge(
                                state = if (state.isListenerGranted) OperationalState.CONNECTED else OperationalState.UNAVAILABLE,
                                customLabel = if (state.isListenerGranted) "ACTIVE" else "DISABLED",
                            )
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = if (state.isListenerGranted) {
                                "CompanionNotificationListenerService is active. Incoming phone notifications mirror into this timeline."
                            } else {
                                "Notification mirroring is disabled. Grant notification access in Android Settings to mirror phone alerts."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (!state.isListenerGranted) {
                            Spacer(modifier = Modifier.height(10.dp))
                            Button(
                                onClick = {
                                    runCatching {
                                        context.startActivity(CompanionNotificationListenerService.getSettingsIntent(context))
                                    }
                                },
                                shape = RoundedCornerShape(50),
                                colors = ButtonDefaults.buttonColors(containerColor = PeachAccent),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("notification_grant_listener_button"),
                            ) {
                                Text("Open Notification Settings")
                            }
                        }
                    }
                }

                // AI Digest Summary Card
                item {
                    AnimatedVisibility(
                        visible = state.aiSummary != null,
                        enter = fadeIn() + expandVertically(),
                        exit = fadeOut() + shrinkVertically(),
                    ) {
                        state.aiSummary?.let { summary ->
                            GlassSurfaceCard(
                                containerColor = VioletAccentSoft,
                                borderColor = VioletAccent.copy(alpha = 0.25f),
                                elevation = 1.dp,
                                shape = RoundedCornerShape(24.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(
                                            imageVector = com.example.ui.components.AbyssLogo.Filled,
                                            contentDescription = null,
                                            tint = VioletAccent,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = "Abyss Notification Digest",
                                            style = MaterialTheme.typography.titleSmall,
                                            color = VioletAccent,
                                        )
                                    }
                                    IconButton(onClick = viewModel::dismissAiSummary) {
                                        Icon(Icons.Rounded.Close, "Dismiss", modifier = Modifier.size(18.dp))
                                    }
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = summary,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                        }
                    }
                }

                // Action Bar
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(
                            onClick = viewModel::summarizeWithAi,
                            shape = RoundedCornerShape(50),
                            colors = ButtonDefaults.buttonColors(containerColor = VioletAccent),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("notification_summarize_ai"),
                        ) {
                            Icon(com.example.ui.components.AbyssLogo.Filled, null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Digest", maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = viewModel::markAllRead,
                            shape = RoundedCornerShape(50),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("notification_mark_all_read"),
                        ) {
                            Icon(Icons.Rounded.DoneAll, null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Read All", maxLines = 1)
                        }
                    }
                }

                item {
                    SectionLabel("Alert Timeline (${state.notifications.size})")
                }

                if (state.notifications.isEmpty()) {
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
                                    .background(PeachAccentSoft),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.NotificationsActive,
                                    contentDescription = null,
                                    tint = PeachAccent,
                                    modifier = Modifier.size(30.dp),
                                )
                            }
                            Spacer(modifier = Modifier.height(12.dp))
                            Text(
                                text = "No Mirrored Notifications",
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.onBackground,
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "Phone alerts mirrored to your companion will appear here.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                } else {
                    items(state.notifications, key = { it.id }) { item ->
                        NotificationTimelineRow(
                            item = item,
                            onRead = { viewModel.markRead(item.id) },
                            onDelete = { viewModel.deleteNotification(item.id) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun NotificationTimelineRow(
    item: WatchNotificationItem,
    onRead: () -> Unit,
    onDelete: () -> Unit,
) {
    val palette = listOf(
        BlueAccent to BlueAccentSoft,
        VioletAccent to VioletAccentSoft,
        CyanAccent to CyanAccentSoft,
        MintAccent to MintAccentSoft,
        PeachAccent to PeachAccentSoft,
        CoralAccent to CoralAccentSoft,
    )
    val (accent, soft) = palette[(item.appName.hashCode().and(0x7fffffff)) % palette.size]

    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Column(
            modifier = Modifier
                .width(40.dp)
                .padding(top = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(soft),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = item.appName.firstOrNull()?.uppercase() ?: "A",
                    style = MaterialTheme.typography.titleSmall,
                    color = accent,
                )
            }
            Box(
                modifier = Modifier
                    .padding(top = 6.dp)
                    .width(2.dp)
                    .height(52.dp)
                    .background(IvoryBorder),
            )
        }
        Spacer(modifier = Modifier.width(10.dp))
        GlassSurfaceCard(
            modifier = Modifier.weight(1f),
            onClick = if (!item.isRead) onRead else null,
            borderColor = if (!item.isRead) accent.copy(alpha = 0.28f) else IvoryBorder,
            containerColor = if (!item.isRead) Color.White else Color.White.copy(alpha = 0.85f),
            shape = RoundedCornerShape(22.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = item.appName.uppercase(),
                    style = MaterialTheme.typography.labelSmall,
                    color = accent,
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    StatusBadge(state = item.sourceState)
                    if (!item.isRead) {
                        StatusBadge(state = OperationalState.CONNECTED, customLabel = "UNREAD")
                    }
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = item.title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = item.body,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = formatTimestamp(item.timestampMs),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedButton(
                    onClick = onDelete,
                    shape = RoundedCornerShape(50),
                    border = BorderStroke(1.dp, IvoryBorder),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                ) {
                    Text("Dismiss", style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}
