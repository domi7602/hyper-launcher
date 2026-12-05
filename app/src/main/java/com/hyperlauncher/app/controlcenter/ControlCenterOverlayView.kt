package com.hyperlauncher.app.controlcenter

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.roundToInt

private enum class TileGlyph { WIFI, BLUETOOTH, TORCH, ROTATE, DND, SETTINGS, BELL, PALETTE, CLOSE, RECENTS, SCREENSHOT, LOCK }

private class VectorGlyphView(context: Context, private val glyph: TileGlyph) : View(context) {
    var tint: Int = Color.WHITE
        set(value) {
            field = value
            invalidate()
        }

    private val density = resources.displayMetrics.density
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = dp(1.85f)
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val path = Path()
    private val arcRect = RectF()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        strokePaint.color = tint
        fillPaint.color = tint
        when (glyph) {
            TileGlyph.WIFI -> {
                for (r in floatArrayOf(dp(9.5f), dp(6.2f), dp(3.0f))) {
                    arcRect.set(cx - r, cy + dp(4f) - r, cx + r, cy + dp(4f) + r)
                    canvas.drawArc(arcRect, -135f, 90f, false, strokePaint)
                }
                canvas.drawCircle(cx, cy + dp(5.8f), dp(1.3f), fillPaint)
            }
            TileGlyph.BLUETOOTH -> {
                path.reset()
                path.moveTo(cx - dp(4f), cy - dp(3.5f))
                path.lineTo(cx + dp(4.5f), cy + dp(3.5f))
                path.lineTo(cx, cy + dp(7.5f))
                path.lineTo(cx, cy - dp(7.5f))
                path.lineTo(cx + dp(4.5f), cy - dp(3.5f))
                path.lineTo(cx - dp(4f), cy + dp(3.5f))
                canvas.drawPath(path, strokePaint)
            }
            TileGlyph.TORCH -> {
                path.reset()
                path.moveTo(cx - dp(4f), cy - dp(7f))
                path.lineTo(cx + dp(4f), cy - dp(7f))
                path.lineTo(cx + dp(2.2f), cy - dp(1.5f))
                path.lineTo(cx + dp(2.2f), cy + dp(7f))
                path.lineTo(cx - dp(2.2f), cy + dp(7f))
                path.lineTo(cx - dp(2.2f), cy - dp(1.5f))
                path.close()
                canvas.drawPath(path, strokePaint)
                canvas.drawLine(cx - dp(2f), cy + dp(1.5f), cx + dp(2f), cy + dp(1.5f), strokePaint)
            }
            TileGlyph.ROTATE -> {
                val r = dp(6.8f)
                arcRect.set(cx - r, cy - r, cx + r, cy + r)
                canvas.drawArc(arcRect, -40f, 275f, false, strokePaint)
                path.reset()
                path.moveTo(cx + dp(4.5f), cy - dp(6.8f))
                path.lineTo(cx + dp(7.5f), cy - dp(2.8f))
                path.lineTo(cx + dp(2.8f), cy - dp(2.6f))
                canvas.drawPath(path, strokePaint)
            }
            TileGlyph.DND -> {
                val r = dp(7.2f)
                canvas.drawCircle(cx, cy, r, strokePaint)
                canvas.drawLine(cx - dp(3.5f), cy, cx + dp(3.5f), cy, strokePaint)
            }
            TileGlyph.SETTINGS -> {
                canvas.drawCircle(cx, cy, dp(3.2f), strokePaint)
                canvas.drawCircle(cx, cy, dp(7.2f), strokePaint)
            }
            TileGlyph.BELL -> {
                arcRect.set(cx - dp(4.6f), cy - dp(5.4f), cx + dp(4.6f), cy + dp(3.8f))
                canvas.drawArc(arcRect, 180f, 180f, false, strokePaint)
                path.reset()
                path.moveTo(cx - dp(4.6f), cy - dp(0.8f))
                path.lineTo(cx - dp(5.8f), cy + dp(3.4f))
                path.lineTo(cx + dp(5.8f), cy + dp(3.4f))
                path.lineTo(cx + dp(4.6f), cy - dp(0.8f))
                canvas.drawPath(path, strokePaint)
                canvas.drawLine(cx, cy - dp(6.8f), cx, cy - dp(5.4f), strokePaint)
                arcRect.set(cx - dp(1.9f), cy + dp(2.3f), cx + dp(1.9f), cy + dp(6.1f))
                canvas.drawArc(arcRect, 15f, 150f, false, strokePaint)
            }
            TileGlyph.PALETTE -> {
                canvas.drawCircle(cx, cy, dp(7.4f), strokePaint)
                canvas.drawCircle(cx - dp(2.8f), cy - dp(2.2f), dp(1.2f), fillPaint)
                canvas.drawCircle(cx + dp(2.4f), cy - dp(2.6f), dp(1.2f), fillPaint)
                canvas.drawCircle(cx + dp(3.0f), cy + dp(2.0f), dp(1.2f), fillPaint)
                canvas.drawCircle(cx - dp(2.0f), cy + dp(2.8f), dp(1.2f), fillPaint)
            }
            TileGlyph.RECENTS -> {
                canvas.drawRoundRect(
                    RectF(cx - dp(3f), cy - dp(8f), cx + dp(8f), cy + dp(6f)),
                    dp(2.5f), dp(2.5f), strokePaint,
                )
                canvas.drawRoundRect(
                    RectF(cx - dp(8f), cy - dp(3f), cx + dp(3f), cy + dp(8f)),
                    dp(2.5f), dp(2.5f), strokePaint,
                )
            }
            TileGlyph.SCREENSHOT -> {
                canvas.drawRoundRect(
                    RectF(cx - dp(8f), cy - dp(5.5f), cx + dp(8f), cy + dp(6.5f)),
                    dp(2f), dp(2f), strokePaint,
                )
                canvas.drawCircle(cx, cy + dp(0.5f), dp(3.2f), strokePaint)
                canvas.drawRoundRect(
                    RectF(cx - dp(3f), cy - dp(8f), cx + dp(3f), cy - dp(5.5f)),
                    dp(1.5f), dp(1.5f), strokePaint,
                )
            }
            TileGlyph.LOCK -> {
                arcRect.set(cx - dp(5f), cy - dp(8f), cx + dp(5f), cy + dp(2f))
                canvas.drawArc(arcRect, 180f, 180f, false, strokePaint)
                canvas.drawRoundRect(
                    RectF(cx - dp(6.5f), cy - dp(1f), cx + dp(6.5f), cy + dp(8f)),
                    dp(2f), dp(2f), strokePaint,
                )
                canvas.drawCircle(cx, cy + dp(3.5f), dp(1.4f), fillPaint)
            }
            TileGlyph.CLOSE -> {
                val d = dp(5.2f)
                canvas.drawLine(cx - d, cy - d, cx + d, cy + d, strokePaint)
                canvas.drawLine(cx + d, cy - d, cx - d, cy + d, strokePaint)
            }
        }
    }

    private fun dp(v: Float): Float = v * density
}

