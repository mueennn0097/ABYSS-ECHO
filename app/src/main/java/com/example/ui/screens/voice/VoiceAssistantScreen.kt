package com.example.ui.screens.voice

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.BluetoothAudio
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Headset
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.domain.model.CommsChannel
import com.example.data.wakeword.WakeWordModelStatus
import com.example.data.wakeword.resolveWakeWordModelStatus
import com.example.domain.model.OperationalState
import com.example.domain.model.VoiceSessionPhase
import com.example.ui.components.CentralIntelligenceOrb
import com.example.ui.components.CompanionTopHeader
import com.example.ui.components.ConfirmationActionDialog
import com.example.ui.components.GlassSurfaceCard
import com.example.ui.components.PastelPillTag
import com.example.ui.components.StateNoticeBanner
import com.example.ui.components.StatusBadge
import com.example.ui.theme.BlueAccent
import com.example.ui.theme.BlueAccentSoft
import com.example.ui.theme.CoralAccent
import com.example.ui.theme.CyanAccent
import com.example.ui.theme.CyanAccentSoft
import com.example.ui.theme.MintAccent
import com.example.ui.theme.MintAccentSoft
import com.example.ui.theme.PeachAccent
import com.example.ui.theme.PeachAccentSoft
import com.example.ui.theme.VioletAccent
import com.example.ui.theme.VioletAccentSoft

