package com.hyperlauncher.app

import android.app.Activity
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.PopupWindow
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

/** Hostet echte Android-Widgets in einzelnen Popup-Fenstern über der Slint-Fläche. */
internal class WidgetHostController(private val activity: Activity) {
    private val host = object : AppWidgetHost(activity, HOST_ID) {
        override fun onProviderChanged(appWidgetId: Int, providerInfo: AppWidgetProviderInfo?) {
            activity.runOnUiThread { recreate(appWidgetId, providerInfo) }
        }

        override fun onProvidersChanged() = Unit
    }
    private val manager = activity.getSystemService(AppWidgetManager::class.java)
    private val views = mutableMapOf<Int, AppWidgetHostView>()
    private val popups = mutableMapOf<Int, PopupWindow>()
    private val density get() = activity.resources.displayMetrics.density

    @Volatile
    private var pendingEvent: String? = null
    private var pendingBindId = -1
    private var pendingBindProvider: ComponentName? = null
    private var lastLayoutJson: String? = null
    private var lastAppliedJson: String? = null
    private val lastOptionSizes = mutableMapOf<Int, Pair<Int, Int>>()

    fun startListening() {
        activity.runOnUiThread {
            host.startListening()
            lastLayoutJson?.let { sync(it) }
        }
    }

    fun stopListening() {
        activity.runOnUiThread {
            host.stopListening()
            popups.values.forEach { it.dismiss() }
            popups.clear()
            views.clear()
            lastAppliedJson = null
            lastOptionSizes.clear()
        }
    }

    fun providers(): JSONArray {
        val result = JSONArray()
        manager.installedProviders.forEach { info ->
            val label = runCatching { info.loadLabel(activity.packageManager) }.getOrNull()
                ?: info.provider.packageName
            result.put(JSONObject()
                .put("id", info.provider.flattenToString())
                .put("label", label)
                .put("description", "${info.minWidth} × ${info.minHeight} dp")
                .put("preview_path", ""))
        }
        return result
    }

    fun label(provider: String): String {
        val component = ComponentName.unflattenFromString(provider) ?: return "Widget"
        return manager.installedProviders.firstOrNull { it.provider == component }
            ?.let { runCatching { it.loadLabel(activity.packageManager) }.getOrNull() ?: it.provider.packageName }
            ?: "Widget"
    }

