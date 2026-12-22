package com.example.ui.screens.dashboard

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Watch
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.wakeword.WakeWordModelStatus
import com.example.data.wakeword.resolveWakeWordModelStatus
import com.example.domain.model.OperationalState
import com.example.domain.model.VoiceSessionPhase
import com.example.ui.components.AbyssLogo
import com.example.ui.components.CentralIntelligenceOrb
import com.example.ui.components.GlassSurfaceCard
import com.example.ui.components.HeaderCircleIconButton
import com.example.ui.components.PastelPillTag
import com.example.ui.components.QuickActionTile
import com.example.ui.components.SectionLabel
import com.example.ui.components.StateNoticeBanner
import com.example.ui.components.StatusBadge
import com.example.ui.components.operationalColors
import com.example.ui.theme.AbyssCyan
import com.example.ui.theme.AbyssIndigo
import com.example.ui.theme.AbyssVoid
import com.example.ui.theme.BlueAccent
import com.example.ui.theme.BlueAccentSoft
import com.example.ui.theme.CoralAccent
import com.example.ui.theme.CoralAccentSoft
import com.example.ui.theme.CyanAccent
import com.example.ui.theme.CyanAccentSoft
import com.example.ui.theme.MintAccent
import com.example.ui.theme.MintAccentSoft
import com.example.ui.theme.PeachAccent
import com.example.ui.theme.PeachAccentSoft
import com.example.ui.theme.VioletAccent
import com.example.ui.theme.VioletAccentSoft
import java.util.Calendar