@SuppressLint("ViewConstructor")
class ControlCenterOverlayView(
    context: Context,
    private val controller: SystemControlController,
    private var config: ControlCenterConfig,
    private val statusBarHeightPx: Int,
    private val onOpenNotifications: () -> Unit,
    private val onDismiss: () -> Unit,
    private val onGlobalAction: (Int) -> Boolean,
) : FrameLayout(context) {

    private val density = resources.displayMetrics.density
    private val refreshHandler = Handler(Looper.getMainLooper())
    private var snapshot = controller.snapshot()
    private var colorEditorOpen = false

    private val scroll: ScrollView
    private val contentContainer: LinearLayout
    private val timeView: TextView
    private val dateView: TextView
    private val batteryView: TextView
    private val paletteButton: FrameLayout
    private val paletteGlyph: VectorGlyphView

    private val wifiCard: LinearLayout
    private val wifiIconBg: FrameLayout
    private val wifiGlyph: VectorGlyphView
    private val wifiTitle: TextView
    private val wifiSub: TextView

    private val btCard: LinearLayout
    private val btIconBg: FrameLayout
    private val btGlyph: VectorGlyphView
    private val btTitle: TextView
    private val btSub: TextView

    private val torchTile: LinearLayout
    private val torchGlyph: VectorGlyphView
    private val torchLabel: TextView

    private val rotateTile: LinearLayout
    private val rotateGlyph: VectorGlyphView
    private val rotateLabel: TextView

    private val dndTile: LinearLayout
    private val dndGlyph: VectorGlyphView
    private val dndLabel: TextView

    private val settingsTile: LinearLayout
    private val settingsGlyph: VectorGlyphView
    private val settingsLabel: TextView

    private val recentsTile: LinearLayout
    private val recentsGlyph: VectorGlyphView
    private val recentsLabel: TextView

    private val screenshotTile: LinearLayout
    private val screenshotGlyph: VectorGlyphView
    private val screenshotLabel: TextView

    private val lockTile: LinearLayout
    private val lockGlyph: VectorGlyphView
    private val lockLabel: TextView

    private val brightnessSlider: VerticalPillSliderView
    private val volumeSlider: VerticalPillSliderView

    private val colorEditorCard: LinearLayout
    private val swatchSelectors = mutableListOf<() -> Unit>()

    private var backdropStartY = 0f
    private var backdropStartX = 0f
    private var swipeStartX = 0f
    private var swipeStartY = 0f
    private var swipeTracking = false

    private val refreshTick = object : Runnable {
        override fun run() {
            if (isAttachedToWindow) {
                refreshSnapshot()
                refreshHandler.postDelayed(this, 500L)
            }
        }
    }

    init {
        isFocusable = true
        isFocusableInTouchMode = true

        scroll = ScrollView(context).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            overScrollMode = OVER_SCROLL_NEVER
        }

        val wrapper = FrameLayout(context).apply {
            setOnTouchListener { _, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        backdropStartX = event.rawX
                        backdropStartY = event.rawY
                        true
                    }
                    MotionEvent.ACTION_UP -> {
                        val dy = backdropStartY - event.rawY
                        val dx = abs(event.rawX - backdropStartX)
                        if ((dy >= dp(36) && dy > dx) || (abs(dy) < dp(12) && dx < dp(12))) {
                            onDismiss()
                        }
                        true
                    }
                    else -> true
                }
            }
        }
        contentContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), statusBarHeightPx + dp(14), dp(16), dp(28))
        }

        // Kopfzeile: Uhrzeit + Datum links, Akku-Pill + Palette + Schließen rechts
        val headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val clockCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        timeView = TextView(context).apply {
            textSize = 28f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(Color.WHITE)
        }
        dateView = TextView(context).apply {
            textSize = 13f
            setTextColor(0xB8FFFFFF.toInt())
        }
        clockCol.addView(timeView)
        clockCol.addView(dateView)
        headerRow.addView(clockCol, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))

        batteryView = TextView(context).apply {
            textSize = 12f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(Color.WHITE)
            setPadding(dp(11), dp(6), dp(11), dp(6))
            background = pillDrawable(0x401B2230, 0x33FFFFFF, dp(16).toFloat())
        }
        headerRow.addView(
            batteryView,
            LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(8)
            },
        )

        val bellGlyph = VectorGlyphView(context, TileGlyph.BELL).apply { tint = Color.WHITE }
        val bellButton = circleIconButton(bellGlyph) { onOpenNotifications() }.apply {
            contentDescription = "Benachrichtigungen"
        }
        headerRow.addView(
            bellButton,
            LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(8) },
        )

        paletteGlyph = VectorGlyphView(context, TileGlyph.PALETTE)
        paletteButton = circleIconButton(paletteGlyph) {
            colorEditorOpen = !colorEditorOpen
            colorEditorCard.visibility = if (colorEditorOpen) VISIBLE else GONE
            applyColors()
        }
        headerRow.addView(
            paletteButton,
            LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(8) },
        )

        val closeGlyph = VectorGlyphView(context, TileGlyph.CLOSE).apply { tint = Color.WHITE }
        val closeButton = circleIconButton(closeGlyph) { onDismiss() }
        headerRow.addView(closeButton, LinearLayout.LayoutParams(dp(40), dp(40)))
        contentContainer.addView(
            headerRow,
            LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(16)
            },
        )

        // Reihe 1: Internet & Bluetooth als breite Bento-Kacheln
        val topRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        wifiGlyph = VectorGlyphView(context, TileGlyph.WIFI)
        wifiIconBg = FrameLayout(context).apply {
            addView(wifiGlyph, LayoutParams(dp(22), dp(22), Gravity.CENTER))
        }
        wifiTitle = TextView(context).apply {
            text = "Internet"
            textSize = 14.5f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        wifiSub = TextView(context).apply {
            textSize = 11.5f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        wifiCard = wideTile(wifiIconBg, wifiTitle, wifiSub) {
            controller.openInternetPanel()
            onDismiss()
        }
        topRow.addView(
            wifiCard,
            LinearLayout.LayoutParams(0, dp(74), 1f).apply { marginEnd = dp(10) },
        )

        btGlyph = VectorGlyphView(context, TileGlyph.BLUETOOTH)
        btIconBg = FrameLayout(context).apply {
            addView(btGlyph, LayoutParams(dp(22), dp(22), Gravity.CENTER))
        }
        btTitle = TextView(context).apply {
            text = "Bluetooth"
            textSize = 14.5f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        btSub = TextView(context).apply {
            textSize = 11.5f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        btCard = wideTile(btIconBg, btTitle, btSub) {
            controller.openBluetoothSettings()
            onDismiss()
        }
        topRow.addView(btCard, LinearLayout.LayoutParams(0, dp(74), 1f))
        contentContainer.addView(
            topRow,
            LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(12)
            },
        )

        // Reihe 2: Links 2x2 Schnellkacheln, rechts 2 vertikale Pill-Regler (Helligkeit + Lautstärke)
        val middleRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        val gridCol = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

        val gridRow1 = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        torchGlyph = VectorGlyphView(context, TileGlyph.TORCH)
        torchLabel = smallTileLabel("Lampe")
        torchTile = smallTile(torchGlyph, torchLabel) {
            if (controller.toggleFlashlight()) refreshSnapshot()
        }
        gridRow1.addView(
            torchTile,
            LinearLayout.LayoutParams(0, dp(90), 1f).apply { marginEnd = dp(10) },
        )

        rotateGlyph = VectorGlyphView(context, TileGlyph.ROTATE)
        rotateLabel = smallTileLabel("Drehen")
        rotateTile = smallTile(rotateGlyph, rotateLabel) {
            if (!controller.toggleAutoRotate()) {
                controller.openWriteSettingsPermission()
                onDismiss()
            } else {
                refreshSnapshot()
            }
        }
        gridRow1.addView(rotateTile, LinearLayout.LayoutParams(0, dp(90), 1f))
        gridCol.addView(
            gridRow1,
            LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(90)).apply {
                bottomMargin = dp(10)
            },
        )

        val gridRow2 = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        dndGlyph = VectorGlyphView(context, TileGlyph.DND)
        dndLabel = smallTileLabel("Bitte Ruhe")
        dndTile = smallTile(dndGlyph, dndLabel) {
            if (!controller.toggleDnd()) {
                controller.openDndPermission()
                onDismiss()
            } else {
                refreshSnapshot()
            }
        }
        gridRow2.addView(
            dndTile,
            LinearLayout.LayoutParams(0, dp(90), 1f).apply { marginEnd = dp(10) },
        )

        settingsGlyph = VectorGlyphView(context, TileGlyph.SETTINGS)
        settingsLabel = smallTileLabel("System")
        settingsTile = smallTile(settingsGlyph, settingsLabel) {
            controller.openSystemSettings()
            onDismiss()
        }
        gridRow2.addView(settingsTile, LinearLayout.LayoutParams(0, dp(90), 1f))
        gridCol.addView(gridRow2, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(90)))

        middleRow.addView(
            gridCol,
            LinearLayout.LayoutParams(0, dp(190), 1.15f).apply { marginEnd = dp(10) },
        )

        val slidersRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        brightnessSlider = VerticalPillSliderView(context).apply {
            iconKind = VerticalPillSliderView.IconKind.BRIGHTNESS
            minimum = 1
            maximum = 255
            onValueChanged = { level -> controller.setBrightness(level) }
            onDisabledClick = {
                controller.openWriteSettingsPermission()
                onDismiss()
            }
        }
        slidersRow.addView(
            brightnessSlider,
            LinearLayout.LayoutParams(0, dp(190), 1f).apply { marginEnd = dp(10) },
        )

        volumeSlider = VerticalPillSliderView(context).apply {
            iconKind = VerticalPillSliderView.IconKind.VOLUME
            onValueChanged = { level -> controller.setMediaVolume(level) }
        }
        slidersRow.addView(volumeSlider, LinearLayout.LayoutParams(0, dp(190), 1f))
        middleRow.addView(slidersRow, LinearLayout.LayoutParams(0, dp(190), 1f))

        contentContainer.addView(
            middleRow,
            LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(14)
            },
        )

        // Reihe 3: System-Aktionen über den Accessibility-Service
        val actionRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        recentsGlyph = VectorGlyphView(context, TileGlyph.RECENTS)
        recentsLabel = smallTileLabel("Letzte Apps")
        recentsTile = smallTile(recentsGlyph, recentsLabel) {
            if (onGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS)) onDismiss()
        }
        actionRow.addView(
            recentsTile,
            LinearLayout.LayoutParams(0, dp(78), 1f).apply { marginEnd = dp(10) },
        )

        screenshotGlyph = VectorGlyphView(context, TileGlyph.SCREENSHOT)
        screenshotLabel = smallTileLabel("Screenshot")
        screenshotTile = smallTile(screenshotGlyph, screenshotLabel) {
            if (onGlobalAction(AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT)) onDismiss()
        }.apply {
            alpha = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) 1f else 0.45f
        }
        actionRow.addView(
            screenshotTile,
            LinearLayout.LayoutParams(0, dp(78), 1f).apply { marginEnd = dp(10) },
        )

        lockGlyph = VectorGlyphView(context, TileGlyph.LOCK)
        lockLabel = smallTileLabel("Sperren")
        lockTile = smallTile(lockGlyph, lockLabel) {
            if (onGlobalAction(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN)) onDismiss()
        }.apply {
            alpha = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) 1f else 0.45f
        }
        actionRow.addView(lockTile, LinearLayout.LayoutParams(0, dp(78), 1f))
        contentContainer.addView(
            actionRow,
            LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(14)
            },
        )

        // Aufklappbarer Live-Farb-Editor
        colorEditorCard = buildColorEditorCard()
        colorEditorCard.visibility = GONE
        contentContainer.addView(
            colorEditorCard,
            LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT),
        )

        val maxContentWidth = minOf(resources.displayMetrics.widthPixels, dp(424))
        wrapper.addView(
            contentContainer,
            LayoutParams(maxContentWidth, LayoutParams.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL),
        )
        scroll.addView(wrapper, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        refreshSnapshot()
        applyColors()
    }

    private fun buildColorEditorCard(): LinearLayout {
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            setPadding(dp(14), dp(14), dp(14), dp(14))
            background = pillDrawable(0x66121722, 0x33FFFFFF, dp(24).toFloat())
        }

        val title = TextView(context).apply {
            text = "Farben live anpassen"
            textSize = 15f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(Color.WHITE)
        }
        card.addView(
            title,
            LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10)
            },
        )

        card.addView(
            swatchRow("Helligkeitsregler", ControlCenterConfig.SWATCHES, { config.brightnessColor }) { c ->
                updateConfig(config.copy(brightnessColor = c))
            },
        )
        card.addView(
            swatchRow("Lautstärkeregler", ControlCenterConfig.SWATCHES, { config.volumeColor }) { c ->
                updateConfig(config.copy(volumeColor = c))
            },
        )
        card.addView(
            swatchRow("Aktive Kacheln", ControlCenterConfig.SWATCHES, { config.tileActiveColor }) { c ->
                updateConfig(config.copy(tileActiveColor = c))
            },
        )
        card.addView(
            swatchRow("Launcher-Akzent", ControlCenterConfig.SWATCHES, { config.accentColor }) { c ->
                updateConfig(config.copy(accentColor = c))
            },
        )
        card.addView(
            swatchRow("Hintergrund-Glas", ControlCenterConfig.PANEL_TINTS, { config.panelTintColor }) { c ->
                updateConfig(config.copy(panelTintColor = c))
            },
        )

        val resetBtn = TextView(context).apply {
            text = "Standardfarben"
            textSize = 13f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = pillDrawable(0x45263042, 0x30FFFFFF, dp(14).toFloat())
            setOnClickListener { updateConfig(ControlCenterConfig()) }
        }
        card.addView(
            resetBtn,
            LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(6)
            },
        )
        return card
    }

    private fun swatchRow(
        label: String,
        palette: IntArray,
        selectedProvider: () -> Int,
        onPick: (Int) -> Unit,
    ): LinearLayout {
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        val labelView = TextView(context).apply {
            text = label
            textSize = 12f
            setTextColor(0xB8FFFFFF.toInt())
        }
        container.addView(
            labelView,
            LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(6)
            },
        )

        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        for (color in palette) {
            val dot = View(context)
            val ring = FrameLayout(context).apply {
                addView(dot, LayoutParams(dp(24), dp(24), Gravity.CENTER))
                setOnClickListener { onPick(color) }
            }
            swatchSelectors.add {
                val active = selectedProvider() == color
                ring.background = if (active) {
                    GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(ControlCenterConfig.withAlpha(color, 55))
                        setStroke(dp(2), Color.WHITE)
                    }
                } else null
                dot.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(color)
                    setStroke(dp(1), if (color == 0xFFF4F7FC.toInt()) 0x99FFFFFF.toInt() else 0x44FFFFFF)
                }
            }
            row.addView(ring, LinearLayout.LayoutParams(0, dp(34), 1f))
        }
        container.addView(
            row,
            LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(36)).apply {
                bottomMargin = dp(8)
            },
        )
        return container
    }

    private fun updateConfig(next: ControlCenterConfig) {
        config = next
        ControlCenterConfig.save(context, next)
        applyColors()
    }

    private fun applyColors() {
        setBackgroundColor(ControlCenterConfig.withAlpha(config.panelTintColor, 0xA8))

        val activeBg = config.tileActiveColor
        val activeInk = ControlCenterConfig.contrastInk(activeBg)
        val inactiveBg = 0x4D1B2230
        val inactiveBorder = 0x2EFFFFFF
        val radius22 = dp(22).toFloat()

        // Palette-Button
        paletteButton.background = if (colorEditorOpen) {
            pillDrawable(activeBg, 0x55FFFFFF, dp(20).toFloat())
        } else {
            pillDrawable(0x451B2230, 0x33FFFFFF, dp(20).toFloat())
        }
        paletteGlyph.tint = if (colorEditorOpen) activeInk else Color.WHITE

        // WLAN / Internet
        val wifiActive = snapshot.wifiConnected || snapshot.wifiEnabled
        wifiCard.background = pillDrawable(
            if (wifiActive) ControlCenterConfig.withAlpha(activeBg, 0x3D) else inactiveBg,
            if (wifiActive) ControlCenterConfig.withAlpha(activeBg, 0x88) else inactiveBorder,
            radius22,
        )
        wifiIconBg.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(if (wifiActive) activeBg else 0x33FFFFFF)
        }
        wifiGlyph.tint = if (wifiActive) activeInk else Color.WHITE
        wifiTitle.setTextColor(Color.WHITE)
        wifiSub.setTextColor(0xB8FFFFFF.toInt())

        // Bluetooth
        val btActive = snapshot.bluetoothOn
        btCard.background = pillDrawable(
            if (btActive) ControlCenterConfig.withAlpha(activeBg, 0x3D) else inactiveBg,
            if (btActive) ControlCenterConfig.withAlpha(activeBg, 0x88) else inactiveBorder,
            radius22,
        )
        btIconBg.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(if (btActive) activeBg else 0x33FFFFFF)
        }
        btGlyph.tint = if (btActive) activeInk else Color.WHITE
        btTitle.setTextColor(Color.WHITE)
        btSub.setTextColor(0xB8FFFFFF.toInt())

        // 2x2 Schnellkacheln
        styleSmallTile(torchTile, torchGlyph, torchLabel, snapshot.flashlightOn, activeBg, activeInk)
        styleSmallTile(rotateTile, rotateGlyph, rotateLabel, snapshot.autoRotateOn, activeBg, activeInk)
        styleSmallTile(dndTile, dndGlyph, dndLabel, snapshot.dndOn, activeBg, activeInk)
        styleSmallTile(settingsTile, settingsGlyph, settingsLabel, false, activeBg, activeInk)
        styleSmallTile(recentsTile, recentsGlyph, recentsLabel, false, activeBg, activeInk)
        styleSmallTile(screenshotTile, screenshotGlyph, screenshotLabel, false, activeBg, activeInk)
        styleSmallTile(lockTile, lockGlyph, lockLabel, false, activeBg, activeInk)

        // Regler
        brightnessSlider.fillColor = config.brightnessColor
        volumeSlider.fillColor = config.volumeColor

        swatchSelectors.forEach { it() }
    }

    private fun styleSmallTile(
        tile: LinearLayout,
        glyph: VectorGlyphView,
        label: TextView,
        active: Boolean,
        activeBg: Int,
        activeInk: Int,
    ) {
        tile.background = pillDrawable(
            if (active) activeBg else 0x4D1B2230,
            if (active) ControlCenterConfig.withAlpha(activeBg, 0xCC) else 0x2EFFFFFF,
            dp(22).toFloat(),
        )
        val ink = if (active) activeInk else Color.WHITE
        glyph.tint = ink
        label.setTextColor(if (active) ink else 0xD8FFFFFF.toInt())
    }

    fun refreshSnapshot() {
        snapshot = controller.snapshot()
        timeView.text = snapshot.timeText
        dateView.text = snapshot.dateText
        batteryView.text = when {
            snapshot.batteryPercent in 0..100 && snapshot.charging ->
                "${snapshot.batteryPercent} % · Lädt"
            snapshot.batteryPercent in 0..100 -> "${snapshot.batteryPercent} %"
            else -> "Akku"
        }
        wifiSub.text = snapshot.wifiLabel
        btSub.text = if (snapshot.bluetoothOn) "An" else "Aus"
        torchTile.alpha = if (snapshot.flashlightAvailable) 1f else 0.45f

        brightnessSlider.interactive = snapshot.brightnessWritable
        brightnessSlider.value = snapshot.brightness

        volumeSlider.interactive = snapshot.volumeAdjustable
        volumeSlider.minimum = snapshot.volumeMin
        volumeSlider.maximum = snapshot.volumeMax
        volumeSlider.value = snapshot.volume

        applyColors()
    }

    fun animateIn() {
        alpha = 0f
        contentContainer.translationY = -dp(28).toFloat()
        animate().alpha(1f).setDuration(190).setInterpolator(DecelerateInterpolator()).start()
        contentContainer.animate()
            .translationY(0f)
            .setDuration(230)
            .setInterpolator(DecelerateInterpolator())
            .start()
    }

    fun animateOut(onEnd: () -> Unit) {
        animate().alpha(0f).setDuration(150).withEndAction(onEnd).start()
        contentContainer.animate().translationY(-dp(20).toFloat()).setDuration(150).start()
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                swipeStartX = ev.rawX
                swipeStartY = ev.rawY
                swipeTracking = true
            }
            MotionEvent.ACTION_MOVE -> {
                if (swipeTracking) {
                    val dy = swipeStartY - ev.rawY
                    val dx = abs(ev.rawX - swipeStartX)
                    if (dy >= dp(40) && dy > dx * 1.3f && !scroll.canScrollVertically(1)) {
                        swipeTracking = false
                        onDismiss()
                        return true
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                swipeTracking = false
            }
        }
        return super.onInterceptTouchEvent(ev)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean = true

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
            onDismiss()
            return true
        }
        if ((event.keyCode == KeyEvent.KEYCODE_VOLUME_UP || event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) &&
            !controller.isCallOrRingtoneActive()
        ) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                val delta = if (event.keyCode == KeyEvent.KEYCODE_VOLUME_UP) 1 else -1
                controller.stepMediaVolume(delta)
                refreshSnapshot()
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        controller.startListening { refreshSnapshot() }
        refreshHandler.postDelayed(refreshTick, 500L)
    }

    override fun onDetachedFromWindow() {
        refreshHandler.removeCallbacks(refreshTick)
        controller.stopListening()
        super.onDetachedFromWindow()
    }

    private fun circleIconButton(glyph: View, onClick: () -> Unit): FrameLayout {
        return FrameLayout(context).apply {
            background = pillDrawable(0x451B2230, 0x33FFFFFF, dp(20).toFloat())
            addView(glyph, LayoutParams(dp(20), dp(20), Gravity.CENTER))
            setOnClickListener { onClick() }
        }
    }

    private fun wideTile(
        iconBg: FrameLayout,
        title: TextView,
        subtitle: TextView,
        onClick: () -> Unit,
    ): LinearLayout {
        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            addView(
                iconBg,
                LinearLayout.LayoutParams(dp(42), dp(42)).apply { marginEnd = dp(10) },
            )
            val textCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(title)
                addView(subtitle)
            }
            addView(textCol, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            setOnClickListener { onClick() }
        }
    }

    private fun smallTileLabel(text: String): TextView = TextView(context).apply {
        this.text = text
        textSize = 11.5f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        gravity = Gravity.CENTER
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }

    private fun smallTile(
        glyph: VectorGlyphView,
        label: TextView,
        onClick: () -> Unit,
    ): LinearLayout {
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(10), dp(8), dp(10))
            addView(
                glyph,
                LinearLayout.LayoutParams(dp(24), dp(24)).apply { bottomMargin = dp(8) },
            )
            addView(label, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            setOnClickListener { onClick() }
        }
    }

    private fun pillDrawable(fill: Int, stroke: Int, radius: Float): GradientDrawable =
        GradientDrawable().apply {
            setColor(fill)
            setStroke(dp(1), stroke)
            cornerRadius = radius
        }

    private fun dp(v: Int): Int = (v * density).roundToInt()
}
