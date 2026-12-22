package com.example.data.ble

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothHeadset
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.domain.ble.BleDiscoveryService
import com.example.domain.ble.BleScanSnapshot
import com.example.domain.model.DeviceTelemetry
import com.example.domain.model.OperationalState
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Real-time Android Bluetooth Classic & BLE discovery and GATT client manager.
 * Listens directly to BluetoothAdapter, ACL, bond, and audio profile state broadcasts,
 * enumerates bonded & connected devices when permitted, and performs genuine BluetoothGatt
 * connections without fabricating device presence or telemetry.
 */
@Singleton
class PlatformBleManager @Inject constructor(
    @ApplicationContext private val context: Context,
) : BleDiscoveryService {

    private val bluetoothManager: BluetoothManager? =
        context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val adapter: BluetoothAdapter? = bluetoothManager?.adapter

    private val mainHandler = Handler(Looper.getMainLooper())
    private val stopScanRunnable = Runnable { stopDiscovery() }

    private val _scanState = MutableStateFlow(buildInitialSnapshot())
    override val scanState: StateFlow<BleScanSnapshot> = _scanState.asStateFlow()

    private var activeScanner: BluetoothLeScanner? = null
    private var activeGatt: BluetoothGatt? = null
    private var pendingFirmwareChar: BluetoothGattCharacteristic? = null

    private var headsetProxy: BluetoothHeadset? = null
    private var a2dpProxy: BluetoothA2dp? = null
    private var receiverRegistered = false

    private val gattCallback = object : BluetoothGattCallback() {
        @SuppressLint("MissingPermission")
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            val address = gatt.device?.address ?: return
            val name = safeDeviceName(gatt.device, "BLE Peripheral")
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                val connected = DeviceTelemetry(
                    deviceName = name,
                    address = address,
                    rssiDbm = _scanState.value.discoveredDevices.firstOrNull { it.address == address }?.rssiDbm,
                    batteryPercent = null,
                    firmwareVersion = null,
                    state = OperationalState.CONNECTED,
                    transport = "Bluetooth LE (GATT)",
                )
                _scanState.update { current ->
                    current.copy(
                        state = OperationalState.CONNECTED,
                        connectedDevice = connected,
                        statusDetail = "Connected to $name via BLE GATT. Discovering services...",
                    )
                }
                refreshAdapterState()
                try {
                    gatt.discoverServices()
                } catch (_: SecurityException) {
                    _scanState.update {
                        it.copy(statusDetail = "Connected to $name; permission denied while discovering GATT services.")
                    }
                }
            } else {
                val reason = if (newState == BluetoothProfile.STATE_DISCONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                    "Disconnected from $name."
                } else {
                    "BLE GATT connection closed for $name (status $status)."
                }
                try {
                    gatt.close()
                } catch (_: Exception) {
                }
                if (activeGatt == gatt) {
                    activeGatt = null
                }
                pendingFirmwareChar = null
                _scanState.update { current ->
                    val nextConnected = if (current.connectedDevice?.address == address) null else current.connectedDevice
                    current.copy(
                        connectedDevice = nextConnected,
                        statusDetail = reason,
                    )
                }
                refreshAdapterState()
            }
        }

        @SuppressLint("MissingPermission")
        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            val name = safeDeviceName(gatt.device, "BLE Peripheral")
            if (status != BluetoothGatt.GATT_SUCCESS) {
                _scanState.update {
                    it.copy(statusDetail = "Connected to $name (GATT service discovery failed: $status).")
                }
                return
            }
            val batteryChar = gatt.getService(BATTERY_SERVICE_UUID)?.getCharacteristic(BATTERY_LEVEL_CHAR_UUID)
            pendingFirmwareChar = gatt.getService(DEVICE_INFO_SERVICE_UUID)?.getCharacteristic(FIRMWARE_REV_CHAR_UUID)
            val firstChar = batteryChar ?: pendingFirmwareChar
            if (firstChar == batteryChar) {
                // Firmware char will be read after battery char callback returns
            } else {
                pendingFirmwareChar = null
            }

            if (firstChar != null) {
                try {
                    @Suppress("DEPRECATION")
                    gatt.readCharacteristic(firstChar)
                } catch (_: Exception) {
                }
            }
            _scanState.update {
                it.copy(statusDetail = "Connected to $name (${gatt.services.size} GATT service(s) ready).")
            }
        }

        @Deprecated("Deprecated in API 33")
        @Suppress("DEPRECATION")
        override fun onCharacteristicRead(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int,
        ) {
            handleCharacteristicValue(gatt, characteristic, characteristic.value, status)
        }

        override fun onCharacteristicRead(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
            status: Int,
        ) {
            handleCharacteristicValue(gatt, characteristic, value, status)
        }

        @SuppressLint("MissingPermission")
        private fun handleCharacteristicValue(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray?,
            status: Int,
        ) {
            if (status == BluetoothGatt.GATT_SUCCESS && value != null && value.isNotEmpty()) {
                when (characteristic.uuid) {
                    BATTERY_LEVEL_CHAR_UUID -> {
                        val battery = value[0].toInt() and 0xFF
                        if (battery in 0..100) {
                            _scanState.update { current ->
                                current.copy(
                                    connectedDevice = current.connectedDevice?.copy(batteryPercent = battery),
                                )
                            }
                        }
                        val nextFw = pendingFirmwareChar
                        pendingFirmwareChar = null
                        if (nextFw != null) {
                            try {
                                @Suppress("DEPRECATION")
                                gatt.readCharacteristic(nextFw)
                            } catch (_: Exception) {
                            }
                        }
                    }
                    FIRMWARE_REV_CHAR_UUID -> {
                        val fw = value.toString(Charsets.UTF_8).trim().takeIf { it.isNotEmpty() }
                        if (fw != null) {
                            _scanState.update { current ->
                                current.copy(
                                    connectedDevice = current.connectedDevice?.copy(firmwareVersion = fw),
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    private val profileListener = object : BluetoothProfile.ServiceListener {
        override fun onServiceConnected(profile: Int, proxy: BluetoothProfile?) {
            when (profile) {
                BluetoothProfile.HEADSET -> headsetProxy = proxy as? BluetoothHeadset
                BluetoothProfile.A2DP -> a2dpProxy = proxy as? BluetoothA2dp
            }
            refreshAdapterState()
        }

        override fun onServiceDisconnected(profile: Int) {
            when (profile) {
                BluetoothProfile.HEADSET -> headsetProxy = null
                BluetoothProfile.A2DP -> a2dpProxy = null
            }
            refreshAdapterState()
        }
    }

    private val bluetoothReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            when (action) {
                BluetoothAdapter.ACTION_STATE_CHANGED -> {
                    val btState = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
                    if (btState == BluetoothAdapter.STATE_OFF || btState == BluetoothAdapter.STATE_TURNING_OFF) {
                        handleAdapterTurnedOff()
                    } else {
                        refreshAdapterState()
                    }
                }
                BluetoothDevice.ACTION_ACL_CONNECTED,
                BluetoothDevice.ACTION_ACL_DISCONNECTED,
                BluetoothDevice.ACTION_BOND_STATE_CHANGED,
                BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED,
                BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED,
                -> {
                    if (action == BluetoothDevice.ACTION_ACL_DISCONNECTED) {
                        val dev = intent.getBluetoothDeviceExtra()
                        val addr = dev?.address
                        if (addr != null && _scanState.value.connectedDevice?.address == addr) {
                            closeActiveGatt()
                        }
                    }
                    refreshAdapterState()
                }
            }
        }
    }

    private val scanCallback = object : ScanCallback() {
        @SuppressLint("MissingPermission")
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val device = result.device ?: return
            val address = device.address ?: return
            val advertisedName = try {
                result.scanRecord?.deviceName
            } catch (_: Exception) {
                null
            }
            val name = safeDeviceName(device, "BLE Device", advertisedName)
            val isAlreadyConnected = _scanState.value.connectedDevice?.address == address ||
                _scanState.value.connectedBluetoothDevices.any { it.address == address }
            val telemetry = DeviceTelemetry(
                deviceName = name,
                address = address,
                rssiDbm = result.rssi,
                batteryPercent = if (isAlreadyConnected) _scanState.value.connectedDevice?.batteryPercent else null,
                firmwareVersion = if (isAlreadyConnected) _scanState.value.connectedDevice?.firmwareVersion else null,
                state = if (isAlreadyConnected) OperationalState.CONNECTED else OperationalState.SIMULATED,
                transport = "Bluetooth LE",
            )
            _scanState.update { current ->
                val updated = current.discoveredDevices.toMutableList()
                val idx = updated.indexOfFirst { it.address == address }
                if (idx >= 0) updated[idx] = telemetry else updated.add(telemetry)
                current.copy(
                    discoveredDevices = updated.sortedByDescending { it.rssiDbm ?: -120 },
                    statusDetail = "Discovered ${updated.size} nearby BLE peripheral(s).",
                )
            }
        }

        override fun onScanFailed(errorCode: Int) {
            mainHandler.removeCallbacks(stopScanRunnable)
            _scanState.update {
                it.copy(
                    isScanning = false,
                    state = if (it.connectedDevice != null || it.connectedBluetoothDevices.isNotEmpty()) {
                        OperationalState.CONNECTED
                    } else {
                        OperationalState.UNAVAILABLE
                    },
                    statusDetail = "BLE scan failed (code $errorCode). Ensure Bluetooth and Nearby Devices permissions are enabled.",
                )
            }
        }
    }

    init {
        registerBluetoothObservers()
        refreshAdapterState()
    }

    private fun registerBluetoothObservers() {
        if (!receiverRegistered) {
            try {
                val filter = IntentFilter().apply {
                    addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
                    addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
                    addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
                    addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
                    addAction(BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED)
                    addAction(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    context.registerReceiver(bluetoothReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
                } else {
                    context.registerReceiver(bluetoothReceiver, filter)
                }
                receiverRegistered = true
            } catch (ex: Exception) {
                Log.w(TAG, "Unable to register Bluetooth state receiver: ${ex.message}")
            }
        }
        adapter?.let { btAdapter ->
            try {
                btAdapter.getProfileProxy(context, profileListener, BluetoothProfile.HEADSET)
                btAdapter.getProfileProxy(context, profileListener, BluetoothProfile.A2DP)
            } catch (_: Exception) {
            }
        }
    }

    private fun buildInitialSnapshot(): BleScanSnapshot {
        val available = adapter != null
        val enabled = isAdapterEnabledSafe()
        val hasPerm = hasConnectPermission() && hasScanPermission()
        val detail = when {
            !available -> "Bluetooth radio is unavailable on this device or emulator."
            !enabled -> "Bluetooth is turned off. Enable Bluetooth to view paired and connected devices."
            !hasPerm -> "Nearby Devices permission is needed to inspect paired devices and scan BLE."
            else -> "Bluetooth ready. Tap Scan BLE to discover nearby peripherals."
        }
        return BleScanSnapshot(
            state = OperationalState.UNAVAILABLE,
            isBluetoothAvailable = available,
            isBluetoothEnabled = enabled,
            isScanning = false,
            statusDetail = detail,
            discoveredDevices = emptyList(),
            connectedDevice = null,
            pairedDevices = emptyList(),
            connectedBluetoothDevices = emptyList(),
            hasBluetoothPermission = hasPerm,
        )
    }

    override fun refreshAdapterState() {
        val available = adapter != null
        val enabled = isAdapterEnabledSafe()
        val hasConnectPerm = hasConnectPermission()
        val hasScanPerm = hasScanPermission()
        val hasFullPerm = hasConnectPerm && hasScanPerm

        val connectedList = if (available && enabled && hasConnectPerm) {
            queryConnectedBluetoothDevices()
        } else {
            emptyList()
        }

        val pairedList = if (available && hasConnectPerm) {
            queryPairedDevices(connectedAddresses = connectedList.map { it.address }.toSet(), isAdapterOn = enabled)
        } else {
            emptyList()
        }

        _scanState.update { current ->
            val gattConnected = if (enabled) current.connectedDevice else null
            val mergedConnected = buildList {
                if (gattConnected != null && gattConnected.state == OperationalState.CONNECTED) {
                    add(gattConnected)
                }
                connectedList.forEach { dev ->
                    if (none { it.address == dev.address }) {
                        add(dev)
                    }
                }
            }
            val anyConnected = mergedConnected.isNotEmpty()
            val overallState = when {
                !available || !enabled -> OperationalState.UNAVAILABLE
                anyConnected -> OperationalState.CONNECTED
                hasFullPerm -> OperationalState.SIMULATED
                else -> OperationalState.UNAVAILABLE
            }
            val detail = when {
                !available -> "Bluetooth radio is unavailable on this device or emulator."
                !enabled -> "Bluetooth is turned off. Turn on Bluetooth in system settings."
                !hasConnectPerm || !hasScanPerm -> "Bluetooth permission denied. Grant Nearby Devices permission in settings."
                current.isScanning -> "Scanning nearby BLE peripherals..."
                mergedConnected.isNotEmpty() -> {
                    val primary = mergedConnected.first()
                    "Connected to ${primary.deviceName} (${primary.transport})."
                }
                pairedList.isNotEmpty() -> "${pairedList.size} paired Bluetooth device(s) detected; none actively connected."
                else -> "Bluetooth enabled and ready. Tap Scan BLE to discover watches."
            }

            current.copy(
                state = overallState,
                isBluetoothAvailable = available,
                isBluetoothEnabled = enabled,
                isScanning = if (!enabled) false else current.isScanning,
                statusDetail = detail,
                connectedDevice = gattConnected ?: mergedConnected.firstOrNull(),
                pairedDevices = pairedList,
                connectedBluetoothDevices = mergedConnected,
                hasBluetoothPermission = hasFullPerm,
            )
        }
    }

    @SuppressLint("MissingPermission")
    private fun queryPairedDevices(connectedAddresses: Set<String>, isAdapterOn: Boolean): List<DeviceTelemetry> {
        val currentAdapter = adapter ?: return emptyList()
        return try {
            currentAdapter.bondedDevices.orEmpty().map { device ->
                val isConnected = isAdapterOn && device.address in connectedAddresses
                val name = safeDeviceName(device, "Paired Bluetooth Device")
                DeviceTelemetry(
                    deviceName = name,
                    address = device.address ?: "Unknown",
                    rssiDbm = null,
                    batteryPercent = null,
                    firmwareVersion = null,
                    state = if (isConnected) OperationalState.CONNECTED else OperationalState.UNAVAILABLE,
                    transport = describeDeviceTransport(device),
                )
            }.sortedByDescending { it.state == OperationalState.CONNECTED }
        } catch (_: SecurityException) {
            emptyList()
        } catch (_: Exception) {
            emptyList()
        }
    }

    @SuppressLint("MissingPermission")
    private fun queryConnectedBluetoothDevices(): List<DeviceTelemetry> {
        val connectedMap = linkedMapOf<String, DeviceTelemetry>()
        try {
            bluetoothManager?.getConnectedDevices(BluetoothProfile.GATT).orEmpty().forEach { dev ->
                val addr = dev.address ?: return@forEach
                connectedMap[addr] = DeviceTelemetry(
                    deviceName = safeDeviceName(dev, "BLE Device"),
                    address = addr,
                    rssiDbm = null,
                    batteryPercent = _scanState.value.connectedDevice?.takeIf { it.address == addr }?.batteryPercent,
                    firmwareVersion = _scanState.value.connectedDevice?.takeIf { it.address == addr }?.firmwareVersion,
                    state = OperationalState.CONNECTED,
                    transport = "Bluetooth LE (GATT)",
                )
            }
        } catch (_: SecurityException) {
        } catch (_: Exception) {
        }

        try {
            headsetProxy?.connectedDevices.orEmpty().forEach { dev ->
                val addr = dev.address ?: return@forEach
                connectedMap[addr] = DeviceTelemetry(
                    deviceName = safeDeviceName(dev, "Bluetooth Headset"),
                    address = addr,
                    rssiDbm = null,
                    batteryPercent = null,
                    firmwareVersion = null,
                    state = OperationalState.CONNECTED,
                    transport = "Bluetooth HFP (Voice & Mic)",
                )
            }
        } catch (_: SecurityException) {
        } catch (_: Exception) {
        }

        try {
            a2dpProxy?.connectedDevices.orEmpty().forEach { dev ->
                val addr = dev.address ?: return@forEach
                val existing = connectedMap[addr]
                connectedMap[addr] = existing?.copy(
                    transport = "Bluetooth HFP + A2DP Audio",
                ) ?: DeviceTelemetry(
                    deviceName = safeDeviceName(dev, "Bluetooth Audio"),
                    address = addr,
                    rssiDbm = null,
                    batteryPercent = null,
                    firmwareVersion = null,
                    state = OperationalState.CONNECTED,
                    transport = "Bluetooth A2DP Audio",
                )
            }
        } catch (_: SecurityException) {
        } catch (_: Exception) {
        }

        return connectedMap.values.toList()
    }

    @SuppressLint("MissingPermission")
    override fun startDiscovery(hasRuntimePermission: Boolean) {
        val permGranted = hasRuntimePermission && hasScanPermission()
        if (!permGranted) {
            _scanState.update {
                it.copy(
                    isScanning = false,
                    hasBluetoothPermission = false,
                    state = OperationalState.UNAVAILABLE,
                    statusDetail = "Bluetooth scan permission is required before scanning.",
                )
            }
            return
        }
        val currentAdapter = adapter
        if (currentAdapter == null) {
            _scanState.update {
                it.copy(
                    isBluetoothAvailable = false,
                    isBluetoothEnabled = false,
                    isScanning = false,
                    state = OperationalState.UNAVAILABLE,
                    statusDetail = "No Bluetooth hardware adapter detected on this device.",
                )
            }
            return
        }
        if (!currentAdapter.isEnabled) {
            _scanState.update {
                it.copy(
                    isBluetoothEnabled = false,
                    isScanning = false,
                    state = OperationalState.UNAVAILABLE,
                    statusDetail = "Bluetooth is turned off. Enable Bluetooth to start discovery.",
                )
            }
            return
        }

        try {
            mainHandler.removeCallbacks(stopScanRunnable)
            val scanner = currentAdapter.bluetoothLeScanner
            if (scanner == null) {
                _scanState.update {
                    it.copy(
                        isScanning = false,
                        state = OperationalState.UNAVAILABLE,
                        statusDetail = "BLE scanner service is unavailable on this adapter.",
                    )
                }
                return
            }
            activeScanner = scanner
            val settings = ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                .build()
            scanner.startScan(null, settings, scanCallback)
            mainHandler.postDelayed(stopScanRunnable, SCAN_TIMEOUT_MS)
            _scanState.update {
                it.copy(
                    isScanning = true,
                    isBluetoothAvailable = true,
                    isBluetoothEnabled = true,
                    hasBluetoothPermission = true,
                    discoveredDevices = emptyList(),
                    statusDetail = "Scanning nearby Bluetooth Low Energy peripherals (12s timeout)...",
                )
            }
        } catch (_: SecurityException) {
            _scanState.update {
                it.copy(
                    isScanning = false,
                    hasBluetoothPermission = false,
                    state = OperationalState.UNAVAILABLE,
                    statusDetail = "Android denied BLE scan access. Re-check Nearby Devices permission.",
                )
            }
        } catch (ex: Exception) {
            _scanState.update {
                it.copy(
                    isScanning = false,
                    state = OperationalState.UNAVAILABLE,
                    statusDetail = "Unable to start BLE scan: ${ex.message ?: "unknown error"}",
                )
            }
        }
    }

    @SuppressLint("MissingPermission")
    override fun stopDiscovery() {
        mainHandler.removeCallbacks(stopScanRunnable)
        try {
            activeScanner?.stopScan(scanCallback)
        } catch (_: Exception) {
        } finally {
            activeScanner = null
            _scanState.update { current ->
                current.copy(
                    isScanning = false,
                    statusDetail = when {
                        !current.isBluetoothEnabled -> "Bluetooth is turned off."
                        current.discoveredDevices.isEmpty() -> "Scan stopped. No nearby BLE peripherals discovered."
                        else -> "Scan stopped. ${current.discoveredDevices.size} peripheral(s) found."
                    },
                )
            }
        }
    }

    @SuppressLint("MissingPermission")
    override fun connectToDevice(address: String, hasRuntimePermission: Boolean) {
        if (!hasRuntimePermission || !hasConnectPermission()) {
            _scanState.update {
                it.copy(
                    hasBluetoothPermission = false,
                    statusDetail = "Grant Nearby Devices permission to connect to a Bluetooth device.",
                )
            }
            return
        }
        val currentAdapter = adapter
        if (currentAdapter == null || !currentAdapter.isEnabled) {
            _scanState.update {
                it.copy(
                    isBluetoothEnabled = false,
                    statusDetail = "Turn on Bluetooth before connecting to a device.",
                )
            }
            return
        }

        val candidate = _scanState.value.discoveredDevices.firstOrNull { it.address == address }
            ?: _scanState.value.pairedDevices.firstOrNull { it.address == address }
        if (candidate == null) {
            _scanState.update {
                it.copy(statusDetail = "Device $address is unavailable in current scan or paired list.")
            }
            return
        }

        try {
            stopDiscovery()
            closeActiveGatt()
            val remote = currentAdapter.getRemoteDevice(address)
            activeGatt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                remote.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
            } else {
                remote.connectGatt(context, false, gattCallback)
            }
            _scanState.update {
                it.copy(
                    statusDetail = "Connecting to ${candidate.deviceName} ($address) over BLE GATT...",
                )
            }
        } catch (_: SecurityException) {
            _scanState.update {
                it.copy(statusDetail = "Bluetooth connect permission denied by Android.")
            }
        } catch (ex: Exception) {
            _scanState.update {
                it.copy(statusDetail = "Unable to connect to ${candidate.deviceName}: ${ex.message ?: "error"}")
            }
        }
    }

    @SuppressLint("MissingPermission")
    override fun disconnectCurrent() {
        closeActiveGatt()
        _scanState.update {
            it.copy(
                connectedDevice = null,
                statusDetail = "Disconnected active BLE GATT session.",
            )
        }
        refreshAdapterState()
    }

    private fun handleAdapterTurnedOff() {
        mainHandler.removeCallbacks(stopScanRunnable)
        activeScanner = null
        closeActiveGatt()
        _scanState.update {
            it.copy(
                state = OperationalState.UNAVAILABLE,
                isBluetoothEnabled = false,
                isScanning = false,
                connectedDevice = null,
                connectedBluetoothDevices = emptyList(),
                statusDetail = "Bluetooth was turned off. Active Bluetooth connections closed.",
            )
        }
    }

    @SuppressLint("MissingPermission")
    private fun closeActiveGatt() {
        pendingFirmwareChar = null
        val gatt = activeGatt
        activeGatt = null
        if (gatt != null) {
            try {
                gatt.disconnect()
            } catch (_: Exception) {
            }
            try {
                gatt.close()
            } catch (_: Exception) {
            }
        }
    }

    private fun isAdapterEnabledSafe(): Boolean = try {
        adapter?.isEnabled == true
    } catch (_: SecurityException) {
        false
    }

    fun hasConnectPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH) == PackageManager.PERMISSION_GRANTED
        }
    }

    fun hasScanPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        }
    }

    @SuppressLint("MissingPermission")
    private fun safeDeviceName(
        device: BluetoothDevice?,
        fallback: String,
        advertisedName: String? = null,
    ): String {
        if (device == null) return fallback
        val directCandidates = mutableListOf<String?>()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                directCandidates += device.alias
            }
            directCandidates += device.name
        } catch (_: SecurityException) {
        } catch (_: Throwable) {
        }
        directCandidates += advertisedName

        val resolvedDirect = firstFriendlyName(directCandidates)
        if (resolvedDirect != null) return resolvedDirect

        val targetAddr = try {
            device.address
        } catch (_: SecurityException) {
            null
        }
        if (!targetAddr.isNullOrBlank()) {
            try {
                val bonded = adapter?.bondedDevices?.firstOrNull { it.address.equals(targetAddr, ignoreCase = true) }
                if (bonded != null) {
                    val bondedCandidates = mutableListOf<String?>()
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        bondedCandidates += bonded.alias
                    }
                    bondedCandidates += bonded.name
                    val resolvedBonded = firstFriendlyName(bondedCandidates)
                    if (resolvedBonded != null) return resolvedBonded
                }
            } catch (_: SecurityException) {
            } catch (_: Throwable) {
            }
        }
        return fallback
    }

    @SuppressLint("MissingPermission")
    private fun describeDeviceTransport(device: BluetoothDevice): String {
        return try {
            when (device.type) {
                BluetoothDevice.DEVICE_TYPE_LE -> "Bluetooth LE"
                BluetoothDevice.DEVICE_TYPE_CLASSIC -> "Bluetooth Classic"
                BluetoothDevice.DEVICE_TYPE_DUAL -> "Bluetooth Dual (Classic + LE)"
                else -> "Bluetooth"
            }
        } catch (_: SecurityException) {
            "Bluetooth"
        }
    }

    override fun release() {
        stopDiscovery()
        closeActiveGatt()
        if (receiverRegistered) {
            try {
                context.unregisterReceiver(bluetoothReceiver)
            } catch (_: Exception) {
            }
            receiverRegistered = false
        }
        adapter?.let { btAdapter ->
            try {
                headsetProxy?.let { btAdapter.closeProfileProxy(BluetoothProfile.HEADSET, it) }
                a2dpProxy?.let { btAdapter.closeProfileProxy(BluetoothProfile.A2DP, it) }
            } catch (_: Exception) {
            }
            headsetProxy = null
            a2dpProxy = null
        }
    }

    companion object {
        private const val TAG = "PlatformBleManager"
        private const val SCAN_TIMEOUT_MS = 12_000L

        private val MAC_ADDRESS_REGEX = Regex("^([0-9A-Fa-f]{2}[:-]){5}[0-9A-Fa-f]{2}$")
        private val BATTERY_SERVICE_UUID = UUID.fromString("0000180F-0000-1000-8000-00805f9b34fb")
        private val BATTERY_LEVEL_CHAR_UUID = UUID.fromString("00002A19-0000-1000-8000-00805f9b34fb")
        private val DEVICE_INFO_SERVICE_UUID = UUID.fromString("0000180A-0000-1000-8000-00805f9b34fb")
        private val FIRMWARE_REV_CHAR_UUID = UUID.fromString("00002A26-0000-1000-8000-00805f9b34fb")

        fun isMacAddress(value: String?): Boolean {
            val trimmed = value?.trim().orEmpty()
            return trimmed.isNotEmpty() && MAC_ADDRESS_REGEX.matches(trimmed)
        }

        fun firstFriendlyName(candidates: Iterable<String?>): String? {
            return candidates
                .mapNotNull { it?.trim() }
                .firstOrNull { candidate ->
                    candidate.isNotEmpty() &&
                        !candidate.equals("null", ignoreCase = true) &&
                        !isMacAddress(candidate)
                }
        }
    }
}

@Suppress("DEPRECATION")
private fun Intent.getBluetoothDeviceExtra(): BluetoothDevice? {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
    } else {
        getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
    }
}
