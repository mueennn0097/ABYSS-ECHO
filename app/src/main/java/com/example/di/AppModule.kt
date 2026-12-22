package com.example.di

import android.content.Context
import androidx.room.Room
import com.example.data.ble.PlatformBleManager
import com.example.data.local.AssistantMessageDao
import com.example.data.local.CompanionDatabase
import com.example.data.local.CommsAuditDao
import com.example.data.local.MemoryDao
import com.example.data.local.NotificationDao
import com.example.data.local.ReminderDao
import com.example.data.wear.StubWearOsBridge
import com.example.domain.ble.BleDiscoveryService
import com.example.domain.wear.WearOsDataLayerBridge
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseAndNetworkModule {

    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): CompanionDatabase =
        Room.databaseBuilder(
            context,
            CompanionDatabase::class.java,
            "smartwatch_ai_companion.db",
        )
            .addMigrations(CompanionDatabase.MIGRATION_1_2)
            .build()

    @Provides
    fun provideMemoryDao(db: CompanionDatabase): MemoryDao = db.memoryDao()

    @Provides
    fun provideNotificationDao(db: CompanionDatabase): NotificationDao = db.notificationDao()

    @Provides
    fun provideAssistantMessageDao(db: CompanionDatabase): AssistantMessageDao = db.assistantMessageDao()

    @Provides
    fun provideCommsAuditDao(db: CompanionDatabase): CommsAuditDao = db.commsAuditDao()

    @Provides
    fun provideReminderDao(db: CompanionDatabase): ReminderDao = db.reminderDao()
}

@Module
@InstallIn(SingletonComponent::class)
abstract class HardwareBindingsModule {

    @Binds
    @Singleton
    abstract fun bindBleDiscoveryService(impl: PlatformBleManager): BleDiscoveryService

    @Binds
    @Singleton
    abstract fun bindWearOsDataLayerBridge(impl: StubWearOsBridge): WearOsDataLayerBridge
}
