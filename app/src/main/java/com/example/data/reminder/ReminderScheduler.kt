package com.example.data.reminder

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.example.data.local.ReminderDao
import com.example.data.local.ReminderEntity
import com.example.data.receiver.ReminderReceiver
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ReminderScheduler @Inject constructor(
    @ApplicationContext private val context: Context,
    private val reminderDao: ReminderDao,
) {
    private val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager

    val reminders: Flow<List<ReminderEntity>> = reminderDao.observeAll()

    suspend fun scheduleReminder(
        reminderId: String,
        title: String,
        message: String,
        delayMinutes: Long,
    ): Pair<Boolean, String> {
        if (alarmManager == null) {
            return false to "AlarmManager not available on this device."
        }
        val safeMinutes = delayMinutes.coerceIn(1L, MAX_DELAY_MINUTES)
        val now = System.currentTimeMillis()
        val triggerAtMillis = now + (safeMinutes * 60_000L)

        val entity = ReminderEntity(
            id = reminderId,
            title = title,
            message = message,
            triggerAtMs = triggerAtMillis,
            isActive = true,
            isTriggered = false,
            createdAtMs = now,
        )

        val (scheduled, msg) = scheduleAlarmInternal(entity)
        if (scheduled) {
            reminderDao.upsert(entity)
            val exactNote = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !alarmManager.canScheduleExactAlarms()) {
                " (approximate timing; allow Alarms & reminders in Settings for exact timing)"
            } else {
                ""
            }
            return true to "Scheduled reminder for $safeMinutes minute(s) from now: \"$title\"$exactNote."
        }
        return false to msg
    }

    suspend fun cancelReminder(reminderId: String) {
        val pendingIntent = buildPendingIntent(reminderId, "", "")
        alarmManager?.cancel(pendingIntent)
        reminderDao.deleteById(reminderId)
    }

    suspend fun rescheduleAllActive(): Int {
        if (alarmManager == null) return 0
        val now = System.currentTimeMillis()
        val active = reminderDao.getActiveReminders()
        var restored = 0
        for (reminder in active) {
            if (reminder.triggerAtMs <= now) {
                reminderDao.markTriggered(reminder.id)
                continue
            }
            val (ok, _) = scheduleAlarmInternal(reminder)
            if (ok) restored++
        }
        return restored
    }

    private fun scheduleAlarmInternal(entity: ReminderEntity): Pair<Boolean, String> {
        val manager = alarmManager ?: return false to "AlarmManager unavailable."
        val pendingIntent = buildPendingIntent(entity.id, entity.title, entity.message)
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                if (manager.canScheduleExactAlarms()) {
                    manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, entity.triggerAtMs, pendingIntent)
                } else {
                    manager.set(AlarmManager.RTC_WAKEUP, entity.triggerAtMs, pendingIntent)
                }
            } else {
                manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, entity.triggerAtMs, pendingIntent)
            }
            true to "Alarm registered."
        } catch (ex: Exception) {
            false to "Failed to schedule reminder: ${ex.message ?: "alarm error"}"
        }
    }

    private fun buildPendingIntent(reminderId: String, title: String, message: String): PendingIntent {
        val intent = Intent(context, ReminderReceiver::class.java).apply {
            putExtra(ReminderReceiver.EXTRA_ID, reminderId)
            putExtra(ReminderReceiver.EXTRA_TITLE, title)
            putExtra(ReminderReceiver.EXTRA_MESSAGE, message)
        }
        return PendingIntent.getBroadcast(
            context,
            reminderId.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    companion object {
        const val MAX_DELAY_MINUTES = 525_600L // 1 year
    }
}
