package io.github.yingdu.ui.screens

import android.content.Context
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import io.github.yingdu.api.DisplayAxis
import io.github.yingdu.ui.state.OpticsUi
import io.github.yingdu.ui.state.UiStateMapper
import io.github.yingdu.ui.theme.IndustrialTheme
import io.github.yingdu.ui.theme.IndustrialTheme.Colors
import io.github.yingdu.ui.theme.IndustrialTheme.Dimens
import io.github.yingdu.ui.theme.IndustrialTheme.Type
import io.github.yingdu.ui.theme.IndustrialTheme.dp
import io.github.yingdu.ui.theme.TactileMotion
import io.github.yingdu.ui.widgets.OpticalFrustumView

/**
 * V12 独立「眼镜设置 › 视场位置」全屏子页（严格无 HUD 预览）：
 * - 基于单 Activity 路由栈进入，眼镜当前画面（如 `02 测试图`）持续在线便于实时对准；
 * - 内嵌 [OpticalFrustumView] 2D 真透视视锥光路调节仪，支持拖两轨与直接拖拽虚像屏；
 * - 未连接时整卡灰显禁用，读数胶囊显示 `--`。
 */
class OpticsPositionScreen(context: Context) : LinearLayout(context) {

    var onBack: (() -> Unit)? = null
    var onDisplayCommit: ((writes: List<Pair<DisplayAxis, Int>>, distance: Int?, height: Int?, isFinal: Boolean) -> Unit)? =
        null
    var onDisabledInteraction: (() -> Unit)? = null

    private val frustumCard = LinearLayout(context)
    private val distReadout = TextView(context)
    private val hgtReadout = TextView(context)
    private val frustumView = OpticalFrustumView(context)

    private var currentUi = OpticsUi(
        enabled = false,
        distance = null,
        height = null,
        distanceText = UiStateMapper.UNKNOWN_DIGITS,
        heightText = UiStateMapper.UNKNOWN_DIGITS,
        summaryText = UiStateMapper.UNKNOWN,
        distancePending = false,
        heightPending = false,
    )

    init {
        orientation = VERTICAL
        setBackgroundColor(Colors.SANDSTONE_BG)

        addView(
            buildSubPageHeader(
                context = context,
                title = "视场位置",
                onBack = { onBack?.invoke() },
            ),
            LayoutParams(MATCH_PARENT, WRAP_CONTENT),
        )

        val body = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(context, 14f), dp(context, 18f), dp(context, 14f), dp(context, 24f))
        }

        // 光路主卡片
        frustumCard.apply {
            orientation = VERTICAL
            background = IndustrialTheme.tactilePanelDrawable(
                context = context,
                fillColor = Colors.CARD_BG,
                shadowColor = Colors.CARD_SHADOW,
                radiusDp = Dimens.DECK_RADIUS_DP,
                shadowOffsetDp = Dimens.SHADOW_CARD_DP,
                strokeColor = Colors.CARD_BORDER,
                strokeDp = Dimens.BORDER_DP,
            )
            setPadding(
                dp(context, 14f),
                dp(context, 14f),
                dp(context, 14f),
                dp(context, 14f + Dimens.SHADOW_CARD_DP),
            )
        }

        // 卡片顶栏：OPTICS · 0—10 + 距/高双读数胶囊
        val headRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val tagLabel = TextView(context).apply {
            text = "OPTICS · 0—10"
            typeface = Type.MONO_BOLD
            setTextSize(TypedValue.COMPLEX_UNIT_SP, Type.MONO_LABEL_SP)
            setTextColor(0xFF555047.toInt())
            includeFontPadding = false
        }
        headRow.addView(tagLabel, LayoutParams(0, WRAP_CONTENT, 1f))

        configureReadoutPill(distReadout)
        configureReadoutPill(hgtReadout)
        headRow.addView(
            distReadout,
            LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                marginEnd = dp(context, 7f)
            },
        )
        headRow.addView(hgtReadout, LayoutParams(WRAP_CONTENT, WRAP_CONTENT))

        frustumCard.addView(
            headRow,
            LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                bottomMargin = dp(context, 12f)
            },
        )

        // 2D 透视视锥交互舞台
        frustumView.onPreviewChanged = { dist, hgt ->
            updateReadouts(enabled = currentUi.enabled, distance = dist, height = hgt)
        }
        frustumView.onDisplayCommit = { writes, dist, hgt, isFinal ->
            onDisplayCommit?.invoke(writes, dist, hgt, isFinal)
        }
        frustumView.onDisabledInteraction = {
            onDisabledInteraction?.invoke()
        }
        frustumCard.addView(frustumView, LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        body.addView(frustumCard, LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        // 底部精简操作提示
        val hint = TextView(context).apply {
            text = "拖动底部视距轨、右侧高度轨或直接拖动虚像屏调节位置（0—10 档）"
            typeface = Type.MONO_REGULAR
            setTextSize(TypedValue.COMPLEX_UNIT_SP, Type.MONO_BADGE_SP)
            setTextColor(Colors.INK_MUTED)
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(context, 8f), dp(context, 14f), dp(context, 8f), 0)
        }
        body.addView(hint, LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        val scrollView = ScrollView(context).apply {
            isVerticalScrollBarEnabled = false
            isFillViewport = true
            clipToPadding = false
            clipChildren = false
            addView(body, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        addView(scrollView, LayoutParams(MATCH_PARENT, 0, 1f))

        render(currentUi)
    }

    fun render(ui: OpticsUi) {
        currentUi = ui
        val targetAlpha = if (ui.enabled) 1f else 0.56f
        if (TactileMotion.animationsEnabled() && frustumCard.alpha != targetAlpha) {
            frustumCard.animate().alpha(targetAlpha).setDuration(180L).setInterpolator(TactileMotion.EASE_OUT_EXPO).start()
        } else {
            frustumCard.alpha = targetAlpha
        }
        frustumView.render(ui)
        updateReadouts(
            enabled = ui.enabled,
            distance = frustumView.previewDistance,
            height = frustumView.previewHeight,
        )
    }

    private fun configureReadoutPill(view: TextView) {
        view.apply {
            typeface = Type.MONO_BOLD
            setTextSize(TypedValue.COMPLEX_UNIT_SP, Type.MONO_LABEL_SP)
            setTextColor(0xFF46423B.toInt())
            includeFontPadding = false
            setPadding(dp(context, 10f), dp(context, 4f), dp(context, 10f), dp(context, 4f))
            background = IndustrialTheme.roundedRectDrawable(
                context = context,
                fillColor = Colors.SANDSTONE_BG,
                radiusDp = Dimens.PILL_RADIUS_DP,
            )
        }
    }

    private fun updateReadouts(enabled: Boolean, distance: Int?, height: Int?) {
        distReadout.text = formatReadout("距 ", if (enabled) distance else null)
        hgtReadout.text = formatReadout("高 ", if (enabled) height else null)
    }

    private fun formatReadout(prefix: String, level: Int?): CharSequence {
        val digits = level?.toString()?.padStart(2, '0') ?: UiStateMapper.UNKNOWN_DIGITS
        val color = if (level != null) Colors.SIGNAL_ORANGE else Colors.INK_MUTED
        return SpannableStringBuilder().apply {
            append(prefix)
            val start = length
            append(digits)
            setSpan(ForegroundColorSpan(color), start, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }
}
