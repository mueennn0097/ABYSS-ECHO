package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface MemoryDao {
    @Query("SELECT * FROM memory_entries ORDER BY pinned DESC, updatedAtMs DESC")
    fun observeAll(): Flow<List<MemoryEntryEntity>>

    @Query("SELECT * FROM memory_entries ORDER BY pinned DESC, updatedAtMs DESC")
    suspend fun getAllSnapshot(): List<MemoryEntryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: MemoryEntryEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entries: List<MemoryEntryEntity>)

    @Query("UPDATE memory_entries SET pinned = :pinned WHERE id = :id")
    suspend fun setPinned(id: String, pinned: Boolean)

    @Query("DELETE FROM memory_entries WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM memory_entries")
    suspend fun clearAll()
}

@Dao
interface NotificationDao {
    @Query("SELECT * FROM watch_notifications ORDER BY timestampMs DESC")
    fun observeAll(): Flow<List<WatchNotificationEntity>>

    @Query("SELECT * FROM watch_notifications ORDER BY timestampMs DESC LIMIT 20")
    suspend fun getRecentSnapshot(): List<WatchNotificationEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: WatchNotificationEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<WatchNotificationEntity>)

    @Query("UPDATE watch_notifications SET isRead = 1 WHERE id = :id")
    suspend fun markRead(id: String)

    @Query("UPDATE watch_notifications SET isRead = 1")
    suspend fun markAllRead()

    @Query("UPDATE watch_notifications SET forwardedToWatch = :forwarded WHERE id = :id")
    suspend fun setForwarded(id: String, forwarded: Boolean)

    @Query("DELETE FROM watch_notifications WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM watch_notifications")
    suspend fun clearAll()
}

@Dao
interface AssistantMessageDao {
    @Query("SELECT * FROM assistant_messages ORDER BY timestampMs ASC")
    fun observeAll(): Flow<List<AssistantMessageEntity>>

    @Query("SELECT * FROM assistant_messages ORDER BY timestampMs DESC LIMIT :limit")
    suspend fun getRecentMessagesDesc(limit: Int): List<AssistantMessageEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(message: AssistantMessageEntity)

    @Query("DELETE FROM assistant_messages")
    suspend fun clearAll()
}

@Dao
interface CommsAuditDao {
    @Query("SELECT * FROM comms_audit_log ORDER BY timestampMs DESC")
    fun observeAll(): Flow<List<CommsAuditEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(record: CommsAuditEntity)

    @Query("DELETE FROM comms_audit_log")
    suspend fun clearAll()
}

@Dao
interface ReminderDao {
    @Query("SELECT * FROM reminders ORDER BY triggerAtMs ASC")
    fun observeAll(): Flow<List<ReminderEntity>>

    @Query("SELECT * FROM reminders WHERE isActive = 1 AND isTriggered = 0 ORDER BY triggerAtMs ASC")
    suspend fun getActiveReminders(): List<ReminderEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(reminder: ReminderEntity)

    @Query("UPDATE reminders SET isActive = 0, isTriggered = 1 WHERE id = :id")
    suspend fun markTriggered(id: String)

    @Query("DELETE FROM reminders WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM reminders")
    suspend fun clearAll()
}
