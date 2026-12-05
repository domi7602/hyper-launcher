package com.hyperlauncher.app.controlcenter

import android.content.Context
import android.graphics.Color
import org.json.JSONObject
import java.io.File
import kotlin.math.roundToInt

data class ControlCenterConfig(
    val brightnessColor: Int = DEFAULT_BRIGHTNESS,
    val volumeColor: Int = DEFAULT_VOLUME,
    val tileActiveColor: Int = DEFAULT_TILE,
    val panelTintColor: Int = DEFAULT_PANEL_TINT,
    val accentColor: Int = DEFAULT_ACCENT,
) {
    companion object {
        const val DEFAULT_BRIGHTNESS = 0xFFF59E0B.toInt()
        const val DEFAULT_VOLUME = 0xFF4F8BFF.toInt()
        const val DEFAULT_TILE = 0xFF4F8BFF.toInt()
        const val DEFAULT_PANEL_TINT = 0xFF0E1118.toInt()
        const val DEFAULT_ACCENT = 0xFF4F8BFF.toInt()

        val SWATCHES = intArrayOf(
            0xFF5B7FA6.toInt(), // Schieferblau
            0xFF6399B4.toInt(), // Himmelblau
            0xFF6FA287.toInt(), // Salbeigrün
            0xFFC29A4B.toInt(), // Ocker
            0xFFC46A72.toInt(), // Lehmrot
            0xFFB5544A.toInt(), // Ziegelrot
            0xFF8E7CC3.toInt(), // Gedämpftes Violett
            0xFFE9E7E0.toInt(), // Warmweiß
        )

        val PANEL_TINTS = intArrayOf(
            0xFF141518.toInt(), // Graphit
            0xFF11161F.toInt(), // Tiefblau
            0xFF1A1424.toInt(), // Nachtviolett
            0xFF101F1A.toInt(), // Tiefgrün
            0xFF1C1A17.toInt(), // Warm-Graphit
        )

        private const val OVERLAY_FILE = "control-center-theme.json"
        private const val LAUNCHER_THEME_FILE = "theme.json"

        fun load(context: Context): ControlCenterConfig {
            val filesDir = context.filesDir
            var config = ControlCenterConfig()
            val overlayFile = File(filesDir, OVERLAY_FILE)
            if (overlayFile.isFile) {
                try {
                    val json = JSONObject(overlayFile.readText())
                    config = config.copy(
                        brightnessColor = parseHex(json.optString("brightnessColor"), DEFAULT_BRIGHTNESS),
                        volumeColor = parseHex(json.optString("volumeColor"), DEFAULT_VOLUME),
                        tileActiveColor = parseHex(json.optString("tileActiveColor"), DEFAULT_TILE),
                        panelTintColor = parseHex(json.optString("panelTintColor"), DEFAULT_PANEL_TINT),
                        accentColor = parseHex(json.optString("accentColor"), DEFAULT_ACCENT),
                    )
                } catch (_: Exception) {
                    // Ungültiges JSON fällt sauber auf Standardwerte zurück.
                }
            }
            val themeFile = File(filesDir, LAUNCHER_THEME_FILE)
            if (themeFile.isFile) {
                try {
                    val accent = JSONObject(themeFile.readText()).optString("accent", "")
                    if (accent.isNotBlank()) {
                        config = config.copy(accentColor = parseHex(accent, config.accentColor))
                    }
                } catch (_: Exception) {
                    // Ignorieren, falls theme.json gerade nicht lesbar ist.
                }
            }
            return config
        }

        fun save(context: Context, config: ControlCenterConfig) {
            val filesDir = context.filesDir
            val overlayJson = JSONObject()
                .put("brightnessColor", toHex(config.brightnessColor))
                .put("volumeColor", toHex(config.volumeColor))
                .put("tileActiveColor", toHex(config.tileActiveColor))
                .put("panelTintColor", toHex(config.panelTintColor))
                .put("accentColor", toHex(config.accentColor))
                .toString()
            writeAtomic(File(filesDir, OVERLAY_FILE), overlayJson)

            val launcherJson = JSONObject()
                .put("accent", toHex(config.accentColor))
                .toString()
            writeAtomic(File(filesDir, LAUNCHER_THEME_FILE), launcherJson)
        }

        private fun writeAtomic(target: File, content: String) {
            target.parentFile?.mkdirs()
            val temp = File(target.parentFile, "${target.name}.${android.os.Process.myPid()}.tmp")
            temp.writeText(content)
            if (!temp.renameTo(target)) {
                target.writeText(content)
                temp.delete()
            }
        }

        fun parseHex(raw: String?, fallback: Int): Int {
            val trimmed = raw?.trim().orEmpty()
            if (trimmed.length == 7 && trimmed.startsWith('#')) {
                return try {
                    Color.parseColor(trimmed)
                } catch (_: IllegalArgumentException) {
                    fallback
                }
            }
            return fallback
        }

        fun toHex(color: Int): String =
            String.format("#%02X%02X%02X", Color.red(color), Color.green(color), Color.blue(color))

        fun contrastInk(color: Int): Int {
            val luminance =
                0.299 * Color.red(color) + 0.587 * Color.green(color) + 0.114 * Color.blue(color)
            return if (luminance >= 165.0) 0xFF101520.toInt() else Color.WHITE
        }

        fun darken(color: Int, factor: Float = 0.80f): Int {
            val r = (Color.red(color) * factor).roundToInt().coerceIn(0, 255)
            val g = (Color.green(color) * factor).roundToInt().coerceIn(0, 255)
            val b = (Color.blue(color) * factor).roundToInt().coerceIn(0, 255)
            return Color.argb(Color.alpha(color), r, g, b)
        }

        fun withAlpha(color: Int, alpha: Int): Int =
            Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))
    }
}
