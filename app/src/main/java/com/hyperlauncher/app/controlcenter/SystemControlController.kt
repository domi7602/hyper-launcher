package com.hyperlauncher.app.controlcenter

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import java.text.SimpleDateFormat
import java.util.Date

data class SystemSnapshot(
    val timeText: String,
    val dateText: String,
    val batteryPercent: Int,
    val charging: Boolean,
    val wifiConnected: Boolean,
    val wifiEnabled: Boolean,
    val wifiLabel: String,
    val bluetoothOn: Boolean,
    val brightness: Int,
    val brightnessWritable: Boolean,
    val volume: Int,
    val volumeMin: Int,
    val volumeMax: Int,
    val volumeAdjustable: Boolean,
    val flashlightOn: Boolean,
    val flashlightAvailable: Boolean,
    val autoRotateOn: Boolean,
    val dndOn: Boolean,
    val dndPolicyGranted: Boolean,
)

class SystemControlController(private val context: Context) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val cameraManager = appContext.getSystemService(CameraManager::class.java)
    private val audioManager = appContext.getSystemService(AudioManager::class.java)
    private val notificationManager = appContext.getSystemService(NotificationManager::class.java)
    private val connectivityManager = appContext.getSystemService(ConnectivityManager::class.java)
    private val wifiManager = appContext.getSystemService(WifiManager::class.java)

    private var flashCameraId: String? = findFlashCameraId()
    @Volatile
    private var torchEnabled = false
    private var changeListener: (() -> Unit)? = null

    private val torchCallback = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
            if (flashCameraId == null || flashCameraId == cameraId) {
                flashCameraId = cameraId
                torchEnabled = enabled
                changeListener?.invoke()
            }
        }

        override fun onTorchModeUnavailable(cameraId: String) {
            if (flashCameraId == cameraId) {
                torchEnabled = false
                changeListener?.invoke()
            }
        }
    }

    fun startListening(onChanged: () -> Unit) {
        changeListener = onChanged
        try {
            cameraManager?.registerTorchCallback(torchCallback, mainHandler)
        } catch (_: RuntimeException) {
            // Ignorieren, falls das Gerät keine Taschenlampe meldet.
        }
    }

    fun stopListening() {
        changeListener = null
        try {
            cameraManager?.unregisterTorchCallback(torchCallback)
        } catch (_: RuntimeException) {
            // Ignorieren beim Abbauen.
        }
    }

    fun snapshot(): SystemSnapshot {
        val locale = appContext.resources.configuration.locales[0]
        val now = Date()
        val timePattern = android.text.format.DateFormat.getBestDateTimePattern(locale, "Hm")
        val datePattern = android.text.format.DateFormat.getBestDateTimePattern(locale, "EEE d MMM")
        val timeText = SimpleDateFormat(timePattern, locale).format(now)
        val dateText = SimpleDateFormat(datePattern, locale).format(now)

        val battery = appContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, 0) ?: 0
        val batteryPercent =
            if (level in 0..scale && scale > 0) (level.toLong() * 100 / scale).toInt() else -1
        val charging = battery?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ==
            BatteryManager.BATTERY_STATUS_CHARGING

        val wifiConnected = connectivityManager?.getNetworkCapabilities(connectivityManager.activeNetwork)
            ?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        val wifiEnabled = wifiManager?.isWifiEnabled == true
        val wifiLabel = when {
            wifiConnected -> "Verbunden"
            wifiEnabled -> "An"
            else -> "Aus"
        }

        val bluetoothOn = try {
            Settings.Global.getInt(appContext.contentResolver, Settings.Global.BLUETOOTH_ON, 0) == 1
        } catch (_: RuntimeException) {
            false
        }

        val brightness = try {
            Settings.System.getInt(appContext.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128)
                .coerceIn(1, 255)
        } catch (_: RuntimeException) {
            128
        }
        val brightnessWritable = try {
            Settings.System.canWrite(appContext)
        } catch (_: RuntimeException) {
            false
        }

        val stream = AudioManager.STREAM_MUSIC
        val volMin = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            audioManager?.getStreamMinVolume(stream) ?: 0
        } else 0
        val volMax = audioManager?.getStreamMaxVolume(stream) ?: 15
        val volume = audioManager?.getStreamVolume(stream) ?: 0
        val volumeAdjustable = audioManager != null && !audioManager.isVolumeFixed && volMax > volMin

        val autoRotateOn = try {
            Settings.System.getInt(
                appContext.contentResolver,
                Settings.System.ACCELEROMETER_ROTATION,
                0
            ) == 1
        } catch (_: RuntimeException) {
            false
        }

        val dndPolicyGranted = notificationManager?.isNotificationPolicyAccessGranted == true
        val dndOn = try {
            val filter = notificationManager?.currentInterruptionFilter
                ?: NotificationManager.INTERRUPTION_FILTER_ALL
            filter != NotificationManager.INTERRUPTION_FILTER_ALL &&
                filter != NotificationManager.INTERRUPTION_FILTER_UNKNOWN
        } catch (_: RuntimeException) {
            try {
                Settings.Global.getInt(appContext.contentResolver, "zen_mode", 0) > 0
            } catch (_: RuntimeException) {
                false
            }
        }

        return SystemSnapshot(
            timeText = timeText,
            dateText = dateText,
            batteryPercent = batteryPercent,
            charging = charging,
            wifiConnected = wifiConnected,
            wifiEnabled = wifiEnabled || wifiConnected,
            wifiLabel = wifiLabel,
            bluetoothOn = bluetoothOn,
            brightness = brightness,
            brightnessWritable = brightnessWritable,
            volume = volume,
            volumeMin = volMin,
            volumeMax = volMax.coerceAtLeast(volMin + 1),
            volumeAdjustable = volumeAdjustable,
            flashlightOn = torchEnabled,
            flashlightAvailable = flashCameraId != null,
            autoRotateOn = autoRotateOn,
            dndOn = dndOn,
            dndPolicyGranted = dndPolicyGranted,
        )
    }

    fun setBrightness(value: Int): Boolean {
        if (!Settings.System.canWrite(appContext)) return false
        return try {
            val clamped = value.coerceIn(1, 255)
            val resolver = appContext.contentResolver
            val mode = Settings.System.getInt(
                resolver,
                Settings.System.SCREEN_BRIGHTNESS_MODE,
                Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
            )
            if (mode != Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL) {
                Settings.System.putInt(
                    resolver,
                    Settings.System.SCREEN_BRIGHTNESS_MODE,
                    Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
                )
            }
            Settings.System.putInt(resolver, Settings.System.SCREEN_BRIGHTNESS, clamped)
            true
        } catch (_: RuntimeException) {
            false
        }
    }

    fun isCallOrRingtoneActive(): Boolean {
        val mode = audioManager?.mode ?: return false
        return mode == AudioManager.MODE_IN_CALL ||
            mode == AudioManager.MODE_IN_COMMUNICATION ||
            mode == AudioManager.MODE_RINGTONE
    }

    fun stepMediaVolume(delta: Int): SystemSnapshot? {
        val audio = audioManager ?: return null
        if (audio.isVolumeFixed) return null
        return try {
            val stream = AudioManager.STREAM_MUSIC
            val min = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                audio.getStreamMinVolume(stream)
            } else 0
            val max = audio.getStreamMaxVolume(stream)
            val current = audio.getStreamVolume(stream)
            val next = (current + delta).coerceIn(min, max)
            audio.setStreamVolume(stream, next, 0)
            snapshot()
        } catch (_: RuntimeException) {
            null
        }
    }

    fun setMediaVolume(value: Int): Boolean {
        val audio = audioManager ?: return false
        if (audio.isVolumeFixed) return false
        return try {
            val stream = AudioManager.STREAM_MUSIC
            val min = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                audio.getStreamMinVolume(stream)
            } else 0
            val max = audio.getStreamMaxVolume(stream)
            audio.setStreamVolume(stream, value.coerceIn(min, max), 0)
            true
        } catch (_: RuntimeException) {
            false
        }
    }

    fun toggleFlashlight(): Boolean {
        val id = flashCameraId ?: findFlashCameraId()?.also { flashCameraId = it } ?: return false
        return try {
            val next = !torchEnabled
            cameraManager?.setTorchMode(id, next)
            torchEnabled = next
            true
        } catch (_: Exception) {
            false
        }
    }

    fun toggleAutoRotate(): Boolean {
        if (!Settings.System.canWrite(appContext)) return false
        return try {
            val current = Settings.System.getInt(
                appContext.contentResolver,
                Settings.System.ACCELEROMETER_ROTATION,
                0
            )
            Settings.System.putInt(
                appContext.contentResolver,
                Settings.System.ACCELEROMETER_ROTATION,
                if (current == 1) 0 else 1
            )
            true
        } catch (_: RuntimeException) {
            false
        }
    }

    fun toggleDnd(): Boolean {
        val nm = notificationManager ?: return false
        if (!nm.isNotificationPolicyAccessGranted) return false
        return try {
            val active = nm.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL
            nm.setInterruptionFilter(
                if (active) NotificationManager.INTERRUPTION_FILTER_ALL
                else NotificationManager.INTERRUPTION_FILTER_PRIORITY
            )
            true
        } catch (_: RuntimeException) {
            false
        }
    }

    fun openInternetPanel(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            launchActivity(Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY))
        ) return true
        return launchActivity(Intent(Settings.ACTION_WIRELESS_SETTINGS))
    }

    fun openBluetoothSettings(): Boolean = launchActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))

    fun openSystemSettings(): Boolean = launchActivity(Intent(Settings.ACTION_SETTINGS))

    fun openWriteSettingsPermission(): Boolean {
        val specific = Intent(
            Settings.ACTION_MANAGE_WRITE_SETTINGS,
            Uri.parse("package:${appContext.packageName}")
        )
        return launchActivity(specific) || launchActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS))
    }

    fun openDndPermission(): Boolean =
        launchActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))

    private fun launchActivity(intent: Intent): Boolean {
        return try {
            appContext.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (_: RuntimeException) {
            false
        }
    }

    private fun findFlashCameraId(): String? {
        val cm = cameraManager ?: return null
        return try {
            cm.cameraIdList.firstOrNull { id ->
                val chars = cm.getCameraCharacteristics(id)
                val hasFlash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                val facing = chars.get(CameraCharacteristics.LENS_FACING)
                hasFlash && facing == CameraCharacteristics.LENS_FACING_BACK
            } ?: cm.cameraIdList.firstOrNull { id ->
                cm.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
        } catch (_: Exception) {
            null
        }
    }
}
