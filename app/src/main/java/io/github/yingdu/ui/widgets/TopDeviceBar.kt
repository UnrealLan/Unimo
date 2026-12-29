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
import io.github.yingdu.ui.state.LinkVisualState
import io.github.yingdu.ui.state.TopStatusUi
import io.github.yingdu.ui.theme.IndustrialTheme
import io.github.yingdu.ui.theme.IndustrialTheme.Colors
import io.github.yingdu.ui.theme.IndustrialTheme.Dimens
import io.github.yingdu.ui.theme.IndustrialTheme.SystemIcon
import io.github.yingdu.ui.theme.IndustrialTheme.Type
import io.github.yingdu.ui.theme.IndustrialTheme.dp
import io.github.yingdu.ui.theme.IndustrialTheme.dpF
import io.github.yingdu.ui.theme.TactileMotion
import kotlin.math.roundToInt

/**
 * V12 主屏顶部栏：
 * - 左侧：扬声器点阵格栅 + `UNIMO` 等宽粗体字标（带信号橙圆点）。
 * - 右侧：暗色在线与 5 格电量胶囊（离线灰态、未知电量显示 `—`）+ 右上角圆形系统设置键（⚙）。
 */
class TopDeviceBar(context: Context) : LinearLayout(context) {

    var onCapsuleClick: (() -> Unit)? = null
    var onSettingsClick: (() -> Unit)? = null

    private val capsule = LinearLayout(context)
    private val ledDot = StatusLedDotView(context)
    private val statusLabel = TextView(context)
    private val divider = View(context)
    private val batteryBars = BatteryBarsView(context)
    private val batteryText = TextView(context)
    private val settingsButton = SystemGearButton(context)

    private var lastCapsuleOnline: Boolean? = null

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        clipChildren = false
        clipToPadding = false
        setPadding(dp(context, 16f), dp(context, 8f), dp(context, 16f), dp(context, 10f))

        // 左侧品牌区：扬声器点阵格栅 + UNIMO•
        val brandRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        brandRow.addView(
            SpeakerGrilleView(context),
            LayoutParams(dp(context, 28f), dp(context, 22f)).apply {
                marginEnd = dp(context, 9f)
            },
        )
        val wordmark = TextView(context).apply {
            text = "UNIMO"
            typeface = Type.MONO_BOLD
            setTextSize(TypedValue.COMPLEX_UNIT_SP, Type.WORDMARK_SP)
            letterSpacing = 0.08f
            setTextColor(Colors.INK_PRIMARY)
            includeFontPadding = false
        }
        brandRow.addView(wordmark, LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        brandRow.addView(
            OrangeBrandDotView(context),
            LayoutParams(dp(context, 5.5f), dp(context, 5.5f)).apply {
                marginStart = dp(context, 2.5f)
                gravity = Gravity.BOTTOM
                bottomMargin = dp(context, 3f)
            },
        )
        addView(brandRow, LayoutParams(0, WRAP_CONTENT, 1f))

        // 右侧控制区：在线电量胶囊 + 系统齿轮圆键
        val rightRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
        }

