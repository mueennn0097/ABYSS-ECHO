package com.example.data.assistant

import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.example.MainActivity
import com.example.data.service.CompanionForegroundService
import com.example.domain.model.AssistantRoleStatus
import com.example.domain.model.VoiceSessionPhase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.lang.ref.WeakReference

/**
 * Integrates Abyss into Android's Digital Assistant framework (VoiceInteractionService).
 * When selected as the Default Assistant in Android Settings, background "Hey Jarvis" triggers
 * and system assistant gestures display a floating bottom-center pure circular animated voice orb
 * over any app without requiring SYSTEM_ALERT_WINDOW.
 */
class SmartCompanionVoiceInteractionService : VoiceInteractionService() {

    override fun onReady() {
        super.onReady()
        activeInstance = WeakReference(this)
    }

    override fun onShutdown() {
        if (activeInstance?.get() === this) {
            activeInstance = null
        }
        super.onShutdown()
    }

    override fun onDestroy() {
        if (activeInstance?.get() === this) {
            activeInstance = null
        }
        super.onDestroy()
    }

    companion object {
        const val EXTRA_FROM_HEADLESS_WAKE = "extra_from_headless_wake"
        const val EXTRA_WAKE_LABEL = "extra_wake_label"

        @Volatile
        private var activeInstance: WeakReference<SmartCompanionVoiceInteractionService>? = null

        /**
         * Attempts to show the floating bottom circular animated orb over whatever app is open.
         * Returns true if the system VoiceInteractionService is bound and accepted the session request.
         */
        fun tryShowOverlay(detectedLabel: String): Boolean {
            val service = activeInstance?.get() ?: return false
            return try {
                val args = Bundle().apply {
                    putBoolean(EXTRA_FROM_HEADLESS_WAKE, true)
                    putString(EXTRA_WAKE_LABEL, detectedLabel)
                }
                service.showSession(args, 0)
                true
            } catch (_: Exception) {
                false
            }
        }
    }
}

class SmartCompanionVoiceInteractionSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession {
        return SmartCompanionVoiceInteractionSession(this)
    }
}

