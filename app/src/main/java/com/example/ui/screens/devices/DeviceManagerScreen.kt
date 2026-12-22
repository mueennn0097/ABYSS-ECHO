package com.example.ui.screens.devices

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.BluetoothSearching
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.BluetoothAudio
import androidx.compose.material.icons.rounded.BluetoothConnected
import androidx.compose.material.icons.rounded.BluetoothDisabled
import androidx.compose.material.icons.rounded.DoNotDisturbOn
import androidx.compose.material.icons.rounded.Headset
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Vibration
import androidx.compose.material.icons.rounded.Watch
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.domain.model.OperationalState
import com.example.ui.components.CompanionTopHeader
import com.example.ui.components.GlassSurfaceCard
import com.example.ui.components.HeaderCircleIconButton
import com.example.ui.components.PastelPillTag
import com.example.ui.components.SectionLabel
import com.example.ui.components.StateNoticeBanner
import com.example.ui.components.StatusBadge
import com.example.ui.components.WatchProductVisual
import com.example.ui.theme.BlueAccent
import com.example.ui.theme.BlueAccentSoft
import com.example.ui.theme.CyanAccent
import com.example.ui.theme.CyanAccentSoft
import com.example.ui.theme.MintAccent
import com.example.ui.theme.MintAccentSoft
import com.example.ui.theme.PeachAccent
import com.example.ui.theme.PeachAccentSoft
import com.example.ui.theme.VioletAccent
import com.example.ui.theme.VioletAccentSoft

