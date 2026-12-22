package com.example

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.data.ai.configureAppCheck
import com.example.data.local.SecureSettingsStore
import com.example.data.service.CompanionForegroundService
import com.example.data.wakeword.WakeWordEngine
import com.example.ui.navigation.CompanionNavHost
import com.example.ui.theme.SmartwatchAiTheme
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

  @Inject
  lateinit var wakeWordEngine: WakeWordEngine

  @Inject
  lateinit var settingsStore: SecureSettingsStore

  private val openVoiceFromWake = mutableStateOf(false)

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    configureAppCheck(this, intent)
    handleWakeIntent(intent)
    enableEdgeToEdge()

    lifecycleScope.launch {
      repeatOnLifecycle(Lifecycle.State.STARTED) {
        wakeWordEngine.wakeEvents.collect {
          if (!CompanionForegroundService.isVoiceUiVisible.get()) {
            openVoiceFromWake.value = true
          }
        }
      }
    }

    setContent {
      SmartwatchAiTheme {
        Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
          CompanionNavHost(
            modifier = Modifier.padding(innerPadding),
            openVoiceOnWake = openVoiceFromWake.value,
            onWakeNavigationHandled = { openVoiceFromWake.value = false },
          )
        }
      }
    }
  }

  override fun onStart() {
    super.onStart()
    CompanionForegroundService.isAppForeground.set(true)
    if (settingsStore.settings.value.wakeWordEnabled &&
      wakeWordEngine.hasRecordPermission() &&
      !CompanionForegroundService.isServiceRunning.get()
    ) {
      CompanionForegroundService.start(this)
    }
  }

  override fun onStop() {
    CompanionForegroundService.isAppForeground.set(false)
    super.onStop()
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    setIntent(intent)
    handleWakeIntent(intent)
  }

  private fun handleWakeIntent(intent: Intent?) {
    if (intent?.getBooleanExtra(CompanionForegroundService.EXTRA_WAKE_WORD_ACTIVATED, false) == true) {
      openVoiceFromWake.value = true
      intent.removeExtra(CompanionForegroundService.EXTRA_WAKE_WORD_ACTIVATED)
    }
  }
}
