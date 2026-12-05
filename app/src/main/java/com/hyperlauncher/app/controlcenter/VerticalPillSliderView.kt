package com.hyperlauncher.app.controlcenter

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

class VerticalPillSliderView(context: Context) : View(context) {
    enum class IconKind { BRIGHTNESS, VOLUME }

    var iconKind: IconKind = IconKind.BRIGHTNESS
        set(value) {
            field = value
            invalidate()
        }

    var fillColor: Int = ControlCenterConfig.DEFAULT_BRIGHTNESS
        set(value) {
            field = value
            cachedShaderHeight = -1f
            invalidate()
        }

    var minimum: Int = 1
        set(value) {
            field = value
            invalidate()
        }

    var maximum: Int = 255
        set(value) {
            field = value
            invalidate()
        }

    var value: Int = 128
        set(value) {
            val clamped = value.coerceIn(minimum, maximum)
            if (field != clamped) {
                field = clamped
                invalidate()
            }
        }

    var interactive: Boolean = true
        set(value) {
            field = value
            invalidate()
        }

    var disabledText: String = "Erlauben"
        set(value) {
            field = value
            invalidate()
        }

    var onValueChanged: ((Int) -> Unit)? = null
    var onDisabledClick: (() -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x521B2230
        style = Paint.Style.FILL
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x38FFFFFF
        style = Paint.Style.STROKE
        strokeWidth = dp(1f)
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = dp(1.9f)
    }
    private val iconFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = sp(11.5f)
        isFakeBoldText = true
    }

    private val trackRect = RectF()
    private val clipPath = Path()
    private val speakerPath = Path()
    private val handleRect = RectF()
    private var cachedShaderHeight = -1f
    private var cachedFillColor = 0
    private var dragging = false

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        trackRect.set(0f, 0f, w.toFloat(), h.toFloat())
        val radius = dp(24f)
        clipPath.reset()
        clipPath.addRoundRect(trackRect, radius, radius, Path.Direction.CW)
        cachedShaderHeight = -1f
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return

        val radius = dp(24f)
        canvas.drawRoundRect(trackRect, radius, radius, trackPaint)

        val span = (maximum - minimum).coerceAtLeast(1)
        val ratio = ((value - minimum).toFloat() / span.toFloat()).coerceIn(0f, 1f)
        val fillTop = height * (1f - ratio)
        val fillHeight = height - fillTop

        if (fillHeight > 0.5f) {
            if (cachedShaderHeight != height.toFloat() || cachedFillColor != fillColor) {
                fillPaint.shader = null
                fillPaint.color = fillColor
                cachedShaderHeight = height.toFloat()
                cachedFillColor = fillColor
            }
            fillPaint.alpha = if (interactive) 255 else 115

            canvas.save()
            canvas.clipPath(clipPath)
            canvas.drawRect(0f, fillTop, width.toFloat(), height.toFloat(), fillPaint)

            if (interactive && fillHeight >= dp(20f)) {
                val ink = ControlCenterConfig.contrastInk(fillColor)
                handlePaint.color = ControlCenterConfig.withAlpha(ink, 110)
                val barWidth = minOf(dp(24f), width * 0.40f)
                val barLeft = (width - barWidth) / 2f
                val barTop = fillTop + dp(8f)
                handleRect.set(barLeft, barTop, barLeft + barWidth, barTop + dp(3.5f))
                canvas.drawRoundRect(handleRect, dp(2f), dp(2f), handlePaint)
            }
            canvas.restore()
        }

        val inset = dp(0.5f)
        canvas.drawRoundRect(
            inset,
            inset,
            width - inset,
            height - inset,
            radius,
            radius,
            borderPaint,
        )

        val inkOnFill = ControlCenterConfig.contrastInk(fillColor)
        val iconColor = if (interactive && ratio >= 0.22f) inkOnFill else Color.WHITE
        val labelColor = if (interactive && ratio >= 0.12f) {
            ControlCenterConfig.withAlpha(inkOnFill, 230)
        } else {
            0xB8FFFFFF.toInt()
        }

        val cx = width / 2f
        val iconCy = height - dp(38f)
        drawIcon(canvas, cx, iconCy, iconColor)

        textPaint.color = labelColor
        val label = if (interactive) "${(ratio * 100f).roundToInt()} %" else disabledText
        canvas.drawText(label, cx, height - dp(14f), textPaint)
    }

    private fun drawIcon(canvas: Canvas, cx: Float, cy: Float, color: Int) {
        iconPaint.color = color
        iconFillPaint.color = color
        when (iconKind) {
            IconKind.BRIGHTNESS -> {
                val sunR = dp(4.2f)
                canvas.drawCircle(cx, cy, sunR, iconPaint)
                val inner = dp(6.8f)
                val outer = dp(9.2f)
                for (i in 0 until 8) {
                    val angle = i * Math.PI / 4.0
                    val cosA = cos(angle).toFloat()
                    val sinA = sin(angle).toFloat()
                    canvas.drawLine(
                        cx + inner * cosA,
                        cy + inner * sinA,
                        cx + outer * cosA,
                        cy + outer * sinA,
                        iconPaint,
                    )
                }
            }
            IconKind.VOLUME -> {
                speakerPath.reset()
                speakerPath.moveTo(cx - dp(8.5f), cy - dp(2.8f))
                speakerPath.lineTo(cx - dp(4.8f), cy - dp(2.8f))
                speakerPath.lineTo(cx - dp(0.5f), cy - dp(6.5f))
                speakerPath.lineTo(cx - dp(0.5f), cy + dp(6.5f))
                speakerPath.lineTo(cx - dp(4.8f), cy + dp(2.8f))
                speakerPath.lineTo(cx - dp(8.5f), cy + dp(2.8f))
                speakerPath.close()
                canvas.drawPath(speakerPath, iconFillPaint)

                val r1 = dp(4.5f)
                canvas.drawArc(
                    cx - dp(1.5f) - r1,
                    cy - r1,
                    cx - dp(1.5f) + r1,
                    cy + r1,
                    -45f,
                    90f,
                    false,
                    iconPaint,
                )
                val r2 = dp(8.0f)
                canvas.drawArc(
                    cx - dp(1.5f) - r2,
                    cy - r2,
                    cx - dp(1.5f) + r2,
                    cy + r2,
                    -48f,
                    96f,
                    false,
                    iconPaint,
                )
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!interactive) {
            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                animate().scaleX(0.96f).scaleY(0.96f).setDuration(90).start()
            } else if (event.actionMasked == MotionEvent.ACTION_UP ||
                event.actionMasked == MotionEvent.ACTION_CANCEL
            ) {
                animate().scaleX(1f).scaleY(1f).setDuration(120).start()
                if (event.actionMasked == MotionEvent.ACTION_UP) {
                    onDisabledClick?.invoke()
                }
            }
            return true
        }

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                dragging = true
                animate().scaleX(0.97f).scaleY(0.97f).setDuration(90).start()
                updateFromY(event.y)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (dragging) {
                    parent?.requestDisallowInterceptTouchEvent(true)
                    updateFromY(event.y)
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragging = false
                parent?.requestDisallowInterceptTouchEvent(false)
                animate().scaleX(1f).scaleY(1f).setDuration(120).start()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun updateFromY(y: Float) {
        if (height <= 0) return
        val ratio = (1f - (y / height.toFloat())).coerceIn(0f, 1f)
        val next = (minimum + ratio * (maximum - minimum)).roundToInt().coerceIn(minimum, maximum)
        if (next != value) {
            value = next
            onValueChanged?.invoke(next)
        }
    }

    private fun dp(v: Float): Float = v * density
    private fun sp(v: Float): Float = v * resources.displayMetrics.scaledDensity
}
