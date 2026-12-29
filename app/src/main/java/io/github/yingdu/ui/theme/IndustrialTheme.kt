package io.github.yingdu.ui.theme

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.StateListDrawable
import io.github.yingdu.appcore.SymbolIcon
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Industrial Tactile (Teenage Engineering × Braun) V12 视觉系统。
 * 仅依赖 Android 平台绘制 API，提供色板、字阶、机械偏移投影 Drawable 与矢量图标绘制。
 */
object IndustrialTheme {

    object Colors {
        // 暖沙机身与浅槽
        const val SANDSTONE_BG = 0xFFEAE7E0.toInt()
        const val SURFACE_TROUGH = 0xFFF1EEE7.toInt()
        const val DIVIDER = 0xFFDBD6CC.toInt()
        const val DIVIDER_SOFT = 0xFFE2DDD3.toInt()
        const val STAGE_BORDER = 0xFFDFDAD0.toInt()

        // 哑光米白卡带与控件
        const val CARD_BG = 0xFFF8F6F1.toInt()
        const val CARD_BORDER = 0xFFCCC6BA.toInt()
        const val CARD_SHADOW = 0xFFC7C1B5.toInt()
        const val CAP_OFF_BG = 0xFFDDD9D0.toInt()
        const val CAP_OFF_BORDER = 0xFFC5BFB3.toInt()
        const val CAP_SHADOW = 0xFFBFB9AD.toInt()
        const val SYS_BTN_BORDER = 0xFFC6C0B4.toInt()
        const val SYS_BTN_SHADOW = 0xFFC4BEB2.toInt()
        const val DECK_SHADOW = 0xFFC5C0B4.toInt()
        const val GRILLE_DOT = 0xFF77736A.toInt()
        const val HOLE_INACTIVE = 0xFFDCD6CA.toInt()
        const val SWITCH_DOT_OFF = 0xFFD2CCC0.toInt()

        // 炭黑机身与 HUD 面板
        const val CHARCOAL = 0xFF1A1E22.toInt()
        const val CHARCOAL_DEEP = 0xFF111417.toInt()
        const val CHARCOAL_LOG = 0xFF161A1E.toInt()
        const val CHARCOAL_BORDER = 0xFF2A3036.toInt()
        const val LED_OFF = 0xFF272D33.toInt()
        const val KEY_OFF_BG = 0xFF30363C.toInt()
        const val KEY_OFF_TEXT = 0xFF8E98A1.toInt()
        const val KEY_OFF_SHADOW = 0xFF101215.toInt()
        const val HUD_BG_TOP = 0xFF06100A.toInt()
        const val HUD_BG_BOTTOM = 0xFF040906.toInt()
        const val HUD_BG_OFF = 0xFF090C0E.toInt()
        const val HUD_BORDER_ON = 0x3844FF9B
        const val HUD_BORDER_OFF = 0x1AFFFFFF
        const val HUD_QUIT_BG = 0xD61A1210.toInt()
        const val HUD_QUIT_BORDER = 0x6BFF7648
        const val HUD_QUIT_TEXT = 0xFFFF9470.toInt()

        // 文本层级
        const val INK_PRIMARY = 0xFF181C20.toInt()
        const val INK_BODY = 0xFF191C1F.toInt()
        const val INK_ICON = 0xFF1C2025.toInt()
        const val INK_SECONDARY = 0xFF5C5850.toInt()
        const val INK_MUTED = 0xFF79746A.toInt()
        const val INK_FAINT = 0xFF958F84.toInt()
        const val INK_ON_DARK = 0xFFFAF8F4.toInt()
        const val INK_ON_DARK_SOFT = 0xFFF7F4ED.toInt()
        const val INK_ON_DARK_MUTED = 0xFF8A95A0.toInt()
        const val HUD_TEXT_OFF = 0xFF546672.toInt()