@Composable
fun DeviceManagerScreen(
    onBack: (() -> Unit)? = null,
    viewModel: DeviceManagerViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    val requiredPermissions = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    } else {
        arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
    }

    fun hasAllPermissions(): Boolean = requiredPermissions.all {
        ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) { result ->
        val granted = result.values.all { it }
        viewModel.onPermissionUpdated(granted)
        if (granted) viewModel.startScan()
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.onPermissionUpdated(hasAllPermissions())
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(Unit) {
        viewModel.onPermissionUpdated(hasAllPermissions())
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
                title = "Device Manager",
                subtitle = "Live Bluetooth, Audio Route & BLE",
                state = state.bleScan.state,
                onBack = onBack,
                trailing = {
                    HeaderCircleIconButton(
                        icon = Icons.Rounded.Refresh,
                        contentDescription = stringResource(R.string.cd_refresh_status),
                        onClick = viewModel::refreshRemote,
                        modifier = Modifier.testTag("device_refresh_button"),
                    )
                },
            )

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 18.dp, end = 18.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                if (!state.bleScan.isBluetoothAvailable || !state.bleScan.isBluetoothEnabled || !state.hasBlePermission) {
                    item {
                        val title = when {
                            !state.bleScan.isBluetoothAvailable -> "Bluetooth Unavailable"
                            !state.bleScan.isBluetoothEnabled -> "Bluetooth Turned Off"
                            else -> "Nearby Devices Permission Needed"
                        }
                        val actionLabel = when {
                            !state.bleScan.isBluetoothAvailable -> null
                            !state.bleScan.isBluetoothEnabled -> "BT Settings"
                            else -> "Grant"
                        }
                        StateNoticeBanner(
                            state = OperationalState.UNAVAILABLE,
                            title = title,
                            body = state.bleScan.statusDetail,
                            actionLabel = actionLabel,
                            onAction = {
                                if (!state.bleScan.isBluetoothEnabled) {
                                    runCatching {
                                        context.startActivity(
                                            Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                        )
                                    }
                                } else {
                                    permissionLauncher.launch(requiredPermissions)
                                }
                            },
                        )
                    }
                }

                // Product-Style Smartwatch / Connected Bluetooth Hero
                item {
                    GlassSurfaceCard(
                        contentPadding = PaddingValues(20.dp),
                        shape = RoundedCornerShape(28.dp),
                        borderColor = CyanAccent.copy(alpha = 0.22f),
                        elevation = 3.dp,
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            WatchProductVisual(
                                batteryPercent = state.remoteDevice.batteryPercent,
                                state = state.remoteDevice.state,
                                isScanning = state.bleScan.isScanning,
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                StatusBadge(state = state.remoteDevice.state)
                                Spacer(modifier = Modifier.height(8.dp))
                                Text(
                                    text = state.remoteDevice.deviceName,
                                    style = MaterialTheme.typography.titleLarge,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = "Transport: ${state.remoteDevice.transport}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Spacer(modifier = Modifier.height(8.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    PastelPillTag(
                                        text = "BAT ${state.remoteDevice.batteryPercent?.let { "$it%" } ?: "—"}",
                                        accent = MintAccent,
                                        container = MintAccentSoft,
                                    )
                                    PastelPillTag(
                                        text = "FW ${state.remoteDevice.firmwareVersion ?: "—"}",
                                        accent = CyanAccent,
                                        container = CyanAccentSoft,
                                    )
                                }
                            }
                        }
                    }
                }

                // Live Bluetooth Headset / Audio Routing Card
                item {
                    SectionLabel("Bluetooth Audio Routing")
                    GlassSurfaceCard(
                        shape = RoundedCornerShape(24.dp),
                        borderColor = if (state.bluetoothAudio.isBluetoothHeadsetConnected) {
                            BlueAccent.copy(alpha = 0.24f)
                        } else {
                            Color.Transparent
                        },
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.weight(1f),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(40.dp)
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(BlueAccentSoft),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = if (state.bluetoothAudio.isBluetoothHeadsetConnected) {
                                            Icons.Rounded.BluetoothAudio
                                        } else {
                                            Icons.Rounded.Headset
                                        },
                                        contentDescription = null,
                                        tint = BlueAccent,
                                    )
                                }
                                Column {
                                    Text(
                                        text = state.bluetoothAudio.deviceName ?: "Phone Audio Route",
                                        style = MaterialTheme.typography.titleMedium,
                                    )
                                    Text(
                                        text = "${state.bluetoothAudio.activeInputLabel} -> ${state.bluetoothAudio.activeOutputLabel}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            StatusBadge(
                                state = if (state.bluetoothAudio.isBluetoothHeadsetConnected) {
                                    OperationalState.CONNECTED
                                } else {
                                    OperationalState.UNAVAILABLE
                                },
                                customLabel = if (state.bluetoothAudio.isBluetoothHeadsetConnected) "LINKED" else "PHONE",
                            )
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = state.bluetoothAudio.statusDetail,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                // Connected Bluetooth Devices (Live system profile + GATT state)
                if (state.bleScan.connectedBluetoothDevices.isNotEmpty()) {
                    item {
                        SectionLabel("Connected Bluetooth Devices (${state.bleScan.connectedBluetoothDevices.size})")
                    }
                    items(state.bleScan.connectedBluetoothDevices, key = { "conn_${it.address}" }) { dev ->
                        GlassSurfaceCard(
                            onClick = { viewModel.connectPeripheral(dev.address) },
                            shape = RoundedCornerShape(22.dp),
                            borderColor = MintAccent.copy(alpha = 0.25f),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(36.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(MintAccentSoft),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(Icons.Rounded.BluetoothConnected, null, tint = MintAccent, modifier = Modifier.size(18.dp))
                                    }
                                    Column {
                                        Text(dev.deviceName, style = MaterialTheme.typography.titleSmall)
                                        Text(
                                            text = dev.transport,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                                StatusBadge(state = dev.state)
                            }
                        }
                    }
                }

                // Bonded / Paired Bluetooth Devices
                if (state.bleScan.pairedDevices.isNotEmpty()) {
                    item {
                        SectionLabel("Paired Bluetooth Devices (${state.bleScan.pairedDevices.size})")
                    }
                    items(state.bleScan.pairedDevices, key = { "paired_${it.address}" }) { dev ->
                        GlassSurfaceCard(
                            onClick = { viewModel.connectPeripheral(dev.address) },
                            shape = RoundedCornerShape(22.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(36.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(VioletAccentSoft),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(Icons.Rounded.Watch, null, tint = VioletAccent, modifier = Modifier.size(18.dp))
                                    }
                                    Column {
                                        Text(dev.deviceName, style = MaterialTheme.typography.titleSmall)
                                        Text(
                                            text = dev.transport,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                                StatusBadge(
                                    state = dev.state,
                                    customLabel = if (dev.state == OperationalState.CONNECTED) "CONNECTED" else "PAIRED",
                                )
                            }
                        }
                    }
                }

                // BLE Discovery Card
                item {
                    SectionLabel("Bluetooth Low Energy")
                    GlassSurfaceCard(shape = RoundedCornerShape(24.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(40.dp)
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(CyanAccentSoft),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = when {
                                            !state.bleScan.isBluetoothEnabled -> Icons.Rounded.BluetoothDisabled
                                            state.bleScan.isScanning -> Icons.AutoMirrored.Rounded.BluetoothSearching
                                            else -> Icons.Rounded.Bluetooth
                                        },
                                        contentDescription = null,
                                        tint = CyanAccent,
                                    )
                                }
                                Text(
                                    text = if (state.bleScan.isScanning) "Scanning nearby…" else "BLE Adapter & GATT",
                                    style = MaterialTheme.typography.titleMedium,
                                )
                            }
                            StatusBadge(state = state.bleScan.state)
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = state.bleScan.statusDetail,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(modifier = Modifier.height(14.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(
                                onClick = {
                                    if (state.bleScan.isScanning) {
                                        viewModel.stopScan()
                                    } else if (hasAllPermissions()) {
                                        viewModel.onPermissionUpdated(true)
                                        viewModel.startScan()
                                    } else {
                                        permissionLauncher.launch(requiredPermissions)
                                    }
                                },
                                shape = RoundedCornerShape(50),
                                colors = ButtonDefaults.buttonColors(containerColor = CyanAccent),
                                modifier = Modifier.testTag("device_ble_scan_button"),
                            ) {
                                Text(if (state.bleScan.isScanning) "Stop Scan" else "Scan BLE")
                            }
                            if (state.bleScan.connectedDevice != null) {
                                OutlinedButton(
                                    onClick = viewModel::disconnectPeripheral,
                                    shape = RoundedCornerShape(50),
                                    modifier = Modifier.testTag("device_ble_disconnect_button"),
                                ) {
                                    Text("Disconnect")
                                }
                            }
                        }
                    }
                }

                if (state.bleScan.discoveredDevices.isNotEmpty()) {
                    items(state.bleScan.discoveredDevices, key = { "scan_${it.address}" }) { dev ->
                        GlassSurfaceCard(
                            onClick = { viewModel.connectPeripheral(dev.address) },
                            shape = RoundedCornerShape(22.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(36.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(VioletAccentSoft),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(Icons.Rounded.Watch, null, tint = VioletAccent, modifier = Modifier.size(18.dp))
                                    }
                                    Column {
                                        Text(dev.deviceName, style = MaterialTheme.typography.titleSmall)
                                        Text(
                                            text = "Signal RSSI ${dev.rssiDbm ?: "—"} dBm · ${dev.transport}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                                StatusBadge(state = dev.state)
                            }
                        }
                    }
                }

                // Refined Device Controls
                item {
                    SectionLabel("Quick Control Relay (Wear OS :wear module required)")
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        DeviceControlPill(
                            icon = Icons.Rounded.NotificationsActive,
                            label = "Ping",
                            accent = BlueAccent,
                            container = Color.White,
                            onClick = { viewModel.sendWatchCommand("find_watch") },
                            testTag = "device_cmd_ping",
                            modifier = Modifier.weight(1f),
                        )
                        DeviceControlPill(
                            icon = Icons.Rounded.Vibration,
                            label = "Haptic",
                            accent = VioletAccent,
                            container = Color.White,
                            onClick = { viewModel.sendWatchCommand("haptic_pulse") },
                            testTag = "device_cmd_haptic",
                            modifier = Modifier.weight(1f),
                        )
                        DeviceControlPill(
                            icon = Icons.Rounded.DoNotDisturbOn,
                            label = "DND",
                            accent = PeachAccent,
                            container = Color.White,
                            onClick = { viewModel.sendWatchCommand("toggle_dnd") },
                            testTag = "device_cmd_dnd",
                            modifier = Modifier.weight(1f),
                        )
                    }
                    state.lastCommandMessage?.let { msg ->
                        Spacer(modifier = Modifier.height(10.dp))
                        StateNoticeBanner(
                            state = state.lastCommandState ?: state.remoteDevice.state,
                            title = "Command Dispatch",
                            body = msg,
                        )
                    }
                }

                item {
                    SectionLabel("Wear OS Integration Interface")
                    GlassSurfaceCard(shape = RoundedCornerShape(24.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = state.wearBridge.protocolVersion,
                                style = MaterialTheme.typography.titleSmall,
                            )
                            StatusBadge(state = state.wearBridge.state)
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = state.wearBridge.statusMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        PastelPillTag(
                            text = "Capabilities: ${state.wearBridge.registeredCapabilities.joinToString(", ")}",
                            accent = PeachAccent,
                            container = PeachAccentSoft,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DeviceControlPill(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    accent: Color,
    container: Color,
    onClick: () -> Unit,
    testTag: String,
    modifier: Modifier = Modifier,
) {
    GlassSurfaceCard(
        modifier = modifier.testTag(testTag),
        onClick = onClick,
        contentPadding = PaddingValues(vertical = 14.dp, horizontal = 8.dp),
        containerColor = container,
        borderColor = accent.copy(alpha = 0.22f),
        shape = RoundedCornerShape(22.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(13.dp))
                    .background(accent.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = label, tint = accent, modifier = Modifier.size(20.dp))
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}
