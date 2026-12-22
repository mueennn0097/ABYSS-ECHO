package com.example.data.service

import android.app.Notification
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationManagerCompat
import com.example.data.local.CompanionDatabase
import com.example.data.local.WatchNotificationEntity
import com.example.domain.model.OperationalState
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class CompanionNotificationListenerService : NotificationListenerService() {

    @Inject
    lateinit var database: CompanionDatabase

    private val serviceScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    override fun onListenerConnected() {
        super.onListenerConnected()
        syncActiveNotificationsSnapshot()
    }

    fun syncActiveNotificationsSnapshot() {
        serviceScope.launch {
            try {
                val active = try {
                    activeNotifications ?: emptyArray()
                } catch (_: Exception) {
                    emptyArray()
                }
                if (active.isEmpty()) return@launch
                val existingById = database.notificationDao().getRecentSnapshot().associateBy { it.id }
                val entities = active.mapNotNull { sbn ->
                    val pkg = sbn.packageName ?: return@mapNotNull null
                    if (pkg == packageName) return@mapNotNull null
                    val label = resolveAppLabel(pkg)
                    extractNotificationEntity(sbn, label)?.let { entity ->
                        val prior = existingById[entity.id]
                        if (prior != null && prior.timestampMs == entity.timestampMs) {
                            entity.copy(isRead = prior.isRead, forwardedToWatch = prior.forwardedToWatch)
                        } else {
                            entity
                        }
                    }
                }
                if (entities.isNotEmpty()) {
                    database.notificationDao().upsertAll(entities)
                }
            } catch (_: Exception) {
                // Database locked or service unbound
            }
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        super.onNotificationPosted(sbn)
        if (sbn == null) return

        val pkgName = sbn.packageName ?: return
        if (pkgName == packageName) return // Prevent recursive loop of own notifications

        val appLabel = resolveAppLabel(pkgName)
        val entity = extractNotificationEntity(sbn, appLabel) ?: return

        serviceScope.launch {
            try {
                database.notificationDao().upsert(entity)
            } catch (_: Exception) {
                // Database locked or app terminating
            }
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        super.onNotificationRemoved(sbn)
        if (sbn == null) return
        val pkgName = sbn.packageName ?: return
        if (pkgName == packageName) return
        val stableId = buildStableId(sbn)
        serviceScope.launch {
            try {
                database.notificationDao().markRead(stableId)
            } catch (_: Exception) {
            }
        }
    }

    private fun resolveAppLabel(pkgName: String): String = try {
        val pm = applicationContext.packageManager
        val info = pm.getApplicationInfo(pkgName, 0)
        pm.getApplicationLabel(info).toString()
    } catch (_: Exception) {
        pkgName
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        fun buildStableId(sbn: StatusBarNotification): String {
            return sbn.key?.takeIf { it.isNotBlank() } ?: "${sbn.packageName}:${sbn.id}"
        }

        fun extractNotificationEntity(
            sbn: StatusBarNotification,
            appLabel: String,
        ): WatchNotificationEntity? {
            val notification = sbn.notification ?: return null
            return extractFromNotification(
                notification = notification,
                stableId = buildStableId(sbn),
                postTimeMs = sbn.postTime,
                appLabel = appLabel,
            )
        }

        fun extractFromNotification(
            notification: Notification,
            stableId: String,
            postTimeMs: Long,
            appLabel: String,
        ): WatchNotificationEntity? {
            val extras = notification.extras ?: return null

            val isGroupSummary = (notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0
            val textLines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
                ?.mapNotNull { it?.toString()?.trim()?.takeIf(String::isNotEmpty) }
                .orEmpty()

            if (isGroupSummary && textLines.isEmpty()) {
                return null
            }

            val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: extras.getCharSequence(Notification.EXTRA_TITLE_BIG)?.toString()?.trim()
                    ?.takeIf { it.isNotEmpty() }
                ?: extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString()?.trim()
                    ?.takeIf { it.isNotEmpty() }
                ?: extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()?.trim()
                ?: ""

            val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim().orEmpty()
            val plainText = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
            val body = when {
                bigText.isNotEmpty() -> bigText
                plainText.isNotEmpty() -> plainText
                textLines.isNotEmpty() -> textLines.takeLast(3).joinToString(" | ")
                else -> ""
            }

            if (title.isEmpty() && body.isEmpty()) return null

            // Ignore ongoing background status pills with no substantive message body.
            val isOngoing = (notification.flags and Notification.FLAG_ONGOING_EVENT) != 0
            if (isOngoing && body.isEmpty()) return null

            @Suppress("DEPRECATION")
            val priority = when {
                notification.priority >= Notification.PRIORITY_HIGH -> "High"
                notification.priority <= Notification.PRIORITY_LOW -> "Low"
                else -> "Normal"
            }

            return WatchNotificationEntity(
                id = stableId,
                appName = appLabel,
                title = title.ifEmpty { "New Alert" },
                body = body.ifEmpty { "Notification received." },
                priority = priority,
                timestampMs = postTimeMs,
                isRead = false,
                forwardedToWatch = false,
                sourceState = OperationalState.CONNECTED.name,
            )
        }

        fun isNotificationAccessGranted(context: Context): Boolean {
            val enabledPackages = NotificationManagerCompat.getEnabledListenerPackages(context)
            return enabledPackages.contains(context.packageName)
        }

        fun getSettingsIntent(context: Context): Intent {
            return Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
    }
}