@Composable
fun VoiceAssistantScreen(
    onBack: () -> Unit,
    viewModel: VoiceAssistantViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current

    var pendingEnableWakeWord by remember { mutableStateOf(false) }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        viewModel.onMicPermissionResult(granted)
        viewModel.refreshEnvironmentStatus()
        if (granted) {
            if (pendingEnableWakeWord) {
                viewModel.toggleWakeWordMonitoring(true)
            } else {
                viewModel.startListening()
            }
        }
        pendingEnableWakeWord = false
    }

    val wakeWordPermissionsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) { results ->
        val micGranted = results[Manifest.permission.RECORD_AUDIO]
            ?: (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
        viewModel.onMicPermissionResult(micGranted)
        viewModel.refreshEnvironmentStatus()
        if (micGranted) {
            viewModel.toggleWakeWordMonitoring(true)
        }
        pendingEnableWakeWord = false
    }

    val callPhonePermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { _ ->
        viewModel.refreshEnvironmentStatus()
        // Places ACTION_CALL if granted, or falls back to pre-filled Android Dialer if denied
        viewModel.confirmPendingCall()
    }

    val contactsPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        viewModel.refreshEnvironmentStatus()
        if (granted) {
            viewModel.retryLastCommandWithContacts()
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(lifecycleOwner) {
        viewModel.setScreenVisible(true)
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshEnvironmentStatus()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            viewModel.setScreenVisible(false)
        }
    }

    state.pendingCallRequest?.let { pending ->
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
                "Grant Phone permission to call ${pending.destination} directly, or deny to open Android's pre-filled Phone Dialer instead."
            }
            CommsChannel.PHONE_DIALER -> "Open Android dialer for ${pending.destination}? No call is placed until you tap Call."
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
                    viewModel.confirmPendingCall()
                }
            },
            onDismiss = viewModel::dismissPendingCall,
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
                                .testTag("voice_contact_choice_item"),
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

    LaunchedEffect(Unit) {
        val hasPermission = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
        viewModel.onMicPermissionResult(hasPermission)
    }

    val phaseAccent = when (state.phase) {
        VoiceSessionPhase.WAKE_WORD_DETECTED -> VioletAccent
        VoiceSessionPhase.LISTENING -> BlueAccent
        VoiceSessionPhase.PROCESSING -> VioletAccent
        VoiceSessionPhase.SPEAKING -> MintAccent
        VoiceSessionPhase.ERROR,
        VoiceSessionPhase.UNAVAILABLE,
        -> CoralAccent
        VoiceSessionPhase.IDLE -> CyanAccent
    }
    val phaseContainer = when (state.phase) {
        VoiceSessionPhase.WAKE_WORD_DETECTED -> VioletAccentSoft
        VoiceSessionPhase.LISTENING -> BlueAccentSoft
        VoiceSessionPhase.PROCESSING -> VioletAccentSoft
        VoiceSessionPhase.SPEAKING -> MintAccentSoft
        VoiceSessionPhase.ERROR,
        VoiceSessionPhase.UNAVAILABLE,
        -> PeachAccentSoft
        VoiceSessionPhase.IDLE -> CyanAccentSoft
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
                title = "Voice Assistant",
                subtitle = "${state.bluetoothAudio.activeInputLabel} → ${state.bluetoothAudio.activeOutputLabel}",
                state = state.aiServiceState,
                onBack = onBack,
            )

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 18.dp, end = 18.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                state.lastBootNotice?.let { notice ->
                    item {
                        GlassSurfaceCard(
                            containerColor = PeachAccentSoft,
                            borderColor = PeachAccent.copy(alpha = 0.35f),
                            elevation = 0.dp,
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.Top,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = notice,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(onClick = viewModel::dismissBootNotice) {
                                    Text("Dismiss")
                                }
                            }
                        }
                    }
                }

                state.bluetoothRouteNotice?.let { btNotice ->
                    item {
                        StateNoticeBanner(
                            state = OperationalState.UNAVAILABLE,
                            title = "Bluetooth Audio Disconnected",
                            body = btNotice,
                            actionLabel = "Dismiss",
                            onAction = viewModel::dismissBluetoothNotice,
                        )
                    }
                }

                state.lastCommandForContactsRetry?.let { cmd ->
                    item {
                        StateNoticeBanner(
                            state = OperationalState.UNAVAILABLE,
                            title = "Contacts Permission Needed",
                            body = "Allow Contacts access to resolve recipient numbers for \"$cmd\".",
                            actionLabel = "Grant & Retry",
                            onAction = { contactsPermissionLauncher.launch(Manifest.permission.READ_CONTACTS) },
                        )
                    }
                }

                // Live Environment Pills (BT Audio, Internet, STT, TTS)
                item {
                    GlassSurfaceCard(
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                        shape = RoundedCornerShape(22.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = if (state.bluetoothAudio.isBluetoothHeadsetConnected) {
                                    Icons.Rounded.BluetoothAudio
                                } else {
                                    Icons.Rounded.Headset
                                },
                                contentDescription = "Audio route",
                                tint = if (state.bluetoothAudio.isBluetoothHeadsetConnected) BlueAccent else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = state.bluetoothAudio.deviceName ?: "Phone Audio",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f),
                            )
                            Icon(
                                imageVector = if (state.connectivity.hasUsableInternet) Icons.Rounded.Wifi else Icons.Rounded.WifiOff,
                                contentDescription = "Internet status",
                                tint = if (state.connectivity.hasUsableInternet) MintAccent else CoralAccent,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = if (state.connectivity.hasUsableInternet) "Abyss Online" else "Offline",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (state.connectivity.hasUsableInternet) MintAccent else CoralAccent,
                            )
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "STT: ${state.sttMode.displayLabel} · TTS: ${if (state.isTtsReady) "Ready" else "Initializing"}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                // Full-width Live Pastel Voice Centerpiece
                item {
                    GlassSurfaceCard(
                        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 22.dp),
                        containerColor = Color.White.copy(alpha = 0.92f),
                        borderColor = phaseAccent.copy(alpha = 0.22f),
                        elevation = 4.dp,
                        shape = RoundedCornerShape(32.dp),
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            PastelPillTag(
                                text = when (state.phase) {
                                    VoiceSessionPhase.WAKE_WORD_DETECTED -> "${state.wakeWord.uppercase()} DETECTED"
                                    VoiceSessionPhase.LISTENING -> "VOICE · LISTENING"
                                    VoiceSessionPhase.PROCESSING -> "ABYSS · THINKING"
                                    VoiceSessionPhase.SPEAKING -> "VOICE · SPEAKING"
                                    VoiceSessionPhase.ERROR -> "VOICE · ERROR"
                                    VoiceSessionPhase.UNAVAILABLE -> "VOICE · UNAVAILABLE"
                                    VoiceSessionPhase.IDLE -> "VOICE · READY"
                                },
                                accent = phaseAccent,
                                container = phaseContainer,
                            )

                            Spacer(modifier = Modifier.height(10.dp))

                            CentralIntelligenceOrb(
                                phase = state.phase,
                                rmsLevel = state.rmsLevel,
                                speechEnergy = state.speechEnergy,
                                size = 212.dp,
                            ) {
                                val orbLabel = stringResource(R.string.cd_voice_mic)
                                Surface(
                                    onClick = {
                                        when (state.phase) {
                                            VoiceSessionPhase.LISTENING -> viewModel.stopListening()
                                            VoiceSessionPhase.PROCESSING,
                                            VoiceSessionPhase.WAKE_WORD_DETECTED,
                                            -> viewModel.cancelActiveSession()
                                            VoiceSessionPhase.SPEAKING -> viewModel.stopSpeaking()
                                            else -> {
                                                if (state.hasMicPermission) {
                                                    viewModel.startListening()
                                                } else {
                                                    pendingEnableWakeWord = false
                                                    micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                                }
                                            }
                                        }
                                    },
                                    shape = CircleShape,
                                    color = Color.Transparent,
                                    shadowElevation = 0.dp,
                                    modifier = Modifier
                                        .size(148.dp)
                                        .semantics { contentDescription = orbLabel }
                                        .testTag("voice_orb_button"),
                                ) {
                                    // Pure Abyss void event-horizon core is rendered directly by CentralIntelligenceOrb
                                    Box(modifier = Modifier.fillMaxSize())
                                }
                            }

                            Spacer(modifier = Modifier.height(10.dp))

                            Text(
                                text = state.statusNote,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                            )

                            Spacer(modifier = Modifier.height(16.dp))

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                if (state.phase == VoiceSessionPhase.SPEAKING ||
                                    state.phase == VoiceSessionPhase.LISTENING ||
                                    state.phase == VoiceSessionPhase.PROCESSING ||
                                    state.phase == VoiceSessionPhase.WAKE_WORD_DETECTED
                                ) {
                                    Button(
                                        onClick = {
                                            when (state.phase) {
                                                VoiceSessionPhase.SPEAKING -> viewModel.stopSpeaking()
                                                VoiceSessionPhase.PROCESSING,
                                                VoiceSessionPhase.WAKE_WORD_DETECTED,
                                                -> viewModel.cancelActiveSession()
                                                else -> viewModel.cancelListening()
                                            }
                                        },
                                        shape = RoundedCornerShape(50),
                                        colors = ButtonDefaults.buttonColors(containerColor = CoralAccent),
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("voice_stop_control"),
                                    ) {
                                        Icon(Icons.Rounded.Stop, null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            when (state.phase) {
                                                VoiceSessionPhase.SPEAKING -> "Stop Audio"
                                                VoiceSessionPhase.PROCESSING -> "Cancel AI"
                                                else -> "Cancel Mic"
                                            },
                                        )
                                    }
                                }

                                OutlinedButton(
                                    onClick = viewModel::speakLastReply,
                                    enabled = state.phase != VoiceSessionPhase.PROCESSING && state.lastReply.isNotBlank(),
                                    shape = RoundedCornerShape(50),
                                    border = BorderStroke(1.dp, BlueAccent.copy(alpha = 0.3f)),
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = BlueAccent),
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("voice_replay_button"),
                                ) {
                                    Icon(Icons.AutoMirrored.Rounded.VolumeUp, null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Replay Audio")
                                }
                            }
                        }
                    }
                }

                // Live Transcript Card
                item {
                    AnimatedVisibility(
                        visible = state.partialTranscript.isNotBlank() || state.transcriptDraft.isNotBlank(),
                        enter = fadeIn(),
                        exit = fadeOut(),
                    ) {
                        GlassSurfaceCard(
                            containerColor = BlueAccentSoft.copy(alpha = 0.65f),
                            borderColor = BlueAccent.copy(alpha = 0.18f),
                            elevation = 0.dp,
                        ) {
                            Text(
                                text = "SPEECH TRANSCRIPT",
                                style = MaterialTheme.typography.labelSmall,
                                color = BlueAccent,
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = state.partialTranscript.ifBlank { state.transcriptDraft },
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }

                // Assistant Response
                item {
                    GlassSurfaceCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = "Assistant Response",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            StatusBadge(state = state.lastReplyState)
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = state.lastReply,
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }

                // Wake-Word Monitoring Card
                item {
                    val modelStatus = resolveWakeWordModelStatus(
                        state.wakeWordModelState,
                        state.isWakeWordListening,
                    )
                    GlassSurfaceCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(
                                        modifier = Modifier
                                            .size(34.dp)
                                            .background(VioletAccentSoft, RoundedCornerShape(12.dp)),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.GraphicEq,
                                            contentDescription = null,
                                            tint = if (state.isWakeWordListening) MintAccent else VioletAccent,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Text(
                                        text = "\"${state.wakeWord}\" Hands-Free",
                                        style = MaterialTheme.typography.titleMedium,
                                    )
                                }
                                Spacer(modifier = Modifier.height(6.dp))
                                val badgeLabel = when {
                                    state.isWakeWordListening -> "LISTENING"
                                    modelStatus == WakeWordModelStatus.ERROR || modelStatus == WakeWordModelStatus.NOT_TRAINED_YET -> "UNAVAILABLE"
                                    state.wakeWordEnabled -> "STARTING"
                                    else -> "OFF"
                                }
                                StatusBadge(
                                    state = when {
                                        state.isWakeWordListening -> OperationalState.CONNECTED
                                        modelStatus == WakeWordModelStatus.ERROR || modelStatus == WakeWordModelStatus.NOT_TRAINED_YET -> OperationalState.UNAVAILABLE
                                        state.wakeWordEnabled -> OperationalState.SIMULATED
                                        else -> OperationalState.UNAVAILABLE
                                    },
                                    customLabel = badgeLabel,
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = when {
                                        state.isWakeWordListening -> "Say \"${state.wakeWord}\" followed by your command."
                                        !state.hasMicPermission -> "Allow microphone access to use hands-free wake."
                                        modelStatus == WakeWordModelStatus.ERROR || modelStatus == WakeWordModelStatus.NOT_TRAINED_YET ->
                                            "Hands-free wake is temporarily unavailable."
                                        else -> "Turn on to wake Abyss with your voice."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.testTag("voice_wake_model_status"),
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Switch(
                                checked = state.wakeWordEnabled,
                                onCheckedChange = { checked ->
                                    if (!checked) {
                                        viewModel.toggleWakeWordMonitoring(false)
                                    } else {
                                        val needed = buildList {
                                            if (!state.hasMicPermission) add(Manifest.permission.RECORD_AUDIO)
                                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                                !state.permissionsSummary.hasNotifications
                                            ) {
                                                add(Manifest.permission.POST_NOTIFICATIONS)
                                            }
                                        }
                                        if (needed.isEmpty()) {
                                            viewModel.toggleWakeWordMonitoring(true)
                                        } else {
                                            pendingEnableWakeWord = true
                                            wakeWordPermissionsLauncher.launch(needed.toTypedArray())
                                        }
                                    }
                                },
                                colors = SwitchDefaults.colors(
                                    checkedTrackColor = BlueAccent,
                                ),
                                modifier = Modifier.testTag("wake_word_switch"),
                            )
                        }
                    }
                }

                // Manual Text Relay
                item {
                    GlassSurfaceCard {
                        Text(
                            text = "Manual Transcript Relay",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedTextField(
                                value = state.transcriptDraft,
                                onValueChange = viewModel::onTranscriptChanged,
                                placeholder = { Text("Enter prompt to relay & speak...") },
                                singleLine = true,
                                shape = RoundedCornerShape(24.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("voice_manual_input"),
                            )
                            FilledIconButton(
                                onClick = { viewModel.submitTranscript() },
                                enabled = state.phase != VoiceSessionPhase.PROCESSING && state.transcriptDraft.isNotBlank(),
                                colors = IconButtonDefaults.filledIconButtonColors(containerColor = BlueAccent),
                                modifier = Modifier.testTag("voice_send_transcript_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.Send,
                                    contentDescription = "Send transcript",
                                    tint = Color.White,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
