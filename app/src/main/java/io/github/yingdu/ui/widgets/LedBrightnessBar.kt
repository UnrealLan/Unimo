package io.github.yingdu.ui.widgets

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.TextView
import io.github.yingdu.ui.state.BrightnessUi
import io.github.yingdu.ui.state.UiStateMapper
import io.github.yingdu.ui.theme.IndustrialTheme
import io.github.yingdu.ui.theme.IndustrialTheme.Colors
import io.github.yingdu.ui.theme.IndustrialTheme.Dimens
import io.github.yingdu.ui.theme.IndustrialTheme.SystemIcon
import io.github.yingdu.ui.theme.IndustrialTheme.Type
import io.github.yingdu.ui.theme.IndustrialTheme.dp
import io.github.yingdu.ui.theme.IndustrialTheme.dpF
import kotlin.math.roundToInt

/**
 * 纯 Kotlin 亮度点拖与节流状态机（便于 JVM 单元测试）：
 * - 拖动期间以 60fps 实时更新本地预览值；
 * - 连续拖动期间按 [throttleMs] 节流下发，松手时保证最终档位准确下发且不重复发包；
 * - 单次轻点仅在松手时下发一次命令。
 */
internal class BrightnessDragController(
    private val throttleMs: Long = DEFAULT_THROTTLE_MS,
) {
    var draggingLevel: Int? = null
        private set

    private var lastDispatchedLevel: Int? = null
    private var nextThrottleAtMs: Long = 0L

    val isDragging: Boolean get() = draggingLevel != null

    /** 手指按下：进入拖动并安排首帧节流窗口。返回应延迟触发节流检查的毫秒数。 */
    fun onDown(level: Int, nowMs: Long): Long {
        val clamped = level.coerceIn(0, MAX_LEVEL)
        draggingLevel = clamped
        lastDispatchedLevel = null
        nextThrottleAtMs = nowMs + throttleMs
        return throttleMs
    }

    /** 手指滑动：立即更新本地跟手档位；若已到节流窗口则返回待下发值。 */
    fun onMove(level: Int, nowMs: Long): Int? {
        if (!isDragging) return null
        val clamped = level.coerceIn(0, MAX_LEVEL)
        draggingLevel = clamped
        return pollThrottled(nowMs)
    }

    /** 节流定时到达时检查是否应下发当前档位。 */
    fun pollThrottled(nowMs: Long): Int? {
        val current = draggingLevel ?: return null
        if (nowMs < nextThrottleAtMs) return null
        if (current == lastDispatchedLevel) return null
        lastDispatchedLevel = current
        nextThrottleAtMs = nowMs + throttleMs
        return current
    }

    /** 返回距离下一次节流窗口的剩余毫秒数，若无需等待返回 0。 */
    fun remainingThrottleMs(nowMs: Long): Long {
        if (!isDragging) return 0L
        return (nextThrottleAtMs - nowMs).coerceAtLeast(0L)
    }

    /** 松手提交：返回 (最终档位, 是否需要补发蓝牙写命令)。 */
    fun onUp(): Pair<Int, Boolean>? {
        val finalLevel = draggingLevel ?: return null
        val shouldDispatch = finalLevel != lastDispatchedLevel
        draggingLevel = null
        lastDispatchedLevel = null
        nextThrottleAtMs = 0L
        return finalLevel to shouldDispatch
    }

    /** 断线或触摸取消时立即清空拖动状态。 */
    fun cancel() {
        draggingLevel = null
        lastDispatchedLevel = null
        nextThrottleAtMs = 0L
    }

    companion object {
        const val MAX_LEVEL = 16
        const val DEFAULT_THROTTLE_MS = 120L

        fun levelFromFraction(fraction: Float): Int =
            (fraction.coerceIn(0f, 1f) * MAX_LEVEL).roundToInt().coerceIn(0, MAX_LEVEL)
    }
}

