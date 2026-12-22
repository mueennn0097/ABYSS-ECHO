package com.example.data.phone

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.example.domain.model.OperationalState

data class AppPermissionStatusItem(
    val id: String,
    val title: String,
    val description: String,
    val granted: Boolean,
    val requiredForCurrentOs: Boolean = true,
) {
    val state: OperationalState
        get() = if (granted) OperationalState.CONNECTED else OperationalState.UNAVAILABLE
}

data class AppPermissionsSummary(
    val hasMicrophone: Boolean,
    val hasContacts: Boolean,
    val hasCallPhone: Boolean,
    val hasBluetoothOrLocation: Boolean,
    val hasNotifications: Boolean,
    val items: List<AppPermissionStatusItem>,
    val missingPermissions: Array<String>,
) {
    val grantedCount: Int get() = items.count { it.granted }
    val totalCount: Int get() = items.size
    val allCoreGranted: Boolean get() = missingPermissions.isEmpty()
}

object AppPermissionsHelper {

    fun isGranted(context: Context, permission: String): Boolean {
        return ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
    }

    fun getRequiredBluetoothPermissions(): Array<String> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_CONNECT,
            )
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }
    }

    fun getNotificationPermissions(): Array<String> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            arrayOf(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            emptyArray()
        }
    }

    fun getSummary(context: Context): AppPermissionsSummary {
        val mic = isGranted(context, Manifest.permission.RECORD_AUDIO)
        val contacts = isGranted(context, Manifest.permission.READ_CONTACTS)
        val callPhone = isGranted(context, Manifest.permission.CALL_PHONE)
        val btPermissions = getRequiredBluetoothPermissions()
        val btGranted = btPermissions.all { isGranted(context, it) }
        val notifPermissions = getNotificationPermissions()
        val notifGranted = notifPermissions.all { isGranted(context, it) }

        val items = buildList {
            add(
                AppPermissionStatusItem(
                    id = "mic",
                    title = "Microphone (Voice & Hey Jarvis)",
                    description = "Required for speech recognition and local Hey Jarvis wake-word listening.",
                    granted = mic,
                ),
            )
            add(
                AppPermissionStatusItem(
                    id = "call",
                    title = "Phone Calls (CALL_PHONE)",
                    description = "Places direct calls immediately. Without it, Abyss Echo opens your Phone Dialer pre-filled.",
                    granted = callPhone,
                ),
            )
            add(
                AppPermissionStatusItem(
                    id = "contacts",
                    title = "Contacts (READ_CONTACTS)",
                    description = "Looks up contact numbers by name for commands like \"Call Rahul\" or \"Text Alex\".",
                    granted = contacts,
                ),
            )
            add(
                AppPermissionStatusItem(
                    id = "bluetooth",
                    title = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        "Nearby Devices (Bluetooth)"
                    } else {
                        "Location (Bluetooth Scan on Android 11-)"
                    },
                    description = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        "Scans BLE watches and routes voice audio through Bluetooth headsets."
                    } else {
                        "Android 11 and below requires Location permission for Bluetooth LE discovery."
                    },
                    granted = btGranted,
                ),
            )
            add(
                AppPermissionStatusItem(
                    id = "notifications",
                    title = "Notifications (POST_NOTIFICATIONS)",
                    description = "Displays scheduled reminders and background Hey Jarvis active controls.",
                    granted = notifGranted,
                    requiredForCurrentOs = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU,
                ),
            )
        }

        val missing = buildList {
            if (!mic) add(Manifest.permission.RECORD_AUDIO)
            if (!callPhone) add(Manifest.permission.CALL_PHONE)
            if (!contacts) add(Manifest.permission.READ_CONTACTS)
            btPermissions.filterNotTo(this) { isGranted(context, it) }
            notifPermissions.filterNotTo(this) { isGranted(context, it) }
        }.toTypedArray()

        return AppPermissionsSummary(
            hasMicrophone = mic,
            hasContacts = contacts,
            hasCallPhone = callPhone,
            hasBluetoothOrLocation = btGranted,
            hasNotifications = notifGranted,
            items = items,
            missingPermissions = missing,
        )
    }

    fun openAppDetailsSettings(context: Context) {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", context.packageName, null)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching {
            context.startActivity(intent)
        }
    }
}
