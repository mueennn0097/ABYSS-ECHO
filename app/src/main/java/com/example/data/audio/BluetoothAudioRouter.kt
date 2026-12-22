package com.example.data.audio

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHeadset
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.domain.model.BluetoothAudioSnapshot
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Real Android Bluetooth headphone microphone & output router with AudioFocus management.
 * Supports modern API 31+ setCommunicationDevice() and legacy SCO fallback (API 24-30),
 * monitors live Bluetooth adapter/ACL/profile/AudioDevice removals, and notifies active
 * voice sessions immediately if a Bluetooth headset disconnects mid-session.
 */
@Singleton
class BluetoothAudioRouter @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val bluetoothAdapter: BluetoothAdapter? =
        (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
    private val mainHandler = Handler(Looper.getMainLooper())

    private val _state = MutableStateFlow(BluetoothAudioSnapshot())
    val state: StateFlow<BluetoothAudioSnapshot> = _state.asStateFlow()

    private val _disconnectionEvents = MutableSharedFlow<String>(
        replay = 0,
        extraBufferCapacity = 4,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val disconnectionEvents: SharedFlow<String> = _disconnectionEvents.asSharedFlow()

    private var audioFocusRequest: AudioFocusRequest? = null
    private var focusHeld = false
    private var scoRequested = false
    private var isDeviceCallbackRegistered = false
    private var isReceiverRegistered = false
    private var lastRouteNotice: String? = null
    private var headsetProxy: BluetoothHeadset? = null
    private var a2dpProxy: BluetoothA2dp? = null

    private val profileListener = object : BluetoothProfile.ServiceListener {
        override fun onServiceConnected(profile: Int, proxy: BluetoothProfile?) {
            when (profile) {
                BluetoothProfile.HEADSET -> headsetProxy = proxy as? BluetoothHeadset
                BluetoothProfile.A2DP -> a2dpProxy = proxy as? BluetoothA2dp
            }
            refreshDevices()
        }

        override fun onServiceDisconnected(profile: Int) {
            when (profile) {
                BluetoothProfile.HEADSET -> headsetProxy = null
                BluetoothProfile.A2DP -> a2dpProxy = null
            }
            refreshDevices()
        }
    }

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            if (addedDevices?.any { isBluetoothMicType(it.type) || isBluetoothOutputType(it.type) } == true) {
                lastRouteNotice = null
            }
            refreshDevices()
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            val btRemoved = removedDevices?.any { isBluetoothMicType(it.type) || isBluetoothOutputType(it.type) } == true
            val wasBtConnected = _state.value.isBluetoothHeadsetConnected
            val previousName = _state.value.deviceName ?: "Bluetooth headset"
            refreshDevices()
            if (btRemoved || (wasBtConnected && !_state.value.isBluetoothHeadsetConnected)) {
                handleHeadsetDisconnected(previousName)
            }
        }
    }

    private val btAudioReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            when (intent?.action) {
                AudioManager.ACTION_SCO_AUDIO_STATE_UPDATED -> {
                    val scoState = intent.getIntExtra(
                        AudioManager.EXTRA_SCO_AUDIO_STATE,
                        AudioManager.SCO_AUDIO_STATE_DISCONNECTED,
                    )
                    if (scoState == AudioManager.SCO_AUDIO_STATE_DISCONNECTED && scoRequested && !_state.value.isBluetoothHeadsetConnected) {
                        handleHeadsetDisconnected(_state.value.deviceName ?: "Bluetooth headset")
                    } else {
                        refreshDevices()
                    }
                }
                BluetoothAdapter.ACTION_STATE_CHANGED -> {
                    val btState = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
                    if (btState == BluetoothAdapter.STATE_OFF || btState == BluetoothAdapter.STATE_TURNING_OFF) {
                        val wasConnected = _state.value.isBluetoothHeadsetConnected || scoRequested
                        val prevName = _state.value.deviceName ?: "Bluetooth audio"
                        scoRequested = false
                        clearPlatformCommunicationDevice()
                        refreshDevices()
                        if (wasConnected) {
                            handleHeadsetDisconnected(prevName)
                        }
                    } else {
                        lastRouteNotice = null
                        refreshDevices()
                    }
                }
                BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                    val wasConnected = _state.value.isBluetoothHeadsetConnected
                    val prevName = _state.value.deviceName ?: "Bluetooth headset"
                    refreshDevices()
                    if (wasConnected && !_state.value.isBluetoothHeadsetConnected) {
                        handleHeadsetDisconnected(prevName)
                    }
                }
                BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED,
                BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED,
                -> {
                    val profileState = intent.getIntExtra(BluetoothProfile.EXTRA_STATE, BluetoothProfile.STATE_DISCONNECTED)
                    val wasConnected = _state.value.isBluetoothHeadsetConnected
                    val prevName = _state.value.deviceName ?: "Bluetooth headset"
                    refreshDevices()
                    if (profileState == BluetoothProfile.STATE_DISCONNECTED && wasConnected && !_state.value.isBluetoothHeadsetConnected) {
                        handleHeadsetDisconnected(prevName)
                    } else if (profileState == BluetoothProfile.STATE_CONNECTED) {
                        lastRouteNotice = null
                        refreshDevices()
                    }
                }
            }
        }
    }

    init {
        registerCallbacks()
        refreshDevices()
    }

    private fun registerCallbacks() {
        val manager = audioManager ?: return
        try {
            if (!isDeviceCallbackRegistered) {
                manager.registerAudioDeviceCallback(deviceCallback, mainHandler)
                isDeviceCallbackRegistered = true
            }
        } catch (ex: Exception) {
            Log.w(TAG, "Unable to register AudioDeviceCallback: ${ex.message}")
        }
        try {
            if (!isReceiverRegistered) {
                val filter = IntentFilter().apply {
                    addAction(AudioManager.ACTION_SCO_AUDIO_STATE_UPDATED)
                    addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
                    addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
                    addAction(BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED)
                    addAction(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    context.registerReceiver(btAudioReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
                } else {
                    context.registerReceiver(btAudioReceiver, filter)
                }
                isReceiverRegistered = true
            }
        } catch (ex: Exception) {
            Log.w(TAG, "Unable to register BT/SCO receiver: ${ex.message}")
        }
        bluetoothAdapter?.let { adapter ->
            try {
                adapter.getProfileProxy(context, profileListener, BluetoothProfile.HEADSET)
                adapter.getProfileProxy(context, profileListener, BluetoothProfile.A2DP)
            } catch (_: Exception) {
            }
        }
    }

    fun hasBluetoothConnectPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.BLUETOOTH_CONNECT,
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun getPreferredBluetoothInputDevice(): AudioDeviceInfo? {
        val manager = audioManager ?: return null
        return try {
            manager.getDevices(AudioManager.GET_DEVICES_INPUTS).firstOrNull { isBluetoothMicType(it.type) }
        } catch (_: Exception) {
            null
        }
    }

    fun getPreferredBluetoothOutputDevice(): AudioDeviceInfo? {
        val manager = audioManager ?: return null
        return try {
            manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull { isBluetoothOutputType(it.type) }
        } catch (_: Exception) {
            null
        }
    }

    fun refreshDevices() {
        val manager = audioManager
        if (manager == null) {
            _state.value = BluetoothAudioSnapshot(
                hasBluetoothConnectPermission = hasBluetoothConnectPermission(),
                statusDetail = "AudioManager unavailable on this device.",
            )
            return
        }

        val permGranted = hasBluetoothConnectPermission()
        val btInput = getPreferredBluetoothInputDevice()
        val btOutput = getPreferredBluetoothOutputDevice()
        val btConnected = btInput != null || btOutput != null
        val productName = if (btConnected) {
            resolveFriendlyBluetoothName(btOutput, btInput)
        } else {
            null
        }

        val commActive = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val commDevice = manager.communicationDevice
                commDevice != null && isBluetoothCommType(commDevice.type)
            } else {
                @Suppress("DEPRECATION")
                manager.isBluetoothScoOn
            }
        } catch (_: Exception) {
            false
        }

        val inputLabel = when {
            btInput != null && commActive -> productName?.let { "$it (BT Mic Active)" } ?: "Bluetooth Microphone"
            btInput != null -> productName?.let { "$it (BT Mic Ready)" } ?: "Bluetooth Headset Mic"
            else -> "Phone Microphone"
        }
        val outputLabel = when {
            btOutput != null -> productName?.let { "$it (BT Audio)" } ?: "Bluetooth Headphones"
            else -> "Phone Speaker"
        }

        val detail = when {
            !permGranted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
                "Bluetooth permission needed for full headset control. Using default system audio."
            btConnected && commActive -> "Bluetooth headset active for voice input and audio output."
            btConnected && btInput != null -> "Bluetooth headset connected (${productName ?: "Headset"}). Ready to route mic/audio."
            btConnected -> "Bluetooth audio output connected (${productName ?: "Audio Device"}); no BT microphone profile detected."
            lastRouteNotice != null -> lastRouteNotice!!
            else -> "No Bluetooth audio headset connected. Using phone microphone and speaker."
        }

        _state.value = BluetoothAudioSnapshot(
            isBluetoothHeadsetConnected = btConnected,
            deviceName = productName,
            hasBluetoothMicrophone = btInput != null,
            isScoOrCommActive = commActive,
            isBluetoothOutputActive = btOutput != null,
            audioFocusHeld = focusHeld,
            hasBluetoothConnectPermission = permGranted,
            activeInputLabel = inputLabel,
            activeOutputLabel = outputLabel,
            statusDetail = detail,
            lastRouteNotice = lastRouteNotice,
        )
    }

    private fun handleHeadsetDisconnected(previousName: String) {
        scoRequested = false
        clearPlatformCommunicationDevice()
        val message = "$previousName disconnected — audio switched to Phone Speaker/Mic."
        lastRouteNotice = message
        refreshDevices()
        _disconnectionEvents.tryEmit(message)
    }

    /**
     * Activates Bluetooth microphone/output routing when a compatible headset is connected.
     */
    fun activateBluetoothRoute(preferBluetooth: Boolean): Boolean {
        val manager = audioManager ?: return false
        refreshDevices()
        if (!preferBluetooth) {
            deactivateBluetoothRoute()
            return false
        }
        if (!hasBluetoothConnectPermission() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            lastRouteNotice = "Grant Nearby Devices permission to route voice through Bluetooth."
            refreshDevices()
            return false
        }

        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val target = manager.availableCommunicationDevices.firstOrNull { isBluetoothCommType(it.type) }
                if (target != null) {
                    val ok = manager.setCommunicationDevice(target)
                    scoRequested = ok
                    lastRouteNotice = null
                    refreshDevices()
                    ok
                } else {
                    refreshDevices()
                    false
                }
            } else {
                val btInput = getPreferredBluetoothInputDevice()
                if (btInput != null) {
                    @Suppress("DEPRECATION")
                    manager.startBluetoothSco()
                    @Suppress("DEPRECATION")
                    manager.isBluetoothScoOn = true
                    scoRequested = true
                    lastRouteNotice = null
                    refreshDevices()
                    true
                } else {
                    false
                }
            }
        } catch (ex: SecurityException) {
            lastRouteNotice = "Bluetooth connect permission denied during audio routing."
            Log.w(TAG, "Bluetooth permission denied while routing audio: ${ex.message}")
            refreshDevices()
            false
        } catch (ex: Exception) {
            Log.w(TAG, "Bluetooth communication routing failed: ${ex.message}")
            false
        }
    }

    fun deactivateBluetoothRoute() {
        clearPlatformCommunicationDevice()
        scoRequested = false
        refreshDevices()
    }

    private fun clearPlatformCommunicationDevice() {
        val manager = audioManager ?: return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                if (scoRequested) {
                    manager.clearCommunicationDevice()
                }
            } else {
                if (scoRequested) {
                    @Suppress("DEPRECATION")
                    manager.isBluetoothScoOn = false
                    @Suppress("DEPRECATION")
                    manager.stopBluetoothSco()
                }
            }
        } catch (ex: Exception) {
            Log.w(TAG, "Error clearing Bluetooth route: ${ex.message}")
        }
    }

    fun requestTransientVoiceFocus(): Boolean {
        val manager = audioManager ?: return false
        return try {
            val result = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val attrs = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
                val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                    .setAudioAttributes(attrs)
                    .setAcceptsDelayedFocusGain(false)
                    .build()
                audioFocusRequest = req
                manager.requestAudioFocus(req)
            } else {
                @Suppress("DEPRECATION")
                manager.requestAudioFocus(
                    null,
                    AudioManager.STREAM_MUSIC,
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK,
                )
            }
            focusHeld = (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
            refreshDevices()
            focusHeld
        } catch (ex: Exception) {
            Log.w(TAG, "AudioFocus request failed: ${ex.message}")
            false
        }
    }

    fun abandonVoiceFocus() {
        val manager = audioManager ?: return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                audioFocusRequest?.let { manager.abandonAudioFocusRequest(it) }
                audioFocusRequest = null
            } else {
                @Suppress("DEPRECATION")
                manager.abandonAudioFocus(null)
            }
        } catch (ex: Exception) {
            Log.w(TAG, "AudioFocus abandon failed: ${ex.message}")
        } finally {
            focusHeld = false
            refreshDevices()
        }
    }

    fun isBluetoothMicType(type: Int): Boolean {
        return type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && type == AudioDeviceInfo.TYPE_BLE_HEADSET)
    }

    fun isBluetoothOutputType(type: Int): Boolean {
        return type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
            type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                (type == AudioDeviceInfo.TYPE_BLE_HEADSET || type == AudioDeviceInfo.TYPE_BLE_SPEAKER))
    }

    private fun isBluetoothCommType(type: Int): Boolean {
        return type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && type == AudioDeviceInfo.TYPE_BLE_HEADSET)
    }

    @SuppressLint("MissingPermission")
    private fun resolveFriendlyBluetoothName(
        btOutput: AudioDeviceInfo?,
        btInput: AudioDeviceInfo?,
    ): String? {
        val rawProductName = (btOutput?.productName ?: btInput?.productName)?.toString()
        val candidates = mutableListOf<String?>()
        if (hasBluetoothConnectPermission()) {
            val targetAddresses = buildSet {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    btOutput?.address?.takeIf { it.isNotBlank() }?.let(::add)
                    btInput?.address?.takeIf { it.isNotBlank() }?.let(::add)
                }
            }
            val connectedDevices = buildList {
                try {
                    addAll(headsetProxy?.connectedDevices.orEmpty())
                } catch (_: Exception) {
                }
                try {
                    addAll(a2dpProxy?.connectedDevices.orEmpty())
                } catch (_: Exception) {
                }
            }

            fun extractDeviceNames(device: BluetoothDevice) {
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        candidates += device.alias
                    }
                    candidates += device.name
                } catch (_: Exception) {
                }
            }

            // 1. Exact AudioDeviceInfo address match among connected profile devices
            connectedDevices
                .filter { dev -> targetAddresses.any { it.equals(dev.address, ignoreCase = true) } }
                .forEach(::extractDeviceNames)

            // 2. Exact address match among bonded devices
            if (targetAddresses.isNotEmpty()) {
                try {
                    bluetoothAdapter?.bondedDevices.orEmpty()
                        .filter { dev -> targetAddresses.any { it.equals(dev.address, ignoreCase = true) } }
                        .forEach(::extractDeviceNames)
                } catch (_: Exception) {
                }
            }

            // 3. Any actively connected Bluetooth headset or A2DP audio device
            connectedDevices.forEach(::extractDeviceNames)
        }
        return resolveFriendlyNameCandidate(rawProductName, candidates)
    }

    fun release() {
        deactivateBluetoothRoute()
        abandonVoiceFocus()
        val manager = audioManager
        if (manager != null && isDeviceCallbackRegistered) {
            try {
                manager.unregisterAudioDeviceCallback(deviceCallback)
            } catch (_: Exception) {
            }
            isDeviceCallbackRegistered = false
        }
        if (isReceiverRegistered) {
            try {
                context.unregisterReceiver(btAudioReceiver)
            } catch (_: Exception) {
            }
            isReceiverRegistered = false
        }
        bluetoothAdapter?.let { adapter ->
            try {
                headsetProxy?.let { adapter.closeProfileProxy(BluetoothProfile.HEADSET, it) }
                a2dpProxy?.let { adapter.closeProfileProxy(BluetoothProfile.A2DP, it) }
            } catch (_: Exception) {
            }
            headsetProxy = null
            a2dpProxy = null
        }
    }

    companion object {
        private const val TAG = "BluetoothAudioRouter"
        private val MAC_ADDRESS_REGEX = Regex("^([0-9A-Fa-f]{2}[:-]){5}[0-9A-Fa-f]{2}$")
        private val GENERIC_PLACEHOLDERS = setOf("bluetooth", "bt", "bluetooth audio", "headset", "null")

        fun isValidFriendlyName(candidate: String?): Boolean {
            val trimmed = candidate?.trim().orEmpty()
            if (trimmed.isEmpty()) return false
            if (MAC_ADDRESS_REGEX.matches(trimmed)) return false
            if (trimmed.lowercase() in GENERIC_PLACEHOLDERS) return false
            return true
        }

        fun resolveFriendlyNameCandidate(
            productName: String?,
            candidates: List<String?>,
        ): String? {
            return (candidates + listOf(productName))
                .firstOrNull { isValidFriendlyName(it) }
                ?.trim()
        }
    }
}