    fun bind(provider: String): Int {
        val component = ComponentName.unflattenFromString(provider) ?: return -1
        val info = manager.installedProviders.firstOrNull { it.provider == component } ?: return -1
        val id = host.allocateAppWidgetId()
        if (manager.bindAppWidgetIdIfAllowed(id, component, null)) return id
        pendingBindId = id
        pendingBindProvider = component
        val intent = Intent(AppWidgetManager.ACTION_APPWIDGET_BIND).apply {
            putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
            putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, component)
            putExtra(AppWidgetManager.EXTRA_APPWIDGET_OPTIONS, Bundle())
        }
        return try {
            activity.startActivityForResult(intent, AndroidBridge.WIDGET_BIND_REQUEST)
            -2
        } catch (_: Exception) {
            pendingBindId = -1
            pendingBindProvider = null
            host.deleteAppWidgetId(id)
            -1
        }
    }

    fun finishBind(allowed: Boolean) {
        val id = pendingBindId
        val provider = pendingBindProvider
        pendingBindId = -1
        pendingBindProvider = null
        if (allowed && id >= 0 && provider != null && manager.getAppWidgetInfo(id) != null) {
            pendingEvent = JSONObject()
                .put("type", "widget_bound")
                .put("android_id", id)
                .put("provider", provider.flattenToString())
                .toString()
        } else {
            if (id >= 0) host.deleteAppWidgetId(id)
            pendingEvent = JSONObject().put("type", "widget_bind_cancelled").toString()
        }
        AndroidBridge.widgetChanged()
    }

    fun remove(id: Int) {
        activity.runOnUiThread {
            popups.remove(id)?.dismiss()
            views.remove(id)
            lastOptionSizes.remove(id)
            host.deleteAppWidgetId(id)
        }
    }

    fun sync(layoutJson: String) {
        lastLayoutJson = layoutJson
        activity.runOnUiThread {
            if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
            if (!activity.window.decorView.isAttachedToWindow) {
                activity.window.decorView.post { sync(layoutJson) }
                return@runOnUiThread
            }
            // Rect-Callbacks feuern auch unverändert (z. B. während Animationen);
            // identische Layouts nicht erneut auf die Fenster anwenden.
            if (layoutJson == lastAppliedJson) return@runOnUiThread
            lastAppliedJson = layoutJson
            val rects = runCatching { JSONArray(layoutJson) }.getOrNull() ?: return@runOnUiThread
            val visibleIds = mutableSetOf<Int>()
            for (index in 0 until rects.length()) {
                val rect = rects.optJSONObject(index) ?: continue
                if (!rect.optBoolean("visible", false)) continue
                val id = rect.optInt("android_id", -1)
                if (id < 0) continue
                visibleIds.add(id)
                val width = (rect.optDouble("width").toFloat() * density).toInt()
                val height = (rect.optDouble("height").toFloat() * density).toInt()
                val x = (rect.optDouble("x").toFloat() * density).toInt()
                val y = (rect.optDouble("y").toFloat() * density).toInt()
                if (width <= 0 || height <= 0) continue
                val view = views[id] ?: create(id) ?: continue
                view.layoutParams = FrameLayout.LayoutParams(width, height)
                val popup = popups.getValue(id)
                if (!popup.isShowing) {
                    popup.width = width
                    popup.height = height
                    runCatching {
                        popup.showAtLocation(activity.window.decorView, Gravity.TOP or Gravity.LEFT, x, y)
                    }
                } else {
                    runCatching { popup.update(x, y, width, height) }
                }
                updateOptions(id, width, height)
            }
            popups.forEach { (id, popup) ->
                if (id !in visibleIds && popup.isShowing) popup.dismiss()
            }
        }
    }

    fun takeEvent(): String? {
        val event = pendingEvent
        pendingEvent = null
        return event
    }

    private fun create(id: Int): AppWidgetHostView? {
        views[id]?.let { return it }
        val info = manager.getAppWidgetInfo(id)
        if (info == null) {
            pendingEvent = JSONObject()
                .put("type", "widget_unavailable")
                .put("android_id", id)
                .toString()
            AndroidBridge.widgetChanged()
            return null
        }
        return try {
            val view = host.createView(activity, id, info)
            val popup = PopupWindow(view, 1, 1, false).apply {
                setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                isOutsideTouchable = false
                isTouchable = true
                isFocusable = false
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) setTouchModal(false)
            }
            views[id] = view
            popups[id] = popup
            view
        } catch (_: Exception) {
            null
        }
    }

    private fun recreate(id: Int, info: AppWidgetProviderInfo?) {
        if (info == null) {
            popups.remove(id)?.dismiss()
            views.remove(id)
            pendingEvent = JSONObject()
                .put("type", "widget_unavailable")
                .put("android_id", id)
                .toString()
            AndroidBridge.widgetChanged()
            return
        }
        popups.remove(id)?.dismiss()
        views.remove(id)
        create(id)
    }

    private fun updateOptions(id: Int, widthPx: Int, heightPx: Int) {
        // OPTION_APPWIDGET_* erwarten dp, nicht Pixel. Nur bei echter
        // Größenänderung melden, sonst fluten wir die Provider mit Events.
        val widthDp = maxOf(1, (widthPx / density).roundToInt())
        val heightDp = maxOf(1, (heightPx / density).roundToInt())
        if (lastOptionSizes[id] == (widthDp to heightDp)) return
        lastOptionSizes[id] = widthDp to heightDp
        val options = Bundle().apply {
            putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, widthDp)
            putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, heightDp)
            putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, widthDp)
            putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, heightDp)
        }
        runCatching { manager.updateAppWidgetOptions(id, options) }
    }

    companion object {
        private const val HOST_ID = 0x48595057
    }
}