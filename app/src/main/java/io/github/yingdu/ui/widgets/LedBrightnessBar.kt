package io.github.yingdu.ui.widgets

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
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
import io.github.yingdu.ui.theme.IndustrialTheme.HardwareIcon
import io.github.yingdu.ui.theme.IndustrialTheme.SystemIcon
import io.github.yingdu.ui.theme.IndustrialTheme.Type
import io.github.yingdu.ui.theme.IndustrialTheme.dp
import io.github.yingdu.ui.theme.IndustrialTheme.dpF
import io.github.yingdu.ui.theme.TactileMotion
import kotlin.math.abs
import kotlin.math.floor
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
 * - 整条容器均支持宽容触控，支持直接点按与左右手指丝滑连续拖动，切档带细微刻度震动反馈；
 * - 自动亮度开启并同步环境光时，LED 灯格与读数顺滑过渡追随，左侧图标进入自动暖色指示；
 * - 拖动按 120ms 节流、松手确保最终档位下发，配合上层 `PendingControlState` 实现设备回报收敛；
 * - 未连接或设备尚未回报亮度时，灯格全灭且右侧显示 `--`。
 */
class LedBrightnessBar(context: Context) : LinearLayout(context) {

    /** (level: 0..16, isFinal: 松手最终确认，shouldWrite: 是否需向眼镜下发命令) */
    var onBrightnessCommit: ((level: Int, isFinal: Boolean, shouldWrite: Boolean) -> Unit)? = null
    var onDisabledInteraction: (() -> Unit)? = null

    val isDragging: Boolean get() = dragController.isDragging

    private val sunIcon = SunIconView(context)
    private val ledStrip = LedStripView(context)
    private val valueLabel = TextView(context)

    private val dragController = BrightnessDragController()
    private val mainHandler = Handler(Looper.getMainLooper())
    private var lastHapticLevel: Int? = null

    private var currentUi = BrightnessUi(
        enabled = false,
        level = null,
        autoLevel = null,
        displayText = UiStateMapper.UNKNOWN_DIGITS,
        detailText = UiStateMapper.UNKNOWN,
        pending = false,
        isAutoActive = false,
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
        minimumHeight = dp(context, 38f)
        background = IndustrialTheme.roundedRectDrawable(
            context = context,
            fillColor = Colors.CHARCOAL_DEEP,
            radiusDp = Dimens.METER_RADIUS_DP,
            strokeColor = Colors.CHARCOAL_BORDER,
            strokeDp = 1f,
        )
        setPadding(dp(context, 10f), dp(context, 5f), dp(context, 10f), dp(context, 5f))

        addView(
            sunIcon,
            LayoutParams(dp(context, 16f), dp(context, 16f)).apply {
                marginEnd = dp(context, 8f)
            },
        )

        addView(
            ledStrip,
            LayoutParams(0, dp(context, 28f), 1f).apply {
                marginEnd = dp(context, 8f)
            },
        )

        valueLabel.apply {
            typeface = Type.MONO_BOLD
            setTextSize(TypedValue.COMPLEX_UNIT_SP, Type.MONO_BADGE_SP)
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            minWidth = dp(context, 24f)
            maxLines = 1
            includeFontPadding = false
        }
        addView(valueLabel, LayoutParams(WRAP_CONTENT, WRAP_CONTENT))

        applyVisualState(animate = false)
    }

    fun render(ui: BrightnessUi) {
        val prevEnabled = currentUi.enabled
        val prevLevel = currentUi.level
        currentUi = ui
        if (!ui.enabled && dragController.isDragging) {
            cancelDrag()
        }
        val shouldAnimate = prevEnabled && ui.enabled && !dragController.isDragging && prevLevel != ui.level
        applyVisualState(animate = shouldAnimate)
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean = true

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!currentUi.enabled) {
            if (event.actionMasked == MotionEvent.ACTION_UP) {
                onDisabledInteraction?.invoke()
                performClick()
            }
            return true
        }

