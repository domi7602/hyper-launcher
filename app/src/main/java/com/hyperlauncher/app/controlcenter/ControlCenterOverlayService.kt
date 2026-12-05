package com.hyperlauncher.app.controlcenter

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.FrameLayout
import com.hyperlauncher.app.R
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Hält eine unsichtbare Wischzone oben rechts über der Statusleiste und blendet
 * das eigene Kontrollzentrum sowie das Lautstärke-HUD als WindowManager-Overlay ein.
 */
class ControlCenterOverlayService : AccessibilityService() {
    private val windows by lazy { getSystemService(WindowManager::class.java) }
    private val keyguard by lazy { getSystemService(KeyguardManager::class.java) }
    private val controller by lazy { SystemControlController(this) }
    private val mainHandler = Handler(Looper.getMainLooper())

    private var triggerView: View? = null
    private var triggerParams: WindowManager.LayoutParams? = null
    private var overlayView: ControlCenterOverlayView? = null
    private var volumeHudView: VerticalPillSliderView? = null
    private var receiverRegistered = false
    private var dismissing = false

    private var startX = 0f
    private var startY = 0f
    private var triggeredGesture = false

    private val dismissHudRunnable = Runnable { removeVolumeHud() }

    @Suppress("DEPRECATION")
    private val lockReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_CLOSE_SYSTEM_DIALOGS -> {
                    closeOverlay()
                    removeVolumeHud()
                }
                Intent.ACTION_SCREEN_OFF -> {
                    closeOverlayImmediate()
                    removeVolumeHud()
                    triggerView?.visibility = View.GONE
                }
                else -> {
                    if (keyguard.isKeyguardLocked) {
                        closeOverlayImmediate()
                        removeVolumeHud()
                        triggerView?.visibility = View.GONE
                    } else {
                        ensureTriggerAttached()
                        triggerView?.visibility = if (overlayView == null) View.VISIBLE else View.GONE
                    }
                }
            }
        }
    }

    private val commandReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                ACTION_OPEN_OVERLAY -> {
                    if (!keyguard.isKeyguardLocked) {
                        ensureTriggerAttached()
                        openOverlay()
                    }
                }
                ACTION_CLOSE_OVERLAY -> {
                    closeOverlay()
                    removeVolumeHud()
                }
                ACTION_OPEN_NOTIFICATIONS -> {
                    closeOverlayImmediate()
                    performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    override fun onServiceConnected() {
        super.onServiceConnected()
        try {
            File(filesDir, ENABLED_FLAG_FILE).writeText("1")
        } catch (_: Exception) {
            // Optionales Status-Flag für Auto-Selbstheilung.
        }
        startForegroundGuard()
        ensureTriggerAttached()
        if (!receiverRegistered) {
            val sysFilter = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_PRESENT)
                addAction(Intent.ACTION_CLOSE_SYSTEM_DIALOGS)
            }
            val cmdFilter = IntentFilter().apply {
                addAction(ACTION_OPEN_OVERLAY)
                addAction(ACTION_CLOSE_OVERLAY)
                addAction(ACTION_OPEN_NOTIFICATIONS)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(lockReceiver, sysFilter, Context.RECEIVER_EXPORTED)
                registerReceiver(commandReceiver, cmdFilter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                registerReceiver(lockReceiver, sysFilter)
                registerReceiver(commandReceiver, cmdFilter)
            }
            receiverRegistered = true
        }
    }

    private fun ensureTriggerAttached() {
        val existing = triggerView
        if (existing != null && existing.isAttachedToWindow) {
            return
        }
        if (existing != null) {
            try {
                windows.removeViewImmediate(existing)
            } catch (_: RuntimeException) {
                // Bereits entfernt.
            }
            triggerView = null
        }

        val strip = FrameLayout(this).apply {
            contentDescription = getString(R.string.control_center_service_name)
            visibility = if (keyguard.isKeyguardLocked) View.GONE else View.VISIBLE
            setOnTouchListener { _, event -> handleTriggerTouch(event) }
        }
        val params = buildTriggerParams()
        try {
            windows.addView(strip, params)
        } catch (error: RuntimeException) {
            Log.w("HyperLaunch", "Wischzone konnte nicht registriert werden", error)
            return
        }
        triggerView = strip
        triggerParams = params
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val view = triggerView ?: return
        val params = buildTriggerParams()
        triggerParams = params
        try {
            windows.updateViewLayout(view, params)
        } catch (_: RuntimeException) {
            // Ignorieren, falls der Service gerade abgebaut wird.
        }
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        if (code != KeyEvent.KEYCODE_VOLUME_UP && code != KeyEvent.KEYCODE_VOLUME_DOWN) {
            return super.onKeyEvent(event)
        }
        if (keyguard.isKeyguardLocked || controller.isCallOrRingtoneActive()) {
            return false
        }
        if (event.action == KeyEvent.ACTION_DOWN) {
            val delta = if (code == KeyEvent.KEYCODE_VOLUME_UP) 1 else -1
            val updated = controller.stepMediaVolume(delta) ?: return false
            val openPanel = overlayView
            if (openPanel != null) {
                openPanel.refreshSnapshot()
            } else {
                showOrUpdateVolumeHud(updated)
            }
        }
        return true
    }

    private fun showOrUpdateVolumeHud(snapshot: SystemSnapshot) {
        val config = ControlCenterConfig.load(this)
        val hud = volumeHudView ?: VerticalPillSliderView(this).apply {
            iconKind = VerticalPillSliderView.IconKind.VOLUME
            onValueChanged = { level ->
                controller.setMediaVolume(level)
                scheduleHudDismiss()
            }
        }.also { view ->
            val params = WindowManager.LayoutParams(
                dp(64),
                dp(196),
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.RIGHT or Gravity.CENTER_VERTICAL
                x = dp(14)
                title = "HyperLaunch-VolumeHUD"
            }
            try {
                windows.addView(view, params)
                volumeHudView = view
                view.alpha = 0f
                view.animate().alpha(1f).setDuration(140).start()
            } catch (error: RuntimeException) {
                Log.w("HyperLaunch", "Lautstärke-HUD konnte nicht angezeigt werden", error)
                return
            }
        }

        hud.fillColor = config.volumeColor
        hud.minimum = snapshot.volumeMin
        hud.maximum = snapshot.volumeMax
        hud.interactive = snapshot.volumeAdjustable
        hud.value = snapshot.volume
        scheduleHudDismiss()
    }

    private fun scheduleHudDismiss() {
        mainHandler.removeCallbacks(dismissHudRunnable)
        mainHandler.postDelayed(dismissHudRunnable, 2200L)
    }

    private fun removeVolumeHud() {
        mainHandler.removeCallbacks(dismissHudRunnable)
        val hud = volumeHudView ?: return
        volumeHudView = null
        try {
            windows.removeViewImmediate(hud)
        } catch (_: RuntimeException) {
            // Bereits entfernt.
        }
    }

    private fun buildTriggerParams(): WindowManager.LayoutParams {
        val triggerHeight = maxOf(dp(34), statusBarHeightPx())
        // Nur die rechte Seite abdecken: oben links bleibt der native
        // Benachrichtigungs-Wisch von HyperOS frei.
        val triggerWidth = maxOf(dp(120), (resources.displayMetrics.widthPixels * 0.45f).toInt())
        return WindowManager.LayoutParams(
            triggerWidth,
            triggerHeight,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = 0
            y = 0
            title = "HyperLaunch-ControlCenter-Trigger"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
    }

    private fun handleTriggerTouch(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                startX = event.rawX
                startY = event.rawY
                triggeredGesture = false
            }
            MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                if (!triggeredGesture && !keyguard.isKeyguardLocked) {
                    val dy = event.rawY - startY
                    val dx = abs(event.rawX - startX)
                    if (dy >= dp(14) && dy >= dx * 0.58f) {
                        triggeredGesture = true
                        openOverlay()
                    }
                }
            }
        }
        return true
    }

    private fun openOverlay() {
        if (overlayView != null || dismissing) return
        removeVolumeHud()
        val config = ControlCenterConfig.load(this)
        val panel = ControlCenterOverlayView(
            context = this,
            controller = controller,
            config = config,
            statusBarHeightPx = statusBarHeightPx(),
            onOpenNotifications = {
                closeOverlayImmediate()
                performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
            },
            onDismiss = { closeOverlay() },
            onGlobalAction = { action ->
                when (action) {
                    GLOBAL_ACTION_TAKE_SCREENSHOT -> {
                        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                            false
                        } else {
                            // Erst schließen, damit das Overlay nicht mit auf dem Bild landet.
                            mainHandler.postDelayed({ performGlobalAction(action) }, 300L)
                            true
                        }
                    }
                    GLOBAL_ACTION_LOCK_SCREEN ->
                        Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && performGlobalAction(action)
                    else -> performGlobalAction(action)
                }
            },
        )
        val params = buildOverlayParams(useBlur = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
        try {
            windows.addView(panel, params)
        } catch (error: RuntimeException) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                try {
                    windows.addView(panel, buildOverlayParams(useBlur = false))
                } catch (fallbackError: RuntimeException) {
                    Log.w("HyperLaunch", "Kontrollzentrum-Overlay konnte nicht geöffnet werden", fallbackError)
                    return
                }
            } else {
                Log.w("HyperLaunch", "Kontrollzentrum-Overlay konnte nicht geöffnet werden", error)
                return
            }
        }
        overlayView = panel
        triggerView?.visibility = View.GONE
        panel.animateIn()
        panel.requestFocus()
    }

    private fun buildOverlayParams(useBlur: Boolean): WindowManager.LayoutParams {
        var flags = WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        if (useBlur && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            flags = flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND
        }
        return WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            flags,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            title = "HyperLaunch-ControlCenter"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
            if (useBlur && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                blurBehindRadius = dp(32)
            }
        }
    }

    private fun closeOverlay() {
        val view = overlayView ?: return
        if (dismissing) return
        dismissing = true
        view.animateOut {
            dismissing = false
            removeOverlayView(view)
        }
    }

    private fun closeOverlayImmediate() {
        val view = overlayView ?: return
        dismissing = false
        removeOverlayView(view)
    }

    private fun removeOverlayView(view: ControlCenterOverlayView) {
        if (overlayView === view) {
            overlayView = null
        }
        try {
            windows.removeViewImmediate(view)
        } catch (_: RuntimeException) {
            // Bereits entfernt.
        }
        triggerView?.visibility = if (keyguard.isKeyguardLocked) View.GONE else View.VISIBLE
    }

    private fun statusBarHeightPx(): Int {
        val id = resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) resources.getDimensionPixelSize(id) else dp(32)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit

    private fun startForegroundGuard() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            FGS_CHANNEL_ID,
            getString(R.string.control_center_service_name),
            NotificationManager.IMPORTANCE_MIN,
        ).apply {
            setShowBadge(false)
            setSound(null, null)
        }
        manager.createNotificationChannel(channel)

        val notification = Notification.Builder(this, FGS_CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(getString(R.string.control_center_service_name))
            .setContentText("Wischzone & Lautstärke-HUD aktiv")
            .setOngoing(true)
            .setCategory(Notification.CATEGORY_SERVICE)
            .build()

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    FGS_NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
                )
            } else {
                startForeground(FGS_NOTIFICATION_ID, notification)
            }
        } catch (error: RuntimeException) {
            Log.w("HyperLaunch", "Foreground-Schutz konnte nicht gestartet werden", error)
        }
    }

    private fun cleanupServiceViews() {
        closeOverlayImmediate()
        removeVolumeHud()
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (_: RuntimeException) {
            // Ignorieren, falls Foreground-Status nicht aktiv war.
        }
        if (receiverRegistered) {
            try {
                unregisterReceiver(lockReceiver)
            } catch (_: RuntimeException) {
                // Bereits abgemeldet.
            }
            try {
                unregisterReceiver(commandReceiver)
            } catch (_: RuntimeException) {
                // Bereits abgemeldet.
            }
            receiverRegistered = false
        }
        triggerView?.let { view ->
            try {
                windows.removeViewImmediate(view)
            } catch (_: RuntimeException) {
                // Bereits entfernt.
            }
            triggerView = null
            triggerParams = null
        }
    }

    override fun onUnbind(intent: Intent?): Boolean {
        try {
            File(filesDir, ENABLED_FLAG_FILE).delete()
        } catch (_: Exception) {
            // Ignorieren.
        }
        cleanupServiceViews()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        cleanupServiceViews()
        super.onDestroy()
    }

    companion object {
        const val ACTION_OPEN_OVERLAY = "com.hyperlauncher.app.action.OPEN_CONTROL_CENTER"
        const val ACTION_CLOSE_OVERLAY = "com.hyperlauncher.app.action.CLOSE_CONTROL_CENTER"
        const val ACTION_OPEN_NOTIFICATIONS = "com.hyperlauncher.app.action.OPEN_NOTIFICATIONS"
        const val ENABLED_FLAG_FILE = "cc-enabled.flag"
        private const val FGS_CHANNEL_ID = "hyperlaunch_control_center"
        private const val FGS_NOTIFICATION_ID = 4102
    }
}