/**
 * 16 格实体分段 LED 亮度条：
 * - 1–12 格为工业信号橙 `#FF6B35`，13–16 格为波导高亮绿 `#46FF9A`；
 * - 支持直接点按与左右手指滑动 60fps 跟手；
 * - 拖动按 120ms 节流、松手确保最终档位下发，配合上层 `PendingControlState` 实现设备回报收敛；
 * - 未连接或设备尚未回报亮度时，灯格全灭且右侧显示 `--`。
 */
class LedBrightnessBar(context: Context) : LinearLayout(context) {

    /** (level: 0..16, isFinal: 松手最终确认，shouldWrite: 是否需向眼镜下发命令) */
    var onBrightnessCommit: ((level: Int, isFinal: Boolean, shouldWrite: Boolean) -> Unit)? = null
    var onDisabledInteraction: (() -> Unit)? = null

    private val sunIcon = SunIconView(context)
    private val ledStrip = LedStripView(context)
    private val valueLabel = TextView(context)

    private val dragController = BrightnessDragController()
    private val mainHandler = Handler(Looper.getMainLooper())
    private var currentUi = BrightnessUi(
        enabled = false,
        level = null,
        autoLevel = null,
        displayText = UiStateMapper.UNKNOWN_DIGITS,
        detailText = UiStateMapper.UNKNOWN,
        pending = false,
    )

    private val throttleRunnable = object : Runnable {
        override fun run() {
            if (!currentUi.enabled || !dragController.isDragging) return
            val now = SystemClock.uptimeMillis()
            val toSend = dragController.pollThrottled(now)
            if (toSend != null) {
                onBrightnessCommit?.invoke(toSend, false, true)
            }
            if (dragController.isDragging) {
                val delay = dragController.remainingThrottleMs(now)
                    .coerceAtLeast(BrightnessDragController.DEFAULT_THROTTLE_MS)
                mainHandler.postDelayed(this, delay)
            }
        }
    }

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = IndustrialTheme.roundedRectDrawable(
            context = context,
            fillColor = Colors.CHARCOAL_DEEP,
            radiusDp = Dimens.METER_RADIUS_DP,
            strokeColor = Colors.CHARCOAL_BORDER,
            strokeDp = 1f,
        )
        setPadding(dp(context, 9f), dp(context, 4f), dp(context, 9f), dp(context, 4f))

        addView(
            sunIcon,
            LayoutParams(dp(context, 14f), dp(context, 14f)).apply {
                marginEnd = dp(context, 8f)
            },
        )

        addView(
            ledStrip,
            LayoutParams(0, dp(context, 24f), 1f).apply {
                marginEnd = dp(context, 8f)
            },
        )

        valueLabel.apply {
            typeface = Type.MONO_BOLD
            setTextSize(TypedValue.COMPLEX_UNIT_SP, Type.MONO_BADGE_SP)
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            minWidth = dp(context, 22f)
            maxLines = 1
            includeFontPadding = false
        }
        addView(valueLabel, LayoutParams(WRAP_CONTENT, WRAP_CONTENT))

