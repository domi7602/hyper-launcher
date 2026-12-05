package com.hyperlauncher.app

import android.app.Activity
import android.app.ActivityManager
import android.app.KeyguardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.os.UserHandle
import android.os.UserManager
import android.provider.Settings
import android.util.Log
import android.view.WindowInsets
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import com.hyperlauncher.app.controlcenter.ControlCenterOverlayService
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.Collator
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/** Android-APIs für die Rust/Slint-Oberfläche. */
object AndroidBridge {
    const val HIDDEN_AUTH_REQUEST = 701
    const val ICON_PACK_REQUEST = 702
    const val CUSTOM_ICON_REQUEST = 703
    const val WIDGET_BIND_REQUEST = 704
    private const val MAX_CUSTOM_ICON_BYTES = 16L * 1024L * 1024L

    @Volatile
    private var activityRef: Activity? = null
    @Volatile
    private var widgetController: WidgetHostController? = null
    private var wallpaperListener: android.app.WallpaperManager.OnColorsChangedListener? = null
    @Volatile
    private var topInsetDp = 0f
    @Volatile
    private var bottomInsetDp = 0f
    @Volatile
    private var foreground = false
    @Volatile
    private var lastReviveAt = 0L

    private val backRequestSeq = AtomicLong()
    private val homeRequestSeq = AtomicLong()
    private val pauseSeq = AtomicLong()
    private val catalogSeq = AtomicLong()
    private val appearanceSeq = AtomicLong()
    private val widgetSeq = AtomicLong()
    private val authResult = AtomicInteger()

    @Volatile
    private var pendingAppearanceEvent: String? = null
    @Volatile
    private var pendingCustomIconComponent: String? = null

    private val packageChanges = object : LauncherApps.Callback() {
        override fun onPackageAdded(packageName: String, user: UserHandle) = catalogChanged()
        override fun onPackageRemoved(packageName: String, user: UserHandle) = catalogChanged()
        override fun onPackageChanged(packageName: String, user: UserHandle) = catalogChanged()
        override fun onPackagesAvailable(packages: Array<String>, user: UserHandle, replacing: Boolean) = catalogChanged()
        override fun onPackagesUnavailable(packages: Array<String>, user: UserHandle, replacing: Boolean) = catalogChanged()
        override fun onPackagesSuspended(packages: Array<String>, user: UserHandle) = catalogChanged()
        override fun onPackagesUnsuspended(packages: Array<String>, user: UserHandle) = catalogChanged()
    }

    // NativeActivity kann den Rust-Einstieg bereits in super.onCreate starten.
    fun prepareActivity(activity: Activity) {
        activityRef = activity
    }

