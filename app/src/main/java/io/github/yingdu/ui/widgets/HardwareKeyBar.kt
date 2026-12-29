package io.github.yingdu.ui.widgets

import android.content.Context
import android.graphics.Canvas
import android.graphics.RectF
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
        val keyHeight = dp(context, 39f) // 36dp 键面 + 3dp 实体底影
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

    /** 单个纯图标圆柱键（无额外状态点，状态完全由键体点亮/暗灰凹陷表达）。 */
    private class CylindricalKeyView(
        context: Context,
        private val icon: HardwareIcon,
        private val iconSizeDp: Float,
        private val litBg: Int,
        private val litShadow: Int,
        private val litIconColor: Int,
    ) : View(context) {

        private val iconBounds = RectF()
        private var lastLit: Boolean? = null
        private var currentLit: Boolean = false
        private var showMicSlash: Boolean = true

        init {
            isClickable = true
            isFocusable = true
        }

        fun render(key: HardwareKeyUi, micSlash: Boolean, description: String) {
            isEnabled = key.enabled
            alpha = if (key.enabled) 1f else 0.34f
            contentDescription = description

            val visualLit = key.enabled && key.lit
            if (lastLit != visualLit) {
                lastLit = visualLit
                currentLit = visualLit
                background = IndustrialTheme.tactileButtonDrawable(
                    context = context,
                    fillColor = if (visualLit) litBg else Colors.KEY_OFF_BG,
                    shadowColor = if (visualLit) litShadow else Colors.KEY_OFF_SHADOW,
                    radiusDp = Dimens.PILL_RADIUS_DP,
                    shadowOffsetDp = Dimens.SHADOW_KEY_DP,
                    pressOffsetDp = 2f,
                )
            }
            if (showMicSlash != micSlash) {
                showMicSlash = micSlash
            }
            invalidate()
        }

        override fun drawableStateChanged() {
            super.drawableStateChanged()
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val shadowPx = dpF(context, Dimens.SHADOW_KEY_DP)
            val pressShift = if (isPressed && isEnabled) dpF(context, 2f) else 0f
            val size = dpF(context, iconSizeDp)
            val cx = w / 2f
            val cy = (h - shadowPx) / 2f + pressShift
            iconBounds.set(cx - size / 2f, cy - size / 2f, cx + size / 2f, cy + size / 2f)
            val tint = if (currentLit) litIconColor else Colors.KEY_OFF_TEXT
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