        applyVisualState()
    }

    fun render(ui: BrightnessUi) {
        currentUi = ui
        if (!ui.enabled && dragController.isDragging) {
            cancelDrag()
        }
        applyVisualState()
    }

    override fun onDetachedFromWindow() {
        cancelDrag()
        super.onDetachedFromWindow()
    }

    private fun cancelDrag() {
        mainHandler.removeCallbacks(throttleRunnable)
        dragController.cancel()
        parent?.requestDisallowInterceptTouchEvent(false)
    }

    private fun applyVisualState() {
        val effectiveLevel = if (currentUi.enabled) {
            dragController.draggingLevel ?: currentUi.level
        } else {
            null
        }
        ledStrip.setDisplayState(enabled = currentUi.enabled, litCount = effectiveLevel)
        valueLabel.text = effectiveLevel?.toString()?.padStart(2, '0') ?: UiStateMapper.UNKNOWN_DIGITS
        valueLabel.setTextColor(if (currentUi.enabled) Colors.INK_ON_DARK else Colors.KEY_OFF_TEXT)
        sunIcon.alpha = if (currentUi.enabled) 1f else 0.45f
        contentDescription = if (effectiveLevel != null) {
            "亮度调节条，当前 $effectiveLevel 档，共 16 档"
        } else {
            "亮度调节条，当前未知或未连接"
        }
    }

    private inner class LedStripView(context: Context) : View(context) {
        private var barEnabled: Boolean = false
        private var litCount: Int? = null

        private val cellPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val rect = RectF()
        private val glowRect = RectF()

        fun setDisplayState(enabled: Boolean, litCount: Int?) {
            if (barEnabled == enabled && this.litCount == litCount) return
            barEnabled = enabled
            this.litCount = litCount
            invalidate()
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (!currentUi.enabled) {
                if (event.actionMasked == MotionEvent.ACTION_UP) {
                    onDisabledInteraction?.invoke()
                }
                return true
            }

            val fraction = if (width > 0) event.x / width.toFloat() else 0f
            val level = BrightnessDragController.levelFromFraction(fraction)
            val now = SystemClock.uptimeMillis()

            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    parent?.requestDisallowInterceptTouchEvent(true)
                    mainHandler.removeCallbacks(throttleRunnable)
                    val delay = dragController.onDown(level, now)
                    mainHandler.postDelayed(throttleRunnable, delay)
                    applyVisualState()
                    return true
                }

                MotionEvent.ACTION_MOVE -> {
                    val toSend = dragController.onMove(level, now)
                    applyVisualState()
                    if (toSend != null) {
                        onBrightnessCommit?.invoke(toSend, false, true)
                    }
                    return true
                }

                MotionEvent.ACTION_UP -> {
                    parent?.requestDisallowInterceptTouchEvent(false)
                    mainHandler.removeCallbacks(throttleRunnable)
                    val committed = dragController.onUp()
                    if (committed != null) {
                        val (finalLevel, shouldWrite) = committed
                        // 立即以最终值刷新视觉，随后回调由上层写入 PendingControlState 无缝承接
                        currentUi = currentUi.copy(
                            level = finalLevel,
                            displayText = finalLevel.toString().padStart(2, '0'),
                            detailText = finalLevel.toString(),
                            pending = true,
                        )
                        applyVisualState()
                        onBrightnessCommit?.invoke(finalLevel, true, shouldWrite)
                    }
                    performClick()
                    return true
                }

                MotionEvent.ACTION_CANCEL -> {
                    cancelDrag()
                    applyVisualState()
                    return true
                }
            }
            return super.onTouchEvent(event)
        }

        override fun performClick(): Boolean = super.performClick()

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return

            val totalSegments = BrightnessDragController.MAX_LEVEL
            val gap = dpF(context, 3f)
            val segW = ((w - gap * (totalSegments - 1)) / totalSegments).coerceAtLeast(2f)
            val segH = dpF(context, 13f).coerceAtMost(h)
            val top = (h - segH) / 2f
            val radius = dpF(context, 2f)
            val glowExpand = dpF(context, 1.3f)
            val lit = if (barEnabled) (litCount ?: 0) else 0

            for (i in 0 until totalSegments) {
                val left = i * (segW + gap)
                val isLit = barEnabled && litCount != null && i < lit
                val isHigh = i >= 12 // 13..16 格高亮绿
                if (isLit) {
                    glowPaint.color = if (isHigh) 0x4546FF9A else 0x3DFF6B35
                    glowRect.set(
                        left - glowExpand,
                        top - glowExpand,
                        left + segW + glowExpand,
                        top + segH + glowExpand,
                    )
                    canvas.drawRoundRect(glowRect, radius + glowExpand, radius + glowExpand, glowPaint)
                    cellPaint.color = if (isHigh) Colors.LED_GREEN else Colors.LED_ORANGE
                } else {
                    cellPaint.color = Colors.LED_OFF
                }
                rect.set(left, top, left + segW, top + segH)
                canvas.drawRoundRect(rect, radius, radius, cellPaint)
            }
        }
    }

    private class SunIconView(context: Context) : View(context) {
        private val bounds = RectF()

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            bounds.set(0f, 0f, width.toFloat(), height.toFloat())
            IndustrialTheme.drawSystemIcon(canvas, bounds, SystemIcon.SUN_SMALL, 0xFF9AA4AC.toInt())
        }
    }
}
