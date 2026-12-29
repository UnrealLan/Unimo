package io.github.yingdu.ui.theme

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Outline
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.view.animation.OvershootInterpolator
import android.view.animation.PathInterpolator
import android.widget.TextView
import io.github.yingdu.ui.theme.IndustrialTheme.dpF
import kotlin.math.roundToInt

/**
 * Unimo V12 工业触控动效与物理手感工具集（纯 Android Platform API，零第三方依赖）：
 * - 统一微下沉 + 轻回弹按压物理反馈（`attachTactilePress`）；
 * - 统一轻震动挡位刻度与点击触觉反馈（尊重系统触觉设置）；
 * - 统一页面推入/弹出、抽屉滑入/滑出与浮层胶囊过渡曲线；
 * - 提供圆角裁剪与柔和涟漪，彻底消除硬切闪烁与直角越界溢出。
 */
object TactileMotion {

    /** 极速收敛指数缓出：用于页面转场、抽屉展开与进度追随。 */
    val EASE_OUT_EXPO: PathInterpolator = PathInterpolator(0.16f, 1f, 0.3f, 1f)

    /** 丝滑五次缓出：用于滑块回正与界面淡入。 */
    val EASE_OUT_QUINT: PathInterpolator = PathInterpolator(0.22f, 1f, 0.36f, 1f)

    /** 机械键帽弹起微过冲：用于实体按钮与卡带松手回弹。 */
    val SPRING_RELEASE: OvershootInterpolator = OvershootInterpolator(1.35f)

    const val PRESS_DOWN_MS = 75L
    const val PRESS_UP_MS = 185L
    const val PAGE_PUSH_MS = 260L
    const val PAGE_POP_MS = 225L
    const val SHEET_ENTER_MS = 280L
    const val SHEET_EXIT_MS = 190L
    const val TOAST_ENTER_MS = 220L
    const val TOAST_EXIT_MS = 175L
    const val STATE_MORPH_MS = 220L

    fun animationsEnabled(): Boolean = ValueAnimator.areAnimatorsEnabled()

    /** 细微刻度震动（亮度 16 档 / 视场 11 档切档手感）。 */
    fun performDetentTick(view: View) {
        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
    }

    /** 实体键按下/切换确认震动。 */
    fun performKeyTap(view: View) {
        view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
    }