@Composable
fun DashboardScreen(
    onOpenAssistant: () -> Unit,
    onOpenVoice: () -> Unit,
    onOpenDevices: () -> Unit,
    onOpenNotifications: () -> Unit,
    onOpenComms: () -> Unit,
    onOpenMemory: () -> Unit,
    onOpenHybridStatus: () -> Unit,
    onOpenSettings: () -> Unit,
    viewModel: DashboardViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current

    val permissionsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        viewModel.refreshPermissions()
    }

    LaunchedEffect(state.shouldAutoPromptPermissions) {
        if (state.shouldAutoPromptPermissions && state.permissionsSummary.missingPermissions.isNotEmpty()) {
            viewModel.consumeAutoPromptPermissions()
            permissionsLauncher.launch(state.permissionsSummary.missingPermissions)
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshOnResume()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val greeting = remember {
        when (Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) {
            in 5..11 -> "Good morning"
            in 12..17 -> "Good afternoon"
            in 18..21 -> "Good evening"
            else -> "Welcome back"
        }
    }

    val orbPhase = when {
        state.voicePhase != VoiceSessionPhase.IDLE -> state.voicePhase
        state.connectivity.hasUsableInternet && state.aiServiceStatus.state != OperationalState.UNAVAILABLE -> VoiceSessionPhase.IDLE
        else -> VoiceSessionPhase.UNAVAILABLE
    }

    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 720.dp),
            contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 14.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // A. Header — Brand Identity, Personalized Greeting & Profile/Settings
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "ABYSS ECHO",
                            style = MaterialTheme.typography.labelSmall,
                            color = BlueAccent,
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = greeting,
                            style = MaterialTheme.typography.displaySmall,
                            color = MaterialTheme.colorScheme.onBackground,
                        )
                    }
                    if (state.isRefreshing) {
                        Surface(
                            shape = CircleShape,
                            color = Color.White,
                            shadowElevation = 1.5.dp,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.7f)),
                            modifier = Modifier.size(48.dp).testTag("dashboard_refresh_button"),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    strokeWidth = 2.dp,
                                    color = BlueAccent,
                                )
                            }
                        }
                    } else {
                        HeaderCircleIconButton(
                            icon = Icons.Rounded.Refresh,
                            contentDescription = stringResource(R.string.cd_refresh_status),
                            onClick = viewModel::refreshStatus,
                            modifier = Modifier.testTag("dashboard_refresh_button"),
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    HeaderCircleIconButton(
                        icon = Icons.Rounded.Settings,
                        contentDescription = stringResource(R.string.cd_open_settings),
                        onClick = onOpenSettings,
                        tint = VioletAccent,
                        modifier = Modifier.testTag("dashboard_settings_button"),
                    )
                }
            }

            // B & C. Central AI Intelligence 2D Visual + Prominent Voice Control
            item {
                GlassSurfaceCard(
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 22.dp),
                    containerColor = Color.White.copy(alpha = 0.92f),
                    borderColor = BlueAccent.copy(alpha = 0.14f),
                    elevation = 4.dp,
                    shape = RoundedCornerShape(30.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        StatusBadge(
                            state = if (state.connectivity.hasUsableInternet) state.aiServiceStatus.state else OperationalState.UNAVAILABLE,
                            customLabel = if (state.connectivity.hasUsableInternet) "ABYSS READY" else "OFFLINE",
                        )
                        PastelPillTag(
                            text = if (state.bluetoothAudio.isBluetoothHeadsetConnected) {
                                state.bluetoothAudio.deviceName ?: "BT Headset"
                            } else {
                                state.settings.pairingLabel
                            },
                            accent = VioletAccent,
                            container = VioletAccentSoft,
                        )
                    }

                    Spacer(modifier = Modifier.height(6.dp))

                    Box(
                        modifier = Modifier.fillMaxWidth(),
                        contentAlignment = Alignment.Center,
                    ) {
                        CentralIntelligenceOrb(
                            phase = orbPhase,
                            rmsLevel = state.rmsLevel,
                            speechEnergy = state.speechEnergy,
                            size = 188.dp,
                        ) {
                            Surface(
                                onClick = onOpenVoice,
                                shape = CircleShape,
                                color = AbyssVoid,
                                shadowElevation = 0.dp,
                                border = BorderStroke(1.dp, AbyssCyan.copy(alpha = 0.50f)),
                                modifier = Modifier
                                    .size(72.dp)
                                    .testTag("hero_voice_button"),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(
                                            Brush.radialGradient(
                                                colors = listOf(AbyssVoid, AbyssIndigo.copy(alpha = 0.90f)),
                                            ),
                                        ),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Mic,
                                        contentDescription = stringResource(R.string.cd_voice_mic),
                                        tint = AbyssCyan.copy(alpha = 0.94f),
                                        modifier = Modifier.size(30.dp),
                                    )
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(4.dp))

                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = when {
                                state.connectivity.hasUsableInternet -> "Abyss intelligence online"
                                else -> "Internet off · Local tools ready"
                            },
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Spacer(modifier = Modifier.height(3.dp))
                        val wwLabel = if (state.wakeWordModelState is com.example.data.wakeword.WakeWordModelState.Uninitialized) {
                            "Checking model..."
                        } else {
                            resolveWakeWordModelStatus(state.wakeWordModelState, state.isWakeWordListening).displayLabel
                        }
                        Text(
                            text = "Wake word \"${state.settings.wakeWord}\" · $wwLabel",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Button(
                            onClick = onOpenVoice,
                            shape = RoundedCornerShape(50),
                            colors = ButtonDefaults.buttonColors(containerColor = BlueAccent),
                            contentPadding = PaddingValues(vertical = 12.dp, horizontal = 16.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("tile_voice"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.GraphicEq,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Voice Relay")
                        }
                        OutlinedButton(
                            onClick = onOpenAssistant,
                            shape = RoundedCornerShape(50),
                            border = BorderStroke(1.dp, VioletAccent.copy(alpha = 0.35f)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = VioletAccent),
                            contentPadding = PaddingValues(vertical = 12.dp, horizontal = 16.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("hero_assistant_button"),
                        ) {
                            Icon(
                                imageVector = AbyssLogo.Filled,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Assistant")
                        }
                    }
                }
            }

            // Honest connectivity notice when internet is off or Gemini unavailable
            item {
                AnimatedVisibility(
                    visible = !state.connectivity.hasUsableInternet || state.aiServiceStatus.state != OperationalState.CONNECTED,
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically(),
                ) {
                    StateNoticeBanner(
                        state = OperationalState.UNAVAILABLE,
                        title = if (!state.connectivity.hasUsableInternet) {
                            state.connectivity.level.displayLabel
                        } else {
                            "Abyss status notice"
                        },
                        body = if (!state.connectivity.hasUsableInternet) {
                            stringResource(R.string.offline_ai_message)
                        } else {
                            state.aiServiceStatus.message
                        },
                        actionLabel = "Refresh",
                        onAction = viewModel::refreshStatus,
                    )
                }
            }

            // Permissions setup card when microphone, phone call, contacts, Bluetooth, or notifications aren't granted yet
            item {
                AnimatedVisibility(
                    visible = !state.permissionsSummary.allCoreGranted && !state.permissionsBannerDismissed,
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically(),
                ) {
                    GlassSurfaceCard(
                        containerColor = PeachAccentSoft.copy(alpha = 0.72f),
                        borderColor = PeachAccent.copy(alpha = 0.35f),
                        elevation = 0.dp,
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = "Permissions Setup (${state.permissionsSummary.grantedCount}/${state.permissionsSummary.totalCount})",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            TextButton(
                                onClick = viewModel::dismissPermissionsBanner,
                                modifier = Modifier.testTag("dashboard_dismiss_permissions_button"),
                            ) {
                                Text("Later")
                            }
                        }
                        Text(
                            text = "Grant Microphone, Contacts, Phone Call, Bluetooth, and Notification permissions for hands-free voice, calling, and reminders.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Button(
                                onClick = {
                                    permissionsLauncher.launch(state.permissionsSummary.missingPermissions)
                                },
                                shape = RoundedCornerShape(50),
                                colors = ButtonDefaults.buttonColors(containerColor = BlueAccent),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("dashboard_grant_permissions_button"),
                            ) {
                                Text("Grant Permissions")
                            }
                            OutlinedButton(
                                onClick = onOpenSettings,
                                shape = RoundedCornerShape(50),
                                modifier = Modifier.weight(1f),
                            ) {
                                Text("Review")
                            }
                        }
                    }
                }
            }

            // E. System Overview Strip (Clear, Plain-English Real-Time Telemetry)
            item {
                val isUninitialized = state.wakeWordModelState is com.example.data.wakeword.WakeWordModelState.Uninitialized
                val wwStatus = resolveWakeWordModelStatus(state.wakeWordModelState, state.isWakeWordListening)
                val wwOperational = when {
                    isUninitialized -> OperationalState.SIMULATED
                    wwStatus == WakeWordModelStatus.ACTIVE || wwStatus == WakeWordModelStatus.VALIDATED_READY -> OperationalState.CONNECTED
                    wwStatus == WakeWordModelStatus.IMPORTED_NOT_VALIDATED -> OperationalState.SIMULATED
                    else -> OperationalState.UNAVAILABLE
                }
                SectionLabel("System Overview")
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    item {
                        val netState = when {
                            state.connectivity.hasUsableInternet -> OperationalState.CONNECTED
                            state.connectivity.level == com.example.domain.model.ConnectivityLevel.CONNECTED_NO_INTERNET -> OperationalState.SIMULATED
                            else -> OperationalState.UNAVAILABLE
                        }
                        OverviewPillCard(
                            label = "INTERNET",
                            value = state.connectivity.transportLabel,
                            statusText = when (netState) {
                                OperationalState.CONNECTED -> "Online"
                                OperationalState.SIMULATED -> "No Internet"
                                OperationalState.UNAVAILABLE -> "Offline"
                            },
                            state = netState,
                            accent = BlueAccent,
                            onClick = onOpenHybridStatus,
                        )
                    }
                    item {
                        val btConnected = state.bluetoothAudio.isBluetoothHeadsetConnected
                        val btState = when {
                            btConnected -> OperationalState.CONNECTED
                            !state.bluetoothAudio.hasBluetoothConnectPermission -> OperationalState.UNAVAILABLE
                            else -> OperationalState.SIMULATED
                        }
                        OverviewPillCard(
                            label = "BT AUDIO",
                            value = if (btConnected) "Headset" else "Phone",
                            statusText = when {
                                btConnected -> "BT Linked"
                                !state.bluetoothAudio.hasBluetoothConnectPermission -> "Perm Needed"
                                else -> "Speaker / Mic"
                            },
                            state = btState,
                            accent = CyanAccent,
                            onClick = onOpenDevices,
                        )
                    }
                    item {
                        OverviewPillCard(
                            label = "WAKE WORD",
                            value = when {
                                isUninitialized -> "Checking"
                                wwStatus == WakeWordModelStatus.ACTIVE -> "Active"
                                wwStatus == WakeWordModelStatus.VALIDATED_READY -> "Ready"
                                wwStatus == WakeWordModelStatus.ERROR -> "Error"
                                wwStatus == WakeWordModelStatus.IMPORTED_NOT_VALIDATED -> "Unchecked"
                                else -> "Missing"
                            },
                            statusText = when {
                                isUninitialized -> "Loading"
                                wwStatus == WakeWordModelStatus.ACTIVE -> "Listening"
                                wwStatus == WakeWordModelStatus.VALIDATED_READY -> state.settings.wakeWord
                                wwStatus == WakeWordModelStatus.ERROR -> "Runtime Err"
                                wwStatus == WakeWordModelStatus.IMPORTED_NOT_VALIDATED -> "Not Valid"
                                else -> "Import Model"
                            },
                            state = wwOperational,
                            accent = VioletAccent,
                            onClick = onOpenVoice,
                        )
                    }
                    item {
                        OverviewPillCard(
                            label = "REMINDERS",
                            value = "${state.activeReminderCount}",
                            statusText = if (state.activeReminderCount > 0) "Scheduled" else "None Set",
                            state = if (state.activeReminderCount > 0) OperationalState.CONNECTED else OperationalState.SIMULATED,
                            accent = PeachAccent,
                            onClick = onOpenAssistant,
                        )
                    }
                    item {
                        OverviewPillCard(
                            label = "BATTERY",
                            value = state.phoneBattery.levelPercent?.let { "$it%" } ?: "N/A",
                            statusText = when {
                                state.phoneBattery.isCharging -> "Charging"
                                state.phoneBattery.levelPercent != null -> "On Battery"
                                else -> "Unavailable"
                            },
                            state = if (state.phoneBattery.levelPercent != null) OperationalState.CONNECTED else OperationalState.UNAVAILABLE,
                            accent = MintAccent,
                        )
                    }
                }
            }

            // D. Primary Feature Modules (Distinctive Pastel Palette)
            item {
                SectionLabel("Intelligence Modules")
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        QuickActionTile(
                            icon = AbyssLogo.Filled,
                            title = "AI Assistant",
                            subtitle = "Abyss chat & tool calls",
                            state = if (state.connectivity.hasUsableInternet) OperationalState.CONNECTED else OperationalState.UNAVAILABLE,
                            onClick = onOpenAssistant,
                            testTag = "tile_assistant",
                            accentColor = BlueAccent,
                            accentContainer = BlueAccentSoft,
                            modifier = Modifier.weight(1f),
                        )
                        QuickActionTile(
                            icon = Icons.Rounded.Psychology,
                            title = "Memory",
                            subtitle = "${state.memoryCount} local encrypted",
                            state = OperationalState.CONNECTED,
                            onClick = onOpenMemory,
                            testTag = "tile_memory",
                            accentColor = VioletAccent,
                            accentContainer = VioletAccentSoft,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        QuickActionTile(
                            icon = Icons.Rounded.Bluetooth,
                            title = "Device Manager",
                            subtitle = "BLE scan & Wear OS bridge",
                            state = state.bleScan.state,
                            onClick = onOpenDevices,
                            testTag = "tile_devices",
                            accentColor = CyanAccent,
                            accentContainer = CyanAccentSoft,
                            modifier = Modifier.weight(1f),
                        )
                        QuickActionTile(
                            icon = Icons.Rounded.Call,
                            title = "Communication",
                            subtitle = "Confirmed actions (${state.commsCount})",
                            state = OperationalState.CONNECTED,
                            onClick = onOpenComms,
                            testTag = "tile_comms",
                            accentColor = MintAccent,
                            accentContainer = MintAccentSoft,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            // Secondary Companion Surfaces
            item {
                SectionLabel("Monitoring & Controls")
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        QuickActionTile(
                            icon = Icons.Rounded.Notifications,
                            title = "Notifications",
                            subtitle = "${state.unreadNotifications} unread mirrored",
                            state = if (state.unreadNotifications > 0) OperationalState.CONNECTED else state.aiServiceStatus.state,
                            onClick = onOpenNotifications,
                            testTag = "tile_notifications",
                            accentColor = PeachAccent,
                            accentContainer = PeachAccentSoft,
                            modifier = Modifier.weight(1f),
                        )
                        QuickActionTile(
                            icon = Icons.Rounded.Hub,
                            title = "AI & System Status",
                            subtitle = "Abyss, wake word & audio",
                            state = state.aiServiceStatus.state,
                            onClick = onOpenHybridStatus,
                            testTag = "tile_hybrid_ai",
                            accentColor = CoralAccent,
                            accentContainer = CoralAccentSoft,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    QuickActionTile(
                        icon = Icons.Rounded.Watch,
                        title = "Settings",
                        subtitle = "Voice, calls & permissions",
                        state = OperationalState.CONNECTED,
                        onClick = onOpenSettings,
                        testTag = "tile_settings",
                        accentColor = BlueAccent,
                        accentContainer = BlueAccentSoft,
                    )
                }
            }

            // Honest architecture footer
            item {
                GlassSurfaceCard(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                    borderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
                    elevation = 0.dp,
                ) {
                    Text(
                        text = "How Abyss Works",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Use \"Hey Jarvis\" anytime for calls, apps, search, time, reminders, and notifications. Online connection is only needed for open-ended AI answers.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun OverviewPillCard(
    label: String,
    value: String,
    state: OperationalState,
    accent: Color,
    statusText: String = state.label,
    onClick: (() -> Unit)? = null,
) {
    val (fg, _) = operationalColors(state)
    val cardModifier = Modifier
    val content: @Composable () -> Unit = {
        Column(
            modifier = Modifier
                .padding(horizontal = 14.dp, vertical = 12.dp)
                .widthIn(min = 96.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(fg),
                )
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
            )
            Text(
                text = statusText,
                style = MaterialTheme.typography.labelSmall,
                color = fg,
                maxLines = 1,
            )
        }
    }

    if (onClick != null) {
        Surface(
            onClick = onClick,
            modifier = cardModifier,
            shape = RoundedCornerShape(22.dp),
            color = Color.White,
            shadowElevation = 2.dp,
            border = BorderStroke(1.dp, accent.copy(alpha = 0.16f)),
            content = content,
        )
    } else {
        Surface(
            modifier = cardModifier,
            shape = RoundedCornerShape(22.dp),
            color = Color.White,
            shadowElevation = 2.dp,
            border = BorderStroke(1.dp, accent.copy(alpha = 0.16f)),
            content = content,
        )
    }
}
