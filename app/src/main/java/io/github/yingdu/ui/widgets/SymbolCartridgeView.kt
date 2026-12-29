package io.github.yingdu.ui.widgets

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

/**
 * Braun 工业符号卡带视图（零说明长文案）：
 * - 顶部：编号（01 / 02 / 03…）+ 实体状态指示孔；
 * - 中央：36×36 工业矢量符号；
 * - 底部：极简短名 + 右下角通道/行为标记（→ / 2bpp / LIST）；
 * - 激活态反黑机身 + 信号橙实体底影 + 波导绿亮灯；再次点按由上层协调器直接退出显示。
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

    private var lastRunning: Boolean? = null

    init {
        orientation = VERTICAL
        isClickable = true
        isFocusable = true
        minimumHeight = dp(context, 132f)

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

        render(running = false, enabled = false)
    }

    fun render(running: Boolean, enabled: Boolean) {
        val visualRunning = enabled && running
        alpha = if (enabled) 1f else 0.44f

        if (lastRunning != visualRunning) {
            lastRunning = visualRunning
            val shadowDp = if (visualRunning) 4f else Dimens.SHADOW_CARD_DP
            background = if (visualRunning) {
                IndustrialTheme.tactileButtonDrawable(
                    context = context,
                    fillColor = Colors.CHARCOAL,
                    shadowColor = Colors.SIGNAL_ORANGE,
                    radiusDp = Dimens.CARD_RADIUS_DP,
                    shadowOffsetDp = shadowDp,
                    strokeColor = Colors.CHARCOAL,
                    strokeDp = Dimens.BORDER_DP,
                    pressOffsetDp = 2f,
                )
            } else {
                IndustrialTheme.tactileButtonDrawable(
                    context = context,
                    fillColor = Colors.CARD_BG,
                    shadowColor = Colors.CARD_SHADOW,
                    radiusDp = Dimens.CARD_RADIUS_DP,
                    shadowOffsetDp = shadowDp,
                    strokeColor = Colors.CARD_BORDER,
                    strokeDp = Dimens.BORDER_DP,
                    pressOffsetDp = 2f,
                )
            }
            setPadding(
                dp(context, 13f),
                dp(context, 12f),
                dp(context, 13f),
                dp(context, 11f + shadowDp),
            )
            slotLabel.setTextColor(if (visualRunning) Colors.INK_ON_DARK_MUTED else Colors.INK_FAINT)
            titleLabel.setTextColor(if (visualRunning) Colors.INK_ON_DARK else Colors.INK_PRIMARY)
            glyphLabel.setTextColor(if (visualRunning) Colors.SIGNAL_ORANGE_SOFT else Colors.INK_FAINT)
            symbolView.setTintColor(if (visualRunning) Colors.HUD_ACTIVE_ICON else Colors.INK_ICON)
            indicatorHole.setRunning(visualRunning)
        }

        contentDescription = buildString {
            append("${module.slotLabel} ${module.shortTitle}")
            when {
                !enabled -> append("，未连接")
                visualRunning -> append("，投屏中，再次点按退出显示")
                else -> append("，点按开始投屏")
            }
        }
    }

    private class IndicatorHoleView(
        context: Context,
        private val micModule: Boolean,
    ) : View(context) {
        private var running: Boolean = false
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
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val cx = width / 2f
            val cy = height / 2f
            val r = dpF(context, 4f)
            if (running) {
                val activeColor = if (micModule) Colors.SIGNAL_ORANGE else Colors.WAVEGUIDE_GREEN
                glowPaint.color = if (micModule) 0x55FF551A else 0x5544FF97
                canvas.drawCircle(cx, cy, dpF(context, 6.2f), glowPaint)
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
