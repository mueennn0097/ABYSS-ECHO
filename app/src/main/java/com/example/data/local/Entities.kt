package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "memory_entries")
data class MemoryEntryEntity(
    @PrimaryKey val id: String,
    val category: String,
    val key: String,
    val encryptedValue: String,
    val pinned: Boolean,
    val sourceState: String,
    val updatedAtMs: Long,
)

@Entity(tableName = "watch_notifications")
data class WatchNotificationEntity(
    @PrimaryKey val id: String,
    val appName: String,
    val title: String,
    val body: String,
    val priority: String,
    val timestampMs: Long,
    val isRead: Boolean,
    val forwardedToWatch: Boolean,
    val sourceState: String,
)

@Entity(tableName = "assistant_messages")
data class AssistantMessageEntity(
    @PrimaryKey val id: String,
    val role: String,
    val text: String,
    val timestampMs: Long,
    val state: String,
    val reasoningTier: String?,
    val latencyMs: Long?,
)

@Entity(tableName = "comms_audit_log")
data class CommsAuditEntity(
    @PrimaryKey val id: String,
    val channel: String,
    val recipientName: String,
    val destination: String,
    val messageBody: String,
    val confirmedByUser: Boolean,
    val outcomeState: String,
    val statusNote: String,
    val timestampMs: Long,
)

@Entity(tableName = "reminders")
data class ReminderEntity(
    @PrimaryKey val id: String,
    val title: String,
    val message: String,
    val triggerAtMs: Long,
    val isActive: Boolean,
    val isTriggered: Boolean,
    val createdAtMs: Long,
)
