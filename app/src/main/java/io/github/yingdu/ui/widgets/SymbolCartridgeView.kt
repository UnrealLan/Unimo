package io.github.yingdu.ui.widgets

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import io.github.yingdu.appcore.AppModule
import io.github.yingdu.appcore.SymbolIcon
import io.github.yingdu.ui.theme.IndustrialTheme
import io.github.yingdu.ui.theme.IndustrialTheme.Colors
import io.github.yingdu.ui.theme.IndustrialTheme.Dimens
import io.github.yingdu.ui.theme.IndustrialTheme.Type
import io.github.yingdu.ui.theme.IndustrialTheme.dp
import io.github.yingdu.ui.theme.IndustrialTheme.dpF
import io.github.yingdu.ui.theme.TactileMotion
import kotlin.math.roundToInt

/**
 * Braun 工业符号卡带视图（零说明长文案）：
 * - 顶部：编号（01 / 02 / 03…）+ 实体状态指示孔（投屏激活时带极柔和磷光呼吸）；
 * - 中央：36×36 工业矢量符号；
 * - 底部：极简短名 + 右下角通道/行为标记（→ / 2bpp / LIST）；
 * - 激活态丝滑渐变至反黑机身 + 信号橙实体底影 + 波导绿亮灯；
 * - 按压时整张卡带（边框、底影、图标、字标）一体机械下沉并弹性回弹。
 */
