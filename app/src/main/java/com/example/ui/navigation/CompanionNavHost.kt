package com.example.ui.navigation

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.ui.components.AmbientIvoryBackdrop
import com.example.ui.components.BottomNavTab
import com.example.ui.components.CompanionBottomNav
import com.example.ui.screens.assistant.AssistantScreen
import com.example.ui.screens.comms.CommsScreen
import com.example.ui.screens.dashboard.DashboardScreen
import com.example.ui.screens.devices.DeviceManagerScreen
import com.example.ui.screens.hybrid.HybridAiStatusScreen
import com.example.ui.screens.memory.MemoryScreen
import com.example.ui.screens.notifications.NotificationScreen
import com.example.ui.screens.settings.SettingsScreen
import com.example.ui.screens.voice.VoiceAssistantScreen

@Composable
fun CompanionNavHost(
    modifier: Modifier = Modifier,
    navController: NavHostController = rememberNavController(),
    openVoiceOnWake: Boolean = false,
    onWakeNavigationHandled: () -> Unit = {},
) {
    LaunchedEffect(openVoiceOnWake) {
        if (openVoiceOnWake) {
            navController.navigate(VoiceAssistantRoute) {
                launchSingleTop = true
            }
            onWakeNavigationHandled()
        }
    }

    val backStackEntry by navController.currentBackStackEntryAsState()
    val destination = backStackEntry?.destination
    val activeTab = when {
        destination?.hasRoute<DashboardRoute>() == true -> BottomNavTab.HOME
        destination?.hasRoute<AssistantRoute>() == true -> BottomNavTab.ASSISTANT
        destination?.hasRoute<VoiceAssistantRoute>() == true -> BottomNavTab.VOICE
        destination?.hasRoute<DeviceManagerRoute>() == true -> BottomNavTab.DEVICES
        destination?.hasRoute<SettingsRoute>() == true -> BottomNavTab.SETTINGS
        else -> null
    }
    val showBottomNav = destination == null ||
        destination.hasRoute<DashboardRoute>() ||
        destination.hasRoute<DeviceManagerRoute>() ||
        destination.hasRoute<SettingsRoute>()

    AmbientIvoryBackdrop(modifier = modifier) {
        Column(modifier = Modifier.fillMaxSize()) {
            Box(modifier = Modifier.weight(1f)) {
                NavHost(
                    navController = navController,
                    startDestination = DashboardRoute,
                    modifier = Modifier.fillMaxSize(),
                    enterTransition = {
                        fadeIn(tween(240, easing = FastOutSlowInEasing)) +
                            slideInHorizontally(tween(260, easing = FastOutSlowInEasing)) { it / 18 }
                    },
                    exitTransition = {
                        fadeOut(tween(180, easing = FastOutSlowInEasing)) +
                            slideOutHorizontally(tween(220, easing = FastOutSlowInEasing)) { -it / 24 }
                    },
                    popEnterTransition = {
                        fadeIn(tween(240, easing = FastOutSlowInEasing)) +
                            slideInHorizontally(tween(260, easing = FastOutSlowInEasing)) { -it / 18 }
                    },
                    popExitTransition = {
                        fadeOut(tween(180, easing = FastOutSlowInEasing)) +
                            slideOutHorizontally(tween(220, easing = FastOutSlowInEasing)) { it / 24 }
                    },
                ) {
                    composable<DashboardRoute> {
                        DashboardScreen(
                            onOpenAssistant = { navController.navigate(AssistantRoute) },
                            onOpenVoice = { navController.navigate(VoiceAssistantRoute) },
                            onOpenDevices = { navController.navigate(DeviceManagerRoute) },
                            onOpenNotifications = { navController.navigate(NotificationCenterRoute) },
                            onOpenComms = { navController.navigate(CallingMessagingRoute) },
                            onOpenMemory = { navController.navigate(MemoryRoute) },
                            onOpenHybridStatus = { navController.navigate(HybridAiStatusRoute) },
                            onOpenSettings = { navController.navigate(SettingsRoute) },
                        )
                    }

                    composable<AssistantRoute> {
                        AssistantScreen(
                            onBack = { navController.popBackStack() },
                            onOpenSettings = { navController.navigate(SettingsRoute) },
                        )
                    }

                    composable<VoiceAssistantRoute> {
                        VoiceAssistantScreen(
                            onBack = { navController.popBackStack() },
                        )
                    }

                    composable<DeviceManagerRoute> {
                        DeviceManagerScreen(
                            onBack = { navController.popBackStack() },
                        )
                    }

                    composable<NotificationCenterRoute> {
                        NotificationScreen(
                            onBack = { navController.popBackStack() },
                        )
                    }

                    composable<CallingMessagingRoute> {
                        CommsScreen(
                            onBack = { navController.popBackStack() },
                        )
                    }

                    composable<MemoryRoute> {
                        MemoryScreen(
                            onBack = { navController.popBackStack() },
                        )
                    }

                    composable<HybridAiStatusRoute> {
                        HybridAiStatusScreen(
                            onBack = { navController.popBackStack() },
                        )
                    }

                    composable<SettingsRoute> {
                        SettingsScreen(
                            onBack = { navController.popBackStack() },
                        )
                    }
                }
            }

            if (showBottomNav && activeTab != null) {
                CompanionBottomNav(
                    selectedTab = activeTab,
                    onSelect = { tab ->
                        val target: Any = when (tab) {
                            BottomNavTab.HOME -> DashboardRoute
                            BottomNavTab.ASSISTANT -> AssistantRoute
                            BottomNavTab.VOICE -> VoiceAssistantRoute
                            BottomNavTab.DEVICES -> DeviceManagerRoute
                            BottomNavTab.SETTINGS -> SettingsRoute
                        }
                        if (tab != activeTab) {
                            navController.navigate(target) {
                                launchSingleTop = true
                            }
                        }
                    },
                )
            }
        }
    }
}
