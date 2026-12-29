package io.github.yingdu.ui.screens

import android.content.Context
import android.util.TypedValue
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import io.github.yingdu.ui.state.EventLogStore
import io.github.yingdu.ui.state.UiStateMapper
import io.github.yingdu.ui.theme.IndustrialTheme
import io.github.yingdu.ui.theme.IndustrialTheme.Colors
import io.github.yingdu.ui.theme.IndustrialTheme.Dimens
import io.github.yingdu.ui.theme.IndustrialTheme.Type
import io.github.yingdu.ui.theme.IndustrialTheme.dp

/**
 * V12 独立「关于应用 › 事件日志」全屏子页（严格无 HUD 预览）：
 * - 展示最近 16 条脱敏内存事件流（不含蓝牙地址、原始设备名、用户正文与音频）；
 * - 顶栏右侧提供「清空」操作。
 */
class EventLogsScreen(context: Context) : LinearLayout(context) {

    var onBack: (() -> Unit)? = null
    var onClearLogs: (() -> Unit)? = null

    private val countLabel: TextView
    private val consoleText: TextView

    init {
        orientation = VERTICAL
        setBackgroundColor(Colors.SANDSTONE_BG)

        addView(
            buildSubPageHeader(
                context = context,
                title = "事件日志",
                onBack = { onBack?.invoke() },
                rightActionLabel = "清空",
                onRightAction = { onClearLogs?.invoke() },
            ),
            LayoutParams(MATCH_PARENT, WRAP_CONTENT),
        )

        val body = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(context, 14f), dp(context, 14f), dp(context, 14f), dp(context, 24f))
        }

        countLabel = buildSectionLabel(context, "脱敏事件流 · 0 / ${EventLogStore.MAX_ENTRIES} 条")
        body.addView(countLabel, LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        consoleText = TextView(context).apply {
            text = UiStateMapper.UNKNOWN
            typeface = Type.MONO_REGULAR
            setTextSize(TypedValue.COMPLEX_UNIT_SP, Type.MONO_LABEL_SP)
            setTextColor(Colors.WAVEGUIDE_LOG)
            setLineSpacing(0f, 1.55f)
            minHeight = dp(context, 260f)
            setPadding(dp(context, 14f), dp(context, 12f), dp(context, 14f), dp(context, 12f))
            background = IndustrialTheme.roundedRectDrawable(
                context = context,
                fillColor = Colors.CHARCOAL_LOG,
                radiusDp = Dimens.STAGE_RADIUS_DP,
                strokeColor = Colors.CHARCOAL_BORDER,
                strokeDp = 1f,
            )
            setTextIsSelectable(true)
        }
        body.addView(consoleText, LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        val privacyNote = TextView(context).apply {
            text = "仅记录脱敏后的连接阶段与操作结果，绝不包含蓝牙地址、原始设备名、正文或音频。"
            typeface = Type.MONO_REGULAR
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            setTextColor(Colors.INK_MUTED)
            setPadding(dp(context, 4f), dp(context, 10f), dp(context, 4f), 0)
        }
        body.addView(privacyNote, LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        val scrollView = ScrollView(context).apply {
            isVerticalScrollBarEnabled = false
            isFillViewport = true
            addView(body, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        addView(scrollView, LayoutParams(MATCH_PARENT, 0, 1f))
    }

    fun render(formattedLogs: String, count: Int) {
        countLabel.text = "脱敏事件流 · $count / ${EventLogStore.MAX_ENTRIES} 条"
        consoleText.text = formattedLogs
    }
}