class SymbolCartridgeView(
    context: Context,
    val module: AppModule,
) : LinearLayout(context) {

    private val slotLabel = TextView(context)
    private val indicatorHole = IndicatorHoleView(context, module.requiresMic)
    private val symbolView = SymbolPictogramView(context, module.icon)
    private val titleLabel = TextView(context)
    private val glyphLabel = TextView(context)

    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val facePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dpF(context, Dimens.BORDER_DP)
    }
    private val shadowRect = RectF()
    private val faceRect = RectF()

    private var initialized = false
    private var targetRunning = false
    private var activeProgress = 0f
    private var morphAnimator: ValueAnimator? = null

    init {
        orientation = VERTICAL
        isClickable = true
        isFocusable = true
        setWillNotDraw(false)
        minimumHeight = dp(context, 134f)
        setPadding(
            dp(context, 13f),
            dp(context, 12f),
            dp(context, 13f),
            dp(context, 15f),
        )

        // 顶部行：编号 + 指示孔
        val topRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        slotLabel.apply {
            text = module.slotLabel
            typeface = Type.MONO_BOLD
            setTextSize(TypedValue.COMPLEX_UNIT_SP, Type.MONO_BADGE_SP)
            letterSpacing = 0.05f
            includeFontPadding = false
        }
        topRow.addView(slotLabel, LayoutParams(0, WRAP_CONTENT, 1f))
        topRow.addView(indicatorHole, LayoutParams(dp(context, 14f), dp(context, 14f)))
        addView(topRow, LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        // 中央 36×36 符号
        val centerBox = FrameLayout(context)
        centerBox.addView(
            symbolView,
            FrameLayout.LayoutParams(dp(context, 38f), dp(context, 38f), Gravity.CENTER),
        )
        addView(centerBox, LayoutParams(MATCH_PARENT, 0, 1f))

        // 底部行：极简短名 + 标记
        val footRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleLabel.apply {
            text = module.shortTitle
            typeface = Type.SANS_BOLD
            setTextSize(TypedValue.COMPLEX_UNIT_SP, Type.TILE_TITLE_SP)
            letterSpacing = 0.03f
            maxLines = 1
            includeFontPadding = false
        }
        footRow.addView(titleLabel, LayoutParams(0, WRAP_CONTENT, 1f))

        glyphLabel.apply {
            text = module.glyphHint
            typeface = Type.MONO_BOLD
            setTextSize(TypedValue.COMPLEX_UNIT_SP, Type.MONO_TINY_SP)
            maxLines = 1
            includeFontPadding = false
        }
        footRow.addView(glyphLabel, LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        addView(footRow, LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        TactileMotion.attachTactilePress(
            view = this,
            pressTranslationDp = 2.0f,
            pressScale = 0.972f,
            hapticOnDown = true,
        )

        render(running = false, enabled = false)
    }

    fun render(running: Boolean, enabled: Boolean) {
        val visualRunning = enabled && running
        val targetAlpha = if (enabled) 1f else 0.44f
        if (!initialized || !TactileMotion.animationsEnabled()) {
            alpha = targetAlpha
        } else if (alpha != targetAlpha) {
            animate().alpha(targetAlpha).setDuration(180L).setInterpolator(TactileMotion.EASE_OUT_EXPO).start()
        }

        if (!initialized) {
            initialized = true
            targetRunning = visualRunning
            activeProgress = if (visualRunning) 1f else 0f
            applyProgress(activeProgress)
        } else if (targetRunning != visualRunning) {
            targetRunning = visualRunning
            animateMorph(if (visualRunning) 1f else 0f)
        }
        indicatorHole.setRunning(visualRunning)

        contentDescription = buildString {
            append("${module.slotLabel} ${module.shortTitle}")
            when {
                !enabled -> append("，未连接")
                visualRunning -> append("，投屏中，再次点按退出显示")
                else -> append("，点按开始投屏")
            }
        }
    }

    private fun animateMorph(target: Float) {
        morphAnimator?.cancel()
        if (!TactileMotion.animationsEnabled()) {
            activeProgress = target
            applyProgress(target)
            return
        }
        morphAnimator = ValueAnimator.ofFloat(activeProgress, target).apply {
            duration = TactileMotion.STATE_MORPH_MS
            interpolator = TactileMotion.EASE_OUT_EXPO
            addUpdateListener { anim ->
                activeProgress = anim.animatedValue as Float
                applyProgress(activeProgress)
            }
            start()
        }
    }

    private fun applyProgress(t: Float) {
        slotLabel.setTextColor(TactileMotion.lerpColor(Colors.INK_FAINT, Colors.INK_ON_DARK_MUTED, t))
        titleLabel.setTextColor(TactileMotion.lerpColor(Colors.INK_PRIMARY, Colors.INK_ON_DARK, t))
        glyphLabel.setTextColor(TactileMotion.lerpColor(Colors.INK_FAINT, Colors.SIGNAL_ORANGE_SOFT, t))
        symbolView.setTintColor(TactileMotion.lerpColor(Colors.INK_ICON, Colors.HUD_ACTIVE_ICON, t))
        invalidate()
    }

    override fun onDetachedFromWindow() {
        morphAnimator?.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w > 0f && h > 0f) {
            val radius = dpF(context, Dimens.CARD_RADIUS_DP)
            val shadowPx = dpF(context, TactileMotion.lerpFloat(Dimens.SHADOW_CARD_DP, 4f, activeProgress))
            val halfBorder = borderPaint.strokeWidth / 2f

            // 1. 机械实体底影（待机冷灰 -> 激活信号橙）
            shadowPaint.color = TactileMotion.lerpColor(Colors.CARD_SHADOW, Colors.SIGNAL_ORANGE, activeProgress)
            shadowRect.set(0f, shadowPx, w, h)
            canvas.drawRoundRect(shadowRect, radius, radius, shadowPaint)

            // 2. 卡带本体面板（哑光米白 -> 炭黑）
            facePaint.color = TactileMotion.lerpColor(Colors.CARD_BG, Colors.CHARCOAL, activeProgress)
            faceRect.set(0f, 0f, w, h - shadowPx)
            canvas.drawRoundRect(faceRect, radius, radius, facePaint)

            // 3. 精致外描边
            borderPaint.color = TactileMotion.lerpColor(Colors.CARD_BORDER, Colors.CHARCOAL, activeProgress)
            canvas.drawRoundRect(
                faceRect.left + halfBorder,
                faceRect.top + halfBorder,
                faceRect.right - halfBorder,
                faceRect.bottom - halfBorder,
                radius,
                radius,
                borderPaint,
            )
        }
        super.onDraw(canvas)
    }

    private class IndicatorHoleView(
        context: Context,
        private val micModule: Boolean,
    ) : View(context) {
        private var running: Boolean = false
        private var glowPhase: Float = 1f
        private var pulseAnimator: ValueAnimator? = null
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dpF(context, 1f)
            color = 0x26000000
        }

        fun setRunning(active: Boolean) {
            if (running == active) return
            running = active
            syncPulse()
            invalidate()
        }

        private fun syncPulse() {
            if (running && TactileMotion.animationsEnabled()) {
                if (pulseAnimator == null) {
                    pulseAnimator = ValueAnimator.ofFloat(0.55f, 1f).apply {
                        duration = 1_300L
                        repeatCount = ValueAnimator.INFINITE
                        repeatMode = ValueAnimator.REVERSE
                        interpolator = TactileMotion.EASE_OUT_QUINT
                        addUpdateListener { anim ->
                            glowPhase = anim.animatedValue as Float
                            invalidate()
                        }
                        start()
                    }
                }
            } else {
                pulseAnimator?.cancel()
                pulseAnimator = null
                glowPhase = 1f
            }
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            syncPulse()
        }

        override fun onDetachedFromWindow() {
            pulseAnimator?.cancel()
            pulseAnimator = null
            super.onDetachedFromWindow()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val cx = width / 2f
            val cy = height / 2f
            val r = dpF(context, 4f)
            if (running) {
                val activeColor = if (micModule) Colors.SIGNAL_ORANGE else Colors.WAVEGUIDE_GREEN
                val haloAlpha = (0x5E * glowPhase).roundToInt().coerceIn(28, 110)
                glowPaint.color = (haloAlpha shl 24) or (activeColor and 0x00FFFFFF)
                canvas.drawCircle(cx, cy, dpF(context, 5.4f + 1.1f * glowPhase), glowPaint)
                fillPaint.color = activeColor
                canvas.drawCircle(cx, cy, r, fillPaint)
            } else if (micModule) {
                fillPaint.color = 0x80FF551A.toInt()
                canvas.drawCircle(cx, cy, r, fillPaint)
            } else {
                fillPaint.color = Colors.HOLE_INACTIVE
                canvas.drawCircle(cx, cy, r, fillPaint)
                canvas.drawCircle(cx, cy, r - dpF(context, 0.5f), rimPaint)
            }
        }
    }

    private class SymbolPictogramView(
        context: Context,
        private val icon: SymbolIcon,
    ) : View(context) {
        private var tintColor: Int = Colors.INK_ICON
        private val bounds = RectF()

        fun setTintColor(color: Int) {
            if (tintColor == color) return
            tintColor = color
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            bounds.set(0f, 0f, width.toFloat(), height.toFloat())
            IndustrialTheme.drawSymbolIcon(canvas, bounds, icon, tintColor)
        }
    }
}