private class SmartCompanionVoiceInteractionSession(
    private val serviceContext: Context,
) : VoiceInteractionSession(serviceContext) {

    private var sessionScope: CoroutineScope? = null
    private var orbView: CircularVoiceOrbView? = null
    private var captionView: TextView? = null
    private var hasSeenVisible = false

    override fun onCreateContentView(): View {
        val density = serviceContext.resources.displayMetrics.density
        val root = FrameLayout(serviceContext).apply {
            setBackgroundColor(Color.TRANSPARENT)
            isClickable = true
            setOnClickListener {
                VoiceOverlayController.onOrbTapped?.invoke()
                VoiceOverlayController.hide()
                finish()
            }
        }

        val dock = LinearLayout(serviceContext).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(
                (20 * density).toInt(),
                0,
                (20 * density).toInt(),
                (24 * density).toInt(),
            )
            isClickable = false
        }

        val captionBg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 24f * density
            setColor(0xE8161A26.toInt())
            setStroke((1 * density).toInt(), 0x33FFFFFF)
        }
        val caption = TextView(serviceContext).apply {
            background = captionBg
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            gravity = Gravity.CENTER
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setPadding(
                (16 * density).toInt(),
                (9 * density).toInt(),
                (16 * density).toInt(),
                (9 * density).toInt(),
            )
            elevation = 8f * density
            visibility = View.GONE
        }
        captionView = caption

        val captionParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply {
            bottomMargin = (10 * density).toInt()
        }
        dock.addView(caption, captionParams)

        val orbSizePx = (118 * density).toInt()
        val orb = CircularVoiceOrbView(serviceContext).apply {
            setOnClickListener {
                VoiceOverlayController.onOrbTapped?.invoke()
                VoiceOverlayController.hide()
                finish()
            }
        }
        orbView = orb
        dock.addView(orb, LinearLayout.LayoutParams(orbSizePx, orbSizePx))

        val dockParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL,
        )
        root.addView(dock, dockParams)

        val baseBottomPx = (24 * density).toInt()
        ViewCompat.setOnApplyWindowInsetsListener(dock) { view, insets ->
            val navBottom = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom
            view.setPadding(
                view.paddingLeft,
                view.paddingTop,
                view.paddingRight,
                baseBottomPx + navBottom,
            )
            insets
        }

        return root
    }

    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        window?.window?.let { win ->
            win.setBackgroundDrawableResource(android.R.color.transparent)
            win.setDimAmount(0f)
        }

        val fromHeadlessWake = args?.getBoolean(SmartCompanionVoiceInteractionService.EXTRA_FROM_HEADLESS_WAKE, false) == true
        if (!fromHeadlessWake && !VoiceOverlayController.state.value.isVisible) {
            // Launched from a hardware assistant gesture while no background wake session is active:
            // hand off cleanly to MainActivity without leaving stale overlay visibility state.
            VoiceOverlayController.hide()
            val launchIntent = Intent(serviceContext, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                putExtra(CompanionForegroundService.EXTRA_WAKE_WORD_ACTIVATED, true)
                putExtra(CompanionForegroundService.EXTRA_DETECTED_WORD, "Assistant Gesture")
            }
            try {
                serviceContext.startActivity(launchIntent)
            } catch (_: Exception) {
            }
            finish()
            return
        }

        hasSeenVisible = VoiceOverlayController.state.value.isVisible
        sessionScope?.cancel()
        val scope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
        sessionScope = scope
        scope.launch {
            VoiceOverlayController.state.collectLatest { overlay ->
                if (overlay.isVisible) {
                    hasSeenVisible = true
                    orbView?.applyState(overlay.phase, overlay.rmsLevel, overlay.speechEnergy)
                    val text = overlay.caption.trim()
                    if (text.isNotEmpty()) {
                        captionView?.text = text
                        captionView?.visibility = View.VISIBLE
                    } else {
                        captionView?.visibility = View.GONE
                    }
                } else if (hasSeenVisible) {
                    finish()
                }
            }
        }
    }

    override fun onHide() {
        sessionScope?.cancel()
        sessionScope = null
        super.onHide()
    }

    override fun onDestroy() {
        sessionScope?.cancel()
        sessionScope = null
        orbView = null
        captionView = null
        super.onDestroy()
    }
}

object AssistantRoleHelper {
    fun getStatus(context: Context): AssistantRoleStatus {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val roleManager = context.getSystemService(RoleManager::class.java)
            val available = roleManager?.isRoleAvailable(RoleManager.ROLE_ASSISTANT) == true
            val held = available && roleManager.isRoleHeld(RoleManager.ROLE_ASSISTANT)
            AssistantRoleStatus(
                isDefaultAssistant = held,
                roleSupported = available,
                statusLabel = when {
                    held -> "Set as default digital assistant"
                    available -> "Available — tap to set as default assistant"
                    else -> "Assistant role unavailable on this device"
                },
            )
        } else {
            val defaultAssist = Settings.Secure.getString(context.contentResolver, "assistant").orEmpty()
            val held = defaultAssist.contains(context.packageName)
            AssistantRoleStatus(
                isDefaultAssistant = held,
                roleSupported = true,
                statusLabel = if (held) "Set as default digital assistant" else "Tap to choose in Voice Input settings",
            )
        }
    }

    fun openAssistantSettings(context: Context) {
        val intent = Intent(Settings.ACTION_VOICE_INPUT_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(intent)
        } catch (_: Exception) {
            val fallback = Intent(Settings.ACTION_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(fallback)
        }
    }

    fun isBatteryOptimizationIgnored(context: Context): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            pm.isIgnoringBatteryOptimizations(context.packageName)
        } else {
            true
        }
    }

    fun openBatteryOptimizationSettings(context: Context) {
        val intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(intent)
        } catch (_: Exception) {
            val fallback = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = android.net.Uri.parse("package:${context.packageName}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(fallback)
        }
    }
}