        val stripLeft = ledStrip.left.toFloat()
        val stripWidth = ledStrip.width.toFloat().coerceAtLeast(1f)
        val fraction = ((event.x - stripLeft) / stripWidth).coerceIn(0f, 1f)
        val continuousLevel = fraction * BrightnessDragController.MAX_LEVEL
        val level = BrightnessDragController.levelFromFraction(fraction)
        val now = SystemClock.uptimeMillis()

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                mainHandler.removeCallbacks(throttleRunnable)
                val delay = dragController.onDown(level, now)
                lastHapticLevel = level
                TactileMotion.performDetentTick(this)
                mainHandler.postDelayed(throttleRunnable, delay)
                ledStrip.setDragging(true, continuousLevel)
                applyVisualState(animate = false)
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val toSend = dragController.onMove(level, now)
                if (lastHapticLevel != level) {
                    lastHapticLevel = level
                    TactileMotion.performDetentTick(this)
                }
                ledStrip.setDragging(true, continuousLevel)
                applyVisualState(animate = false)
                if (toSend != null) {
                    onBrightnessCommit?.invoke(toSend, false, true)
                }
                return true
            }

            MotionEvent.ACTION_UP -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                mainHandler.removeCallbacks(throttleRunnable)
                val committed = dragController.onUp()
                lastHapticLevel = null
                if (committed != null) {
                    val (finalLevel, shouldWrite) = committed
                    currentUi = currentUi.copy(
                        level = finalLevel,
                        displayText = finalLevel.toString().padStart(2, '0'),
                        detailText = finalLevel.toString(),
                        pending = true,
                        isAutoActive = false,
                    )
                    ledStrip.settleToLevel(finalLevel)
                    applyVisualState(animate = false)
                    onBrightnessCommit?.invoke(finalLevel, true, shouldWrite)
                } else {
                    ledStrip.setDragging(false, currentUi.level?.toFloat())
                }
                performClick()
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                cancelDrag()
                applyVisualState(animate = true)
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean = super.performClick()

    override fun onDetachedFromWindow() {
        cancelDrag()
        ledStrip.stopAnimators()
        sunIcon.stopAnimators()
        super.onDetachedFromWindow()
    }

    private fun cancelDrag() {
        mainHandler.removeCallbacks(throttleRunnable)
        dragController.cancel()
        lastHapticLevel = null
        ledStrip.setDragging(false, currentUi.level?.toFloat())
        parent?.requestDisallowInterceptTouchEvent(false)
    }

    private fun applyVisualState(animate: Boolean) {
        val dragging = dragController.isDragging
        val effectiveLevel = if (currentUi.enabled) {
            dragController.draggingLevel ?: currentUi.level
        } else {
            null
        }
        val autoMode = currentUi.enabled && currentUi.isAutoActive && !dragging
        if (!dragging) {
            ledStrip.setTargetLevel(
                enabled = currentUi.enabled,
                targetLevel = effectiveLevel,
                animate = animate,
            )
        }
        sunIcon.setState(enabled = currentUi.enabled, autoActive = autoMode)
        valueLabel.text = effectiveLevel?.toString()?.padStart(2, '0') ?: UiStateMapper.UNKNOWN_DIGITS
        valueLabel.setTextColor(
            when {
                !currentUi.enabled -> Colors.KEY_OFF_TEXT
                autoMode -> Colors.AUTO_BRI_ON_BG
                else -> Colors.INK_ON_DARK
            },
        )
        contentDescription = when {
            effectiveLevel == null -> "亮度调节条，当前未知或未连接"
            autoMode -> "亮度调节条，自动亮度同步中，当前 $effectiveLevel 档，共 16 档"
            else -> "亮度调节条，当前 $effectiveLevel 档，共 16 档"
        }
    }

    private inner class LedStripView(context: Context) : View(context) {
        private var barEnabled: Boolean = false
        private var hasKnownLevel: Boolean = false
        private var animatedLevel: Float = 0f
        private var targetLevel: Float = 0f
        private var activeDrag: Boolean = false
        private var dragEmphasis: Float = 0f

        private var levelAnimator: ValueAnimator? = null
        private var emphasisAnimator: ValueAnimator? = null

        private val cellPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val rect = RectF()
        private val glowRect = RectF()

        fun setDragging(dragging: Boolean, continuousLevel: Float?) {
            val changed = activeDrag != dragging
            activeDrag = dragging
            if (dragging && continuousLevel != null) {
                levelAnimator?.cancel()
                barEnabled = true
                hasKnownLevel = true
                val clamped = continuousLevel.coerceIn(0f, BrightnessDragController.MAX_LEVEL.toFloat())
                animatedLevel = clamped
                targetLevel = clamped
            }
            if (changed) {
                animateEmphasis(if (dragging) 1f else 0f)
            }
            invalidate()
        }

        fun settleToLevel(finalLevel: Int) {
            activeDrag = false
            animateEmphasis(0f)
            setTargetLevel(enabled = true, targetLevel = finalLevel, animate = true, durationMs = 170L)
        }

        fun setTargetLevel(
            enabled: Boolean,
            targetLevel: Int?,
            animate: Boolean,
            durationMs: Long = 340L,
        ) {
            barEnabled = enabled
            val known = enabled && targetLevel != null
            val nextTarget = if (known) targetLevel.toFloat() else 0f
            val wasKnown = hasKnownLevel
            hasKnownLevel = known

            if (!known) {
                levelAnimator?.cancel()
                animatedLevel = 0f
                this.targetLevel = 0f
                invalidate()
                return
            }

            if (wasKnown && abs(this.targetLevel - nextTarget) < 0.001f) {
                if (levelAnimator?.isRunning == true || abs(animatedLevel - nextTarget) < 0.001f) {
                    return
                }
            }

            this.targetLevel = nextTarget
            levelAnimator?.cancel()
            if (!animate || !wasKnown || !TactileMotion.animationsEnabled()) {
                animatedLevel = nextTarget
                invalidate()
                return
            }

            val start = animatedLevel
            val span = abs(nextTarget - start)
            val adaptiveDuration = (durationMs * (0.65f + (span / 16f) * 0.65f)).roundToInt().toLong()
            levelAnimator = ValueAnimator.ofFloat(start, nextTarget).apply {
                duration = adaptiveDuration
                interpolator = TactileMotion.EASE_OUT_EXPO
                addUpdateListener { anim ->
                    animatedLevel = anim.animatedValue as Float
                    invalidate()
                }
                start()
            }
        }

        private fun animateEmphasis(target: Float) {
            emphasisAnimator?.cancel()
            if (!TactileMotion.animationsEnabled()) {
                dragEmphasis = target
                invalidate()
                return
            }
            emphasisAnimator = ValueAnimator.ofFloat(dragEmphasis, target).apply {
                duration = if (target > 0.5f) 110L else 180L
                interpolator = TactileMotion.EASE_OUT_EXPO
                addUpdateListener { anim ->
                    dragEmphasis = anim.animatedValue as Float
                    invalidate()
                }
                start()
            }
        }

        fun stopAnimators() {
            levelAnimator?.cancel()
            emphasisAnimator?.cancel()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return

            val totalSegments = BrightnessDragController.MAX_LEVEL
            val gap = dpF(context, 3f)
            val segW = ((w - gap * (totalSegments - 1)) / totalSegments).coerceAtLeast(2f)
            val baseSegH = dpF(context, 13f).coerceAtMost(h)
            val radius = dpF(context, 2f)
            val glowExpand = dpF(context, 1.5f)
            val level = if (barEnabled && hasKnownLevel) animatedLevel else 0f
            val leadIndex = (floor(level - 0.001f).toInt()).coerceIn(0, totalSegments - 1)

            for (i in 0 until totalSegments) {
                val left = i * (segW + gap)
                val fillFraction = if (barEnabled && hasKnownLevel) {
                    (level - i).coerceIn(0f, 1f)
                } else {
                    0f
                }
                val isHigh = i >= 12 // 13..16 格高亮绿
                val litColor = if (isHigh) Colors.LED_GREEN else Colors.LED_ORANGE
                val extraH = if (dragEmphasis > 0.01f && fillFraction > 0.01f && i == leadIndex) {
                    dpF(context, 2.4f) * dragEmphasis
                } else {
                    0f
                }
                val segH = (baseSegH + extraH).coerceAtMost(h - dpF(context, 2f))
                val top = (h - segH) / 2f

                if (fillFraction > 0.02f) {
                    val baseGlowAlpha = if (isHigh) 0x48 else 0x40
                    val glowAlpha = (baseGlowAlpha * fillFraction * (1f + 0.35f * dragEmphasis))
                        .roundToInt()
                        .coerceIn(0, 140)
                    glowPaint.color = (glowAlpha shl 24) or (litColor and 0x00FFFFFF)
                    glowRect.set(
                        left - glowExpand,
                        top - glowExpand,
                        left + segW + glowExpand,
                        top + segH + glowExpand,
                    )
                    canvas.drawRoundRect(glowRect, radius + glowExpand, radius + glowExpand, glowPaint)
                    cellPaint.color = TactileMotion.lerpColor(Colors.LED_OFF, litColor, fillFraction)
                } else {
                    cellPaint.color = Colors.LED_OFF
                }
                rect.set(left, top, left + segW, top + segH)
                canvas.drawRoundRect(rect, radius, radius, cellPaint)
            }
        }
    }

    /** 左侧亮度图标：手动模式为冷灰太阳，自动亮度同步中平滑转为暖米白 `☀A`。 */
    private class SunIconView(context: Context) : View(context) {
        private val bounds = RectF()
        private var barEnabled = false
        private var autoMode = false
        private var autoProgress = 0f
        private var animator: ValueAnimator? = null

        fun setState(enabled: Boolean, autoActive: Boolean) {
            val changed = barEnabled != enabled || autoMode != autoActive
            if (!changed) return
            barEnabled = enabled
            autoMode = autoActive
            val target = if (enabled && autoActive) 1f else 0f
            animator?.cancel()
            if (!TactileMotion.animationsEnabled()) {
                autoProgress = target
                invalidate()
                return
            }
            animator = ValueAnimator.ofFloat(autoProgress, target).apply {
                duration = TactileMotion.STATE_MORPH_MS
                interpolator = TactileMotion.EASE_OUT_EXPO
                addUpdateListener { anim ->
                    autoProgress = anim.animatedValue as Float
                    invalidate()
                }
                start()
            }
        }

        fun stopAnimators() {
            animator?.cancel()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            bounds.set(0f, 0f, width.toFloat(), height.toFloat())
            val baseColor = if (barEnabled) 0xFF9AA4AC.toInt() else 0xFF4A525A.toInt()
            val color = TactileMotion.lerpColor(baseColor, Colors.AUTO_BRI_ON_BG, autoProgress)
            if (autoProgress > 0.5f) {
                IndustrialTheme.drawHardwareIcon(canvas, bounds, HardwareIcon.AUTO_BRIGHTNESS, color)
            } else {
                IndustrialTheme.drawSystemIcon(canvas, bounds, SystemIcon.SUN_SMALL, color)
            }
        }
    }
}
