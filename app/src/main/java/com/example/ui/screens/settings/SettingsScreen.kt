package com.example.ui.screens.settings

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Alarm
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.wakeword.WakeWordModelStatus
import com.example.domain.model.OperationalState
import com.example.ui.components.CompanionTopHeader
import com.example.ui.components.ConfirmationActionDialog
import com.example.ui.components.GlassSurfaceCard
import com.example.ui.components.StateNoticeBanner
import com.example.ui.components.StatusBadge
import com.example.ui.components.formatTimestamp
import com.example.ui.theme.BlueAccent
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
fun SettingsScreen(
    onBack: (() -> Unit)? = null,
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val needsAnySetup = !state.permissionsSummary.allCoreGranted ||
        !state.isNotificationAccessGranted ||
        !state.assistantRole.isDefaultAssistant ||
        !state.isBatteryOptimizationIgnored

    var showWipeDialog by remember { mutableStateOf(false) }
    var expandSetup by remember { mutableStateOf(needsAnySetup) }
    var expandReminders by remember { mutableStateOf(state.reminders.any { it.isActive && !it.isTriggered }) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshPermissions()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val callPhonePermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        viewModel.refreshPermissions()
        viewModel.setPreferDirectCall(granted)
    }

    val allPermissionsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        viewModel.refreshPermissions()
    }

    val wakeWordPermissionsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) { results ->
        viewModel.refreshPermissions()
        val micGranted = results[Manifest.permission.RECORD_AUDIO]
            ?: (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
        viewModel.setWakeWordEnabled(micGranted)
    }

    if (showWipeDialog) {
        ConfirmationActionDialog(
            title = "Clear Local Data?",
            body = "This removes your saved memories, reminders, chat history, and stored notifications from this device.",
            confirmLabel = "Clear Data",
            destructive = true,
            onConfirm = {
                viewModel.wipeAllLocalData()
                showWipeDialog = false
            },
            onDismiss = { showWipeDialog = false },
        )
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
                title = "Settings",
                subtitle = "Essentials only",
                state = if (state.connectivity.hasUsableInternet) OperationalState.CONNECTED else OperationalState.UNAVAILABLE,
                onBack = onBack,
            )

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 18.dp, end = 18.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                item {
                    AnimatedVisibility(
                        visible = state.feedbackMessage != null,
                        enter = fadeIn() + expandVertically(),
                        exit = fadeOut() + shrinkVertically(),
                    ) {
                        state.feedbackMessage?.let { msg ->
                            StateNoticeBanner(
                                state = if (state.feedbackIsError) OperationalState.UNAVAILABLE else OperationalState.CONNECTED,
                                title = if (state.feedbackIsError) "Notice" else "Updated",
                                body = msg,
                            )
                        }
                    }
                }

                // 1. Voice & Hands-Free (clean consumer controls only)
                item {
                    GlassSurfaceCard(
                        shape = RoundedCornerShape(26.dp),
                        borderColor = VioletAccent.copy(alpha = 0.20f),
                    ) {
                        SectionHeaderRow(
                            icon = Icons.Rounded.GraphicEq,
                            title = "Voice & Hands-Free",
                            subtitle = if (state.isWakeWordListening) {
                                "Listening for \"${state.settings.wakeWord}\""
                            } else {
                                "Say \"${state.settings.wakeWord}\" anytime"
                            },
                            accent = VioletAccent,
                            accentSoft = VioletAccentSoft,
                            trailing = {
                                val badgeLabel = when {
                                    state.isWakeWordListening -> "ACTIVE"
                                    state.wakeWordModelStatus == WakeWordModelStatus.ERROR ||
                                        state.wakeWordModelStatus == WakeWordModelStatus.NOT_TRAINED_YET -> "UNAVAILABLE"
                                    state.settings.wakeWordEnabled -> "STARTING"
                                    else -> "OFF"
                                }
                                StatusBadge(
                                    state = when {
                                        state.isWakeWordListening -> OperationalState.CONNECTED
                                        state.wakeWordModelStatus == WakeWordModelStatus.ERROR ||
                                            state.wakeWordModelStatus == WakeWordModelStatus.NOT_TRAINED_YET -> OperationalState.UNAVAILABLE
                                        state.settings.wakeWordEnabled -> OperationalState.SIMULATED
                                        else -> OperationalState.UNAVAILABLE
                                    },
                                    customLabel = badgeLabel,
                                )
                            },
                        )

                        Spacer(modifier = Modifier.height(12.dp))

                        ToggleRow(
                            title = "\"${state.settings.wakeWord}\" Wake Word",
                            subtitle = "Listen hands-free in the background",
                            checked = state.settings.wakeWordEnabled,
                            onCheckedChange = { checked ->
                                if (!checked) {
                                    viewModel.setWakeWordEnabled(false)
                                } else {
                                    val needed = buildList {
                                        if (!state.permissionsSummary.hasMicrophone) add(Manifest.permission.RECORD_AUDIO)
                                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                            !state.permissionsSummary.hasNotifications
                                        ) {
                                            add(Manifest.permission.POST_NOTIFICATIONS)
                                        }
                                    }
                                    if (needed.isEmpty()) {
                                        viewModel.setWakeWordEnabled(true)
                                    } else {
                                        wakeWordPermissionsLauncher.launch(needed.toTypedArray())
                                    }
                                }
                            },
                            accent = VioletAccent,
                            testTag = "settings_toggle_wake_word",
                        )

                        Spacer(modifier = Modifier.height(8.dp))

                        val sensitivityLabel = when {
                            state.settings.wakeWordSensitivity < 0.42f -> "Low"
                            state.settings.wakeWordSensitivity > 0.72f -> "High"
                            else -> "Balanced"
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Wake Sensitivity",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = sensitivityLabel,
                                style = MaterialTheme.typography.labelMedium,
                                color = VioletAccent,
                            )
                        }
                        Slider(
                            value = state.settings.wakeWordSensitivity.coerceIn(0.2f, 0.95f),
                            onValueChange = viewModel::setWakeWordSensitivity,
                            valueRange = 0.2f..0.95f,
                            colors = SliderDefaults.colors(
                                thumbColor = VioletAccent,
                                activeTrackColor = VioletAccent,
                                inactiveTrackColor = VioletAccentSoft,
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("settings_wake_sensitivity_slider"),
                        )

                        ToggleRow(
                            title = "Bluetooth Headset Audio",
                            subtitle = "Use connected earbuds or headphones for voice",
                            checked = state.settings.preferBluetoothAudio,
                            onCheckedChange = viewModel::setPreferBluetoothAudio,
                            accent = VioletAccent,
                            testTag = "settings_toggle_bt_audio",
                        )

                        ToggleRow(
                            title = "Hands-Free Replies",
                            subtitle = "Speak answers aloud after wake word commands",
                            checked = state.settings.voiceHandsFreeEnabled,
                            onCheckedChange = viewModel::setHandsFreeVoice,
                            accent = VioletAccent,
                            testTag = "settings_toggle_voice",
                        )
                    }
                }

                // 2. Calls & Privacy
                item {
                    GlassSurfaceCard(
                        shape = RoundedCornerShape(26.dp),
                        borderColor = CyanAccent.copy(alpha = 0.20f),
                    ) {
                        SectionHeaderRow(
                            icon = Icons.Rounded.Tune,
                            title = "Calls & Privacy",
                            subtitle = "Choose how Abyss acts for you",
                            accent = CyanAccent,
                            accentSoft = CyanAccentSoft,
                        )

                        Spacer(modifier = Modifier.height(10.dp))

                        ToggleRow(
                            title = "Confirm Calls & Messages",
                            subtitle = "Ask before placing a call or opening a draft",
                            checked = state.settings.requireConfirmationForComms,
                            onCheckedChange = viewModel::setConfirmComms,
                            accent = CyanAccent,
                            testTag = "settings_toggle_confirm_comms",
                        )

                        ToggleRow(
                            title = "Place Calls Directly",
                            subtitle = "Dial immediately instead of opening the keypad",
                            checked = state.settings.preferDirectCall,
                            onCheckedChange = { enabled ->
                                if (enabled && ContextCompat.checkSelfPermission(
                                        context,
                                        Manifest.permission.CALL_PHONE,
                                    ) != PackageManager.PERMISSION_GRANTED
                                ) {
                                    callPhonePermissionLauncher.launch(Manifest.permission.CALL_PHONE)
                                } else {
                                    viewModel.setPreferDirectCall(enabled)
                                }
                            },
                            accent = CyanAccent,
                            testTag = "settings_toggle_direct_call",
                        )

                        ToggleRow(
                            title = "Use Saved Memories",
                            subtitle = "Let Abyss use relevant personal notes when answering",
                            checked = state.settings.shareMemoryWithGemini,
                            onCheckedChange = viewModel::setShareMemoryWithGemini,
                            accent = CyanAccent,
                            testTag = "settings_toggle_memory_gemini",
                        )
                    }
                }

                // 3. Setup & Permissions (compact & auto-collapsed when ready)
                item {
                    CollapsibleSettingsSection(
                        icon = Icons.Rounded.Security,
                        title = "Setup & Access",
                        subtitle = if (needsAnySetup) "Action needed for full hands-free use" else "Everything is set up",
                        accent = if (needsAnySetup) PeachAccent else MintAccent,
                        accentSoft = if (needsAnySetup) PeachAccentSoft else MintAccentSoft,
                        expanded = expandSetup,
                        onToggle = { expandSetup = !expandSetup },
                        trailing = {
                            StatusBadge(
                                state = if (needsAnySetup) OperationalState.UNAVAILABLE else OperationalState.CONNECTED,
                                customLabel = if (needsAnySetup) "SETUP" else "READY",
                            )
                        },
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            SetupActionRow(
                                title = "Phone & Mic Permissions",
                                ready = state.permissionsSummary.allCoreGranted,
                                actionLabel = "Grant",
                                onClick = {
                                    if (state.permissionsSummary.allCoreGranted) {
                                        viewModel.openAppDetailsSettings()
                                    } else {
                                        allPermissionsLauncher.launch(state.permissionsSummary.missingPermissions)
                                    }
                                },
                                testTag = "settings_grant_permissions_button",
                            )
                            SetupActionRow(
                                icon = Icons.Rounded.NotificationsActive,
                                title = "Notification Reading",
                                ready = state.isNotificationAccessGranted,
                                actionLabel = "Enable",
                                onClick = viewModel::openNotificationAccessSettings,
                                testTag = "settings_notification_access_button",
                            )
                            SetupActionRow(
                                title = "Default Assistant",
                                ready = state.assistantRole.isDefaultAssistant,
                                actionLabel = "Set",
                                onClick = viewModel::openAssistantSettings,
                                testTag = "settings_assistant_role_button",
                            )
                            SetupActionRow(
                                title = "Unrestricted Battery",
                                ready = state.isBatteryOptimizationIgnored,
                                actionLabel = "Allow",
                                onClick = viewModel::openBatteryOptimizationSettings,
                                testTag = "settings_battery_opt_button",
                            )
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        OutlinedButton(
                            onClick = viewModel::openAppDetailsSettings,
                            shape = RoundedCornerShape(50),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("settings_app_info_button"),
                        ) {
                            Text("Open Android App Settings")
                        }
                    }
                }

                // 4. Reminders (only expanded when user has active reminders)
                item {
                    val activeReminders = state.reminders.filter { it.isActive && !it.isTriggered }
                    CollapsibleSettingsSection(
                        icon = Icons.Rounded.Alarm,
                        title = "Reminders (${activeReminders.size})",
                        subtitle = if (activeReminders.isEmpty()) "None scheduled" else "Tap trash to cancel",
                        accent = PeachAccent,
                        accentSoft = PeachAccentSoft,
                        expanded = expandReminders,
                        onToggle = { expandReminders = !expandReminders },
                    ) {
                        if (activeReminders.isEmpty()) {
                            Text(
                                text = "Say \"Remind me in 10 minutes to stretch\" to add one.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                activeReminders.forEach { reminder ->
                                    Surface(
                                        shape = RoundedCornerShape(16.dp),
                                        color = PeachAccentSoft.copy(alpha = 0.55f),
                                        border = BorderStroke(1.dp, PeachAccent.copy(alpha = 0.2f)),
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(reminder.title, style = MaterialTheme.typography.titleSmall)
                                                Text(
                                                    "Due ${formatTimestamp(reminder.triggerAtMs)}",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                            IconButton(
                                                onClick = { viewModel.cancelReminder(reminder.id) },
                                                modifier = Modifier.testTag("settings_cancel_reminder_button"),
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.DeleteForever,
                                                    contentDescription = "Cancel reminder",
                                                    tint = CoralAccent,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // 5. Clear Local Data
                item {
                    OutlinedButton(
                        onClick = { showWipeDialog = true },
                        shape = RoundedCornerShape(50),
                        border = BorderStroke(1.dp, CoralAccent.copy(alpha = 0.4f)),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = CoralAccent),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_wipe_button"),
                    ) {
                        Icon(Icons.Rounded.DeleteForever, null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Clear Local Data")
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionHeaderRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    accent: Color,
    accentSoft: Color,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.weight(1f),
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(accentSoft),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, null, tint = accent, modifier = Modifier.size(20.dp))
            }
            Spacer(modifier = Modifier.width(10.dp))
            Column {
                Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (trailing != null) {
            Spacer(modifier = Modifier.width(6.dp))
            trailing()
        }
    }
}

@Composable
private fun CollapsibleSettingsSection(
    icon: ImageVector,
    title: String,
    subtitle: String,
    accent: Color,
    accentSoft: Color,
    expanded: Boolean,
    onToggle: () -> Unit,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    GlassSurfaceCard(
        shape = RoundedCornerShape(26.dp),
        borderColor = accent.copy(alpha = 0.20f),
    ) {
        Surface(onClick = onToggle, color = Color.Transparent) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f),
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(accentSoft),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(icon, null, tint = accent, modifier = Modifier.size(20.dp))
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Column {
                        Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (trailing != null) {
                    Spacer(modifier = Modifier.width(6.dp))
                    trailing()
                }
                Icon(
                    imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = if (expanded) "Collapse section" else "Expand section",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 4.dp),
                )
            }
        }

        AnimatedVisibility(
            visible = expanded,
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically(),
        ) {
            Column(modifier = Modifier.padding(top = 14.dp)) {
                content()
            }
        }
    }
}

@Composable
private fun SetupActionRow(
    title: String,
    ready: Boolean,
    actionLabel: String,
    onClick: () -> Unit,
    testTag: String,
    icon: ImageVector? = null,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (ready) MintAccentSoft.copy(alpha = 0.42f) else PeachAccentSoft.copy(alpha = 0.48f),
        border = BorderStroke(
            1.dp,
            if (ready) MintAccent.copy(alpha = 0.22f) else CoralAccent.copy(alpha = 0.22f),
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 8.dp),
            ) {
                if (icon != null) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = if (ready) MintAccent else PeachAccent,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                }
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            if (ready) {
                StatusBadge(
                    state = OperationalState.CONNECTED,
                    customLabel = "READY",
                )
            } else {
                Button(
                    onClick = onClick,
                    shape = RoundedCornerShape(50),
                    colors = ButtonDefaults.buttonColors(containerColor = BlueAccent),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    modifier = Modifier.testTag(testTag),
                ) {
                    Text(actionLabel)
                }
            }
        }
    }
}

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    accent: Color,
    testTag: String,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(checkedTrackColor = accent),
            modifier = Modifier.testTag(testTag),
        )
    }
}
