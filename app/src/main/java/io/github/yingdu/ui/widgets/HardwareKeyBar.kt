package io.github.yingdu.ui.widgets

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import io.github.yingdu.ui.state.HardwareKeyUi
import io.github.yingdu.ui.state.HardwareKeysUi
import io.github.yingdu.ui.theme.IndustrialTheme
import io.github.yingdu.ui.theme.IndustrialTheme.Colors
import io.github.yingdu.ui.theme.IndustrialTheme.Dimens
import io.github.yingdu.ui.theme.IndustrialTheme.HardwareIcon
import io.github.yingdu.ui.theme.IndustrialTheme.dp
import io.github.yingdu.ui.theme.IndustrialTheme.dpF
import io.github.yingdu.ui.theme.TactileMotion
import kotlin.math.roundToInt

/**
 * HUD 底部四枚纯图标圆柱硬件键（严禁添加任何额外 LED 状态点）：
 * 1. 自动亮度 `☀A`（开启亮米白 `#E2DED4`，关闭/未知/未连接暗灰凹陷）
 * 2. 眼镜麦克风 `🎙`（默认关带斜杠暗灰，显式开亮警示红 `#DF3226` 无斜杠）
 * 3. 抬头显示 `↑`（开启亮芥末黄 `#E8A828`，关闭/未知/未连接暗灰凹陷）
 * 4. 屏幕开关 `⏻`（亮屏 `DISPLAY_OFF == false` 信号橙 `#FF551A` 点亮，息屏 `DISPLAY_OFF == true` / 未知 / 未连接暗灰凹陷）
 */
class HardwareKeyBar(context: Context) : LinearLayout(context) {

    var onAutoBrightnessClick: (() -> Unit)? = null
    var onMicClick: (() -> Unit)? = null
    var onHeadUpClick: (() -> Unit)? = null
    var onDisplayPowerClick: (() -> Unit)? = null

    private val autoKey = CylindricalKeyView(
        context = context,
        icon = HardwareIcon.AUTO_BRIGHTNESS,
        iconSizeDp = 18f,
        litBg = Colors.AUTO_BRI_ON_BG,
        litShadow = Colors.AUTO_BRI_ON_SHADOW,
        litIconColor = Colors.INK_BODY,
    )
    private val micKey = CylindricalKeyView(
        context = context,
        icon = HardwareIcon.MIC,
        iconSizeDp = 17f,
        litBg = Colors.ALERT_RED,
        litShadow = Colors.ALERT_RED_SHADOW,
        litIconColor = Colors.WHITE,
    )
    private val headUpKey = CylindricalKeyView(
        context = context,
        icon = HardwareIcon.HEAD_UP,
        iconSizeDp = 17f,
        litBg = Colors.OCHRE_YELLOW,
        litShadow = Colors.OCHRE_YELLOW_SHADOW,
        litIconColor = Colors.INK_BODY,
    )
    private val displayPowerKey = CylindricalKeyView(
        context = context,
        icon = HardwareIcon.DISPLAY_POWER,
        iconSizeDp = 16f,
        litBg = Colors.SIGNAL_ORANGE,
        litShadow = Colors.SIGNAL_ORANGE_SHADOW,
        litIconColor = Colors.WHITE,
    )

    init {
        orientation = HORIZONTAL
        clipChildren = false
        clipToPadding = false
        val keyHeight = dp(context, 41f) // 38dp 键面 + 3dp 实体底影
        val gap = dp(context, 8f)

        autoKey.setOnClickListener { onAutoBrightnessClick?.invoke() }
        micKey.setOnClickListener { onMicClick?.invoke() }
        headUpKey.setOnClickListener { onHeadUpClick?.invoke() }
        displayPowerKey.setOnClickListener { onDisplayPowerClick?.invoke() }

        addView(autoKey, LayoutParams(0, keyHeight, 1f).apply { marginEnd = gap })
        addView(micKey, LayoutParams(0, keyHeight, 1f).apply { marginEnd = gap })
        addView(headUpKey, LayoutParams(0, keyHeight, 1f).apply { marginEnd = gap })
        addView(displayPowerKey, LayoutParams(0, keyHeight, 1f))
    }

    fun render(keys: HardwareKeysUi) {
        autoKey.render(
            key = keys.autoBrightness,
            micSlash = false,
            description = buildDesc("自动亮度", keys.autoBrightness, onText = "已开启", offText = "已关闭"),
        )
        micKey.render(
            key = keys.mic,
            micSlash = keys.micShowSlash,
            description = if (keys.mic.lit) "眼镜麦克风，收音中" else "眼镜麦克风，已关闭",
        )
        headUpKey.render(
            key = keys.headUp,
            micSlash = false,
            description = buildDesc("抬头显示", keys.headUp, onText = "已开启", offText = "已关闭"),
        )
        displayPowerKey.render(
            key = keys.displayPower,
            micSlash = false,
            description = when {
                !keys.displayPower.enabled -> "屏幕开关，未连接"
                keys.displayPower.lit -> "屏幕开关，亮屏中，点按息屏"
                keys.displayOffRaw == true -> "屏幕开关，已息屏，点按唤醒"
                else -> "屏幕开关，状态未知，点按唤醒"
            },
        )
    }

    private fun buildDesc(name: String, key: HardwareKeyUi, onText: String, offText: String): String =
        when {
            !key.enabled -> "$name，未连接"
            key.lit -> "$name，$onText"
            key.rawValue == false -> "$name，$offText"
            else -> "$name，状态未知"
        }