        capsule.apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            setPadding(dp(context, 10f), 0, dp(context, 11f), dp(context, Dimens.SHADOW_CAP_DP))
            setOnClickListener { onCapsuleClick?.invoke() }
            TactileMotion.attachTactilePress(this, pressTranslationDp = 1.2f, pressScale = 0.968f)
        }
        capsule.addView(
            ledDot,
            LayoutParams(dp(context, 11f), dp(context, 11f)).apply {
                marginEnd = dp(context, 5f)
            },
        )
        statusLabel.apply {
            typeface = Type.MONO_BOLD
            setTextSize(TypedValue.COMPLEX_UNIT_SP, Type.MONO_BADGE_SP)
            letterSpacing = 0.03f
            maxLines = 1
            includeFontPadding = false
        }
        capsule.addView(statusLabel, LayoutParams(WRAP_CONTENT, WRAP_CONTENT))

        capsule.addView(
            divider,
            LayoutParams(dp(context, 1f).coerceAtLeast(1), dp(context, 12f)).apply {
                marginStart = dp(context, 7f)
                marginEnd = dp(context, 7f)
            },
        )

        capsule.addView(
            batteryBars,
            LayoutParams(dp(context, 19f), dp(context, 10f)).apply {
                marginEnd = dp(context, 5f)
            },
        )
        batteryText.apply {
            typeface = Type.MONO_BOLD
            setTextSize(TypedValue.COMPLEX_UNIT_SP, Type.MONO_BADGE_SP)
            maxLines = 1
            includeFontPadding = false
        }
        capsule.addView(batteryText, LayoutParams(WRAP_CONTENT, WRAP_CONTENT))

        rightRow.addView(
            capsule,
            LayoutParams(WRAP_CONTENT, dp(context, 34f)).apply {
                marginEnd = dp(context, 7f)
            },
        )

        settingsButton.apply {
            contentDescription = "系统设置"
            setOnClickListener {
                settingsButton.kickGearRotation()
                onSettingsClick?.invoke()
            }
            TactileMotion.attachTactilePress(this, pressTranslationDp = 1.2f, pressScale = 0.94f)
        }
        rightRow.addView(settingsButton, LayoutParams(dp(context, 34f), dp(context, 36f)))

        addView(rightRow, LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
    }

    fun render(top: TopStatusUi) {
        val online = top.capsuleOnline
        if (lastCapsuleOnline != online) {
            lastCapsuleOnline = online
            capsule.background = if (online) {
                IndustrialTheme.tactileButtonDrawable(
                    context = context,
                    fillColor = Colors.CHARCOAL,
                    shadowColor = Colors.CAP_SHADOW,
                    radiusDp = Dimens.PILL_RADIUS_DP,
                    shadowOffsetDp = Dimens.SHADOW_CAP_DP,
                    pressOffsetDp = 1f,
                )
            } else {
                IndustrialTheme.roundedRectDrawable(
                    context = context,
                    fillColor = Colors.CAP_OFF_BG,
                    radiusDp = Dimens.PILL_RADIUS_DP,
                    strokeColor = Colors.CAP_OFF_BORDER,
                    strokeDp = Dimens.BORDER_DP,
                )
            }
            val bottomPad = if (online) dp(context, Dimens.SHADOW_CAP_DP) else 0
            capsule.setPadding(dp(context, 10f), 0, dp(context, 11f), bottomPad)
        }

        ledDot.setLinkState(top.linkState)
        statusLabel.text = top.statusLabel
        statusLabel.setTextColor(if (online) Colors.INK_ON_DARK_SOFT else Colors.INK_SECONDARY)

        divider.setBackgroundColor(if (online) 0x29FFFFFF else 0x24000000)

        batteryBars.setBatteryState(online = online, bars = top.batteryBars)
        batteryText.text = top.batteryText
        batteryText.setTextColor(if (online) 0xFFFF7849.toInt() else Colors.INK_MUTED)

        capsule.contentDescription = "眼镜连接状态：${top.stageLabel}，电量 ${top.batteryText}，点按管理连接"
    }

    /** 左侧 5×4 扬声器点阵格栅。 */
    private class SpeakerGrilleView(context: Context) : View(context) {
        private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Colors.GRILLE_DOT
            alpha = 204 // ~80%
            style = Paint.Style.FILL
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val pitch = dpF(context, 5.5f)
            val radius = dpF(context, 1.25f)
            val cols = 5
            val rows = 4
            val gridW = (cols - 1) * pitch
            val gridH = (rows - 1) * pitch
            val startX = (width - gridW) / 2f
            val startY = (height - gridH) / 2f
            for (r in 0 until rows) {
                val cy = startY + r * pitch
                for (c in 0 until cols) {
                    canvas.drawCircle(startX + c * pitch, cy, radius, dotPaint)
                }
            }
        }
    }

    /** `UNIMO` 右下角信号橙圆点。 */
    private class OrangeBrandDotView(context: Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Colors.SIGNAL_ORANGE
            style = Paint.Style.FILL
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val r = minOf(width, height) / 2f
            canvas.drawCircle(width / 2f, height / 2f, r, paint)
        }
    }

    /** 在线绿 / 重连琥珀（柔和呼吸） / 离线灰 指示点。 */
    private class StatusLedDotView(context: Context) : View(context) {
        private var linkState: LinkVisualState = LinkVisualState.DISCONNECTED
        private var pulsePhase: Float = 1f
        private var pulseAnimator: ValueAnimator? = null
        private val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

        fun setLinkState(state: LinkVisualState) {
            if (linkState == state) return
            linkState = state
            updatePulse()
            invalidate()
        }

        private fun updatePulse() {
            val shouldPulse = linkState == LinkVisualState.CONNECTING || linkState == LinkVisualState.RETRYING
            if (shouldPulse && TactileMotion.animationsEnabled()) {
                if (pulseAnimator == null) {
                    pulseAnimator = ValueAnimator.ofFloat(0.35f, 1f).apply {
                        duration = 900L
                        repeatCount = ValueAnimator.INFINITE
                        repeatMode = ValueAnimator.REVERSE
                        interpolator = TactileMotion.EASE_OUT_QUINT
                        addUpdateListener { anim ->
                            pulsePhase = anim.animatedValue as Float
                            invalidate()
                        }
                        start()
                    }
                }
            } else {
                pulseAnimator?.cancel()
                pulseAnimator = null
                pulsePhase = 1f
            }
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            updatePulse()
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
            val coreR = dpF(context, 3.5f)
            when (linkState) {
                LinkVisualState.READY -> {
                    glowPaint.color = 0x5542FF96
                    canvas.drawCircle(cx, cy, dpF(context, 5.2f), glowPaint)
                    corePaint.color = 0xFF42FF96.toInt()
                    canvas.drawCircle(cx, cy, coreR, corePaint)
                }

                LinkVisualState.RETRYING, LinkVisualState.CONNECTING -> {
                    val glowAlpha = (0x66 * pulsePhase).roundToInt().coerceIn(20, 120)
                    glowPaint.color = (glowAlpha shl 24) or (Colors.RETRY_AMBER and 0x00FFFFFF)
                    canvas.drawCircle(cx, cy, dpF(context, 4.4f + 1.1f * pulsePhase), glowPaint)
                    corePaint.color = Colors.RETRY_AMBER
                    canvas.drawCircle(cx, cy, coreR, corePaint)
                }

                LinkVisualState.DISCONNECTING, LinkVisualState.DISCONNECTED -> {
                    corePaint.color = Colors.LED_OFF_DOT
                    canvas.drawCircle(cx, cy, coreR, corePaint)
                }
            }
        }
    }

    /** 5 格实体电量条（未知电量全部呈暗格，绝不伪造满格）。 */
    private class BatteryBarsView(context: Context) : View(context) {
        private var online: Boolean = false
        private var bars: Int? = null
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val rect = RectF()

        fun setBatteryState(online: Boolean, bars: Int?) {
            if (this.online == online && this.bars == bars) return
            this.online = online
            this.bars = bars
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val count = 5
            val barW = dpF(context, 2.5f)
            val barH = dpF(context, 8f)
            val gap = dpF(context, 1.5f)
            val radius = dpF(context, 1f)
            val totalW = count * barW + (count - 1) * gap
            val startX = (width - totalW) / 2f
            val top = (height - barH) / 2f
            val litCount = if (online) (bars ?: 0) else 0

            for (i in 0 until count) {
                paint.color = when {
                    !online -> 0xFFB8B3A8.toInt()
                    bars == null -> 0x38FFFFFF
                    i < litCount -> 0xFF42FF96.toInt()
                    else -> 0x38FFFFFF
                }
                val left = startX + i * (barW + gap)
                rect.set(left, top, left + barW, top + barH)
                canvas.drawRoundRect(rect, radius, radius, paint)
            }
        }
    }

    /** 右上角圆形系统设置按钮（⚙，轻按带微旋阻尼机械感）。 */
    private class SystemGearButton(context: Context) : FrameLayout(context) {
        private val iconBounds = RectF()
        private var gearRotation = 0f
        private var rotateAnimator: ValueAnimator? = null

        init {
            isClickable = true
            isFocusable = true
            setWillNotDraw(false)
            background = IndustrialTheme.tactileButtonDrawable(
                context = context,
                fillColor = Colors.CARD_BG,
                shadowColor = Colors.SYS_BTN_SHADOW,
                radiusDp = Dimens.PILL_RADIUS_DP,
                shadowOffsetDp = Dimens.SHADOW_CAP_DP,
                strokeColor = Colors.SYS_BTN_BORDER,
                strokeDp = Dimens.BORDER_DP,
                pressOffsetDp = 1f,
            )
        }

        fun kickGearRotation() {
            if (!TactileMotion.animationsEnabled()) return
            rotateAnimator?.cancel()
            val start = gearRotation
            val target = start + 45f
            rotateAnimator = ValueAnimator.ofFloat(start, target).apply {
                duration = 280L
                interpolator = TactileMotion.EASE_OUT_EXPO
                addUpdateListener { anim ->
                    gearRotation = (anim.animatedValue as Float) % 360f
                    invalidate()
                }
                start()
            }
        }

        override fun onDetachedFromWindow() {
            rotateAnimator?.cancel()
            super.onDetachedFromWindow()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val iconSize = dpF(context, 16f)
            val shadowPx = dpF(context, Dimens.SHADOW_CAP_DP)
            val pressShift = if (isPressed) dpF(context, 1f) else 0f
            val cx = width / 2f
            val cy = (height - shadowPx) / 2f + pressShift
            iconBounds.set(cx - iconSize / 2f, cy - iconSize / 2f, cx + iconSize / 2f, cy + iconSize / 2f)
            val save = canvas.save()
            canvas.rotate(gearRotation, cx, cy)
            IndustrialTheme.drawSystemIcon(canvas, iconBounds, SystemIcon.GEAR, Colors.CHARCOAL)
            canvas.restoreToCount(save)
        }

        override fun drawableStateChanged() {
            super.drawableStateChanged()
            invalidate()
        }
    }
}
