package com.example.ui.screens.assistant

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.domain.model.AssistantMessage
import com.example.domain.model.CommsChannel
import com.example.domain.model.OperationalState
import com.example.domain.model.VoiceSessionPhase
import com.example.ui.components.AbyssLogo
import com.example.ui.components.CentralIntelligenceOrb
import com.example.ui.components.CompanionTopHeader
import com.example.ui.components.ConfirmationActionDialog
import com.example.ui.components.HeaderCircleIconButton
import com.example.ui.components.StateNoticeBanner
import com.example.ui.components.StatusBadge
import com.example.ui.components.formatTimestamp
import com.example.ui.theme.AbyssCyan
import com.example.ui.theme.AbyssIndigo
import com.example.ui.theme.AbyssVoid
import com.example.ui.theme.BlueAccent
import com.example.ui.theme.BlueAccentSoft
import com.example.ui.theme.CyanAccent
import com.example.ui.theme.IvoryBorder
import com.example.ui.theme.VioletAccent
import com.example.ui.theme.VioletAccentSoft

private val quickPrompts = listOf(
    "Check phone battery status",
    "Summarize my notifications",
    "Remind me in 10 minutes to stretch",
    "Find contact Alex",
    "Call Rahul",
    "Start voice conversation",
)

@Composable
fun AssistantScreen(
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
    viewModel: AssistantViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    val lifecycleOwner = LocalLifecycleOwner.current

    val contactsPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        viewModel.refreshPermissions()
        if (granted) {
            viewModel.retryLastContactsPrompt()
        }
    }

    val callPhonePermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { _ ->
        viewModel.refreshPermissions()
        // Proceeds cleanly: places ACTION_CALL if granted, or opens pre-filled Phone Dialer if denied
        viewModel.confirmPendingDispatch()
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { _ ->
        viewModel.refreshPermissions()
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshPermissions()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    state.pendingCommsRequest?.let { pending ->
        val actionLabel = when (pending.channel) {
            CommsChannel.DIRECT_CALL -> "Call Now"
            CommsChannel.PHONE_DIALER -> "Open Dialer"
            CommsChannel.SMS_COMPOSER -> "Open SMS App"
            CommsChannel.WHATSAPP -> "Open WhatsApp"
        }
        val detail = when (pending.channel) {
            CommsChannel.DIRECT_CALL -> if (state.permissionsSummary.hasCallPhone) {
                "Place a direct call to ${pending.destination}?"
            } else {
                "Grant Phone permission to place a direct call to ${pending.destination}, or deny to open Android's pre-filled Phone Dialer instead."
            }
            CommsChannel.PHONE_DIALER -> "Open Android Phone Dialer for ${pending.destination}? No call is placed until you tap Call."
            CommsChannel.SMS_COMPOSER -> "Open your SMS app to ${pending.destination} with drafted text? The message will NOT be sent automatically."
            CommsChannel.WHATSAPP -> "Open WhatsApp to ${pending.destination}? The message will NOT be sent automatically."
        }
        ConfirmationActionDialog(
            title = "Confirm ${pending.channel.displayName}: ${pending.recipientName}",
            body = detail,
            confirmLabel = actionLabel,
            onConfirm = {
                if (pending.channel == CommsChannel.DIRECT_CALL && !state.permissionsSummary.hasCallPhone) {
                    callPhonePermissionLauncher.launch(Manifest.permission.CALL_PHONE)
                } else {
                    viewModel.confirmPendingDispatch()
                }
            },
            onDismiss = viewModel::dismissPendingDispatch,
        )
    }

    if (state.contactChoices.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = viewModel::dismissContactChoices,
            title = { Text("Choose Contact") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Multiple matches found. Select which number to use:",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    state.contactChoices.forEach { option ->
                        OutlinedButton(
                            onClick = { viewModel.selectContactChoice(option) },
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("assistant_contact_choice_item"),
                        ) {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                Text(option.name, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    "${option.label} · ${option.phoneNumber}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = viewModel::dismissContactChoices) {
                    Text("Cancel")
                }
            },
        )
    }

    LaunchedEffect(state.messages.size, state.isSending, state.streamingReply.length) {
        val lastIdx = state.messages.lastIndex
        if (lastIdx >= 0) {
            listState.animateScrollToItem(lastIdx)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .imePadding(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 720.dp),
        ) {
            CompanionTopHeader(
                title = "AI Assistant",
                subtitle = "Abyss Cloud · ${state.connectivity.transportLabel}",
                state = state.aiServiceStatus.state,
                onBack = onBack,
                trailing = {
                    HeaderCircleIconButton(
                        icon = Icons.Rounded.DeleteOutline,
                        contentDescription = "Clear conversation",
                        onClick = viewModel::clearThread,
                        enabled = state.messages.isNotEmpty(),
                        modifier = Modifier.testTag("assistant_clear_button"),
                    )
                },
            )

            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (!state.connectivity.hasUsableInternet) {
                    item {
                        StateNoticeBanner(
                            state = OperationalState.UNAVAILABLE,
                            title = state.connectivity.level.displayLabel,
                            body = stringResource(R.string.offline_ai_message),
                            actionLabel = "Recheck",
                            onAction = viewModel::refreshConnectivity,
                        )
                    }
                } else if (state.aiServiceStatus.state == OperationalState.UNAVAILABLE) {
                    item {
                        StateNoticeBanner(
                            state = state.aiServiceStatus.state,
                            title = "Abyss temporarily unavailable",
                            body = state.aiServiceStatus.message,
                            actionLabel = "Settings",
                            onAction = onOpenSettings,
                        )
                    }
                }

                state.pendingContactsRetryPrompt?.let {
                    item {
                        StateNoticeBanner(
                            state = OperationalState.UNAVAILABLE,
                            title = "Contacts Permission Needed",
                            body = "Allow Contacts access so Abyss Echo can look up phone numbers by name for calling or messaging.",
                            actionLabel = "Grant & Retry",
                            onAction = { contactsPermissionLauncher.launch(Manifest.permission.READ_CONTACTS) },
                        )
                    }
                }

                if (state.promptNotificationForReminder &&
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    !state.permissionsSummary.hasNotifications
                ) {
                    item {
                        StateNoticeBanner(
                            state = OperationalState.SIMULATED,
                            title = "Allow Reminder Notifications",
                            body = "Notifications permission is off. Allow it so scheduled reminders appear when triggered.",
                            actionLabel = "Allow",
                            onAction = { notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) },
                        )
                    }
                }

                state.actionStatusNote?.let { note ->
                    item {
                        StateNoticeBanner(
                            state = if (state.actionStatusIsError) OperationalState.UNAVAILABLE else OperationalState.CONNECTED,
                            title = if (state.actionStatusIsError) "Action Notice" else "Action Dispatched",
                            body = note,
                            actionLabel = "Dismiss",
                            onAction = viewModel::dismissActionStatus,
                        )
                    }
                }

                if (state.messages.isEmpty()) {
                    item {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 28.dp, horizontal = 12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            CentralIntelligenceOrb(
                                phase = if (state.connectivity.hasUsableInternet) {
                                    VoiceSessionPhase.IDLE
                                } else {
                                    VoiceSessionPhase.UNAVAILABLE
                                },
                                size = 148.dp,
                            ) {
                                Icon(
                                    imageVector = AbyssLogo.Filled,
                                    contentDescription = null,
                                    tint = if (state.connectivity.hasUsableInternet) AbyssCyan else Color.White.copy(alpha = 0.85f),
                                    modifier = Modifier.size(30.dp),
                                )
                            }
                            Spacer(modifier = Modifier.height(14.dp))
                            Text(
                                text = "Abyss Echo Ready",
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.onBackground,
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "Ask Abyss for answers or run local actions like calling, messaging, battery checks, and reminders.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                } else {
                    items(state.messages, key = { it.id }) { msg ->
                        AnimatedVisibility(
                            visible = true,
                            enter = fadeIn(tween(220)) + slideInVertically(tween(220)) { 18 },
                        ) {
                            MessageBubble(message = msg)
                        }
                    }
                }

                if (state.isSending && state.streamingReply.isNotBlank()) {
                    item(key = "streaming_reply") {
                        MessageBubble(
                            message = AssistantMessage(
                                id = "streaming_reply",
                                role = "assistant",
                                text = state.streamingReply,
                                timestampMs = System.currentTimeMillis(),
                                state = OperationalState.CONNECTED,
                                reasoningTier = "Abyss streaming",
                            ),
                        )
                    }
                } else if (state.isSending) {
                    item {
                        ProcessingIndicatorBubble()
                    }
                }
            }

            LazyRow(
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(quickPrompts) { prompt ->
                    Surface(
                        onClick = { viewModel.sendPrompt(prompt) },
                        shape = RoundedCornerShape(50),
                        color = Color.White,
                        shadowElevation = 1.dp,
                        border = BorderStroke(1.dp, IvoryBorder),
                        modifier = Modifier.testTag("assistant_prompt_chip"),
                    ) {
                        Text(
                            text = prompt,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                        )
                    }
                }
            }

            Surface(
                color = Color.White.copy(alpha = 0.96f),
                shadowElevation = 4.dp,
                border = BorderStroke(1.dp, IvoryBorder),
                shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedTextField(
                        value = state.draft,
                        onValueChange = viewModel::onDraftChanged,
                        placeholder = { Text("Ask Abyss or give a command...") },
                        singleLine = false,
                        maxLines = 3,
                        shape = RoundedCornerShape(24.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = BlueAccent,
                            unfocusedBorderColor = IvoryBorder,
                            focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("assistant_input"),
                    )
                    FilledIconButton(
                        onClick = {
                            if (state.isSending) {
                                viewModel.cancelSending()
                            } else {
                                viewModel.sendPrompt()
                            }
                        },
                        enabled = state.isSending || state.draft.isNotBlank(),
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = if (state.isSending) com.example.ui.theme.CoralAccent else BlueAccent,
                            contentColor = Color.White,
                        ),
                        modifier = Modifier
                            .size(50.dp)
                            .testTag("assistant_send_button"),
                    ) {
                        if (state.isSending) {
                            Icon(
                                imageVector = Icons.Rounded.Stop,
                                contentDescription = "Stop Abyss response",
                            )
                        } else {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.Send,
                                contentDescription = stringResource(R.string.cd_send_message),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MessageBubble(message: AssistantMessage) {
    val isUser = message.role == "user"
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start,
    ) {
        if (!isUser) {
            Box(
                modifier = Modifier
                    .padding(top = 4.dp, end = 8.dp)
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(
                        Brush.radialGradient(listOf(AbyssVoid, AbyssIndigo)),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = AbyssLogo.Filled,
                    contentDescription = null,
                    tint = AbyssCyan,
                    modifier = Modifier.size(16.dp),
                )
            }
        }

        Surface(
            shape = RoundedCornerShape(
                topStart = 22.dp,
                topEnd = 22.dp,
                bottomStart = if (isUser) 22.dp else 6.dp,
                bottomEnd = if (isUser) 6.dp else 22.dp,
            ),
            color = if (isUser) BlueAccentSoft else Color.White,
            shadowElevation = if (isUser) 0.5.dp else 2.dp,
            border = BorderStroke(
                1.dp,
                if (isUser) BlueAccent.copy(alpha = 0.22f) else IvoryBorder,
            ),
            modifier = Modifier.widthIn(max = 520.dp),
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Text(
                    text = message.text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    StatusBadge(state = message.state)
                    message.reasoningTier?.let {
                        Text(
                            text = it,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    message.latencyMs?.let {
                        Text(
                            text = "${it}ms",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(modifier = Modifier.width(2.dp))
                    Text(
                        text = formatTimestamp(message.timestampMs),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun ProcessingIndicatorBubble() {
    val transition = rememberInfiniteTransition(label = "typing_dots")
    val dotColors = listOf(BlueAccent, VioletAccent, CyanAccent)
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = Color.White,
            shadowElevation = 1.5.dp,
            border = BorderStroke(1.dp, IvoryBorder),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                dotColors.forEachIndexed { idx, color ->
                    val alpha by transition.animateFloat(
                        initialValue = 0.28f,
                        targetValue = 1f,
                        animationSpec = infiniteRepeatable(
                            animation = tween(600, delayMillis = idx * 140, easing = FastOutSlowInEasing),
                            repeatMode = RepeatMode.Reverse,
                        ),
                        label = "dot_$idx",
                    )
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .alpha(alpha)
                            .clip(CircleShape)
                            .background(color),
                    )
                }
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = "Thinking with Abyss…",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