        // 功能高亮
        const val SIGNAL_ORANGE = 0xFFFF551A.toInt()
        const val SIGNAL_ORANGE_SHADOW = 0xFF9B2A05.toInt()
        const val SIGNAL_ORANGE_SOFT = 0xFFFF7648.toInt()
        const val LED_ORANGE = 0xFFFF6B35.toInt()
        const val OCHRE_YELLOW = 0xFFE8A828.toInt()
        const val OCHRE_YELLOW_SHADOW = 0xFF95670B.toInt()
        const val OCHRE_FILL_TRANSLUCENT = 0x57E8A828
        const val ALERT_RED = 0xFFDF3226.toInt()
        const val ALERT_RED_SHADOW = 0xFF8B1911.toInt()
        const val AUTO_BRI_ON_BG = 0xFFE2DED4.toInt()
        const val AUTO_BRI_ON_SHADOW = 0xFF8F8B82.toInt()
        const val RETRY_AMBER = 0xFFF5A623.toInt()
        const val LED_OFF_DOT = 0xFF9C978D.toInt()
        const val WHITE = Color.WHITE

        // 波导磷光绿与 2bpp 四阶灰
        const val WAVEGUIDE_GREEN = 0xFF44FF97.toInt()
        const val WAVEGUIDE_GREEN_BRIGHT = 0xFF4DFF9E.toInt() // 2bpp level 0
        const val WAVEGUIDE_GREEN_MID = 0xFF2AD07A.toInt()    // 2bpp level 1
        const val WAVEGUIDE_GREEN_DIM = 0xFF14633A.toInt()    // 2bpp level 2
        const val WAVEGUIDE_GREEN_DARK = 0xFF050C08.toInt()   // 2bpp level 3
        const val WAVEGUIDE_LOG = 0xFF7BF8B7.toInt()
        const val LED_GREEN = 0xFF46FF9A.toInt()
        const val HUD_ACTIVE_ICON = 0xFF52FFA4.toInt()
        const val HUD_TOP_GREEN = 0xFF2AC674.toInt()
        const val HUD_FOOT_GREEN = 0xFF219E5B.toInt()

        // 2D 光路视锥
        const val FRUSTUM_RAY = 0xFF837D71.toInt()
        const val FRUSTUM_RAY_SOFT = 0xFFC5BEB0.toInt()
        const val FRUSTUM_RAIL = 0xFFBFB8AA.toInt()
        const val FRUSTUM_TICK_MAJOR = 0xFF787268.toInt()
        const val FRUSTUM_TICK_MINOR = 0xFFBDB6A8.toInt()
        const val FRUSTUM_LABEL = 0xFF868075.toInt()
        const val FRUSTUM_DISABLED_FILL = 0x29969188
        const val FRUSTUM_DISABLED_STROKE = 0xFF9C968C.toInt()
        const val FRUSTUM_DISABLED_DOT = 0xFFA9A398.toInt()
        const val FRUSTUM_DOT_GRID = 0x161A1E22
    }

    object Type {
        const val WORDMARK_SP = 16f
        const val SUB_TITLE_SP = 15.5f
        const val HUD_TITLE_SP = 15f
        const val TILE_TITLE_SP = 14f
        const val MENU_TITLE_SP = 13.5f
        const val BODY_SP = 12.5f
        const val MONO_LABEL_SP = 11.5f
        const val MONO_BADGE_SP = 11f
        const val MONO_TINY_SP = 10f
        const val MONO_MICRO_SP = 9.5f

        val SANS_BOLD: Typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        val MONO_BOLD: Typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        val MONO_REGULAR: Typeface = Typeface.MONOSPACE
    }

    object Dimens {
        const val DECK_RADIUS_DP = 20f
        const val CARD_RADIUS_DP = 17f
        const val STAGE_RADIUS_DP = 14f
        const val POP_RADIUS_DP = 14f
        const val BACK_RADIUS_DP = 11f
        const val METER_RADIUS_DP = 10f
        const val HUD_RADIUS_DP = 10f
        const val ICON_BOX_RADIUS_DP = 8f
        const val PILL_RADIUS_DP = 999f

        const val SHADOW_DECK_DP = 4f
        const val SHADOW_CARD_DP = 3f
        const val SHADOW_KEY_DP = 3f
        const val SHADOW_CAP_DP = 2f
        const val BORDER_DP = 1.5f
    }

    fun dp(context: Context, value: Float): Int =
        (value * context.resources.displayMetrics.density).roundToInt()