    fun attach(activity: Activity) {
        fun dimen(name: String): Float {
            val resources = activity.resources
            val id = resources.getIdentifier(name, "dimen", "android")
            return if (id > 0) resources.getDimensionPixelSize(id) / resources.displayMetrics.density else 0f
        }
        topInsetDp = dimen("status_bar_height")
        bottomInsetDp = dimen("navigation_bar_height")

        val decor = activity.window.decorView
        decor.setOnApplyWindowInsetsListener { view, insets ->
            val (top, bottom) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val bars = insets.getInsets(
                    WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
                )
                val keyboard = insets.getInsets(WindowInsets.Type.ime())
                bars.top to maxOf(bars.bottom, keyboard.bottom)
            } else {
                @Suppress("DEPRECATION")
                insets.systemWindowInsetTop to insets.systemWindowInsetBottom
            }
            val density = view.resources.displayMetrics.density
            topInsetDp = top / density
            bottomInsetDp = bottom / density
            view.onApplyWindowInsets(insets)
        }
        decor.requestApplyInsets()
        activity.getSystemService(LauncherApps::class.java)
            .registerCallback(packageChanges, Handler(Looper.getMainLooper()))
        widgetController = WidgetHostController(activity)
        val listener = android.app.WallpaperManager.OnColorsChangedListener { _, _ ->
            appearanceSeq.incrementAndGet()
        }
        wallpaperListener = listener
        android.app.WallpaperManager.getInstance(activity).addOnColorsChangedListener(
            listener,
            Handler(Looper.getMainLooper()),
        )
        catalogChanged()
    }

    fun detach(activity: Activity) {
        if (activityRef !== activity) return
        activity.getSystemService(LauncherApps::class.java).unregisterCallback(packageChanges)
        foreground = false
        authResult.set(0)
        widgetController?.stopListening()
        widgetController = null
        wallpaperListener?.let {
            runCatching { android.app.WallpaperManager.getInstance(activity).removeOnColorsChangedListener(it) }
        }
        wallpaperListener = null
        activityRef = null
    }

    fun requestBack() {
        backRequestSeq.incrementAndGet()
    }

    fun requestHome() {
        homeRequestSeq.incrementAndGet()
    }

    fun onPause() {
        foreground = false
        pauseSeq.incrementAndGet()
        widgetController?.stopListening()
    }

    fun onResume() {
        foreground = true
        widgetController?.startListening()
        activityRef?.let { ensureControlCenterAlive(it, openAfterRevive = false) }
    }

    fun isForeground() = foreground

    @JvmStatic
    fun takeAgentCommand(context: Context): String = LauncherAgentProvider.take()

    @JvmStatic
    fun finishAgentCommand(context: Context, id: Long, response: String) {
        LauncherAgentProvider.finish(id, response)
    }

    fun catalogChanged() {
        catalogSeq.incrementAndGet()
    }

    @JvmStatic
    fun signals(context: Context): LongArray = longArrayOf(
        backRequestSeq.get(),
        homeRequestSeq.get(),
        pauseSeq.get(),
        catalogSeq.get(),
        if ((context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES) 1L else 0L,
        LauncherNotifications.version.get(),
        if (foreground) 1L else 0L,
        appearanceSeq.get(),
        widgetSeq.get()
    )

    @JvmStatic
    fun topInset(context: Context): Float = topInsetDp

    @JvmStatic
    fun bottomInset(context: Context): Float = bottomInsetDp

    @JvmStatic
    fun filesDir(context: Context): String = context.filesDir.absolutePath

    @JvmStatic
    fun getInstalledApps(context: Context): String {
        val launcher = context.getSystemService(LauncherApps::class.java)
        val users = context.getSystemService(UserManager::class.java)
        val current = Process.myUserHandle()
        val collator = Collator.getInstance(context.resources.configuration.locales[0])
        val appearance = loadAppearanceConfig(context)
        val apps = mutableListOf<Pair<String, JSONObject>>()
        for (profile in (listOf(current) + launcher.profiles).distinct()) {
            val activities = try {
                launcher.getActivityList(null, profile)
            } catch (error: SecurityException) {
                if (profile == current) throw error
                continue
            }
            val serial = if (profile == current) null else users.getSerialNumberForUser(profile)
            if (serial != null && serial < 0L) continue
            for (info in activities.distinctBy { it.componentName }) {
                val component = info.componentName
                if (component.packageName == context.packageName) continue
                try {
                    val label = info.label.toString().ifBlank { component.packageName }
                    val item = JSONObject()
                        .put("package_name", component.packageName)
                        .put("class_name", component.className)
                        .put("label", label)
                        .put("icon_path", exportIcon(context, info, serial, appearance))
                        .put("category", info.applicationInfo.category)
                        .put(
                            "system",
                            (info.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0 ||
                                (info.applicationInfo.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0 ||
                                info.applicationInfo.sourceDir.startsWith("/system/") ||
                                info.applicationInfo.sourceDir.startsWith("/product/") ||
                                info.applicationInfo.sourceDir.startsWith("/vendor/") ||
                                info.applicationInfo.sourceDir.startsWith("/system_ext/") ||
                                info.applicationInfo.sourceDir.startsWith("/odm/")
                        )
                        .put("profile", serial ?: JSONObject.NULL)
                    apps.add(label to item)
                } catch (_: Exception) {
                    // Ein fehlerhafter Eintrag darf die App-Liste nicht abbrechen.
                }
            }
        }
        apps.sortWith { left, right -> collator.compare(left.first, right.first) }
        return JSONArray(apps.map { it.second }).toString()
    }

    private fun user(context: Context, serial: Long): UserHandle? =
        if (serial < 0) Process.myUserHandle()
        else context.getSystemService(UserManager::class.java).getUserForSerialNumber(serial)

    @JvmStatic
    fun launchApp(context: Context, packageName: String, className: String, serial: Long): Boolean {
        return try {
            val account = user(context, serial) ?: return false
            context.getSystemService(LauncherApps::class.java)
                .startMainActivity(ComponentName(packageName, className), account, null, null)
            true
        } catch (_: RuntimeException) {
            false
        }
    }

    @JvmStatic
    fun appDetails(context: Context, packageName: String, className: String, serial: Long): Boolean {
        return try {
            val account = user(context, serial) ?: return false
            context.getSystemService(LauncherApps::class.java)
                .startAppDetailsActivity(ComponentName(packageName, className), account, null, null)
            true
        } catch (_: RuntimeException) {
            false
        }
    }

    @JvmStatic
    fun uninstall(context: Context, packageName: String): Boolean =
        startSystemActivity(context, Intent(Intent.ACTION_DELETE, Uri.fromParts("package", packageName, null)))

    @JvmStatic
    fun systemScreen(context: Context, screen: Int): Boolean {
        if (screen == 5) {
            val intent = Intent(
                Settings.ACTION_MANAGE_WRITE_SETTINGS,
                Uri.parse("package:${context.packageName}")
            )
            return startSystemActivity(context, intent) ||
                startSystemActivity(context, Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS))
        }
        if (screen == 6) {
            val requestIntent = Intent(
                Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                Uri.parse("package:${context.packageName}")
            )
            if (startSystemActivity(context, requestIntent)) return true
            val batteryIntent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
            if (startSystemActivity(context, batteryIntent)) return true
            val detailsIntent = Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:${context.packageName}")
            )
            return startSystemActivity(context, detailsIntent)
        }
        if (screen == 7) {
            val autostartIntent = Intent().setComponent(
                ComponentName(
                    "com.miui.securitycenter",
                    "com.miui.permcenter.autostart.AutoStartManagementActivity"
                )
            )
            if (startSystemActivity(context, autostartIntent)) return true
            val detailsIntent = Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:${context.packageName}")
            )
            return startSystemActivity(context, detailsIntent)
        }
        if (screen == 8) {
            if (startSystemActivity(context, Intent("miui.intent.action.OPTIMIZE_MANAGE_SETTINGS"))) {
                return true
            }
            val lockSettingsIntent = Intent().setComponent(
                ComponentName(
                    "com.miui.securitycenter",
                    "com.miui.optimizemanage.settings.SettingsActivity"
                )
            )
            if (startSystemActivity(context, lockSettingsIntent)) return true
            val detailsIntent = Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:${context.packageName}")
            )
            return startSystemActivity(context, detailsIntent)
        }
        val action = when (screen) {
            0 -> Settings.ACTION_HOME_SETTINGS
            1 -> Intent.ACTION_SET_WALLPAPER
            2 -> Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS
            4 -> Settings.ACTION_ACCESSIBILITY_SETTINGS
            else -> return false
        }
        return startSystemActivity(context, Intent(action))
    }

    private fun isControlCenterProcessRunning(context: Context): Boolean {
        val am = context.getSystemService(ActivityManager::class.java) ?: return false
        val target = "${context.packageName}:control_center"
        return am.runningAppProcesses?.any { it.processName == target } == true
    }

    private fun ensureControlCenterAlive(context: Context, openAfterRevive: Boolean): Boolean {
        if (isControlCenterProcessRunning(context)) return true
        if (context.checkSelfPermission(android.Manifest.permission.WRITE_SECURE_SETTINGS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        val appContext = context.applicationContext
        val resolver = appContext.contentResolver
        val enabledList = Settings.Secure.getString(
            resolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ).orEmpty()
        val hasFlag = File(appContext.filesDir, ControlCenterOverlayService.ENABLED_FLAG_FILE).exists()
        if (!hasFlag && !enabledList.contains(ControlCenterOverlayService::class.java.name)) {
            return false
        }
        val now = SystemClock.uptimeMillis()
        if (now - lastReviveAt < 3000L) return true
        lastReviveAt = now

        val component = ComponentName(
            appContext.packageName,
            ControlCenterOverlayService::class.java.name
        ).flattenToString()
        val others = enabledList
            .split(':')
            .filter { it.isNotBlank() && !it.startsWith("${appContext.packageName}/") }
            .joinToString(":")

        try {
            Settings.Secure.putString(
                resolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                others.ifEmpty { null }
            )
            Settings.Secure.putInt(
                resolver,
                Settings.Secure.ACCESSIBILITY_ENABLED,
                if (others.isEmpty()) 0 else 1
            )
            val main = Handler(Looper.getMainLooper())
            main.postDelayed({
                try {
                    val updated = if (others.isEmpty()) component else "$others:$component"
                    Settings.Secure.putString(
                        resolver,
                        Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                        updated
                    )
                    Settings.Secure.putInt(resolver, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
                    if (openAfterRevive) {
                        main.postDelayed({
                            appContext.sendBroadcast(
                                Intent(ControlCenterOverlayService.ACTION_OPEN_OVERLAY)
                                    .setPackage(appContext.packageName)
                            )
                        }, 420L)
                    }
                } catch (_: SecurityException) {
                    // Berechtigung nicht mehr vorhanden.
                }
            }, 160L)
            return true
        } catch (_: SecurityException) {
            return false
        }
    }

    fun closeControlCenter(context: Context) {
        if (isControlCenterProcessRunning(context)) {
            context.sendBroadcast(
                Intent(ControlCenterOverlayService.ACTION_CLOSE_OVERLAY)
                    .setPackage(context.packageName)
            )
        }
    }

    @JvmStatic
    fun pullDown(context: Context, rightSide: Boolean): Boolean {
        if (rightSide) {
            if (isControlCenterProcessRunning(context)) {
                context.sendBroadcast(
                    Intent(ControlCenterOverlayService.ACTION_OPEN_OVERLAY)
                        .setPackage(context.packageName)
                )
                return true
            }
            if (ensureControlCenterAlive(context, openAfterRevive = true)) {
                return true
            }
            val enabledList = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ).orEmpty()
            val wasConfigured = enabledList.contains(ControlCenterOverlayService::class.java.name)
            val message = if (wasConfigured) {
                "Kontrollzentrum wurde von HyperOS beendet – bitte kurz neu aktivieren & App-Sperre setzen"
            } else {
                "Bitte „HyperLaunch-Kontrollzentrum“ in den Bedienungshilfen aktivieren"
            }
            Handler(Looper.getMainLooper()).post {
                Toast.makeText(context, message, Toast.LENGTH_LONG).show()
            }
            return startSystemActivity(context, Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        if (isControlCenterProcessRunning(context)) {
            context.sendBroadcast(
                Intent(ControlCenterOverlayService.ACTION_OPEN_NOTIFICATIONS)
                    .setPackage(context.packageName)
            )
            return true
        }
        return try {
            val statusBar = context.getSystemService("statusbar") ?: return false
            statusBar.javaClass.getMethod("expandNotificationsPanel").invoke(statusBar)
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun startSystemActivity(context: Context, intent: Intent): Boolean {
        return try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (_: RuntimeException) {
            false
        }
    }

    @JvmStatic
    fun dismissKeyboard(context: Context) {
        val activity = activityRef ?: return
        activity.runOnUiThread {
            context.getSystemService(InputMethodManager::class.java)
                .hideSoftInputFromWindow(activity.window.decorView.windowToken, 0)
        }
    }

    @Suppress("DEPRECATION")
    @JvmStatic
    fun requestHiddenAuth(context: Context): Boolean {
        val activity = activityRef ?: return false
        val lock = context.getSystemService(KeyguardManager::class.java)
        if (!lock.isDeviceSecure || !foreground) return false
        val intent = lock.createConfirmDeviceCredentialIntent(
            "Versteckte Apps", "Mit der Gerätesperre bestätigen"
        ) ?: return false
        if (!authResult.compareAndSet(0, 1)) return false
        activity.runOnUiThread {
            try {
                activity.startActivityForResult(intent, HIDDEN_AUTH_REQUEST)
            } catch (_: RuntimeException) {
                authResult.set(3)
            }
        }
        return true
    }

    fun finishHiddenAuth(confirmed: Boolean) {
        authResult.compareAndSet(1, if (confirmed) 2 else 3)
    }

    @JvmStatic
    fun takeHiddenAuthResult(context: Context): Int {
        val result = authResult.get()
        if (!foreground || result < 2 || !authResult.compareAndSet(result, 0)) return 0
        if (result == 2 && context.getSystemService(KeyguardManager::class.java).isDeviceLocked) return 3
        return result
    }

    @JvmStatic
    fun badgeCounts(context: Context): String = LauncherNotifications.counts

    fun widgetChanged() {
        widgetSeq.incrementAndGet()
    }

    @JvmStatic
    fun widgetProviders(context: Context): String =
        widgetController?.providers()?.toString() ?: "[]"

    @JvmStatic
    fun widgetLabel(context: Context, provider: String): String =
        widgetController?.label(provider).orEmpty()

    @JvmStatic
    fun bindWidget(context: Context, provider: String): Int =
        widgetController?.bind(provider) ?: -1

    @JvmStatic
    fun removeAndroidWidget(context: Context, id: Int) {
        widgetController?.remove(id)
    }

    @JvmStatic
    fun finishWidgetBind(allowed: Boolean) {
        widgetController?.finishBind(allowed)
    }

    @JvmStatic
    fun syncAndroidWidgets(context: Context, layout: String) {
        widgetController?.sync(layout)
    }

    @JvmStatic
    fun takeWidgetEvent(context: Context): String =
        widgetController?.takeEvent().orEmpty()
    @JvmStatic
    fun takeAppearanceEvent(context: Context): String {
        val event = pendingAppearanceEvent
        pendingAppearanceEvent = null
        return event.orEmpty()
    }

    @JvmStatic
    fun wallpaperAccent(context: Context): String {
        return try {
            val colors = android.app.WallpaperManager.getInstance(context)
                .getWallpaperColors(android.app.WallpaperManager.FLAG_SYSTEM)
            val color = colors?.primaryColor?.toArgb() ?: return ""
            String.format("#%06X", 0xFFFFFF and color)
        } catch (_: Exception) {
            ""
        }
    }

    @JvmStatic
    fun iconPacks(context: Context): String = IconPackRepository.list(context).toString()

    @JvmStatic
    fun deleteIconPack(context: Context, id: String): Boolean = IconPackRepository.delete(context, id)

    @JvmStatic
    fun iconCacheInfo(context: Context): String {
        val dir = File(context.cacheDir, "launcher_icons")
        if (!dir.isDirectory) return "0|0"
        var count = 0L
        var bytes = 0L
        dir.listFiles()?.forEach { file ->
            if (file.isFile && file.name.endsWith(".png")) {
                count++
                bytes += file.length()
            }
        }
        return "$count|$bytes"
    }

    @JvmStatic
    fun clearIconCache(context: Context): Boolean = synchronized(iconExportLock) {
        val dir = File(context.cacheDir, "launcher_icons")
        !dir.exists() || dir.deleteRecursively()
    }

    @JvmStatic
    fun refreshCatalog(context: Context) {
        catalogChanged()
    }

    @JvmStatic
    fun pickIconPack(context: Context): Boolean {
        val activity = activityRef ?: return false
        activity.runOnUiThread {
            val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "application/zip"
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            try {
                activity.startActivityForResult(intent, ICON_PACK_REQUEST)
            } catch (_: Exception) {
                pendingAppearanceEvent = JSONObject()
                    .put("type", "error")
                    .put("message", "Keine Dateiauswahl verfügbar")
                    .toString()
                appearanceSeq.incrementAndGet()
            }
        }
        return true
    }

    @JvmStatic
    fun finishIconPackImport(uri: Uri?) {
        val context = activityRef ?: return
        if (uri == null) return
        // Entpacken ist I/O und läuft im Result-Callback auf dem Main-Thread:
        // auf Hintergrund-Thread auslagern, sonst droht ein ANR.
        Thread {
        try {
            val pack = IconPackRepository.importZip(context, uri)
            pendingAppearanceEvent = JSONObject()
                .put("type", "icon_pack_imported")
                .put("pack", pack)
                .toString()
        } catch (error: Exception) {
            pendingAppearanceEvent = JSONObject()
                .put("type", "error")
                .put("message", error.message ?: "Icon-Pack konnte nicht importiert werden")
                .toString()
        }
        appearanceSeq.incrementAndGet()
        }.start()
    }

    @JvmStatic
    fun pickCustomIcon(context: Context, component: String): Boolean {
        val activity = activityRef ?: return false
        pendingCustomIconComponent = component
        activity.runOnUiThread {
            val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "image/*"
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            try {
                activity.startActivityForResult(intent, CUSTOM_ICON_REQUEST)
            } catch (_: Exception) {
                pendingCustomIconComponent = null
                pendingAppearanceEvent = JSONObject()
                    .put("type", "error")
                    .put("message", "Keine Bildauswahl verfügbar")
                    .toString()
                appearanceSeq.incrementAndGet()
            }
        }
        return true
    }

    /** Decodiert nur bis zur Zielgröße (Bounds-Check + Sampling), schützt vor OOM durch Riesenbilder. */
    private fun decodeSampled(file: File, maxDimension: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxDimension) sample *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeFile(file.absolutePath, options)
    }

    @JvmStatic
    fun finishCustomIconImport(uri: Uri?) {
        val context = activityRef ?: return
        val component = pendingCustomIconComponent
        pendingCustomIconComponent = null
        if (uri == null || component == null) return
        // Kopieren/Decodieren läuft im Result-Callback auf dem Main-Thread:
        // auf Hintergrund-Thread auslagern, sonst droht ein ANR.
        Thread {
        try {
            val dir = File(context.filesDir, "custom-icons").apply { mkdirs() }
            val file = File(dir, "${component.hashCode()}-${System.currentTimeMillis()}.png")
            context.contentResolver.openInputStream(uri)?.use { input ->
                file.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    var read: Int
                    while (input.read(buffer).also { read = it } >= 0) {
                        if (read == 0) continue
                        total += read
                        if (total > MAX_CUSTOM_ICON_BYTES) {
                            throw Exception("Das Bild ist zu groß (maximal 16 MB)")
                        }
                        output.write(buffer, 0, read)
                    }
                }
            } ?: throw Exception("Bild konnte nicht gelesen werden")
            val scaled = decodeSampled(file, 1024) ?: run {
                file.delete()
                throw Exception("Das Bildformat wird nicht unterstützt")
            }
            try {
                // Herunterskaliert speichern, damit der Katalog später nicht
                // jedes Mal das (ggf. riesige) Original decodieren muss.
                val encoded = file.outputStream().use { output ->
                    scaled.compress(Bitmap.CompressFormat.PNG, 100, output)
                }
                if (!encoded) throw Exception("Icon konnte nicht gespeichert werden")
            } finally {
                scaled.recycle()
            }
            pendingAppearanceEvent = JSONObject()
                .put("type", "custom_icon")
                .put("component", component)
                .put("path", file.absolutePath)
                .toString()
        } catch (error: Exception) {
            pendingAppearanceEvent = JSONObject()
                .put("type", "error")
                .put("message", error.message ?: "Icon konnte nicht importiert werden")
                .toString()
        }
        appearanceSeq.incrementAndGet()
        }.start()
    }

    private data class AppearanceConfig(
        val iconPack: String,
        val iconShape: String,
        val customIcons: Map<String, String>,
    )

    private fun loadAppearanceConfig(context: Context): AppearanceConfig {
        return try {
            val file = File(context.filesDir, "appearance.json")
            if (!file.isFile) return AppearanceConfig("", "squircle", emptyMap())
            val json = JSONObject(file.readText())
            val custom = json.optJSONObject("custom_icons") ?: JSONObject()
            val icons = mutableMapOf<String, String>()
            custom.keys().forEach { key -> custom.optString(key).takeIf { it.isNotBlank() }?.let { icons[key] = it } }
            AppearanceConfig(
                json.optString("icon_pack"),
                json.optString("icon_shape", "squircle"),
                icons,
            )
        } catch (_: Exception) {
            AppearanceConfig("", "squircle", emptyMap())
        }
    }
    private fun originalIcon(drawable: Drawable, size: Int): Bitmap {
        val output = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val sourceWidth = drawable.intrinsicWidth.takeIf { it > 0 } ?: size
        val sourceHeight = drawable.intrinsicHeight.takeIf { it > 0 } ?: size
        val scale = minOf(size.toFloat() / sourceWidth, size.toFloat() / sourceHeight)
        val width = sourceWidth * scale
        val height = sourceHeight * scale
        drawable.setBounds(
            ((size - width) / 2f).toInt(),
            ((size - height) / 2f).toInt(),
            ((size + width) / 2f).toInt(),
            ((size + height) / 2f).toInt(),
        )
        drawable.draw(canvas)
        return output
    }

    private fun shapedIcon(drawable: Drawable, size: Int, shape: String): Bitmap? {
        if (shape == "original") return originalIcon(drawable, size)
        val source = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val sourceCanvas = Canvas(source)
        drawable.setBounds(0, 0, size, size)
        drawable.draw(sourceCanvas)

        var minX = size
        var minY = size
        var maxX = -1
        var maxY = -1
        var opaquePixels = 0
        val colors = HashMap<Int, Int>()
        for (y in 0 until size) {
            for (x in 0 until size) {
                val pixel = source.getPixel(x, y)
                val alpha = Color.alpha(pixel)
                if (alpha > 16) {
                    minX = minOf(minX, x)
                    minY = minOf(minY, y)
                    maxX = maxOf(maxX, x)
                    maxY = maxOf(maxY, y)
                }
                if (alpha > 128) {
                    opaquePixels++
                    val color = pixel and 0x00FFFFFF
                    colors[color] = (colors[color] ?: 0) + 1
                }
            }
        }
        if (maxX < minX || maxY < minY) {
            Log.w("HyperLaunchIcons", "blank icon drawable=${drawable.javaClass.name} intrinsic=${drawable.intrinsicWidth}x${drawable.intrinsicHeight}")
            source.recycle()
            return null
        }

        val cropWidth = maxX - minX + 1
        val cropHeight = maxY - minY + 1
        val opaqueRatio = opaquePixels.toFloat() / (cropWidth * cropHeight)
        val neutral = Color.rgb(24, 30, 41)
        val background = if (opaqueRatio >= 0.45f) {
            (colors.maxByOrNull { it.value }?.key ?: neutral) or (0xFF shl 24)
        } else {
            neutral
        }
        val scale = if (opaqueRatio >= 0.45f) {
            maxOf(size.toFloat() / cropWidth, size.toFloat() / cropHeight)
        } else {
            minOf(size.toFloat() * 0.78f / cropWidth, size.toFloat() * 0.78f / cropHeight)
        }
        val left = (size - cropWidth * scale) / 2f
        val top = (size - cropHeight * scale) / 2f

        val composed = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val composedCanvas = Canvas(composed)
        composedCanvas.drawColor(background)
        composedCanvas.drawBitmap(
            source,
            Rect(minX, minY, maxX + 1, maxY + 1),
            RectF(left, top, left + cropWidth * scale, top + cropHeight * scale),
            Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        )
        source.recycle()

        val output = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val outCanvas = Canvas(output)
        val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        when (shape) {
            "circle" -> outCanvas.drawCircle(size / 2f, size / 2f, size / 2f, maskPaint)
            "rounded" -> outCanvas.drawRoundRect(
                RectF(0f, 0f, size.toFloat(), size.toFloat()),
                size * 0.18f,
                size * 0.18f,
                maskPaint,
            )
            else -> outCanvas.drawRoundRect(
                RectF(0f, 0f, size.toFloat(), size.toFloat()),
                size * 0.25f,
                size * 0.25f,
                maskPaint,
            )
        }
        val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
        }
        outCanvas.drawBitmap(composed, 0f, 0f, bitmapPaint)
        composed.recycle()
        return output
    }

    // Export kann aus mehreren Threads laufen (Katalog-Neuladen); ohne Lock
    // würden sich parallele Exporte dieselbe Zieldatei überschreiben.
    private val iconExportLock = Any()

    private fun isPngFile(file: File): Boolean = try {
        file.inputStream().use { input ->
            val header = ByteArray(4)
            input.read(header) == 4 &&
                header[0] == 0x89.toByte() && header[1] == 'P'.code.toByte() &&
                header[2] == 'N'.code.toByte() && header[3] == 'G'.code.toByte()
        }
    } catch (_: Exception) {
        false
    }

    private fun exportIcon(
        context: Context,
        info: LauncherActivityInfo,
        serial: Long?,
        appearance: AppearanceConfig,
    ): String = synchronized(iconExportLock) {
        exportIconLocked(context, info, serial, appearance)
    }

    private fun exportIconLocked(
        context: Context,
        info: LauncherActivityInfo,
        serial: Long?,
        appearance: AppearanceConfig,
    ): String {
        return try {
            val density = context.resources.displayMetrics.densityDpi
            val componentName = info.componentName.flattenToString()
            val component = componentName.hashCode().toUInt()
            val apk = info.applicationInfo.sourceDir.hashCode().toUInt()
            val nightMode = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
            val custom = appearance.customIcons[componentName]
                ?: appearance.customIcons[info.componentName.packageName]
            val sourceFile = custom?.let { File(it) }?.takeIf { it.isFile }
                ?: IconPackRepository.resolve(context, appearance.iconPack, componentName)
            val sourceKey = sourceFile?.absolutePath?.hashCode() ?: 0
            val shape = appearance.iconShape.ifBlank { "squircle" }
            val dir = File(context.cacheDir, "launcher_icons").apply { mkdirs() }
            val file = File(
                dir,
                "${serial ?: -1L}-$component-$apk-$density-$nightMode-$shape-$sourceKey.png",
            )
            if (file.length() > 0 && isPngFile(file)) return file.absolutePath
            if (file.length() > 0) {
                // Beschädigten Cache-Eintrag (z. B. abgebrochener Schreibvorgang)
                // verwerfen statt für immer das Ersatz-Symbol zu zeigen.
                Log.w("HyperLaunchIcons", "invalid cached icon discarded (${info.componentName.flattenToString()})")
                file.delete()
            }
            val sourceDrawable = sourceFile?.let {
                decodeSampled(it, 384)?.let { bitmap -> BitmapDrawable(context.resources, bitmap) }
            }
            val drawable = sourceDrawable ?: info.getBadgedIcon(density)
            val size = 192
            val bitmap = shapedIcon(drawable, size, shape)
            if (bitmap == null) {
                // Nichts Sichtbares gezeichnet: nicht als leere PNG cachen,
                // damit der nächste Katalog-Lauf es erneut versucht.
                Log.w("HyperLaunchIcons", "empty icon (${info.componentName.flattenToString()})")
                return ""
            }
            try {
                val temp = File(dir, "${file.name}.${System.nanoTime()}.tmp")
                try {
                    val encoded = temp.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    if (!encoded || !temp.renameTo(file)) {
                        Log.w("HyperLaunchIcons", "encode/rename failed (${info.componentName.flattenToString()}) encoded=$encoded")
                        // Ein paralleler Export kann die Datei inzwischen gültig geschrieben haben.
                        if (file.length() > 0 && isPngFile(file)) return file.absolutePath
                        return ""
                    }
                } finally {
                    if (temp.exists()) temp.delete()
                }
                file.absolutePath
            } finally {
                bitmap.recycle()
            }
        } catch (error: Throwable) {
            // Auch Errors (z. B. OOM beim Decodieren) abfangen, damit ein
            // einzelnes Icon nicht den gesamten Katalog-Thread mitreißt.
            Log.w("HyperLaunchIcons", "export failed (${info.componentName.flattenToString()})", error)
            ""
        }
    }
}