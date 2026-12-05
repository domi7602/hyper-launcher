package com.hyperlauncher.app

import android.app.Activity
import android.app.NativeActivity
import android.content.Intent
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent

open class MainActivity : NativeActivity() {

    companion object {
        init {
            System.loadLibrary("hyperlaunch")
        }
    }

    private var lastBackAt = 0L

    private fun handleBack() {
        val now = SystemClock.uptimeMillis()
        if (now - lastBackAt < 300L) return
        lastBackAt = now
        AndroidBridge.requestBack()
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        handleBack()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            handleBack()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        AndroidBridge.prepareActivity(this)
        super.onCreate(savedInstanceState)
        // NativeActivity startet mit RGB_565; das Wallpaper braucht eine Alpha-Fläche.
        window.setFormat(PixelFormat.TRANSLUCENT)
        AndroidBridge.attach(this)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.action == Intent.ACTION_MAIN && intent.hasCategory(Intent.CATEGORY_HOME)) {
            AndroidBridge.closeControlCenter(this)
            AndroidBridge.requestHome()
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        AndroidBridge.catalogChanged()
    }

    override fun onResume() {
        super.onResume()
        AndroidBridge.onResume()
    }

    override fun onPause() {
        AndroidBridge.onPause()
        super.onPause()
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == AndroidBridge.HIDDEN_AUTH_REQUEST) {
            AndroidBridge.finishHiddenAuth(resultCode == Activity.RESULT_OK)
        } else if (requestCode == AndroidBridge.ICON_PACK_REQUEST && resultCode == Activity.RESULT_OK) {
            AndroidBridge.finishIconPackImport(data?.data)
        } else if (requestCode == AndroidBridge.CUSTOM_ICON_REQUEST && resultCode == Activity.RESULT_OK) {
            AndroidBridge.finishCustomIconImport(data?.data)
        } else if (requestCode == AndroidBridge.WIDGET_BIND_REQUEST) {
            AndroidBridge.finishWidgetBind(resultCode == Activity.RESULT_OK)
        }
    }

    override fun onDestroy() {
        AndroidBridge.detach(this)
        super.onDestroy()
    }
}