    fun dpF(context: Context, value: Float): Float =
        value * context.resources.displayMetrics.density

    /** 圆角矩形平面背景（无投影）。 */
    fun roundedRectDrawable(
        context: Context,
        fillColor: Int,
        radiusDp: Float,
        strokeColor: Int? = null,
        strokeDp: Float = Dimens.BORDER_DP,
    ): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = dpF(context, radiusDp)
        setColor(fillColor)
        if (strokeColor != null && strokeDp > 0f) {
            setStroke(dp(context, strokeDp).coerceAtLeast(1), strokeColor)
        }
    }

    /** 机械偏移实体投影面板：底层实色偏移阴影 + 顶层实体面板。 */
    fun tactilePanelDrawable(
        context: Context,
        fillColor: Int,
        shadowColor: Int,
        radiusDp: Float,
        shadowOffsetDp: Float = Dimens.SHADOW_CARD_DP,
        strokeColor: Int? = null,
        strokeDp: Float = Dimens.BORDER_DP,
    ): Drawable {
        val offsetPx = dp(context, shadowOffsetDp).coerceAtLeast(1)
        val shadow = roundedRectDrawable(context, shadowColor, radiusDp)
        val face = roundedRectDrawable(context, fillColor, radiusDp, strokeColor, strokeDp)
        return LayerDrawable(arrayOf(shadow, face)).apply {
            setLayerInset(0, 0, offsetPx, 0, 0)
            setLayerInset(1, 0, 0, 0, offsetPx)
        }
    }

    /** 带按压机械下沉反馈的实体键 Drawable（正常带实体底影，按下沉到底影位置）。 */
    fun tactileButtonDrawable(
        context: Context,
        fillColor: Int,
        shadowColor: Int,
        radiusDp: Float = Dimens.PILL_RADIUS_DP,
        shadowOffsetDp: Float = Dimens.SHADOW_KEY_DP,
        strokeColor: Int? = null,
        strokeDp: Float = Dimens.BORDER_DP,
        pressOffsetDp: Float = (shadowOffsetDp - 1f).coerceAtLeast(1f),
    ): Drawable {
        val offsetPx = dp(context, shadowOffsetDp).coerceAtLeast(1)
        val pressPx = dp(context, pressOffsetDp).coerceIn(1, offsetPx)
        val normal = tactilePanelDrawable(
            context = context,
            fillColor = fillColor,
            shadowColor = shadowColor,
            radiusDp = radiusDp,
            shadowOffsetDp = shadowOffsetDp,
            strokeColor = strokeColor,
            strokeDp = strokeDp,
        )
        val pressedShadow = roundedRectDrawable(context, shadowColor, radiusDp)
        val pressedFace = roundedRectDrawable(context, fillColor, radiusDp, strokeColor, strokeDp)
        val pressed = LayerDrawable(arrayOf(pressedShadow, pressedFace)).apply {
            setLayerInset(0, 0, offsetPx, 0, 0)
            setLayerInset(1, 0, pressPx, 0, offsetPx - pressPx)
        }
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), pressed)
            addState(intArrayOf(), normal)
        }
    }

    enum class HardwareIcon {
        AUTO_BRIGHTNESS,
        MIC,
        HEAD_UP,
        DISPLAY_POWER,
    }

    enum class SystemIcon {
        GEAR,
        BACK,
        SUN_SMALL,
        CHEVRON_RIGHT,
        EYE,
        GLASSES,
        DOCUMENT,
        INFO,
        REFRESH,
        TERMINAL,
    }

    /** 将基于 24×24 或 36×36 坐标系的 Canvas 矢量绘图封装为独立 Drawable。 */
    fun vectorDrawable(
        context: Context,
        sizeDp: Float,
        color: Int,
        drawer: (Canvas, RectF, Int) -> Unit,
    ): Drawable {
        val sizePx = dp(context, sizeDp).coerceAtLeast(1)
        return object : Drawable() {
            private var currentAlpha = 255

            override fun getIntrinsicWidth(): Int = sizePx
            override fun getIntrinsicHeight(): Int = sizePx

            override fun draw(canvas: Canvas) {
                val b = bounds
                if (b.isEmpty) return
                val tinted = applyAlpha(color, currentAlpha)
                val rect = RectF(b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.bottom.toFloat())
                val save = canvas.save()
                drawer(canvas, rect, tinted)
                canvas.restoreToCount(save)
            }

            override fun setAlpha(alpha: Int) {
                currentAlpha = alpha.coerceIn(0, 255)
                invalidateSelf()
            }

            override fun setColorFilter(colorFilter: ColorFilter?) = Unit

            @Deprecated("Deprecated in Java")
            override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
        }
    }

    /** 绘制 HUD 四枚纯图标硬件键（24×24 视口）。 */
    fun drawHardwareIcon(
        canvas: Canvas,
        bounds: RectF,
        icon: HardwareIcon,
        color: Int,
        micMutedSlash: Boolean = true,
    ) {
        val scale = minOf(bounds.width(), bounds.height()) / 24f
        val dx = bounds.left + (bounds.width() - 24f * scale) / 2f
        val dy = bounds.top + (bounds.height() - 24f * scale) / 2f
        canvas.save()
        canvas.translate(dx, dy)
        canvas.scale(scale, scale)
        val stroke = strokePaint(color, width = 2.2f)
        when (icon) {
            HardwareIcon.AUTO_BRIGHTNESS -> {
                stroke.strokeWidth = 2.1f
                // 8 条太阳短射线
                canvas.drawLine(12f, 2f, 12f, 4f, stroke)
                canvas.drawLine(12f, 20f, 12f, 22f, stroke)
                canvas.drawLine(4.93f, 4.93f, 6.34f, 6.34f, stroke)
                canvas.drawLine(17.66f, 17.66f, 19.07f, 19.07f, stroke)
                canvas.drawLine(2f, 12f, 4f, 12f, stroke)
                canvas.drawLine(20f, 12f, 22f, 12f, stroke)
                canvas.drawLine(4.93f, 19.07f, 6.34f, 17.66f, stroke)
                canvas.drawLine(17.66f, 6.34f, 19.07f, 4.93f, stroke)
                // 中心字母 A
                val aPath = Path().apply {
                    moveTo(9.5f, 15.2f)
                    lineTo(12f, 8.8f)
                    lineTo(14.5f, 15.2f)
                }
                canvas.drawPath(aPath, stroke)
                canvas.drawLine(10.3f, 13.4f, 13.7f, 13.4f, stroke)
            }

            HardwareIcon.MIC -> {
                stroke.strokeWidth = 2.2f
                canvas.drawRoundRect(RectF(9f, 3f, 15f, 13f), 3f, 3f, stroke)
                canvas.drawArc(RectF(5f, 4f, 19f, 18f), 0f, 180f, false, stroke)
                canvas.drawLine(12f, 18f, 12f, 21f, stroke)
                canvas.drawLine(9f, 21f, 15f, 21f, stroke)
                if (micMutedSlash) {
                    stroke.strokeWidth = 2.3f
                    canvas.drawLine(4f, 4f, 20f, 20f, stroke)
                }
            }

            HardwareIcon.HEAD_UP -> {
                stroke.strokeWidth = 2.5f
                canvas.drawLine(12f, 19f, 12f, 5f, stroke)
                val arrow = Path().apply {
                    moveTo(6f, 11f)
                    lineTo(12f, 5f)
                    lineTo(18f, 11f)
                }
                canvas.drawPath(arrow, stroke)
            }

            HardwareIcon.DISPLAY_POWER -> {
                stroke.strokeWidth = 2.4f
                canvas.drawArc(RectF(3f, 3f, 21f, 21f), -45f, 270f, false, stroke)
                canvas.drawLine(12f, 2f, 12f, 12f, stroke)
            }
        }
        canvas.restore()
    }

    /** 绘制 Braun 符号卡带大图标（36×36 视口）。 */
    fun drawSymbolIcon(canvas: Canvas, bounds: RectF, icon: SymbolIcon, color: Int) {
        val scale = minOf(bounds.width(), bounds.height()) / 36f
        val dx = bounds.left + (bounds.width() - 36f * scale) / 2f
        val dy = bounds.top + (bounds.height() - 36f * scale) / 2f
        canvas.save()
        canvas.translate(dx, dy)
        canvas.scale(scale, scale)
        val stroke = strokePaint(color, width = 2.2f)
        when (icon) {
            SymbolIcon.HELLO -> {
                val bubble = Path().apply {
                    moveTo(10f, 6f)
                    lineTo(26f, 6f)
                    arcTo(RectF(22f, 6f, 30f, 14f), -90f, 90f, false)
                    lineTo(30f, 21f)
                    arcTo(RectF(22f, 17f, 30f, 25f), 0f, 90f, false)
                    lineTo(14f, 25f)
                    lineTo(6f, 30f)
                    lineTo(6f, 10f)
                    arcTo(RectF(6f, 6f, 14f, 14f), 180f, 90f, false)
                    close()
                }
                canvas.drawPath(bubble, stroke)
                canvas.drawLine(13f, 14f, 23f, 14f, stroke)
                canvas.drawLine(13f, 19f, 19f, 19f, stroke)
            }

            SymbolIcon.TEST_PATTERN -> {
                stroke.strokeWidth = 2.1f
                canvas.drawRoundRect(RectF(5f, 7f, 31f, 29f), 3f, 3f, stroke)
                val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
                fill.color = applyAlpha(color, (0.25f * 255).roundToInt())
                canvas.drawRect(9f, 13f, 14f, 23f, fill)
                fill.color = applyAlpha(color, (0.58f * 255).roundToInt())
                canvas.drawRect(15.5f, 13f, 20.5f, 23f, fill)
                fill.color = color
                canvas.drawRect(22f, 13f, 27f, 23f, fill)
            }

            SymbolIcon.CHECKLIST -> {
                val check = Path().apply {
                    moveTo(7f, 12f)
                    lineTo(10f, 15f)
                    lineTo(15f, 10f)
                }
                canvas.drawPath(check, stroke)
                canvas.drawLine(19f, 12f, 29f, 12f, stroke)
                canvas.drawRoundRect(RectF(7f, 21f, 13f, 27f), 1.5f, 1.5f, stroke)
                canvas.drawLine(19f, 24f, 29f, 24f, stroke)
            }

            SymbolIcon.PROMPTER -> {
                stroke.strokeWidth = 2.4f
                canvas.drawLine(6f, 11f, 30f, 11f, stroke)
                canvas.drawLine(6f, 18f, 24f, 18f, stroke)
                canvas.drawLine(6f, 25f, 17f, 25f, stroke)
            }

            SymbolIcon.BOARD -> {
                canvas.drawRoundRect(RectF(5f, 7f, 16f, 16f), 2f, 2f, stroke)
                canvas.drawRoundRect(RectF(20f, 7f, 31f, 29f), 2f, 2f, stroke)
                canvas.drawRoundRect(RectF(5f, 20f, 16f, 29f), 2f, 2f, stroke)
            }

            SymbolIcon.TRANSLATE -> {
                canvas.drawRoundRect(RectF(13f, 6f, 23f, 21f), 5f, 5f, stroke)
                canvas.drawArc(RectF(9f, 8f, 27f, 26f), 0f, 180f, false, stroke)
                canvas.drawLine(18f, 26f, 18f, 30f, stroke)
                canvas.drawLine(13f, 30f, 23f, 30f, stroke)
            }
        }
        canvas.restore()
    }

    /** 绘制系统顶部栏与设置菜单矢量图标（24×24 视口）。 */
    fun drawSystemIcon(canvas: Canvas, bounds: RectF, icon: SystemIcon, color: Int) {
        val scale = minOf(bounds.width(), bounds.height()) / 24f
        val dx = bounds.left + (bounds.width() - 24f * scale) / 2f
        val dy = bounds.top + (bounds.height() - 24f * scale) / 2f
        canvas.save()
        canvas.translate(dx, dy)
        canvas.scale(scale, scale)
        val stroke = strokePaint(color, width = 2.2f)
        when (icon) {
            SystemIcon.GEAR -> {
                canvas.drawCircle(12f, 12f, 3.2f, stroke)
                canvas.drawCircle(12f, 12f, 6.8f, stroke)
                for (i in 0 until 8) {
                    val angle = Math.toRadians(i * 45.0)
                    val x0 = 12f + (7.2 * cos(angle)).toFloat()
                    val y0 = 12f + (7.2 * sin(angle)).toFloat()
                    val x1 = 12f + (9.6 * cos(angle)).toFloat()
                    val y1 = 12f + (9.6 * sin(angle)).toFloat()
                    canvas.drawLine(x0, y0, x1, y1, stroke)
                }
            }

            SystemIcon.BACK -> {
                stroke.strokeWidth = 2.5f
                val p = Path().apply {
                    moveTo(15f, 18f)
                    lineTo(9f, 12f)
                    lineTo(15f, 6f)
                }
                canvas.drawPath(p, stroke)
            }

            SystemIcon.CHEVRON_RIGHT -> {
                stroke.strokeWidth = 2.2f
                val p = Path().apply {
                    moveTo(9f, 6f)
                    lineTo(15f, 12f)
                    lineTo(9f, 18f)
                }
                canvas.drawPath(p, stroke)
            }

            SystemIcon.SUN_SMALL -> {
                canvas.drawCircle(12f, 12f, 4f, stroke)
                canvas.drawLine(12f, 2f, 12f, 4f, stroke)
                canvas.drawLine(12f, 20f, 12f, 22f, stroke)
                canvas.drawLine(2f, 12f, 4f, 12f, stroke)
                canvas.drawLine(20f, 12f, 22f, 12f, stroke)
            }

            SystemIcon.EYE -> {
                val eye = Path().apply {
                    moveTo(2f, 12f)
                    cubicTo(6f, 5f, 18f, 5f, 22f, 12f)
                    cubicTo(18f, 19f, 6f, 19f, 2f, 12f)
                    close()
                }
                canvas.drawPath(eye, stroke)
                canvas.drawCircle(12f, 12f, 3f, stroke)
            }

            SystemIcon.GLASSES -> {
                canvas.drawCircle(6f, 14f, 3.2f, stroke)
                canvas.drawCircle(18f, 14f, 3.2f, stroke)
                canvas.drawLine(9.2f, 14f, 14.8f, 14f, stroke)
                canvas.drawLine(3.2f, 12.5f, 5.5f, 8f, stroke)
                canvas.drawLine(20.8f, 12.5f, 18.5f, 8f, stroke)
            }

            SystemIcon.DOCUMENT -> {
                val doc = Path().apply {
                    moveTo(14f, 2f)
                    lineTo(6f, 2f)
                    lineTo(6f, 22f)
                    lineTo(18f, 22f)
                    lineTo(18f, 8f)
                    close()
                }
                canvas.drawPath(doc, stroke)
                val fold = Path().apply {
                    moveTo(14f, 2f)
                    lineTo(14f, 8f)
                    lineTo(18f, 8f)
                }
                canvas.drawPath(fold, stroke)
            }

            SystemIcon.INFO -> {
                canvas.drawCircle(12f, 12f, 9f, stroke)
                canvas.drawLine(12f, 11.5f, 12f, 16f, stroke)
                canvas.drawPoint(12f, 8f, stroke)
            }

            SystemIcon.REFRESH -> {
                canvas.drawArc(RectF(3f, 3f, 21f, 21f), 20f, 300f, false, stroke)
                val head = Path().apply {
                    moveTo(21f, 3f)
                    lineTo(21f, 9f)
                    lineTo(15f, 9f)
                }
                canvas.drawPath(head, stroke)
            }

            SystemIcon.TERMINAL -> {
                val prompt = Path().apply {
                    moveTo(4f, 17f)
                    lineTo(10f, 11f)
                    lineTo(4f, 5f)
                }
                canvas.drawPath(prompt, stroke)
                canvas.drawLine(12f, 19f, 20f, 19f, stroke)
            }
        }
        canvas.restore()
    }

    private fun strokePaint(color: Int, width: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        style = Paint.Style.STROKE
        strokeWidth = width
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private fun applyAlpha(color: Int, alpha: Int): Int {
        val baseAlpha = Color.alpha(color)
        val combined = (baseAlpha * alpha) / 255
        return (combined shl 24) or (color and 0x00FFFFFF)
    }
}
