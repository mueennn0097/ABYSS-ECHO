package com.example.data.receiver

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.data.local.SecureSettingsStore
import com.example.data.reminder.ReminderScheduler
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Restores scheduled alarms safely after reboot/package update.
 * Intentionally does NOT attempt to start a microphone foreground service from BOOT_COMPLETED,
 * which Android 14+ prohibits; instead it posts an honest tap-to-reactivate notification.
 */
@AndroidEntryPoint
class BootReceiver : BroadcastReceiver() {

    @Inject
    lateinit var reminderScheduler: ReminderScheduler

    @Inject
    lateinit var settingsStore: SecureSettingsStore

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) {
            return
        }

        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val restoredCount = reminderScheduler.rescheduleAllActive()
                Log.d(TAG, "Rescheduled $restoredCount active reminder(s) after $action.")

                if (settingsStore.settings.value.wakeWordEnabled) {
                    val keyword = settingsStore.settings.value.wakeWord
                    val notice = "Device restarted. Android requires opening Abyss Echo once to reactivate \"$keyword\" microphone listening."
                    settingsStore.setLastBootNotice(notice)
                    postReactivateNotification(context, notice)
                }
            } catch (ex: Exception) {
                Log.w(TAG, "Boot recovery encountered an error: ${ex.message}")
            } finally {
                pendingResult.finish()
            }
        }
    }

    private fun postReactivateNotification(context: Context, message: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }

        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                BOOT_CHANNEL_ID,
                "Assistant Recovery",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = "Alerts when user interaction is required to reactivate Hey Jarvis after restart"
            }
            manager.createNotificationChannel(channel)
        }

        val launchIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            2001,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val notification = NotificationCompat.Builder(context, BOOT_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_wake_word_mic)
            .setContentTitle("Reactivate Hey Jarvis")
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()

        manager.notify(BOOT_NOTIFICATION_ID, notification)
    }

    companion object {
        private const val TAG = "BootReceiver"
        const val BOOT_CHANNEL_ID = "smart_companion_boot_recovery"
        const val BOOT_NOTIFICATION_ID = 4150
    }
}