    /**
     * 单个纯图标圆柱键（无额外状态点，状态完全由键体点亮/暗灰凹陷表达）：
     * - 平滑渐变键体色、实体底影色与图标色；
     * - 按压时实体键帽顺滑下沉入底影并带弹性回弹与轻触觉震动。
     */
    private class CylindricalKeyView(
        context: Context,
        private val icon: HardwareIcon,
        private val iconSizeDp: Float,
        private val litBg: Int,
        private val litShadow: Int,
        private val litIconColor: Int,
    ) : View(context) {

        private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val facePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dpF(context, 1f)
        }
        private val shadowRect = RectF()
        private val faceRect = RectF()
        private val iconBounds = RectF()

        private var initialized = false
        private var targetLit = false
        private var litProgress = 0f
        private var pressProgress = 0f
        private var showMicSlash = true

        private var litAnimator: ValueAnimator? = null
        private var pressAnimator: ValueAnimator? = null

        init {
            isClickable = true
            isFocusable = true
        }

        fun render(key: HardwareKeyUi, micSlash: Boolean, description: String) {
            isEnabled = key.enabled
            val targetAlpha = if (key.enabled) 1f else 0.34f
            if (!initialized || !TactileMotion.animationsEnabled()) {
                alpha = targetAlpha
            } else if (alpha != targetAlpha) {
                animate().alpha(targetAlpha).setDuration(180L).setInterpolator(TactileMotion.EASE_OUT_EXPO).start()
            }
            contentDescription = description
            showMicSlash = micSlash

            val visualLit = key.enabled && key.lit
            if (!initialized) {
                initialized = true
                targetLit = visualLit
                litProgress = if (visualLit) 1f else 0f
                invalidate()
                return
            }

            if (targetLit != visualLit) {
                targetLit = visualLit
                animateLit(if (visualLit) 1f else 0f)
            } else {
                invalidate()
            }
        }

        private fun animateLit(target: Float) {
            litAnimator?.cancel()
            if (!TactileMotion.animationsEnabled()) {
                litProgress = target
                invalidate()
                return
            }
            litAnimator = ValueAnimator.ofFloat(litProgress, target).apply {
                duration = TactileMotion.STATE_MORPH_MS
                interpolator = TactileMotion.EASE_OUT_EXPO
                addUpdateListener { anim ->
                    litProgress = anim.animatedValue as Float
                    invalidate()
                }
                start()
            }
        }

        private fun animatePress(down: Boolean) {
            val target = if (down) 1f else 0f
            pressAnimator?.cancel()
            if (!TactileMotion.animationsEnabled()) {
                pressProgress = target
                invalidate()
                return
            }
            pressAnimator = ValueAnimator.ofFloat(pressProgress, target).apply {
                duration = if (down) TactileMotion.PRESS_DOWN_MS else TactileMotion.PRESS_UP_MS
                interpolator = if (down) TactileMotion.EASE_OUT_EXPO else TactileMotion.SPRING_RELEASE
                addUpdateListener { anim ->
                    pressProgress = anim.animatedValue as Float
                    invalidate()
                }
                start()
            }
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (isEnabled) {
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        TactileMotion.performKeyTap(this)
                        animatePress(true)
                    }

                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        animatePress(false)
                    }
                }
            }
            return super.onTouchEvent(event)
        }

        override fun onDetachedFromWindow() {
            litAnimator?.cancel()
            pressAnimator?.cancel()
            super.onDetachedFromWindow()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return

            val shadowPx = dpF(context, Dimens.SHADOW_KEY_DP)
            val travelPx = dpF(context, 2.2f) * pressProgress.coerceIn(0f, 1.15f)
            val faceH = (h - shadowPx).coerceAtLeast(1f)
            val radius = faceH / 2f

            // 1. 实体圆柱底影
            shadowPaint.color = TactileMotion.lerpColor(Colors.KEY_OFF_SHADOW, litShadow, litProgress)
            shadowRect.set(0f, shadowPx, w, h)
            canvas.drawRoundRect(shadowRect, radius, radius, shadowPaint)

            // 2. 实体键帽（按压时整体顺滑下沉入底影）
            val insetX = dpF(context, 0.4f) * pressProgress.coerceIn(0f, 1f)
            facePaint.color = TactileMotion.lerpColor(Colors.KEY_OFF_BG, litBg, litProgress)
            faceRect.set(insetX, travelPx, w - insetX, faceH + travelPx)
            canvas.drawRoundRect(faceRect, radius, radius, facePaint)

            // 3. 极克制的键帽高光细边（强化精密冲压质感）
            val rimAlpha = (18 + 26 * litProgress).roundToInt().coerceIn(0, 64)
            rimPaint.color = (rimAlpha shl 24) or 0x00FFFFFF
            val halfStroke = rimPaint.strokeWidth / 2f
            canvas.drawRoundRect(
                faceRect.left + halfStroke,
                faceRect.top + halfStroke,
                faceRect.right - halfStroke,
                faceRect.bottom - halfStroke,
                radius,
                radius,
                rimPaint,
            )

            // 4. 居中矢量图标随键帽同步下沉与变色
            val size = dpF(context, iconSizeDp)
            val cx = w / 2f
            val cy = faceRect.centerY()
            iconBounds.set(cx - size / 2f, cy - size / 2f, cx + size / 2f, cy + size / 2f)
            val tint = TactileMotion.lerpColor(Colors.KEY_OFF_TEXT, litIconColor, litProgress)
            IndustrialTheme.drawHardwareIcon(
                canvas = canvas,
                bounds = iconBounds,
                icon = icon,
                color = tint,
                micMutedSlash = showMicSlash,
            )
        }
    }
}