    /**
     * 为实体按钮、卡带、胶囊挂接统一机械下沉与弹性回弹反馈。
     * 不消费事件（返回 `false`），与原生 `OnClickListener` 及 `state_pressed` 完全兼容。
     */
    @SuppressLint("ClickableViewAccessibility")
    fun attachTactilePress(
        view: View,
        pressTranslationDp: Float = 1.6f,
        pressScale: Float = 0.976f,
        hapticOnDown: Boolean = true,
        onPressChange: ((pressed: Boolean) -> Unit)? = null,
    ) {
        val pressShiftPx = dpF(view.context, pressTranslationDp)
        view.setOnTouchListener { v, event ->
            if (!v.isEnabled) return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (hapticOnDown) performKeyTap(v)
                    onPressChange?.invoke(true)
                    v.animate().cancel()
                    if (animationsEnabled()) {
                        v.animate()
                            .scaleX(pressScale)
                            .scaleY(pressScale)
                            .translationY(pressShiftPx)
                            .setDuration(PRESS_DOWN_MS)
                            .setInterpolator(EASE_OUT_EXPO)
                            .start()
                    } else {
                        v.scaleX = pressScale
                        v.scaleY = pressScale
                        v.translationY = pressShiftPx
                    }
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    onPressChange?.invoke(false)
                    v.animate().cancel()
                    if (animationsEnabled()) {
                        v.animate()
                            .scaleX(1f)
                            .scaleY(1f)
                            .translationY(0f)
                            .setDuration(PRESS_UP_MS)
                            .setInterpolator(SPRING_RELEASE)
                            .start()
                    } else {
                        v.scaleX = 1f
                        v.scaleY = 1f
                        v.translationY = 0f
                    }
                }
            }
            false
        }
    }

    /** 为列表行生成带原生水波纹的柔和按压背景，需配合容器圆角裁剪使用。 */
    fun rippleRowDrawable(
        rippleColor: Int = 0x1A181C20,
        normalBackground: Drawable? = null,
    ): Drawable = RippleDrawable(
        ColorStateList.valueOf(rippleColor),
        normalBackground,
        ColorDrawable(Color.WHITE),
    )

    /** 为圆角行/按钮生成带圆角遮罩的原生水波纹背景。 */
    fun roundedRippleDrawable(
        content: Drawable,
        radiusPx: Float,
        rippleColor: Int = 0x1C181C20,
    ): Drawable {
        val mask = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
            setColor(Color.WHITE)
        }
        return RippleDrawable(ColorStateList.valueOf(rippleColor), content, mask)
    }

    /** 让圆角卡片容器严格裁剪内部子项与按压涟漪，避免直角边溢出圆角。 */
    fun applyRoundedClip(view: View, radiusDp: Float) {
        val radiusPx = dpF(view.context, radiusDp)
        view.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, outline: Outline) {
                outline.setRoundRect(0, 0, v.width, v.height, radiusPx)
            }
        }
        view.clipToOutline = true
    }

    /** 平滑展示/隐藏 HUD 右上角微胶囊（`× 退出` / `× 取消重发`）。 */
    fun animatePillVisibility(view: View, visible: Boolean) {
        val currentlyVisible = view.visibility == View.VISIBLE && view.alpha > 0.01f
        val targetTag = if (visible) 1 else 0
        if (view.tag == targetTag && currentlyVisible == visible) return
        view.tag = targetTag
        view.animate().cancel()

        if (!animationsEnabled()) {
            view.visibility = if (visible) View.VISIBLE else View.GONE
            view.alpha = if (visible) 1f else 0f
            view.scaleX = 1f
            view.scaleY = 1f
            return
        }

        if (visible) {
            if (view.visibility != View.VISIBLE) {
                view.alpha = 0f
                view.scaleX = 0.86f
                view.scaleY = 0.86f
                view.visibility = View.VISIBLE
            }
            view.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(175L)
                .setInterpolator(EASE_OUT_EXPO)
                .start()
        } else {
            if (view.visibility != View.VISIBLE) return
            view.animate()
                .alpha(0f)
                .scaleX(0.88f)
                .scaleY(0.88f)
                .setDuration(135L)
                .setInterpolator(EASE_OUT_QUINT)
                .withEndAction {
                    if (view.tag == 0) {
                        view.visibility = View.GONE
                        view.scaleX = 1f
                        view.scaleY = 1f
                    }
                }
                .start()
        }
    }

    /** 顶部反馈胶囊柔和滑入（已展示时轻弹更新文案）。 */
    fun animateToastShow(pill: TextView, message: CharSequence) {
        val wasVisible = pill.visibility == View.VISIBLE && pill.alpha > 0.5f
        pill.text = message
        pill.animate().cancel()
        if (!animationsEnabled()) {
            pill.visibility = View.VISIBLE
            pill.alpha = 1f
            pill.translationY = 0f
            pill.scaleX = 1f
            pill.scaleY = 1f
            return
        }
        val liftPx = dpF(pill.context, 14f)
        if (!wasVisible) {
            pill.visibility = View.VISIBLE
            pill.alpha = 0f
            pill.translationY = -liftPx
            pill.scaleX = 0.92f
            pill.scaleY = 0.92f
            pill.animate()
                .alpha(1f)
                .translationY(0f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(TOAST_ENTER_MS)
                .setInterpolator(EASE_OUT_EXPO)
                .start()
        } else {
            pill.scaleX = 0.96f
            pill.scaleY = 0.96f
            pill.animate()
                .alpha(1f)
                .translationY(0f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(150L)
                .setInterpolator(SPRING_RELEASE)
                .start()
        }
    }

    /** 顶部反馈胶囊柔和上浮消隐。 */
    fun animateToastHide(pill: TextView) {
        if (pill.visibility != View.VISIBLE) return
        pill.animate().cancel()
        if (!animationsEnabled()) {
            pill.visibility = View.GONE
            return
        }
        val liftPx = dpF(pill.context, 10f)
        pill.animate()
            .alpha(0f)
            .translationY(-liftPx)
            .scaleX(0.94f)
            .scaleY(0.94f)
            .setDuration(TOAST_EXIT_MS)
            .setInterpolator(EASE_OUT_QUINT)
            .withEndAction {
                pill.visibility = View.GONE
                pill.translationY = 0f
                pill.scaleX = 1f
                pill.scaleY = 1f
            }
            .start()
    }

    /** 零分配 ARGB 颜色线性插值，适用于高频 `Canvas.onDraw`。 */
    fun lerpColor(from: Int, to: Int, fraction: Float): Int {
        val t = fraction.coerceIn(0f, 1f)
        val a0 = Color.alpha(from)
        val r0 = Color.red(from)
        val g0 = Color.green(from)
        val b0 = Color.blue(from)
        val a1 = Color.alpha(to)
        val r1 = Color.red(to)
        val g1 = Color.green(to)
        val b1 = Color.blue(to)
        return Color.argb(
            (a0 + (a1 - a0) * t).roundToInt(),
            (r0 + (r1 - r0) * t).roundToInt(),
            (g0 + (g1 - g0) * t).roundToInt(),
            (b0 + (b1 - b0) * t).roundToInt(),
        )
    }

    fun lerpFloat(from: Float, to: Float, fraction: Float): Float =
        from + (to - from) * fraction.coerceIn(0f, 1f)
}
