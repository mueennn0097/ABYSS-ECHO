package com.example.ui.navigation

import kotlinx.serialization.Serializable

/**
 * Type-safe Navigation Compose routes for all 9 AI-Native Smartwatch companion screens.
 */
@Serializable
data object DashboardRoute

@Serializable
data object AssistantRoute

@Serializable
data object VoiceAssistantRoute

@Serializable
data object DeviceManagerRoute

@Serializable
data object NotificationCenterRoute

@Serializable
data object CallingMessagingRoute

@Serializable
data object MemoryRoute

@Serializable
data object HybridAiStatusRoute

@Serializable
data object SettingsRoute
